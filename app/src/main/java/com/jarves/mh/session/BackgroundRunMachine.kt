package com.jarves.mh.session

/** The chat a background run belongs to (shown in its notifications; a tap opens it). */
internal data class RunInfo(val projectId: String, val chatId: String, val chatTitle: String)

/** What the Android side does for a run (0.4 L5, step 2): see [BackgroundRunMachine]. */
internal sealed interface RunCommand {
    /** The ongoing "Outlaw travaille… · <chat>" notification, with Arrêter and the number waiting. */
    data class ShowWorking(val run: RunInfo, val queued: Int) : RunCommand
    /** No run any more: the ongoing notification goes (the service stops with the turn). */
    data object HideWorking : RunCommand
    /** "Terminé" / "Échec · <chat>", opens the chat when tapped. */
    data class ShowResult(val run: RunInfo, val failed: Boolean) : RunCommand
    /** The person is looking at that chat now: its result notification is stale. */
    data class ClearResult(val chatId: String) : RunCommand
    /** Android 13+: ask once, politely, before the first run, to be told when it ends. */
    data object AskNotificationPermission : RunCommand
}

/**
 * The background-run state machine (0.4 L5): pure, so it is unit-tested with fakes. The view model
 * feeds it turn starts/ends, queue changes and what is on screen; it answers with [RunCommand]s.
 *
 * Rules:
 * - one run at a time (the manager guarantees it); the ongoing notification names its chat and how
 *   many messages wait behind it;
 * - a result notification only when the person is not looking at that chat (app in background or
 *   another chat on screen), and it is cleared once they open that chat;
 * - the notification permission is asked at most once, when a run starts with the app on screen.
 */
internal class BackgroundRunMachine(
    /** Android 13+ and the permission is not granted yet. */
    private val permissionMissing: () -> Boolean,
    /** The ask was already shown once (persisted): never again. */
    private val alreadyAsked: () -> Boolean,
) {
    var running: RunInfo? = null
        private set
    private var queued = 0
    private var appVisible = true
    private var visibleChatId: String? = null
    private val pendingResults = linkedSetOf<String>()

    fun onTurnStarted(run: RunInfo, queuedNow: Int): List<RunCommand> {
        running = run
        queued = queuedNow
        val out = mutableListOf<RunCommand>(RunCommand.ShowWorking(run, queued))
        if (run.chatId in pendingResults) {
            pendingResults -= run.chatId
            out += RunCommand.ClearResult(run.chatId)
        }
        if (appVisible && permissionMissing() && !alreadyAsked()) out += RunCommand.AskNotificationPermission
        return out
    }

    fun onQueueChanged(queuedNow: Int): List<RunCommand> {
        if (queuedNow == queued) return emptyList()
        queued = queuedNow
        val run = running ?: return emptyList()
        return listOf(RunCommand.ShowWorking(run, queued))
    }

    /** The chat may have been renamed while it ran (the first prompt titles it). */
    fun onTitleChanged(chatId: String, title: String): List<RunCommand> {
        val run = running?.takeIf { it.chatId == chatId && it.chatTitle != title } ?: return emptyList()
        running = run.copy(chatTitle = title)
        return listOf(RunCommand.ShowWorking(running!!, queued))
    }

    fun onTurnEnded(completed: Boolean): List<RunCommand> {
        val run = running ?: return emptyList()
        running = null
        val out = mutableListOf<RunCommand>(RunCommand.HideWorking)
        if (!appVisible || visibleChatId != run.chatId) {
            pendingResults += run.chatId
            out += RunCommand.ShowResult(run, failed = !completed)
        }
        return out
    }

    /** Another chat opened (the app stays as visible as it was). */
    fun onChatShown(chatId: String?): List<RunCommand> = onScreen(appVisible, chatId)

    /** The app came to the front or went away, or another chat opened. */
    fun onScreen(visible: Boolean, chatId: String?): List<RunCommand> {
        appVisible = visible
        visibleChatId = chatId
        if (!visible || chatId == null || chatId !in pendingResults) return emptyList()
        pendingResults -= chatId
        return listOf(RunCommand.ClearResult(chatId))
    }
}
