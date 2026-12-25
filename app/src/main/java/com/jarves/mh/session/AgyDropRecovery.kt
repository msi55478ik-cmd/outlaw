package com.jarves.mh.session

import com.jarves.mh.model.ActivityKind
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.AutoKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.StopReason

/**
 * AGYCUT (1.4.1): an Antigravity turn that stopped before its end is never a silent stop. Pure decisions, unit-tested.
 *
 * A turn "dropped" when it ended on a stop that is not the person's, the account's, the quota's or the model's
 * ([DROPPED]: the stream or the process went away), or when agy closed it right after a tool step with no word after
 * it (Guest 2026-10-23: « Autoriser » → the command ran → « A travaillé 16 s · 1 étape », nothing more).
 * Outlaw then resumes the same agy conversation once by itself ([shouldAutoResume]); if that resume drops too, the chat
 * offers « Reprendre » ([canOfferResume]) and waits for the person. A resume is a normal turn: « Demander » still asks
 * before every command (nothing is approved on the person's behalf).
 */
object AgyDropRecovery {
    /** Stops that mean the stream went away. USER, AUTH, QUOTA, MODEL_UNAVAILABLE, NOT_INSTALLED, TIME_LIMIT… are not. */
    val DROPPED: Set<StopReason> = setOf(StopReason.NETWORK, StopReason.UNREACHABLE, StopReason.PHONE_NETWORK, StopReason.TIMEOUT, StopReason.CRASH, StopReason.UNKNOWN)

    /** Pause before the automatic resume (the stop stays visible meanwhile; a queued message or a tap wins). */
    const val AUTO_RESUME_DELAY_MS = 1_500L

    enum class Drop { STREAM_STOPPED, ENDED_AFTER_TOOL }

    /**
     * 0.2.2 A3-13: an engine's short notice that its stream broke (« The stream was interrupted », « Stream error »,
     * « Connection reset », « Le flux a été interrompu »), written where the answer should be. Never a real answer: short,
     * and nothing else in it. Hidden from the thread ([com.jarves.mh.ui.v022.QuietThread]) and resumed silently.
     */
    private val STREAM_CUT = Regex(
        """^\W*(error:?\s*)?(the\s+)?(stream\s+(was\s+)?(interrupted|closed|ended|error|aborted)|stream\s+error|connection\s+(was\s+)?(reset|closed|lost|aborted)|le\s+flux\s+a\s+été\s+interrompu)\b[^\n]{0,80}$""",
        RegexOption.IGNORE_CASE,
    )

    fun isStreamCutNotice(text: String): Boolean = text.length <= 160 && STREAM_CUT.matches(text.trim())

    /** How the last turn of [messages] ended early, or null when it ended normally (or nothing came back at all). */
    fun dropOf(messages: List<ChatMessage>): Drop? {
        val start = messages.indexOfLast { it.fromUser }
        if (start < 0) return null
        val last = messages.subList(start + 1, messages.size).lastOrNull { it.text.isNotBlank() || it.workItems.isNotEmpty() }
            ?: return null
        val item = last.workItems.lastOrNull()
        if (item?.kind == ActivityKind.STOPPED) return if (item.stopReason in DROPPED) Drop.STREAM_STOPPED else null
        // 0.2.2 A3-13 (Guest's audit: « The stream was interrupted » after 20–30 s, then nothing until he relaunched): the
        // engine's own cut notice in place of an answer is a dropped stream, resumed silently like the others.
        if (isStreamCutNotice(last.text)) return Drop.STREAM_STOPPED
        if (last.text.isNotBlank()) return null
        return if (item?.kind == ActivityKind.TOOL) Drop.ENDED_AFTER_TOOL else null
    }

    /**
     * beta2 (Guest 2026-10-24: `read: software caused connection abort` 4× in 5 min on 4G): the stream went away because
     * the LINE dropped ([StopReason.NETWORK] / [StopReason.UNREACHABLE]). Those are retried up to [NETWORK_RETRY_MAX]
     * times, each after [networkRetryDelayMs] AND once Android says the network is validated again (v2j: 2 s, 5 s, 10 s).
     */
    val NETWORK_STOPS: Set<StopReason> = setOf(StopReason.NETWORK, StopReason.UNREACHABLE, StopReason.PHONE_NETWORK)
    private val NETWORK_RETRY_BACKOFF_MS = longArrayOf(2_000L, 5_000L, 10_000L)
    val NETWORK_RETRY_MAX: Int = NETWORK_RETRY_BACKOFF_MS.size
    /**
     * How long a retry waits for a validated network before it gives up and shows the card. b4h1: 10 min (was 2), the
     * app stays foreground meanwhile, so a tunnel, a lift or a Wi-Fi↔4G hand-over no longer ends the task.
     */
    const val NETWORK_WAIT_MAX_MS = 600_000L
    /** b4h1: automatic resumes in a row, offline ones included, before the card shows whatever happened. */
    const val NETWORK_RESUME_HARD_MAX = 10

