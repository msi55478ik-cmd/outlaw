package com.jarves.mh.ui.mention

import com.jarves.mh.model.AgentKind
import com.jarves.mh.ui.MainViewModel

/**
 * beta2: the app's « @ » source. Files = the open project's workspace (project-relative paths). Sessions = the other
 * chats open in Outlaw ([LocalSessionDirectory]). A picked file joins the message's attachments (its chip shows, and it
 * leaves as `<attached_files>` like any attachment); a picked session waits in [com.jarves.mh.session.ChatSessionState.pendingSessionRefs].
 */
internal class VmMentionSource(private val vm: MainViewModel) : MentionSource {
    override val directory: SessionDirectory = LocalSessionDirectory(vm)

    override suspend fun files(): List<String> {
        val project = vm.state.value.activeProject ?: return emptyList()
        return Mentions.walk(vm.projectWorkspaceRoot(project))
    }

    override fun onPick(candidate: MentionCandidate) {
        val session = vm.activeSession ?: return
        when (candidate) {
            is MentionCandidate.FileRef -> {
                val project = vm.state.value.activeProject ?: return
                val file = java.io.File(vm.projectWorkspaceRoot(project), candidate.relativePath)
                if (!file.isFile) return
                session.update { s ->
                    if (s.pendingAttachments.any { it.relativePath == candidate.relativePath } || s.pendingAttachments.size >= 5) s
                    else s.copy(
                        pendingAttachments = s.pendingAttachments + com.jarves.mh.model.ChatAttachment(
                            displayName = candidate.shortName,
                            relativePath = candidate.relativePath,
                            mimeType = java.net.URLConnection.guessContentTypeFromName(file.name) ?: "text/plain",
                            sizeBytes = file.length(),
                        ),
                    )
                }
            }
            is MentionCandidate.SessionRef -> session.update { s ->
                if (s.pendingSessionRefs.any { it.name == candidate.entry.name }) s else s.copy(pendingSessionRefs = s.pendingSessionRefs + candidate.entry)
            }
        }
    }
}

/** The other chats open in this Outlaw (not the one on screen), as `<repo>-<engine>` with busy / idle. */
internal class LocalSessionDirectory(private val vm: MainViewModel) : SessionDirectory {
    override fun sessions(): List<SessionEntry> {
        val current = vm.activeSession?.chatId
        return vm.sessions.all().filter { it.chatId != current }.map { s ->
            val st = s.state.value
            val engine = engineLabel(st.agentKind)
            SessionEntry(
                name = Mentions.sessionName(s.project.name, engine),
                engine = engine,
                repo = s.project.name,
                busy = st.isRunning,
                doing = st.currentTaskRequest.orEmpty(),
                chatId = s.chatId,
            )
        }.distinctBy { it.name + it.chatId }
    }

    private fun engineLabel(kind: AgentKind): String = kind.title
}
