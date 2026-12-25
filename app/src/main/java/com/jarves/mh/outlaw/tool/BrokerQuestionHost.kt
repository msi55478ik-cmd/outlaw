package com.jarves.mh.outlaw.tool

import com.jarves.mh.hooks.AndonProtocol
import com.jarves.mh.hooks.ApprovalBroker
import com.jarves.mh.hooks.ApprovalProtocol
import com.jarves.mh.outlaw.tool.mcp.OutlawMcpHost
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Lane W1: the native `ask_user` card over the EXISTING andon question files (AndonProtocol, the same card and
 * notification `outlaw-ask` gets): writes `requests/<slug>__q<id>.json` and waits for `replies/<id>.json`
 * `{"answer":…}` for at most [waitMs]. No answer, a stop or an unreadable reply = null (the tool then says the person
 * did not answer). A question never carries allow semantics: nothing here can approve a tool call.
 */
class BrokerQuestionHost(
    private val dir: File,
    private val slug: String,
    private val broker: ApprovalBroker? = null,
    private val waitMs: Long = ApprovalProtocol.WAIT_SECONDS * 1000L,
    private val pollMs: Long = 250,
    private val onWifi: () -> Boolean = { true },
) : OutlawMcpHost {
    override suspend fun askUser(question: String, choices: List<String>): String? = ask(question, choices, multiple = false)

    /** 0.2.5: the same question file with `"multiple": true`; the card ticks steps and answers AndonProtocol.stepsAnswer. */
    override suspend fun askSteps(question: String, steps: List<String>): String? = ask(question, steps, multiple = true)

    private suspend fun ask(question: String, choices: List<String>, multiple: Boolean): String? {
        val id = questionId(slug)
        val requests = File(dir, "requests")
        val request = File(requests, "$id.json")
        val reply = File(File(dir, "replies"), "$id.json")
        val body = JSONObject()
            .put("type", AndonProtocol.TYPE)
            .put("question", question.trim().take(AndonProtocol.MAX_QUESTION_CHARS))
            .put("options", JSONArray(choices.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(if (multiple) AndonProtocol.MAX_STEPS else AndonProtocol.MAX_OPTIONS)))
            .apply { if (multiple) put("multiple", true) }
        val written = withContext(Dispatchers.IO) {
            requests.mkdirs()
            val tmp = File(requests, ".$id.tmp")
            runCatching { tmp.writeText(body.toString()) }.isSuccess && (tmp.renameTo(request) || run { tmp.delete(); false })
        }
        if (!written) return null
        BrokerActivity.acquire(broker) { on -> broker?.setActive(on) }
        try {
            val until = System.currentTimeMillis() + waitMs
            while (System.currentTimeMillis() < until) {
                if (reply.isFile) {
                    return withContext(Dispatchers.IO) {
                        runCatching { JSONObject(reply.readText()).optString("answer").trim() }.getOrNull()?.takeIf { it.isNotEmpty() }
                    }
                }
                if (!request.isFile) return null
                delay(pollMs)
            }
            return null
        } finally {
            withContext(NonCancellable + Dispatchers.IO) {
                request.delete()
                reply.delete()
            }
            // PB1-7 (RV-W1 S1): the question no longer keeps the broker in fast polling once it is answered or gone.
            BrokerActivity.release(broker) { on -> broker?.setActive(on) }
        }
    }

    /** No separate card surface for the native engine yet: an information card is a no-op (READ, changes nothing). */
    override suspend fun showCard(title: String, body: String) = Unit

    override fun dataBudget(): JSONObject = JSONObject().put("onWifi", onWifi())

    override suspend fun waitForWifi(timeoutMs: Long): Boolean {
        val until = System.currentTimeMillis() + timeoutMs
        while (!onWifi()) {
            if (System.currentTimeMillis() >= until) return false
            delay(1_000)
        }
        return true
    }

    companion object {
        private val seq = AtomicInteger(0)

        /** `<slug>__q<time>-<seq>`: the andon request shape the broker parses (slug before ApprovalProtocol.SEP). */
        fun questionId(slug: String): String {
            val s = slug.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.ifEmpty { "project" }.take(60)
            return "$s${ApprovalProtocol.SEP}q${System.currentTimeMillis()}-${seq.incrementAndGet()}"
        }
    }
}

/**
 * PB1-7 (RV-W1 S1) — one count of the native engine's waiters (approval asks AND ask_user questions) per broker: the
 * first one in turns the broker's fast poll on, the last one out turns it off (before, a question turned it on and never
 * off, and a question ending could not switch it off under a waiting approval either).
 */
object BrokerActivity {
    private val counts = java.util.IdentityHashMap<Any, Int>()

    fun acquire(key: Any?, setActive: (Boolean) -> Unit) {
        if (key == null) return
        synchronized(counts) { counts[key] = (counts[key] ?: 0) + 1 }
        setActive(true)
    }

    fun release(key: Any?, setActive: (Boolean) -> Unit) {
        if (key == null) return
        val last = synchronized(counts) {
            val n = (counts[key] ?: 1) - 1
            if (n <= 0) { counts.remove(key); true } else { counts[key] = n; false }
        }
        if (last) setActive(false)
    }

    fun waiting(key: Any): Int = synchronized(counts) { counts[key] ?: 0 }
}
