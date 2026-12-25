package com.jarves.mh.session

import com.jarves.mh.R
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatAttachment
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.Project
import com.jarves.mh.model.ProjectKind
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.model.ProviderProfile
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.model.ToolRequest
import com.jarves.mh.runtime.CheckpointStore
import com.jarves.mh.runtime.RuntimeBridge
import com.jarves.mh.ui.AppUiState
import com.jarves.mh.ui.QueuedFollowUp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Fakes shared by the session tests: a runtime that records, and a host that answers in memory. */
internal class FakeRuntime : RuntimeBridge {
    val prompts = mutableListOf<String>()
    /** beta2: what happened, in order ("fresh:<why>" from the host, "start" here). */
    val order: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())
    var stops = 0
    override val events: Flow<RuntimeEvent> = emptyFlow()
    override suspend fun startSession(projectId: String, projectSlug: String, projectKind: ProjectKind, prompt: String, conversationHistory: List<com.jarves.mh.model.ChatMessage>, provider: ProviderProfile): String {
        order += "start"
        synchronized(prompts) { prompts += prompt }
        return "s${prompts.size}"
    }
    override suspend fun respondToApproval(request: ToolRequest, approved: Boolean) {}
    override suspend fun stopSession(sessionId: String) {}
    override suspend fun stopActiveSession() { stops++ }
    fun awaitPrompts(n: Int): List<String> {
        val until = System.currentTimeMillis() + 5_000
        while (synchronized(prompts) { prompts.size } < n && System.currentTimeMillis() < until) Thread.sleep(10)
        return synchronized(prompts) { prompts.toList() }
    }
}

internal class FakeSessionHost(private val root: File) : ChatSessionHost, SessionManagerHooks {
    /** v21: each test's own (the app shares one across chats). */
    override val stoppedRuns = StoppedRuns()
    val runtime = FakeRuntime()
    /** B4.4 D: the note the app teaches every engine in a conversation's first message (none unless a test sets it). */
    var note: String? = null
    override fun conversationNote(): String? = note
    var online = true
    var app = AppUiState(agentKind = AgentKind.CLAUDE_CODE)
    lateinit var manager: ChatSessionManager
    val toasts = mutableListOf<String>()
    val saved = mutableMapOf<String, List<ChatMessage>>()
    val ended = mutableListOf<Pair<String, Boolean>>()
    val background = mutableListOf<String>()
    var queueJson: String? = null
    val titles = mutableMapOf("c1" to "Page panier", "c2" to "API Wave")

