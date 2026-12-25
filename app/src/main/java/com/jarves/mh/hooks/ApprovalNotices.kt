package com.jarves.mh.hooks

import java.io.File

/**
 * 0.4 L8: what the background approval notification shows, decided without Android so it is unit-tested.
 *
 * While the app is in the background every pending [ApprovalProtocol.Pending] gets one notification
 * ("Outlaw demande l'autorisation · <commande courte>", Autoriser / Refuser); it is cancelled when the
 * request disappears (answered in the app or from the notification, timed out, or the run ended and
 * [ApprovalBroker.denyAll] released it) and all of them are cancelled when the app comes back to the
 * front (the in-chat card takes over).
 */
data class ApprovalNotice(
    val requestId: String,
    val notificationId: Int,
    val shortCommand: String,
    val detail: String,
    val projectId: String?,
    val chatId: String?,
    /** « {preset} te demande » (ADR 0007 §4); null → « Outlaw te demande ». */
    val preset: String? = null,
    /** Andon question: the notification offers Répondre (RemoteInput) and no Autoriser. */
    val question: Boolean = false,
    /** 0.2.0 CO: what the call does, for the title « Jules veut lancer une commande » (the in-chat card's words, never the tool id). */
    val kind: ActionKind = ActionKind.OTHER,
)

sealed interface ApprovalNoticeCommand {
    data class Post(val notice: ApprovalNotice) : ApprovalNoticeCommand
    data class Cancel(val requestId: String, val notificationId: Int) : ApprovalNoticeCommand
}

/** Where a request's notification leads: the project id and the chat that runs in it. */
data class ApprovalTarget(val projectId: String, val chatId: String?, val preset: String? = null)

class ApprovalNoticePlanner {
    private val posted = LinkedHashMap<String, ApprovalNotice>()

    /** The ids that currently have a notification (tests). */
    val postedIds: Set<String> get() = posted.keys.toSet()

    fun update(
        pending: List<ApprovalProtocol.Pending>,
        appVisible: Boolean,
        target: (slug: String) -> ApprovalTarget?,
    ): List<ApprovalNoticeCommand> = update(pending, appVisible, target, emptyList())

    /** Same, with andon questions ([ApprovalBroker.questions]) posted as « Répondre » notifications. */
    @Synchronized
    fun update(
        pending: List<ApprovalProtocol.Pending>,
        appVisible: Boolean,
        target: (slug: String) -> ApprovalTarget?,
        questions: List<AndonProtocol.Question>,
    ): List<ApprovalNoticeCommand> {
        val out = ArrayList<ApprovalNoticeCommand>()
        val live = if (appVisible) emptySet() else (pending.map { it.request.id } + questions.map { it.id }).toSet()
        posted.keys.filter { it !in live }.forEach { id ->
            val n = posted.remove(id) ?: return@forEach
            out += ApprovalNoticeCommand.Cancel(id, n.notificationId)
        }
        if (appVisible) return out
        for (p in pending) {
            val id = p.request.id
            if (id in posted) continue
            val t = target(p.slug)
            val notice = ApprovalNotice(
                requestId = id,
                notificationId = notificationId(id),
                shortCommand = shortCommand(p.request.commandOrPath.ifBlank { p.request.tool }),
                detail = p.request.commandOrPath.ifBlank { p.request.tool }.take(DETAIL_CHARS),
                projectId = t?.projectId ?: p.request.projectId,
                chatId = t?.chatId,
                preset = t?.preset,
                kind = noticeKind(p),
            )
            posted[id] = notice
            out += ApprovalNoticeCommand.Post(notice)
        }
        for (q in questions) {
            if (q.id in posted) continue
            val t = target(q.slug)
            val notice = ApprovalNotice(
                requestId = q.id,
                notificationId = notificationId(q.id),
                shortCommand = shortCommand(q.question),
                detail = (q.question + if (q.options.isEmpty()) "" else "\n" + q.options.joinToString(" · ")).take(DETAIL_CHARS),
                projectId = t?.projectId ?: q.slug,
                chatId = t?.chatId,
                preset = t?.preset,
                question = true,
            )
            posted[q.id] = notice
            out += ApprovalNoticeCommand.Post(notice)
        }
        return out
    }

    /** Forgets one request (answered from the notification) and says which notification to cancel. */
    @Synchronized
    fun answered(requestId: String): ApprovalNoticeCommand.Cancel? =
        posted.remove(requestId)?.let { ApprovalNoticeCommand.Cancel(requestId, it.notificationId) }

