package com.jarves.mh.runtime.mausbot

import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * 0.2.5 item 7 (OPENMAUSBOT_ANALYSE §11.5–6, OpenMausBot Apache-2.0 host/person-inbox): MausBot's « À traiter » inbox,
 * brought out of its WebView. Outlaw holds the owner token of the server it started (memory only), so it signs itself
 * in like the WebView does — a single-use pairing code ([MausBotPins.PAIRING_PATH]), exchanged once at /api/auth/pair for
 * a session token (memory only, never shown, never logged) — then reads /api/inbox. Each new unread row becomes an
 * Outlaw notification; an « ask » (a bot waiting on the person) says so first. Pure parsing and decisions here; the HTTP
 * and notifications are [MausBotInboxPoller].
 */
object MausBotInbox {
    const val INBOX_PATH = "/api/inbox"
    const val PAIR_PATH = "/api/auth/pair"
    const val POLL_MS = 45_000L
    const val MAX_ROWS = 20

    /**
     * 0.2.6 item 3: what a row waits for, as OpenMausBot's own inbox reads it (src/components/inbox/inbox-answer.ts):
     * an approval (a card with a tool: Allow / Deny), a question (a card without: its choices or words), a reply to a
     * teammate's message that takes one, news to mark done, or nothing (already done, or no card to answer).
     */
    enum class Answer { APPROVE, QUESTION, REPLY, DONE, NONE }

    data class Row(
        val id: String, val kind: String, val from: String, val text: String, val at: Long, val unread: Boolean,
        val tab: String = "", val requestId: String? = null, val permission: Boolean = false,
        val options: List<String> = emptyList(), val threadId: String? = null, val replies: Boolean = false,
    ) {
        val isAsk: Boolean get() = kind == "ask"
        val answer: Answer get() = when {
            tab == "done" -> Answer.NONE
            isAsk -> if (requestId == null) Answer.NONE else if (permission) Answer.APPROVE else Answer.QUESTION
            replies -> Answer.REPLY
            else -> Answer.DONE
        }
    }

    /** The inbox as MausBot lists it: its bot and conversation (where a reply goes) and its rows. */
    data class View(val botId: String, val threadId: String, val rows: List<Row>)

    /** One call to MausBot's loopback server. */
    data class Call(val method: String, val path: String, val json: String)

    const val MAX_ANSWER = 2000
    const val APPROVE_ALLOW = "Allow"
    const val APPROVE_DENY = "Deny"
    private val SAFE_ID = Regex("^[A-Za-z0-9_-]{1,200}$")

    /** The rows of an /api/inbox answer; anything malformed is skipped, never thrown. */
    fun parse(body: String?): List<Row> = parseView(body).rows

    /** The whole /api/inbox answer; a broken one is an empty view. */
    fun parseView(body: String?): View = runCatching {
        val root = JSONObject(body ?: return View("", "", emptyList()))
        val rows = root.optJSONArray("rows")
        View(root.optString("botId"), root.optString("threadId"), (0 until minOf(rows?.length() ?: 0, MAX_ROWS)).mapNotNull { i ->
            val o = rows?.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val from = o.optJSONObject("from")?.optString("name").orEmpty().ifBlank { o.optString("from") }
            val card = o.optJSONObject("card")
            Row(
                id, o.optString("kind", "message"), from.take(80), o.optString("text").replace(Regex("\\s+"), " ").trim().take(200), o.optLong("at"), o.optBoolean("unread", false),
                tab = o.optString("tab"),
                requestId = card?.optString("requestId")?.takeIf { it.isNotBlank() },
                permission = card != null && (card.optString("requestType") == "permission" || card.optString("tool").isNotBlank()),
                options = card?.let(::optionsOf).orEmpty(),
                threadId = o.optJSONObject("origin")?.optString("threadId")?.takeIf { it.isNotBlank() },
                replies = o.optBoolean("replies", false),
            )
        })
    }.getOrDefault(View("", "", emptyList()))

    /** A card's choices: its options, else the options of its one question. */
    private fun optionsOf(card: JSONObject): List<String> {
        val direct = card.optJSONArray("options")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty().filter { it.isNotBlank() }
        if (direct.isNotEmpty()) return direct.take(6).map { it.take(80) }
        val qs = card.optJSONObject("questionRequest")?.optJSONArray("questions")
        val one = qs?.takeIf { it.length() == 1 }?.optJSONObject(0)?.optJSONArray("options") ?: return emptyList()
        return (0 until one.length()).mapNotNull { k -> (one.optJSONObject(k)?.optString("label") ?: one.optString(k)).takeIf { it.isNotBlank() } }.take(6).map { it.take(80) }
    }