    override fun app() = app
    override fun str(id: Int, vararg args: Any) = "str:$id" + if (args.isEmpty()) "" else args.joinToString(prefix = "(", postfix = ")")
    override fun plural(id: Int, count: Int, vararg args: Any) = "plural:$id:$count"
    override fun agentTitle(kind: AgentKind) = kind.name
    override fun providerTitle(kind: ProviderKind) = kind.name
    override fun toast(text: String) { toasts += text }
    override fun french() = true
    override fun runtime(): RuntimeBridge = runtime
    override fun activeProcessId(): Int? = null
    /** The side call's answer (agy's, or the native engine's on « Outlaw »: VmSessionHost routes it); prompts recorded. */
    var sideAnswer: suspend (String) -> String = { "" }
    val sidePrompts = mutableListOf<String>()
    override suspend fun sideQuery(project: Project, prompt: String, effortCap: String): String { sidePrompts += prompt; return sideAnswer(prompt) }
    override fun onSignInProblem() {}
    override fun logDiagnostics(what: String) {}
    override fun rotateApiKey(providerKind: String, failed: MutableSet<String>): Pair<String, String>? = null
    override fun online() = online
    /** 0.1.1 E: how long a fake wait for the network may last (0 = answer at once, as before); polls [online]. */
    var networkWaitCapMs = 0L
    override suspend fun awaitNetwork(timeoutMs: Long): Boolean {
        val end = System.currentTimeMillis() + minOf(timeoutMs, networkWaitCapMs)
        while (!online && System.currentTimeMillis() < end) kotlinx.coroutines.delay(20)
        return online
    }
    override fun recheckNetwork() {}
    override fun noteTraffic() {}
    override fun freshAgentConnection(reason: String) { runtime.order += "fresh:$reason" }
    override fun saveTranscript(projectId: String, chatId: String, messages: List<ChatMessage>) { saved[chatId] = messages }
    override fun appendToSavedChat(projectId: String, chatId: String, message: ChatMessage) {}
    override fun conversationId(projectId: String, chatId: String): String? = null
    override fun saveConversationId(projectId: String, chatId: String, id: String?) {}
    override fun contextTokens(projectId: String, chatId: String): Long? = null
    override fun saveContextTokens(projectId: String, chatId: String, tokens: Long?) {}
    override fun compactSnooze(projectId: String, chatId: String): Int? = null
    override fun saveCompactSnooze(projectId: String, chatId: String, turns: Int?) {}
    override fun saveProjectSettings(autoReview: Boolean) {}
    override fun workspaceRoot(project: Project) = File(root, "ws").apply { mkdirs() }
    override fun guestRoot(project: Project) = "/workspace/${project.slug}"
    override fun checkpointStore(project: Project) = CheckpointStore(File(root, "cp"))
    override suspend fun runVerifyCommand(project: Project, command: String) = Triple(0, "", false)
    override fun noteDetectedVerifyCommand(projectId: String, command: String) {}
    override fun projectFilesChanged(projectId: String, paths: List<String>) {}
    override fun touchProject(projectId: String) {}
    val previews = mutableListOf<String>()
    var previewReloads = 0
    override fun previewStarted(url: String) { previews += url }
    override fun previewFilesChanged() { previewReloads++ }
    override fun titleChatFromPrompt(projectId: String, chatId: String, prompt: String) {}
    override fun chatNeedsTitle(projectId: String, chatId: String) = false
    override fun saveGeneratedTitle(projectId: String, chatId: String, title: String) {}
    override fun autoTitlesAllowed() = false
    override fun send(session: ChatSession, prompt: String) = session.startPrompt(prompt, emptyList())
    override fun stop(session: ChatSession) { session.stop() }
    override fun enqueue(item: QueuedFollowUp) = manager.enqueue(item)
    override fun routineHoldsEngine(): Boolean = manager.routineHoldsEngine()
    override fun deferStart(projectId: String, chatId: String, start: () -> Unit) = manager.deferStart(projectId, chatId, start)
    override fun turnStarted(session: ChatSession) = manager.onTurnStarted(session)
    override fun turnEnded(session: ChatSession, completed: Boolean) {
        ended += session.chatId to completed
        manager.onTurnEnded(session)
    }
    // hooks
    override fun loadMessages(projectId: String, chatId: String) = saved[chatId].orEmpty()
    override fun loadQueue() = queueJson
    override fun saveQueue(encoded: String) { queueJson = encoded }
    var externalBusy = false
    override fun externalBusy() = externalBusy
    override fun chatTitle(projectId: String, chatId: String) = titles[chatId]
    val deleted = mutableSetOf<String>()
    override fun chatDeleted(projectId: String, chatId: String) = chatId in deleted
    override fun sentInBackground(chatTitle: String) { background += chatTitle }
    /** B4.4: a queued group member's engine is switched to just before its turn starts. */
    /** False: the engine switch did not happen (the message must wait). Every call, null (the person's engine) included. */
    var engineSwitchOk = true
    val engineCalls = java.util.Collections.synchronizedList(mutableListOf<com.jarves.mh.ui.TurnEngine?>())
    override fun useEngine(engine: com.jarves.mh.ui.TurnEngine?): Boolean {
        engineCalls += engine
        if (!engineSwitchOk) return false
        engine?.let { runtime.order += "engine:" + it.kind.name }
        return true
    }
}