    /**
     * b4h1 (Guest 2026-10-28 20:30:00, `connect: network is unreachable`): the turn died because the phone gave Outlaw no
     * network at all (ENETUNREACH). Such a drop does not spend one of the [NETWORK_RETRY_MAX] attempts.
     */
    fun droppedOffline(raw: String?): Boolean {
        val text = raw?.lowercase() ?: return false
        return "network is unreachable" in text || Regex("\\benetunreach\\b").containsMatchIn(text)
    }

    /** b4h1: [autoResumesInARow] minus the resumed turns that died offline ([droppedOffline]). */
    fun countedResumesInARow(messages: List<ChatMessage>): Int {
        var n = 0
        var end = messages.size
        for (i in messages.indices.reversed()) {
            val m = messages[i]
            if (!m.fromUser) continue
            if (!(m.auto && m.autoKind == AutoKind.RESUME)) break
            val stop = messages.subList(i + 1, end).flatMap { it.workItems }.lastOrNull { it.kind == ActivityKind.STOPPED }
            if (!droppedOffline(stop?.raw)) n++
            end = i
        }
        return n
    }

    /** The stop that ended the last turn, when it was the line dropping. */
    fun isNetworkDrop(messages: List<ChatMessage>): Boolean {
        val start = messages.indexOfLast { it.fromUser }
        if (start < 0) return false
        val stop = messages.subList(start + 1, messages.size).flatMap { it.workItems }.lastOrNull { it.kind == ActivityKind.STOPPED }
        return dropOf(messages) == Drop.STREAM_STOPPED && stop?.stopReason in NETWORK_STOPS
    }

    /** Automatic resumes in a row since the person last wrote (0 = the person's own turn dropped). */
    fun autoResumesInARow(messages: List<ChatMessage>): Int {
        var n = 0
        for (m in messages.asReversed()) {
            if (!m.fromUser) continue
            if (m.auto && m.autoKind == AutoKind.RESUME) n++ else break
        }
        return n
    }

    /** Pause before automatic resume number [attempt] (0-based) after a network drop: 2 s, 5 s, 10 s (v2j; was 3/10/30). */
    fun networkRetryDelayMs(attempt: Int): Long = NETWORK_RETRY_BACKOFF_MS[attempt.coerceIn(0, NETWORK_RETRY_BACKOFF_MS.lastIndex)]

    /**
     * Antigravity only. A network drop: up to [NETWORK_RETRY_MAX] automatic resumes in a row. Any other drop: one, and
     * never after a resume (automatic or « Reprendre ») dropped.
     */
    fun shouldAutoResume(agent: AgentKind, messages: List<ChatMessage>, succeeded: Boolean = false): Boolean {
        // v2j (Guest 2026-10-25 10:16:59 « result SUCCESS » → 10:17:01 « resuming the same conversation once »): agy said
        // SUCCESS, so the turn is over even if its last step was a tool with no word after it; « Reprendre » stays offered.
        // That resume is the turn that later died on the network (10:30). Consequence, on purpose: an ENDED_AFTER_TOOL turn
        // (always a SUCCESS result in practice) is no longer resumed by itself — the 2026-10-23 automatic resume after
        // « Autoriser » becomes the « Réponse coupée · Reprendre » card. Stream drops (CRASH / TIMEOUT / UNKNOWN / network)
        // never carry SUCCESS and keep their automatic resumes below.
        if (succeeded) return false
        if (agent != AgentKind.ANTIGRAVITY || dropOf(messages) == null) return false
        // Outlaw 0.1.1 B (Guest 2026-10-31: « Continue la tâche… » sent 3–4 times after finished turns): a turn whose
        // answer arrived is over, however its stream closed — never resumed by itself (« Reprendre » stays offered).
        if (answered(messages)) return false
        val inARow = autoResumesInARow(messages)
        return if (isNetworkDrop(messages)) countedResumesInARow(messages) < NETWORK_RETRY_MAX && inARow < NETWORK_RESUME_HARD_MAX
        else messages.lastOrNull { it.fromUser }?.autoKind != AutoKind.RESUME
    }

    /** True when the last turn's agent wrote an answer after its last step (no step left waiting for its result). */
    fun answered(messages: List<ChatMessage>): Boolean {
        val start = messages.indexOfLast { it.fromUser }
        if (start < 0) return false
        val replies = messages.subList(start + 1, messages.size).filter { !it.fromUser }
        val lastText = replies.indexOfLast { it.text.isNotBlank() && !isStreamCutNotice(it.text) }
        if (lastText < 0) return false
        val after = replies.subList(lastText + 1, replies.size).flatMap { it.workItems }
        return after.none { it.kind == ActivityKind.TOOL && !it.isComplete } &&
            replies[lastText].workItems.none { it.kind == ActivityKind.TOOL && !it.isComplete }
    }

