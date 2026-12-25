package com.jarves.mh.ui

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.jarves.mh.R
import com.jarves.mh.runtime.ChatRunNotice
import com.jarves.mh.runtime.RuntimeExecutionService
import com.jarves.mh.session.BackgroundRunMachine
import com.jarves.mh.session.ChatSession
import com.jarves.mh.session.RunCommand
import com.jarves.mh.session.RunInfo
import kotlinx.coroutines.flow.update

/**
 * Background runs (0.4 L5, step 2), the Android half: [BackgroundRunMachine] decides, this carries
 * its commands out. The foreground service itself is started by the agy bridge when its process
 * starts (it keeps the process, agy and the stream reader alive while the app is in the
 * background); here it learns which chat it works for, and the app posts the per-chat result.
 */
internal class BackgroundRuns(vm: MainViewModel) : VmPart(vm) {
    private val app: Application get() = getApplication()
    private val machine = BackgroundRunMachine(
        permissionMissing = { !notificationsAllowed() },
        alreadyAsked = { vm.preferences.notificationAskShown },
    )
    private var runningSession: ChatSession? = null

    init {
        ChatRunNotice.appPostsResults = true
        // 0.2.0 CO: the Ubuntu is never frozen while a turn runs (Guest: « elle s'arrête quand je quitte l'appli »).
        // Gauntlet R1 (code S7, audit item 7): nor while a routine runs or is about to (its next time within the margin).
        com.jarves.mh.runtime.ProotFreezer.conditions = {
            val schedules = com.jarves.mh.outlaw.run.Autonomy.schedules
            val now = System.currentTimeMillis()
            val nextDue = schedules?.list?.value.orEmpty().filter { it.enabled }.mapNotNull { it.nextAt }.minOrNull()
            com.jarves.mh.runtime.FreezeConditions(
                turnRunning = runningSession != null || schedules?.hasOpenRun() == true,
                scheduleDueInMs = nextDue?.let { (it - now).coerceAtLeast(0L) },
            )
        }
    }

    fun turnStarted(session: ChatSession, queued: Int) {
        com.jarves.mh.runtime.ProotFreezer.engine.onTurnStarted()
        runningSession = session
        execute(machine.onTurnStarted(info(session), queued))
    }

    fun turnEnded(session: ChatSession, completed: Boolean) {
        if (runningSession !== session) return
        execute(machine.onTurnEnded(completed))
        runningSession = null
    }

    /** The queue size or the running chat's title may have changed. */
    fun sessionsChanged(queued: Int) {
        execute(machine.onQueueChanged(queued))
        runningSession?.let { s -> chatTitle(s)?.let { execute(machine.onTitleChanged(s.chatId, it)) } }
    }

    fun appVisible(visible: Boolean, chatId: String?) {
        com.jarves.mh.runtime.ProotFreezer.onVisible(visible)
        execute(machine.onScreen(visible, chatId))
    }

    fun chatShown(chatId: String?) = execute(machine.onChatShown(chatId))

    /** "Autoriser" (the system dialog follows) or "Plus tard": the card never comes back. */
    fun notificationAskAnswered() {
        vm.preferences.notificationAskShown = true
        _state.update { it.copy(notificationAsk = false) }
    }

    fun cleared() {
        ChatRunNotice.appPostsResults = false
        ChatRunNotice.clearChat()
    }

    private fun info(session: ChatSession) = RunInfo(session.project.id, session.chatId, chatTitle(session) ?: session.project.name)

    private fun chatTitle(session: ChatSession): String? =
        _state.value.projectChats.firstOrNull { it.id == session.chatId }?.title?.takeIf { it.isNotBlank() }

    private fun notificationsAllowed(): Boolean =
        (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            NotificationManagerCompat.from(app).areNotificationsEnabled()

    private fun execute(commands: List<RunCommand>) {
        commands.forEach { command ->
            when (command) {
                is RunCommand.ShowWorking -> {
                    ChatRunNotice.projectId = command.run.projectId
                    ChatRunNotice.chatId = command.run.chatId
                    ChatRunNotice.chatTitle = command.run.chatTitle
                    // 0.2.0 AC1: « Jules travaille… » in the ongoing notification when the chat is an agent's.
                    ChatRunNotice.agentName = runCatching {
                        com.jarves.mh.ui.myagents.agentStore(app.filesDir).all().firstOrNull { a -> a.tasks.any { it.chatId == command.run.chatId } }?.name
                    }.getOrNull()
                    ChatRunNotice.queued = command.queued
                    ChatRunNotice.refresh?.invoke()
                }
                RunCommand.HideWorking -> ChatRunNotice.clearChat()
                is RunCommand.ShowResult -> showResult(command.run, command.failed)
                is RunCommand.ClearResult -> runCatching {
                    NotificationManagerCompat.from(app).cancel(ChatRunNotice.resultNotificationId(command.chatId))
                }
                RunCommand.AskNotificationPermission -> _state.update { it.copy(notificationAsk = true) }
            }
        }
    }

    private fun showResult(run: RunInfo, failed: Boolean) {
        if (!notificationsAllowed()) return
        // 0.2.0 AB1–AB3: an agent's chat says « Jules a fini » / « Jules t’attend » (nothing when its « Notifications » is
        // off), and one notification per turn whichever of the two posters comes first.
        val agent = runCatching { com.jarves.mh.ui.myagents.agentStore(app.filesDir).all().firstOrNull { a -> a.tasks.any { it.chatId == run.chatId } } }.getOrNull()
        if (agent?.notify == false) return
        if (!com.jarves.mh.outlaw.ux.NotifyPolicy.claimChat(run.chatId)) return
        val context = AppStrings.context(app)
        val excerpt = runningSession?.state?.value?.messages
            ?.lastOrNull { !it.fromUser && it.text.isNotBlank() }
            ?.text?.let { com.jarves.mh.outlaw.ux.NotifyPolicy.answerStart(it, RESULT_EXCERPT_CHARS) }
            ?.takeIf { !failed && it.isNotBlank() }
        val text = excerpt ?: context.getString(R.string.l5_notif_open)
        RuntimeExecutionService.ensureNotificationChannels(app)
        val notification = NotificationCompat.Builder(app, RuntimeExecutionService.RESULT_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(
                if (agent != null) context.getString(if (failed) R.string.v020_notif_agent_waiting else R.string.v020_notif_agent_done, agent.name)
                else context.getString(if (failed) R.string.l5_notif_failed else R.string.l5_notif_done, run.chatTitle),
            )
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(ChatRunNotice.openChatIntent(app, run.projectId, run.chatId))
            .setAutoCancel(true)
            .setCategory(if (failed) NotificationCompat.CATEGORY_ERROR else NotificationCompat.CATEGORY_STATUS)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        try {
            NotificationManagerCompat.from(app).notify(ChatRunNotice.resultNotificationId(run.chatId), notification)
        } catch (_: SecurityException) {
            // The permission went away between the check and the post: nothing to show.
        }
    }

    private companion object {
        const val RESULT_EXCERPT_CHARS = 140
    }
}