/** 0.4 L5: one chat = one [ChatSession]; [ChatSessionManager] runs one turn at a time and routes events. */
class ChatSessionTest {
    @get:Rule val tmp = TemporaryFolder()
    private val project = Project(id = "p1", name = "boutique", description = "", language = "ts")

    private fun setup(): Pair<FakeSessionHost, ChatSessionManager> {
        val host = FakeSessionHost(tmp.root)
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val manager = ChatSessionManager(host, host, scope) { project, chatId, messages ->
            ChatSession(project, chatId, messages, host, scope, elapsed = { System.nanoTime() / 1_000_000 })
        }
        host.manager = manager
        return host to manager
    }

    private fun waitUntil(what: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (!what() && System.currentTimeMillis() < until) Thread.sleep(10)
        assertTrue("timed out", what())
    }

    @Test fun aTurn_runsInItsSession_andEndsThere() {
        val (host, manager) = setup()
        val chat = manager.open(project, "c1", emptyList())
        chat.startPrompt("Ajoute le panier", emptyList())
        assertTrue(chat.state.value.isRunning)
        assertSame(chat, manager.running.value)
        assertEquals("Ajoute le panier", host.runtime.awaitPrompts(1).single())
        manager.dispatch(RuntimeEvent.SessionStarted("s1"))
        manager.dispatch(RuntimeEvent.AssistantDelta("s1", "C'est fait."))
        manager.dispatch(RuntimeEvent.SessionCompleted("s1"))
        val s = chat.state.value
        assertFalse(s.isRunning)
        assertNull(manager.running.value)
        assertEquals("C'est fait.", s.messages.last { !it.fromUser && it.text.isNotBlank() }.text)
        assertEquals(listOf("c1" to true), host.ended)
        assertTrue(host.saved.getValue("c1").any { it.text == "C'est fait." })
    }

    /** B4.4 D: the engine learns the outlaw-ui format in the chat's first message only; the bubble keeps what was typed. */
    @Test fun theConversationNote_ridesTheFirstMessageOnly_andTheBubbleKeepsTheText() {
        val (host, manager) = setup()
        host.note = "[Outlaw interface] NOTE"
        val chat = manager.open(project, "c1", emptyList())
        chat.startPrompt("Ajoute le panier", emptyList())
        assertEquals("[Outlaw interface] NOTE\n\nAjoute le panier", host.runtime.awaitPrompts(1).single())
        manager.dispatch(RuntimeEvent.SessionStarted("s1"))
        manager.dispatch(RuntimeEvent.AssistantDelta("s1", "C'est fait."))
        manager.dispatch(RuntimeEvent.SessionCompleted("s1"))
        assertEquals("Ajoute le panier", chat.state.value.messages.first { it.fromUser }.text)
        chat.startPrompt("Et le paiement", emptyList())
        assertEquals("Et le paiement", host.runtime.awaitPrompts(2).last())
    }

    @Test fun switchingChats_keepsTheRunningTurn_andRoutesItsEvents() {
        val (host, manager) = setup()
        val a = manager.open(project, "c1", emptyList())
        a.startPrompt("Long travail", emptyList())
        host.runtime.awaitPrompts(1)
        manager.dispatch(RuntimeEvent.SessionStarted("s1"))
        val b = manager.open(project, "c2", emptyList())
        assertSame(b, manager.active.value)
        manager.dispatch(RuntimeEvent.AssistantDelta("s1", "Toujours là."))
        manager.dispatch(RuntimeEvent.SessionCompleted("s1"))
        assertTrue(a.state.value.messages.any { it.text == "Toujours là." })
        assertTrue(b.state.value.messages.none { it.text == "Toujours là." })
        assertFalse(b.state.value.isRunning)
        // Coming back to the first chat finds the same session, with its answer.
        assertSame(a, manager.open(project, "c1"))
    }