    /** The one card after a stop (beta2: the stop card and « Réponse coupée » were two stacked cards). */
    enum class RecoveryTitle { CONNECTION_LOST, REPLY_CUT, TASK_STOPPED }

    fun recoveryTitle(messages: List<ChatMessage>, agent: AgentKind): RecoveryTitle = when {
        agent == AgentKind.ANTIGRAVITY && isNetworkDrop(messages) -> RecoveryTitle.CONNECTION_LOST
        isDropNotice(messages, agent) -> RecoveryTitle.REPLY_CUT
        else -> RecoveryTitle.TASK_STOPPED
    }

    /** « Reprendre »: the phone stopped the app mid-turn ([AppRestore]), or an Antigravity turn dropped. */
    fun canOfferResume(messages: List<ChatMessage>, isRunning: Boolean, agent: AgentKind): Boolean =
        AppRestore.canOfferResume(messages, isRunning) || (!isRunning && agent == AgentKind.ANTIGRAVITY && dropOf(messages) != null)

    /**
     * AGYCUT2 (1.4.2): what « Copier le journal » on the cut/interrupted card says about THIS stop — the drop kind, the
     * stop reason and agy's raw words, the last tool with its target, its output or error, and how long it ran. The agy
     * journal lines (exit code, signal, watchdog, last event) follow them in the copied log ([com.jarves.mh.runtime.AgentDiagnostics]).
     */
    fun journalFacts(messages: List<ChatMessage>, agent: AgentKind): List<Pair<String, String?>> {
        val drop = if (agent == AgentKind.ANTIGRAVITY) dropOf(messages) else null
        val start = messages.indexOfLast { it.fromUser }
        val items = if (start < 0) emptyList() else messages.subList(start + 1, messages.size).flatMap { it.workItems }
        val stop = items.lastOrNull { it.kind == ActivityKind.STOPPED }
        val tool = items.lastOrNull { it.kind == ActivityKind.TOOL }
        return buildList {
            add("state" to when (drop) {
                Drop.STREAM_STOPPED -> "antigravity turn dropped: the stream or the process stopped before agy's result"
                Drop.ENDED_AFTER_TOOL -> "antigravity turn dropped: agy closed the turn right after a tool, with no word after it"
                null -> "process killed or app restarted during a run"
            })
            add("agent" to agent.name)
            stop?.let { add("stop reason" to it.stopReason?.name); add("stop raw" to (it.raw ?: it.detail).take(2_000)) }
            tool?.let {
                add("last tool" to listOfNotNull(it.tool, it.detail.take(300)).joinToString(" · "))
                add("last tool state" to if (it.failed) "ERROR" else if (it.isComplete) "done" else "running")
                (it.output ?: "").takeIf(String::isNotBlank)?.let { out -> add("last tool output (tail)" to out.takeLast(1_000)) }
                it.durationMillis?.let { ms -> add("last tool duration" to "${ms / 1000} s") }
            }
            add("auto resume used" to (messages.lastOrNull { it.fromUser }?.autoKind == AutoKind.RESUME).toString())
        }
    }

    /**
     * Outlaw 0.1.1 final (Guest 31 Oct, « Enlevons les cartes connexion perdue »): what a stopped turn shows.
     * NOTHING — the answer arrived (a later stream or line drop is a normal end), or the turn is still being retried by
     * itself; LINE — the reply is genuinely incomplete and the silent retries are over: one grey « Réponse interrompue ·
     * Réessayer » line; CARD — a stop the person must act on (account, key, quota, model, install, refusal).
     */
    enum class Shown { NOTHING, LINE, CARD }

    /** Stops that are the line or the engine dropping — never something for the person to fix. */
    val DROP_STOPS: Set<StopReason> = NETWORK_STOPS + setOf(StopReason.TIMEOUT, StopReason.CRASH, StopReason.UNKNOWN)

    fun shown(messages: List<ChatMessage>, isRunning: Boolean, agent: AgentKind, retrying: Boolean = false): Shown {
        if (isRunning || retrying) return Shown.NOTHING
        val start = messages.indexOfLast { it.fromUser }
        if (start < 0) return Shown.NOTHING
        val stop = messages.subList(start + 1, messages.size).flatMap { it.workItems }.lastOrNull { it.kind == ActivityKind.STOPPED }
        val reason = stop?.stopReason
        // The person's own Stop keeps its quiet card (Relancer, Défaire), as before.
        if (stop != null && reason != null && reason !in DROP_STOPS) return Shown.CARD
        if (answered(messages)) return Shown.NOTHING
        return if (stop != null || canOfferResume(messages, isRunning = false, agent = agent)) Shown.LINE else Shown.NOTHING
    }

    /** Whether the « Reprendre » card should say the reply was cut (true) rather than that the phone stopped the app. */
    fun isDropNotice(messages: List<ChatMessage>, agent: AgentKind): Boolean = agent == AgentKind.ANTIGRAVITY && dropOf(messages) != null
}