    /**
     * The call that answers [row] with [words], as MausBot's web client sends it, or null when there is nothing valid
     * to send (an approval takes only Allow or Deny; a question or a reply takes words).
     */
    fun answerCall(view: View, row: Row, words: String): Call? {
        val w = words.trim().take(MAX_ANSWER)
        fun respond(body: JSONObject): Call? {
            val thread = (row.threadId ?: view.threadId).takeIf { SAFE_ID.matches(it) } ?: return null
            return Call("POST", "/api/threads/$thread/respond", body.put("requestId", row.requestId ?: return null).toString())
        }
        return when (row.answer) {
            Answer.APPROVE -> when (w) {
                APPROVE_ALLOW -> respond(JSONObject().put("behavior", "allow"))
                APPROVE_DENY -> respond(JSONObject().put("behavior", "deny"))
                else -> null
            }
            Answer.QUESTION -> if (w.isBlank()) null else respond(JSONObject().put("behavior", "answer").put("message", w))
            Answer.REPLY -> if (w.isBlank() || !SAFE_ID.matches(view.botId) || view.threadId.isBlank()) null
                else Call("POST", "/api/bots/${view.botId}/messages", JSONObject().put("text", w).put("threadId", view.threadId).toString())
            Answer.DONE -> if (SAFE_ID.matches(row.id)) Call("POST", "/api/inbox/${row.id}/done", "{}") else null
            Answer.NONE -> null
        }
    }

    /** What needs the person: unread asks first (a bot is waiting), then other unread rows, newest first. */
    fun needsYou(rows: List<Row>): List<Row> =
        rows.filter { it.unread }.sortedWith(compareByDescending<Row> { it.isAsk }.thenByDescending { it.at })

    /** Rows to announce: unread ones not announced before (ids already seen are never notified twice). */
    fun toAnnounce(rows: List<Row>, announced: Set<String>): List<Row> = needsYou(rows).filter { it.id !in announced }

    /** The session token from /api/auth/pair, or null when the answer is not a MausBot session. */
    fun sessionToken(body: String?): String? = runCatching {
        JSONObject(body ?: return null).optString("token").takeIf { it.startsWith("omb_sess_") && it.length in 20..200 }
    }.getOrNull()

    /** The pairing code inside a /api/auth/pairing answer (same rule as the WebView's link). */
    fun pairingCode(body: String?): String? = runCatching {
        JSONObject(body ?: return null).optString("code").takeIf { MausBotSecrets.isPairingCode(it) }
    }.getOrNull()

    /**
     * Signs in the way the WebView does, with [call] (method, path, header name, header value, JSON body) → (status, body):
     * pairing code with the owner header, then the code exchanged for a session. Null at the first refusal.
     */
    fun signIn(owner: String, call: (String, String, String?, String?, String?) -> Pair<Int, String>): String? {
        val (s1, b1) = call("POST", MausBotPins.PAIRING_PATH, MausBotPins.OWNER_HEADER, owner, """{"label":"Outlaw · À traiter"}""")
        val code = pairingCode(b1)?.takeIf { s1 in 200..299 } ?: return null
        val (s2, b2) = call("POST", PAIR_PATH, null, null, JSONObject().put("code", code).toString())
        return sessionToken(b2)?.takeIf { s2 in 200..299 }
    }
}


/**
 * 0.2.6 item 3: the answers Outlaw sends to MausBot. One answer per row: a second tap (the notification and the app
 * both) is not sent again; a refused one (MausBot said no, or the server is gone) can be tried again. [send] does one
 * loopback call and returns its HTTP status.
 */
class MausBotAnswers(private val send: (MausBotInbox.Call) -> Int) {
    enum class Outcome { SENT, ALREADY, REFUSED, INVALID }

    private val answered = java.util.Collections.synchronizedSet(LinkedHashSet<String>())

    fun answer(view: MausBotInbox.View, row: MausBotInbox.Row, words: String): Outcome {
        val call = MausBotInbox.answerCall(view, row, words) ?: return Outcome.INVALID
        if (!answered.add(row.id)) return Outcome.ALREADY
        val status = runCatching { send(call) }.getOrDefault(-1)
        return if (status in 200..299) Outcome.SENT else { answered.remove(row.id); Outcome.REFUSED }
    }

    /** Rows still waiting on the person (not answered from here). */
    fun pending(rows: List<MausBotInbox.Row>): List<MausBotInbox.Row> = rows.filter { it.id !in answered }
}