    @Test fun aMessageInAnotherChat_waitsBehindTheRun_thenLeavesInItsOwnChat() {
        val (host, manager) = setup()
        val a = manager.open(project, "c1", emptyList())
        a.startPrompt("Premier", emptyList())
        host.runtime.awaitPrompts(1)
        manager.dispatch(RuntimeEvent.SessionStarted("s1"))
        val b = manager.open(project, "c2", emptyList())
        assertTrue(manager.enqueue(b, "Second", emptyList(), null))
        assertEquals("Page panier", manager.waitingBehind(b))
        assertEquals(1, b.state.value.queuedFollowUps.size)
        assertEquals(setOf("c2"), manager.queuedChatIds("p1"))
        assertTrue(host.queueJson!!.contains("Second"))
        // The user goes back to the first chat; the run ends; the queued message leaves in chat 2.
        manager.open(project, "c1")
        manager.dispatch(RuntimeEvent.SessionCompleted("s1"))
        assertEquals(listOf("Premier", "Second"), host.runtime.awaitPrompts(2))
        waitUntil { b.state.value.isRunning }
        assertSame(a, manager.active.value)
        assertEquals(listOf("API Wave"), host.background)
        assertTrue(b.state.value.queuedFollowUps.isEmpty())
    }

    @Test fun offlineQueue_drainsWhenBack_neverNavigating() {
        val (host, manager) = setup()
        host.online = false
        val b = manager.open(project, "c2", emptyList())
        manager.enqueue(b, "Hors ligne", emptyList(), null)
        manager.open(project, "c1", emptyList())
        manager.drain(anyChat = true)
        assertTrue(host.runtime.prompts.isEmpty())
        host.online = true
        manager.drain(anyChat = true)
        assertEquals(listOf("Hors ligne"), host.runtime.awaitPrompts(1))
        assertEquals("c1", manager.active.value?.chatId)
        assertEquals(listOf("API Wave"), host.background)
    }

    @Test fun stop_dropsOnlyThatChatsQueue() {
        val (host, manager) = setup()
        val a = manager.open(project, "c1", emptyList())
        val b = manager.open(project, "c2", emptyList())
        manager.enqueue(a, "a1", emptyList(), null)
        manager.enqueue(b, "b1", emptyList(), null)
        manager.clearQueue(a)
        assertTrue(a.state.value.queuedFollowUps.isEmpty())
        assertEquals(listOf("b1"), b.state.value.queuedFollowUps.map { it.prompt })
        assertFalse(a.stop())
        a.startPrompt("go", emptyList())
        host.runtime.awaitPrompts(1)
        assertTrue(a.stop())
        waitUntil { host.runtime.stops == 1 }
    }

    @Test fun attachmentsOnly_sendsTheLocalizedAsk_noEnglish() {
        val (host, manager) = setup()
        val chat = manager.open(project, "c1", emptyList())
        val file = ChatAttachment(displayName = "logo.png", relativePath = ".outlaw/attachments/logo.png", mimeType = "image/png", sizeBytes = 10)
        chat.startPrompt("", listOf(file))
        val prompt = host.runtime.awaitPrompts(1).single()
        assertTrue(prompt.startsWith("str:${R.string.l5_attachments_only_prompt}"))
        assertFalse(prompt.contains("Please review the attached files"))
        assertTrue(prompt.contains("/workspace/${project.slug}/.outlaw/attachments/logo.png"))
    }

    @Test fun sessionsAreKeptPerChat_andForgottenOnDelete_exceptTheRunningOne() {
        val (host, manager) = setup()
        val a = manager.open(project, "c1", emptyList())
        manager.open(project, "c2", emptyList())
        assertEquals(2, manager.all().size)
        a.startPrompt("x", emptyList())
        host.runtime.awaitPrompts(1)
        manager.forget("c1")
        assertEquals(2, manager.all().size)
        manager.forget("c2")
        assertEquals(listOf("c1"), manager.all().map { it.chatId })
    }
}
