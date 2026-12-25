package com.jarves.mh.ui

import android.app.Application
import com.jarves.mh.R
import com.jarves.mh.hooks.ApprovalNoticePlanner
import com.jarves.mh.hooks.ApprovalProtocol
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.Project
import com.jarves.mh.session.AppRestore
import com.jarves.mh.session.RestoreStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 1.0 process death (0.4 L8): remembers where the person was ([RestoreStore]) and, on the first READY of a new
 * process, brings it back — the open project and chat, the orphaned approvals noted in the interrupted chat.
 * Drafts and the scroll position are read and written by the chat screen itself (same store).
 */
internal class RestoreController(vm: MainViewModel) : VmPart(vm) {
    val store: RestoreStore by lazy { RestoreStore(getApplication<Application>()) }
    private var restored = false

    /** First READY of this view model: approvals first (they patch transcripts), then the last place. */
    fun onReady() {
        if (restored) return
        restored = true
        viewModelScope.launch {
            val orphans = runCatching { vm.toolBackends.prepare() }.getOrDefault(emptyList())
            restore(orphans)
        }
    }

    internal suspend fun restore(orphans: List<ApprovalProtocol.Pending>) {
        if (orphans.isNotEmpty()) withContext(Dispatchers.IO) { noteOrphanApprovals(orphans) }
        // No turn runs in a process that just reached READY: whatever was marked running was interrupted.
        store.runningChat = null
        restoreLastPlace()
    }

    /** Lists, in the interrupted chat's last work block, what waited for the person's OK when the process died. */
    internal fun noteOrphanApprovals(orphans: List<ApprovalProtocol.Pending>) {
        val projects = _state.value.projects.ifEmpty { vm.preferences.loadProjects() }
        val running = store.runningChat
        orphans.groupBy { it.slug }.forEach { (slug, list) ->
            val project = projects.firstOrNull { it.slug == slug } ?: return@forEach
            val chatId = running?.takeIf { it.first == project.id }?.second ?: store.lastChatId(project.id) ?: return@forEach
            val items = list.map {
                ActivityItem(str(R.string.l8_restore_waiting_approval), ApprovalNoticePlanner.shortCommand(it.request.commandOrPath.ifBlank { it.request.tool }))
            }
            val interrupted = ActivityItem(str(R.string.vm_task_interrupted), str(R.string.vm_task_interrupted_detail))
            val messages = vm.preferences.loadRecentMessages(project.id, chatId).messages
            // C8 (code critic r1 S4): this runs at launch; a full disk must not turn it into a crash loop.
            try {
                vm.preferences.saveMessages(project.id, chatId, AppRestore.withWaitingApprovals(messages, items, interrupted))
            } catch (e: java.io.IOException) {
                android.util.Log.w("Outlaw", "restore notice not saved: ${e.javaClass.simpleName}")
            }
        }
    }

    /** Reopens the project and chat that were on screen (not when a notification already opened one). */
    fun restoreLastPlace() {
        val st = _state.value
        if (st.activeProject != null || st.readOnlyProject != null) return
        val pid = store.lastProjectId ?: return
        val project = st.projects.firstOrNull { it.id == pid } ?: run { store.lastProjectId = null; return }
        vm.openProject(project)
    }

    /** The chat to show when [project] opens. */
    fun chatToOpen(project: Project, chatIds: List<String>): String? = AppRestore.chatToOpen(chatIds, store.lastChatId(project.id))

    fun projectOpened(project: Project) { store.lastProjectId = project.id }
    fun projectClosed() { store.lastProjectId = null }
    fun chatShown(projectId: String, chatId: String) = store.setLastChatId(projectId, chatId)
    fun turnStarted(projectId: String, chatId: String) { store.runningChat = projectId to chatId }
    fun turnEnded() { store.runningChat = null }
    fun chatDeleted(chatId: String) = store.forgetChat(chatId)
}