/**
 * Runs while the server Outlaw started is RUNNING: signs in once with the owner token ([MausBotInbox.signIn]), then reads
 * the inbox every [MausBotInbox.POLL_MS]; each unread row not announced yet becomes one Outlaw notification (an « ask »
 * says the bot is waiting). The session token lives in this object only and is dropped on [stop].
 * 0.2.6 item 3: a row is answered from its notification (Allow / Deny, a choice, typed words, Done — through
 * [MausBotAnswerReceiver]) or from Outlaw's « À traiter » ([answer]); an answer is sent once ([MausBotAnswers]).
 */
object MausBotInboxPoller {
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
    private var job: kotlinx.coroutines.Job? = null
    @Volatile private var session: String? = null
    @Volatile private var view = MausBotInbox.View("", "", emptyList())
    @Volatile private var transport: ((MausBotInbox.Call) -> Int)? = null
    private var answers = MausBotAnswers { c -> send(c) }
    private val announced = java.util.Collections.synchronizedSet(LinkedHashSet<String>())
    private val mutableRows = kotlinx.coroutines.flow.MutableStateFlow<List<MausBotInbox.Row>>(emptyList())
    private val mutableOutcomes = kotlinx.coroutines.flow.MutableStateFlow<Map<String, MausBotAnswers.Outcome>>(emptyMap())
    /** What needs the person, for the MausBot sheet (empty when MausBot is not running). */
    val rows: kotlinx.coroutines.flow.StateFlow<List<MausBotInbox.Row>> = mutableRows
    /** How each answer sent from Outlaw went, by row (the sheet says « sent » or « not sent »). */
    val outcomes: kotlinx.coroutines.flow.StateFlow<Map<String, MausBotAnswers.Outcome>> = mutableOutcomes
    private const val BASE = "http://${MausBotPins.HOST}:${MausBotPins.PORT}"

    @Synchronized fun start(context: android.content.Context, owner: String) {
        job?.cancel()
        val app = context.applicationContext
        job = scope.launch {
            while (isActive) {
                if (session == null) session = MausBotInbox.signIn(owner) { m, p, h, v, b -> call(m, BASE + p, h, v, b, null) }
                val token = session
                if (token != null) {
                    val (status, body) = call("GET", BASE + MausBotInbox.INBOX_PATH, null, null, null, token)
                    if (status == 401) session = null
                    else if (status in 200..299) {
                        val v = MausBotInbox.parseView(body)
                        view = v
                        mutableRows.value = answers.pending(MausBotInbox.needsYou(v.rows))
                        MausBotInbox.toAnnounce(answers.pending(v.rows), announced.toSet()).take(3).forEach { notify(app, it); announced += it.id }
                    }
                }
                kotlinx.coroutines.delay(MausBotInbox.POLL_MS)
            }
        }
    }

    @Synchronized fun stop() {
        job?.cancel(); job = null
        session = null
        mutableRows.value = emptyList()
    }

    /** Answers row [rowId] with [words] (blocking: call it off the main thread). A sent answer clears its row and notification. */
    fun answer(context: android.content.Context, rowId: String, words: String): MausBotAnswers.Outcome {
        val v = view
        val row = v.rows.firstOrNull { it.id == rowId } ?: return MausBotAnswers.Outcome.INVALID
        val out = answers.answer(v, row, words)
        if (out == MausBotAnswers.Outcome.SENT || out == MausBotAnswers.Outcome.REFUSED) mutableOutcomes.value = mutableOutcomes.value + (rowId to out)
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        when (out) {
            MausBotAnswers.Outcome.SENT -> {
                mutableRows.value = mutableRows.value.filter { it.id != rowId }
                runCatching { manager?.cancel(notifyId(rowId)) }
            }
            MausBotAnswers.Outcome.REFUSED -> runCatching { manager?.notify(notifyId(rowId), buildNotification(context, row, refused = true)) }
            else -> Unit
        }
        return out
    }

    /** [answer] on the IO scope; [done] runs after it (a receiver's pending result, the sheet's state). */
    fun answerInBackground(context: android.content.Context, rowId: String, words: String, done: (MausBotAnswers.Outcome) -> Unit = {}) {
        val app = context.applicationContext
        scope.launch { done(runCatching { answer(app, rowId, words) }.getOrDefault(MausBotAnswers.Outcome.REFUSED)) }
    }

    private fun send(c: MausBotInbox.Call): Int {
        transport?.let { return it(c) }
        val token = session ?: return -1
        return call(c.method, BASE + c.path, null, null, c.json, token).first
    }

    internal fun seedForTest(v: MausBotInbox.View, fake: (MausBotInbox.Call) -> Int) {
        resetForTest(); view = v; transport = fake; mutableRows.value = MausBotInbox.needsYou(v.rows)
    }

