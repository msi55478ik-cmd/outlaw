package com.jarves.mh.session

import com.jarves.mh.model.ChangeItem
import com.jarves.mh.model.Project
import com.jarves.mh.model.RuntimeEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Outlaw 0.2 item 1: when the AGENT (not only the project terminal) starts a local server, the app learns its address from
 * the run (the command, or what the server printed) and the Aperçu opens; a file change by the agent reloads it.
 * RED on fee097c7 + stub.
 */
class Outlaw02PreviewFromAgentTest {
    @get:Rule val tmp = TemporaryFolder()
    private val project = Project(id = "p1", name = "courses", description = "", language = "js")

    @Test fun theAgentsServerOpensThePreview_andItsEditsReloadIt() {
        val host = FakeSessionHost(tmp.root)
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val manager = ChatSessionManager(host, host, scope) { p, chatId, messages ->
            ChatSession(p, chatId, messages, host, scope, elapsed = { System.nanoTime() / 1_000_000 })
        }
        host.manager = manager
        val chat = manager.open(project, "c1", emptyList())
        chat.startPrompt("Fais-moi une liste de courses", emptyList())
        host.runtime.awaitPrompts(1)
        manager.dispatch(RuntimeEvent.SessionStarted("s1"))
        manager.dispatch(RuntimeEvent.ToolStarted("s1", "shell", "python3 -m http.server 8080"))
        assertEquals(listOf("http://127.0.0.1:8080/"), host.previews)
        manager.dispatch(RuntimeEvent.ToolCompleted("s1", "Bash", "  VITE ready\n  Local:   http://localhost:5173/"))
        assertEquals(listOf("http://127.0.0.1:8080/", "http://127.0.0.1:5173/"), host.previews)
        manager.dispatch(RuntimeEvent.FilesChanged("s1", listOf(ChangeItem("index.html", 3, 1))))
        assertEquals(1, host.previewReloads)
        manager.dispatch(RuntimeEvent.SessionCompleted("s1"))
    }
}