    companion object {
        /** 0.2.0 CO: the level's classifier when it ran, else the request's broad kind (never the tool's id). */
        fun noticeKind(p: ApprovalProtocol.Pending): ActionKind = p.askKind ?: when (p.request.kind) {
            com.jarves.mh.tools.ApprovalKind.FILE_EDIT -> ActionKind.EDIT_IN_PROJECT
            com.jarves.mh.tools.ApprovalKind.FILE_DELETE -> ActionKind.DELETE_IN_PROJECT
            com.jarves.mh.tools.ApprovalKind.NETWORK -> ActionKind.NETWORK
            com.jarves.mh.tools.ApprovalKind.COMMAND, com.jarves.mh.tools.ApprovalKind.OTHER -> ActionKind.OTHER
        }

        const val SHORT_CHARS = 48
        const val DETAIL_CHARS = 600

        /** Ids of approval notifications: 2,000,000+, apart from the run (41/42) and result (10,000+) ones. */
        fun notificationId(requestId: String): Int = 2_000_000 + (requestId.hashCode() and 0x3fffffff) % 1_000_000

        /**
         * First non-empty line, whitespace squeezed; a path shows its file name; ellipsized at
         * [SHORT_CHARS] (a notification title has one line on a small phone).
         */
        fun shortCommand(raw: String): String {
            val line = raw.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: raw.trim()
            var s = line.replace(Regex("\\s+"), " ")
            if (s.startsWith("/") && !s.contains(' ')) s = s.substringAfterLast('/').ifBlank { s }
            return if (s.length <= SHORT_CHARS) s else s.take(SHORT_CHARS - 1).trimEnd() + "\u2026"
        }
    }
}

/**
 * Answers a request from outside the app's screens. Prefers the live [ApprovalBroker] of this process (keeps its
 * pending list and the in-chat card in step); without one (the view model is gone but agy still waits) it writes the
 * reply file the hook script polls. Returns false when the request is gone (already answered, timed out, run ended).
 *
 * ADR 0007 §3: Refuser is a broadcast and always applies ([deny]); an allow from outside the app exists only as
 * [allowAfterUnlock], called by [ApproveUnlockActivity] after a successful keyguard dismiss (or when not locked).
 */
object ApprovalAnswers {
    const val REASON_ALLOW = "Allowed by the user from the Outlaw notification, after unlocking."
    const val REASON_DENY = "Denied by the user from the Outlaw notification."

    fun deny(dir: File, requestId: String, broker: ApprovalBroker? = ApprovalBroker.live): Boolean {
        if (broker != null && broker.dir.absoluteFile == dir.absoluteFile && broker.isPending(requestId)) {
            return broker.answer(requestId, allow = false, reason = REASON_DENY)
        }
        if (!ApprovalLiveness.isSafeId(requestId) || !ApprovalLiveness.requestFile(dir, requestId).exists()) return false
        return ApprovalBroker.writeReplyFile(dir, requestId, ApprovalProtocol.denyJson(REASON_DENY))
    }

    /** Writer (b) of ADR 0007 §1. The request must still be live (present, < 600 s, same id) when the unlock ends. */
    fun allowAfterUnlock(dir: File, requestId: String, now: Long, broker: ApprovalBroker? = ApprovalBroker.live): Boolean {
        if (broker != null && broker.dir.absoluteFile == dir.absoluteFile && broker.isPending(requestId)) {
            return broker.answer(requestId, allow = true, source = AllowSource.UNLOCKED_NOTIFICATION)
        }
        return AllowReplyWriter.allow(dir, requestId, AllowSource.UNLOCKED_NOTIFICATION, now)
    }

    /** Andon « Répondre » from the notification (RemoteInput). No allow semantics. */
    fun reply(dir: File, requestId: String, text: String, broker: ApprovalBroker? = ApprovalBroker.live): Boolean {
        if (text.isBlank()) return false
        if (broker != null && broker.dir.absoluteFile == dir.absoluteFile && broker.isQuestionPending(requestId)) {
            return broker.answerQuestion(requestId, text)
        }
        if (!ApprovalLiveness.isSafeId(requestId) || !ApprovalLiveness.requestFile(dir, requestId).exists()) return false
        return ApprovalBroker.writeReplyFile(dir, requestId, AndonProtocol.answerJson(text))
    }
}