    internal fun resetForTest() {
        view = MausBotInbox.View("", "", emptyList()); transport = null; answers = MausBotAnswers { c -> send(c) }
        mutableRows.value = emptyList(); mutableOutcomes.value = emptyMap(); announced.clear()
    }

    private fun notify(context: android.content.Context, row: MausBotInbox.Row) = runCatching {
        val manager = context.getSystemService(android.app.NotificationManager::class.java) ?: return@runCatching
        manager.notify(notifyId(row.id), buildNotification(context, row))
    }

    private fun notifyId(rowId: String) = NOTIFY_BASE + (rowId.hashCode() and 0xFFF)

    /**
     * The notification for [row], with what answers it right there: an approval Allow / Deny; a question its choices
     * (two at most, past that the typed reply carries them) and a typed reply; a teammate's message a typed reply;
     * news Done. [refused]: the last answer did not go through, it says so and stays answerable.
     */
    internal fun buildNotification(context: android.content.Context, row: MausBotInbox.Row, refused: Boolean = false): android.app.Notification {
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        runCatching {
            manager?.createNotificationChannel(
                android.app.NotificationChannel(CHANNEL, com.jarves.mh.ui.AppStrings.get(context, com.jarves.mh.R.string.v025_mausbot_inbox_channel), android.app.NotificationManager.IMPORTANCE_DEFAULT),
            )
        }
        val open = android.app.PendingIntent.getActivity(
            context, 23,
            android.content.Intent(context, com.jarves.mh.MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP),
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val from = row.from.ifBlank { "MausBot" }
        val str = { id: Int -> com.jarves.mh.ui.AppStrings.get(context, id) }
        val title = if (row.isAsk) com.jarves.mh.ui.AppStrings.get(context, com.jarves.mh.R.string.v025_mausbot_inbox_ask, from) else com.jarves.mh.ui.AppStrings.get(context, com.jarves.mh.R.string.v025_mausbot_inbox_new, from)
        val text = if (refused) str(com.jarves.mh.R.string.v026_mausbot_not_sent) + "\n" + row.text else row.text
        val b = androidx.core.app.NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(com.jarves.mh.R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(androidx.core.app.NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
        var code = 0
        fun tap(label: String, words: String) = b.addAction(0, label, MausBotAnswerReceiver.intent(context, row.id, words, code++))
        fun typed(choices: List<String>) {
            val input = androidx.core.app.RemoteInput.Builder(MausBotAnswerReceiver.KEY_TEXT).setLabel(str(com.jarves.mh.R.string.v026_mausbot_answer_hint))
                .also { if (choices.isNotEmpty()) it.setChoices(choices.toTypedArray<CharSequence>()) }.build()
            b.addAction(
                androidx.core.app.NotificationCompat.Action.Builder(0, str(com.jarves.mh.R.string.v026_mausbot_reply), MausBotAnswerReceiver.intent(context, row.id, null, code++))
                    .addRemoteInput(input).setAllowGeneratedReplies(false).build(),
            )
        }
        when (row.answer) {
            MausBotInbox.Answer.APPROVE -> {
                tap(str(com.jarves.mh.R.string.v026_mausbot_allow), MausBotInbox.APPROVE_ALLOW)
                tap(str(com.jarves.mh.R.string.v026_mausbot_deny), MausBotInbox.APPROVE_DENY)
            }
            MausBotInbox.Answer.QUESTION -> if (row.options.size in 1..2) { row.options.forEach { tap(it, it) }; typed(emptyList()) } else typed(row.options)
            MausBotInbox.Answer.REPLY -> typed(emptyList())
            MausBotInbox.Answer.DONE -> tap(str(com.jarves.mh.R.string.v026_mausbot_done), "")
            MausBotInbox.Answer.NONE -> Unit
        }
        return b.build()
    }

    /** One loopback call; [bearer] is the MausBot session, never logged. */
    private fun call(method: String, url: String, header: String?, value: String?, json: String?, bearer: String?): Pair<Int, String> = runCatching {
        val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
        try {
            c.requestMethod = method; c.connectTimeout = 2_000; c.readTimeout = 5_000
            if (header != null && value != null) c.setRequestProperty(header, value)
            if (bearer != null) c.setRequestProperty("authorization", "Bearer $bearer")
            if (json != null) {
                c.doOutput = true
                c.setRequestProperty("content-type", "application/json")
                c.outputStream.use { it.write(json.toByteArray()) }
            }
            val status = c.responseCode
            status to (if (status in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.readText().orEmpty()
        } finally { c.disconnect() }
    }.getOrDefault(-1 to "")

    private const val CHANNEL = "mausbot_inbox"
    private const val NOTIFY_BASE = 5300
}
