package com.jarves.mh.ui.myagents

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.jarves.mh.outlaw.agents.AgentBrief
import com.jarves.mh.outlaw.agents.AgentCards
import com.jarves.mh.outlaw.agents.AgentDelegation
import com.jarves.mh.outlaw.agents.AgentTask
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.outlaw.agents.PersonalAgentStore
import com.jarves.mh.outlaw.agents.delegatedWrap
import com.jarves.mh.outlaw.agents.matchAgent
import com.jarves.mh.ui.MainViewModel
import org.json.JSONArray
import java.io.File

/**
 * 2.0.0-beta2 agents B: the real side of the agent cards in a chat.
 *  - a question's option is sent as the person's next message ([MainViewModel.sendPrompt]);
 *  - « Transmettre » on a delegation starts one ordinary Outlaw chat per recipient (same project, the recipient's persona
 *    and memory first, the message as its task), recorded in the agent store with the delegation as its origin, then
 *    comes back to the chat the person was in. Each run is a real run, with the usual approvals.
 *  - the delegation sheet reads where each recipient stands from the store and that recipient's own chat file: no reply
 *    is ever made up.
 */
@Composable
fun rememberAgentCardHandler(viewModel: MainViewModel, filesDir: File): AgentCardHandler = remember(viewModel, filesDir) {
    val store = agentStore(filesDir)
    // 0.2.5 item 9 (Paperclip): the team's tickets and their watchdog.
    startTeamWatchdog(viewModel, store, filesDir)
    // 0.1.1 groups: a message typed in a group's conversation goes to every member; names for the next members' turns.
    val groups = com.jarves.mh.outlaw.agents.AgentGroupStore(File(filesDir, "outlaw-agents"))
    // 0.2.6 item 1: the room's agent-to-agent hops follow « Les agents peuvent s’écrire entre eux ».
    val app = viewModel.getApplication<android.app.Application>()
    groupRooms.talk = { com.jarves.mh.outlaw.agents.AgentTalk.enabled(app) }
    // 0.2.6 item 1: each agent's own copy of the project (a git worktree), made with git in the project's Linux space.
    AgentCopyHub.init(filesDir, com.jarves.mh.tools.impl.ProotLinuxExec(app, viewModel.installer)) { pid ->
        viewModel.state.value.projects.firstOrNull { it.id == pid }?.let { p ->
            runCatching { com.jarves.mh.tools.impl.ExecDir(viewModel.projectWorkspaceRoot(p), viewModel.projectGuestRoot(p)) }.getOrNull()
        }
    }
    com.jarves.mh.outlaw.agents.GroupThread.nameOf = { id -> runCatching { store.all().firstOrNull { it.id == id }?.name }.getOrNull() }
    viewModel.groupRouter = { p, c, prompt ->
        val g = runCatching { groups.groupOfChat(p, c) }.getOrNull()
        g != null && sendToGroup(viewModel, store, groups, g, prompt) > 0
    }
    viewModel.groupTurnEnded = { p, c, completed ->
        android.os.Handler(android.os.Looper.getMainLooper()).post { onGroupTurnEnded(viewModel, store, groups, p, c, completed) }
    }
    AgentCardHandler(
        onAnswer = { text -> viewModel.trySendPrompt(text) },
        onUiAnswer = { head, text -> viewModel.trySendPrompt(text, if (head.isEmpty()) null else com.jarves.mh.model.PromptWrap("$head ")) },
        onDelegate = { from, d -> dispatchDelegation(viewModel, store, from, d) },
        delegates = { d -> delegationState(store.all(), d, null) { p, c -> lastAgentReply(filesDir, p, c) } },
        onOpenChat = { p, c -> viewModel.openChatFromNotification(p, c) },
    )
}

/** Starts each recipient's task once (never twice for the same delegation). Returns how many started. */
fun dispatchDelegation(viewModel: MainViewModel, store: PersonalAgentStore, from: PersonalAgent?, d: AgentDelegation, now: () -> Long = System::currentTimeMillis): Int {
    // 0.2.0 Y4: « Les agents peuvent s’écrire entre eux » off — nothing one agent sends another is relayed. 0.2.5 ROOT
    // STEER 2: a relay with no sending agent (the team watchdog's relaunch, a ticket the person gives) is not agent talk.
    if (!com.jarves.mh.outlaw.agents.AgentTalk.relayAllowed(viewModel.getApplication<android.app.Application>(), fromAgent = from != null)) return 0
    val s0 = viewModel.state.value
    val p0 = s0.activeProject?.id
    val c0 = s0.activeChatId
    val agents = store.all()
    var started = 0
    for (name in d.to) {
        val a = matchAgent(agents, name, from?.id) ?: continue
        if (a.tasks.any { it.origin == d.key }) continue
        // hf2: the bubble shows the delegated message only; the agent's brief and the delegation's framing go to the engine.
        val framing = delegatedWrap(from?.name.orEmpty())
        val agentWrap = AgentBrief.wrap(a, store.memory(a.id), brain = com.jarves.mh.outlaw.brain.AgentBrain.blockFor(a, d.message), shared = SharedFactsStore.briefLine(viewModel.getApplication<android.app.Application>()), need = d.message)
        // 0.2.6 item 1: the agent works in its own copy of the project (when it has one).
        val wrap = com.jarves.mh.model.PromptWrap(agentWrap.before + AgentCopyHub.briefFor(viewModel.getApplication(), a, p0) + framing.before, framing.after)
        val message = d.message.trim()
        // B4.4 group fix: the delegate runs on its own engine (now, or when the turn before it ends).
        val plan = AgentEngineBridge.memberPlan(a, viewModel.state.value, viewModel.preferences.geminiCliModel)
        val left = startOnEngine(viewModel, p0, message, wrap, plan, a)
        val s = viewModel.state.value
        val p = s.activeProject?.id
        val c = s.activeChatId
        if (!left || p == null || c == null) break
        store.recordTask(a.id, AgentTask(p, c, d.message.trim().lineSequence().first().take(80), now(), origin = d.key))
        started++
    }
    if (started > 0 && p0 != null && c0 != null) viewModel.openChatFromNotification(p0, c0)
    return started
}

/** 0.2.4: the app's group rooms (the Buzz loop), one per group, alive while the app runs. */
val groupRooms = com.jarves.mh.outlaw.agents.GroupRooms()

/**
 * Outlaw 0.1.1 groups (Guest 31 Oct, « il n'y a pas de canal de groupe »), on the Buzz room loop since 0.2.4 (Guest 5 nov.
 * 14:12, « les agents s'arrêtent après chaque tour… la conversation n'est pas continue »). The person's message in
 * [group]'s ONE conversation: its first message makes the conversation (in the open project, else a free chat) and records
 * it on the group. The message goes into the group's room; ONE member's turn starts (the person's bubble), carrying the
 * room. The next members' turns start one by one as each turn ends ([onGroupTurnEnded]), so the members answer each other.
 * Never a non-member, never a member's 1:1 chat, never a second conversation. Returns 1 when the message was taken (a turn
 * left, or the room is talking: its bubble shows and it is woven into the next member's turn), else 0.
 */
fun sendToGroup(
    viewModel: MainViewModel, store: PersonalAgentStore, groups: com.jarves.mh.outlaw.agents.AgentGroupStore,
    group: com.jarves.mh.outlaw.agents.AgentGroup, message: String, rooms: com.jarves.mh.outlaw.agents.GroupRooms = groupRooms,
    /** 0.2.5 Buzz threads: the room message whose thread this message goes into (null = the main line). */
    threadOf: String? = null,
    /** 0.2.5 Buzz B: the room message the person's reaction answers (the bubble never shows; the reaction does). */
    answers: String? = null,
    /** 0.2.5 Buzz B: engine words added to the member's brief (a go-ahead's answer). */
    extra: String = "",
    /** 0.2.5 Buzz B: false for an automation's own message (it never fires automations itself). */
    fireWorkflows: Boolean = true,
): Int {
    val members = com.jarves.mh.outlaw.agents.GroupThread.members(group, store.all())
    if (members.isEmpty() || message.isBlank()) return 0
    // The group's conversation, when it still exists: opened, and the message goes there.
    val thread = group.thread
    var inThread = false
    if (thread != null) {
        viewModel.openChatFromNotification(thread.projectId, thread.chatId)
        val s = viewModel.state.value
        inThread = s.activeProject?.id == thread.projectId && s.activeChatId == thread.chatId
    }
    val history = if (inThread) viewModel.activeSession?.state?.value?.messages.orEmpty() else emptyList()
    val d = rooms.onPerson(group.id, members.map { com.jarves.mh.outlaw.agents.BuzzRoom.Member(it.id, it.name) }, history,
        com.jarves.mh.outlaw.agents.GroupThread.speakers(history), message)
    if (d == null) {
        // The room is talking: the message is taken in (woven into the next member's turn); its bubble shows now.
        if (!inThread || !rooms.isRunning(group.id)) return 0
        viewModel.activeSession?.update { it.copy(messages = it.messages + com.jarves.mh.model.ChatMessage(fromUser = true, text = message.trim(), brief = if (threadOf != null || answers != null) com.jarves.mh.model.PromptWrap("", thread = threadOf, answers = answers) else null)) }
        if (fireWorkflows && answers == null) fireMessageWorkflows(viewModel, store, groups, group, message)
        return 1
    }
    val a = members.first { it.id == d.member.id }
    val wrap = roomWrap(viewModel, store, a, d, message, thread?.projectId ?: viewModel.state.value.activeProject?.id, threadOf = threadOf, history = history, extra = extra).let { w -> if (answers != null) w.copy(answers = answers) else w }
    val plan = AgentEngineBridge.memberPlan(a, viewModel.state.value, viewModel.preferences.geminiCliModel)
    val left = if (!inThread) {
        // The first message of the group: its conversation is made here, then recorded on the group.
        val ok = startOnEngine(viewModel, viewModel.state.value.activeProject?.id, message, wrap, plan, a)
        val s = viewModel.state.value
        val p = s.activeProject?.id
        val c = s.activeChatId
        if (ok && p != null && c != null) groups.recordThread(group.id, p, c)
        ok && p != null && c != null
    } else {
        viewModel.sendToChat(thread!!.chatId, d.bubble, wrap, with(AgentEngineBridge) { plan.turnEngine() })
    }
    if (!left) rooms.onTurnEnded(group.id, "", failed = true)
    if (left && fireWorkflows && answers == null) fireMessageWorkflows(viewModel, store, groups, group, message)
    return if (left) 1 else 0
}

/**
 * 0.2.4: a turn ended in the chat [projectId]/[chatId]. When it is a group's running room turn, its answer (the chat's last
 * agent message) goes into the room and the next member's turn starts — silent, with the room. Returns 1 when a turn left.
 */
fun onGroupTurnEnded(
    viewModel: MainViewModel, store: PersonalAgentStore, groups: com.jarves.mh.outlaw.agents.AgentGroupStore,
    projectId: String, chatId: String, completed: Boolean, rooms: com.jarves.mh.outlaw.agents.GroupRooms = groupRooms,
): Int {
    val group = runCatching { groups.groupOfChat(projectId, chatId) }.getOrNull() ?: return 0
    if (!rooms.isRunning(group.id)) return 0
    val messages = viewModel.sessions.session(chatId)?.state?.value?.messages.orEmpty()
    val lastPerson = messages.indexOfLast { it.fromUser }
    val reply = messages.drop(lastPerson + 1).lastOrNull { !it.fromUser && !it.welcome }?.text.orEmpty()
    // 0.2.5 Buzz threads: a chain that started in a thread goes on in that thread.
    val inThread = messages.getOrNull(lastPerson)?.brief?.thread
    // 0.2.5 Buzz B: a go-ahead this room already said « Toujours » to is answered at once; a reply can fire automations.
    val replyMsg = messages.drop(lastPerson + 1).lastOrNull { !it.fromUser && !it.welcome }
    if (completed && replyMsg != null) afterMemberReply(viewModel, store, groups, group, replyMsg, by = messages.getOrNull(lastPerson)?.brief?.speaker)
    val d = rooms.onTurnEnded(group.id, reply, failed = !completed) ?: run {
        // 0.2.6 item 1 (Paperclip: rounds exhausted → the person decides): two members who kept answering each other.
        notifyRoomLoops(viewModel.getApplication<android.app.Application>(), rooms.takeLoops(group.id), projectId, chatId)
        return 0
    }
    val a = store.all().firstOrNull { it.id == d.member.id && !it.archived } ?: run { rooms.onTurnEnded(group.id, "", failed = true); return 0 }
    val plan = AgentEngineBridge.memberPlan(a, viewModel.state.value, viewModel.preferences.geminiCliModel)
    val left = viewModel.sendToChat(chatId, d.bubble, roomWrap(viewModel, store, a, d, d.bubble, projectId, threadOf = inThread, history = messages), with(AgentEngineBridge) { plan.turnEngine() })
    if (!left) rooms.onTurnEnded(group.id, "", failed = true)
    return if (left) 1 else 0
}

/** 0.2.6 item 1: one notification per pair of members that went round in circles; tapping it opens the room. */
fun notifyRoomLoops(context: android.content.Context, loops: List<List<com.jarves.mh.outlaw.agents.BuzzRoom.Member>>, projectId: String, chatId: String) {
    if (loops.isEmpty()) return
    runCatching {
        val m = context.getSystemService(android.app.NotificationManager::class.java) ?: return
        m.createNotificationChannel(android.app.NotificationChannel("rooms", com.jarves.mh.ui.AppStrings.get(context, com.jarves.mh.R.string.v026_room_channel), android.app.NotificationManager.IMPORTANCE_DEFAULT))
        loops.filter { it.size == 2 }.forEach { (a, b) ->
            m.notify(6400 + ((chatId + a.id + b.id).hashCode() and 0xFFF), androidx.core.app.NotificationCompat.Builder(context, "rooms")
                .setSmallIcon(com.jarves.mh.R.drawable.ic_notification)
                .setContentTitle(com.jarves.mh.ui.AppStrings.get(context, com.jarves.mh.R.string.v026_room_loop_title, a.name, b.name))
                .setContentText(com.jarves.mh.ui.AppStrings.get(context, com.jarves.mh.R.string.v026_room_loop_text))
                .setContentIntent(com.jarves.mh.runtime.ChatRunNotice.openChatIntent(context, projectId, chatId))
                .setAutoCancel(true).build())
        }
    }
}

/** The member's own brief, then the room (rules, recent messages by name, what to answer); signed, silent or not. */
private fun roomWrap(
    viewModel: MainViewModel, store: PersonalAgentStore, a: PersonalAgent, d: com.jarves.mh.outlaw.agents.GroupRooms.Dispatch, need: String,
    projectId: String? = viewModel.state.value.activeProject?.id, threadOf: String? = null, history: List<com.jarves.mh.model.ChatMessage> = emptyList(),
    extra: String = "",
): com.jarves.mh.model.PromptWrap {
    val own = AgentBrief.wrap(a, store.memory(a.id), brain = com.jarves.mh.outlaw.brain.AgentBrain.blockFor(a, need), shared = SharedFactsStore.briefLine(viewModel.getApplication<android.app.Application>()), need = need)
    // 0.2.5 (Guest 10:55, « le dossier est vide »): the member is told which project the room works in and what is in it.
    val project = projectId?.let { id -> viewModel.state.value.projects.firstOrNull { it.id == id } }
    val files = project?.let { p -> runCatching { viewModel.projectWorkspaceRoot(p).list()?.toList() }.getOrNull() }
    val where = com.jarves.mh.outlaw.agents.GroupRooms.workspaceLine(project?.name, files)
    // 0.2.5 Buzz threads: inside a thread the member is told which message it answers under.
    val parent = threadOf?.let { t -> history.firstOrNull { it.id == t } }
    val inThread = parent?.let { p ->
        val by = if (p.fromUser) null else com.jarves.mh.outlaw.agents.GroupThread.speakers(history)[p.id]?.let { id -> store.all().firstOrNull { it.id == id }?.name }
        com.jarves.mh.outlaw.agents.BuzzThreads.framing(p.text, by)
    }.orEmpty()
    // 0.2.5 Buzz C: the room's shared canvas, as it stands, in every member's turn.
    val canvas = runCatching {
        val g = com.jarves.mh.outlaw.agents.AgentGroupStore(File(viewModel.getApplication<android.app.Application>().filesDir, "outlaw-agents")).groupOfChat(projectId, viewModel.state.value.activeChatId)
        g?.let { grp -> com.jarves.mh.outlaw.agents.BuzzCanvas.brief(canvasStore(viewModel).current(grp.id)) { by -> if (by == null) "la personne" else store.all().firstOrNull { it.id == by }?.name ?: "un membre" } + "\n\n" }
    }.getOrNull().orEmpty()
    return own.copy(before = own.before + AgentCopyHub.briefFor(viewModel.getApplication(), a, projectId) + d.room + "\n" + where + "\n\n" + canvas + inThread + (if (extra.isNotBlank()) extra.trim() + "\n\n" else ""), speaker = a.id, silent = d.silent, thread = parent?.id)
}

/**
 * 0.2.5 « Prendre à part » (Buzz): the thread of [parentId] continues with [memberIds] — one agent = its private chat, two
 * to nine = a small group of its own — opened with one line that names the thread and the room it comes from.
 */
fun takeAside(
    viewModel: MainViewModel, store: PersonalAgentStore, groups: com.jarves.mh.outlaw.agents.AgentGroupStore,
    group: com.jarves.mh.outlaw.agents.AgentGroup, parentId: String, memberIds: List<String>,
): Boolean {
    val ids = com.jarves.mh.outlaw.agents.BuzzThreads.asideMembers(memberIds)
    val members = ids.mapNotNull { id -> store.all().firstOrNull { it.id == id && !it.archived } }
    if (members.isEmpty()) return false
    val messages = viewModel.activeSession?.state?.value?.messages.orEmpty()
    val parent = messages.firstOrNull { it.id == parentId } ?: return false
    val seed = viewModel.str(com.jarves.mh.R.string.v025_thread_aside_seed, com.jarves.mh.outlaw.agents.BuzzThreads.excerpt(parent.text, 80), group.name)
    val thread = com.jarves.mh.outlaw.agents.BuzzThreads.replies(messages, parentId).joinToString("\n") { m ->
        (if (m.fromUser) "Personne" else com.jarves.mh.outlaw.agents.GroupThread.speakers(messages)[m.id]?.let { id -> store.all().firstOrNull { it.id == id }?.name } ?: "Agent") + " : " + m.text.trim().take(600)
    }
    val context = "Fil d’origine (salon « ${group.name} ») :\n« ${parent.text.trim().take(800)} »\n" + (if (thread.isNotBlank()) thread + "\n" else "") + "\n"
    if (members.size == 1) {
        val a = members.single()
        val own = AgentBrief.wrap(a, store.memory(a.id), need = seed)
        val plan = AgentEngineBridge.plan(a, viewModel.state.value, viewModel.preferences.geminiCliModel)
        val ok = startOnEngine(viewModel, viewModel.state.value.activeProject?.id, seed, own.copy(before = own.before + context), plan, a)
        val s = viewModel.state.value
        if (ok && s.activeProject?.id != null && s.activeChatId != null) store.recordTask(a.id, com.jarves.mh.outlaw.agents.AgentTask(s.activeProject!!.id, s.activeChatId!!, seed.take(80), System.currentTimeMillis()))
        return ok
    }
    val small = groups.create(com.jarves.mh.outlaw.agents.BuzzThreads.asideGroupName(parent.text), members.map { it.id }, group.name) ?: return false
    return sendToGroup(viewModel, store, groups, small, seed + "\n\n" + context.trim()) > 0
}

/** 0.2.5 Buzz threads: the room's thread actions for the open group chat (send into a thread, take it aside). */
fun groupThreadActions(viewModel: MainViewModel, filesDir: File): com.jarves.mh.ui.buzz.GroupThreadActions {
    val store = agentStore(filesDir)
    val groups = com.jarves.mh.outlaw.agents.AgentGroupStore(File(filesDir, "outlaw-agents"))
    fun current(): com.jarves.mh.outlaw.agents.AgentGroup? {
        val s = viewModel.state.value
        val p = s.activeProject?.id ?: return null
        val c = s.activeChatId ?: return null
        return runCatching { groups.groupOfChat(p, c) }.getOrNull()
    }
    return com.jarves.mh.ui.buzz.GroupThreadActions(
        send = { parent, text -> current()?.let { g -> sendToGroup(viewModel, store, groups, g, text, threadOf = parent) > 0 } ?: false },
        takeAside = { parent, ids -> current()?.let { g -> takeAside(viewModel, store, groups, g, parent, ids) } ?: false },
        react = { id, emoji -> current()?.let { g -> reactInRoom(viewModel, store, groups, g, id, emoji) } ?: false },
        privateChat = { id -> current()?.let { g -> privateChatWith(viewModel, store, groups, g, id) } ?: false },
    )
}

/**
 * B4.4 group fix: starts (or queues) [message] for [agent] in a new chat of [projectId] (or a free chat) on the engine of
 * [plan]; when the agent's choice cannot be used, it runs on the app's engine and the person is told why.
 */
internal fun startOnEngine(viewModel: MainViewModel, projectId: String?, message: String, wrap: com.jarves.mh.model.PromptWrap, plan: AgentEngineBridge.Plan, agent: PersonalAgent): Boolean {
    val engine = with(AgentEngineBridge) { plan.turnEngine() }
    val left = if (projectId != null) viewModel.startMission(projectId, message, wrap = wrap, engine = engine) else viewModel.startFreeChat(message, wrap = wrap, engine = engine)
    if (left) plan.notice?.let { n -> viewModel.toast(viewModel.str(AgentEngineBridge.noticeRes(n.reason), n.wanted, n.runsOn)) }
    return left
}

/** Where each recipient of [d] stands (pure apart from [reply], which reads that recipient's chat). */
fun delegationState(agents: List<PersonalAgent>, d: AgentDelegation, fromId: String?, reply: (projectId: String, chatId: String) -> String?): List<DelegateeUi> =
    d.to.map { name ->
        val a = matchAgent(agents, name, fromId)
        val t = a?.tasks?.lastOrNull { it.origin == d.key }
        when {
            a == null -> DelegateeUi(name, null, DelegateeState.UNKNOWN_AGENT)
            t == null -> DelegateeUi(name, a, DelegateeState.NOT_SENT)
            else -> {
                val r = reply(t.projectId, t.chatId)
                DelegateeUi(name, a, if (r.isNullOrBlank()) DelegateeState.SENT else DelegateeState.REPLIED, r, t.projectId, t.chatId)
            }
        }
    }

/**
 * The newest answer of the agent in one chat (a one-line preview), or null when the agent has not answered yet. Reads
 * only the chat's live file (filesDir/chats/<project>/<chat>.json); any read problem is « no answer yet ».
 */
fun lastAgentReply(filesDir: File, projectId: String, chatId: String): String? =
    lastAgentMessage(filesDir, projectId, chatId)?.let { AgentCards.preview(it) }?.takeIf { it.isNotBlank() }

/** The raw text of the agent's newest answer after the person's last message, or null (none yet, or unreadable). */
fun lastAgentMessage(filesDir: File, projectId: String, chatId: String): String? = runCatching {
    if (!safeSegment(projectId) || !safeSegment(chatId)) return null
    val f = File(File(File(filesDir, "chats"), projectId), "$chatId.json")
    if (!f.isFile) return null
    val arr = JSONArray(f.readText())
    var sawUser = false
    var last: String? = null
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        if (o.optBoolean("fromUser", false)) { sawUser = true; last = null; continue }
        if (o.optBoolean("welcome", false) || o.optBoolean("auto", false)) continue
        val t = o.optString("text").trim()
        if (sawUser && t.isNotEmpty()) last = t
    }
    last
}.getOrNull()

/** 0.1.1 groups: a group conversation's newest line — who said it ([speaker] agent id, null = the person) and its preview. */
data class GroupLastWord(val speaker: String?, val preview: String)

/** The newest line of a group's conversation (the person's own message counts, as in WhatsApp), or null. Never throws. */
fun groupLastWord(filesDir: File, thread: com.jarves.mh.outlaw.agents.GroupThreadRef): GroupLastWord? = runCatching {
    if (!safeSegment(thread.projectId) || !safeSegment(thread.chatId)) return null
    val f = File(File(File(filesDir, "chats"), thread.projectId), "${thread.chatId}.json")
    if (!f.isFile) return null
    val arr = JSONArray(f.readText())
    var speaker: String? = null
    var last: GroupLastWord? = null
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        val t = o.optString("text").trim()
        if (o.optBoolean("fromUser", false)) {
            speaker = o.optJSONObject("brief")?.optString("speaker")?.takeIf { it.isNotBlank() }
            if (o.optString("autoKind") != com.jarves.mh.model.AutoKind.GROUP_TURN.name && !o.optBoolean("auto", false) && t.isNotEmpty()) {
                last = GroupLastWord(null, t.lineSequence().first().take(120))
            }
            continue
        }
        if (o.optBoolean("welcome", false)) continue
        val prev = AgentCards.preview(t)
        if (prev.isNotBlank() && speaker != null) last = GroupLastWord(speaker, prev)
    }
    last
}.getOrNull()

/** Each agent's newest answer, for the agents home: preview and « t’attend » (an open question or action). */
data class AgentLastWord(val preview: String, val waiting: Boolean)

fun agentLastWords(filesDir: File, agents: List<PersonalAgent>): Map<String, AgentLastWord> = agents.mapNotNull { a ->
    val t = a.tasks.maxByOrNull { it.startedAt } ?: return@mapNotNull null
    val raw = lastAgentMessage(filesDir, t.projectId, t.chatId) ?: return@mapNotNull null
    val prev = AgentCards.preview(raw).takeIf { it.isNotBlank() } ?: return@mapNotNull null
    a.id to AgentLastWord(prev, AgentCards.asksSomething(raw))
}.toMap()

/** An id used as a path segment: never empty, a separator or a dot-dot. */
private fun safeSegment(s: String) = s.isNotBlank() && '/' !in s && '\\' !in s && ".." !in s


// ── 0.2.5 item 5 B (Buzz): go-ahead by reaction and the room's automations ──────────────────────────────────────────

private fun workflowStore(viewModel: MainViewModel) =
    com.jarves.mh.outlaw.agents.BuzzWorkflows.Store(File(viewModel.getApplication<android.app.Application>().filesDir, "outlaw-agents"))

/** An automation fired by a member's message runs at most once a minute (a room never loops on itself). */
private val workflowFiredAt = HashMap<String, Long>()

/**
 * The person reacts with [emoji] on the room message [targetId]. On a member's go-ahead (```outlaw-gate```), 👍 / ❌ is the
 * answer: it reaches the asking member only (« @Nom 👍 » in the room, its bubble hidden, the reaction on the message) and
 * « Toujours » remembers this kind of action for the room (never a payment or a send). Any other reaction is kept on the
 * message without waking anyone, and fires the room's « Une réaction » automations. True when it was taken.
 */
fun reactInRoom(
    viewModel: MainViewModel, store: PersonalAgentStore, groups: com.jarves.mh.outlaw.agents.AgentGroupStore,
    group: com.jarves.mh.outlaw.agents.AgentGroup, targetId: String, emoji: String,
): Boolean {
    val messages = viewModel.activeSession?.state?.value?.messages.orEmpty()
    val target = messages.firstOrNull { it.id == targetId } ?: return false
    val gate = if (target.fromUser) null else com.jarves.mh.outlaw.agents.BuzzGates.of(target.text)
    val decision = com.jarves.mh.outlaw.agents.BuzzGates.decisionOf(emoji)
    val already = com.jarves.mh.outlaw.agents.BuzzGates.decisions(messages)[targetId]
    val asker = com.jarves.mh.outlaw.agents.GroupThread.speakers(messages)[targetId]?.let { id -> store.all().firstOrNull { it.id == id && !it.archived } }
    if (gate != null && decision != null && already == null && asker != null) {
        if (decision == com.jarves.mh.outlaw.agents.BuzzGates.Decision.ALWAYS) workflowStore(viewModel).setAlways(group.id, gate.kind, true)
        val e = com.jarves.mh.outlaw.agents.BuzzGates.emojiOf(decision)
        return sendToGroup(
            viewModel, store, groups, group, "@${asker.name} $e", answers = targetId,
            extra = com.jarves.mh.outlaw.agents.BuzzGates.answerText(decision, gate.action), fireWorkflows = false,
        ) > 0
    }
    val clean = emoji.trim().takeIf { com.jarves.mh.outlaw.agents.AgentReactions.valid(it) } ?: return false
    viewModel.activeSession?.update {
        it.copy(messages = it.messages + com.jarves.mh.model.ChatMessage(fromUser = true, text = clean, auto = true, brief = com.jarves.mh.model.PromptWrap("", answers = targetId)))
    }
    workflowStore(viewModel).list(group.id).filter { com.jarves.mh.outlaw.agents.BuzzWorkflows.firesOnReaction(it, clean) }.forEach { runWorkflow(viewModel, store, groups, group, it) }
    return true
}

/** The room's « Un message contient » automations [text] fires. */
internal fun fireMessageWorkflows(
    viewModel: MainViewModel, store: PersonalAgentStore, groups: com.jarves.mh.outlaw.agents.AgentGroupStore,
    group: com.jarves.mh.outlaw.agents.AgentGroup, text: String, byMember: Boolean = false,
) {
    val now = System.currentTimeMillis()
    workflowStore(viewModel).list(group.id).filter { com.jarves.mh.outlaw.agents.BuzzWorkflows.firesOnMessage(it, text) }.forEach { w ->
        if (byMember && (workflowFiredAt[w.id] ?: 0L) > now - 60_000L) return@forEach
        workflowFiredAt[w.id] = now
        runWorkflow(viewModel, store, groups, group, w)
    }
}

/** After a member's reply: a go-ahead of a kind the room said « Toujours » to is approved at once; its words can fire automations. */
private fun afterMemberReply(
    viewModel: MainViewModel, store: PersonalAgentStore, groups: com.jarves.mh.outlaw.agents.AgentGroupStore,
    group: com.jarves.mh.outlaw.agents.AgentGroup, reply: com.jarves.mh.model.ChatMessage, by: String? = null,
) {
    // 0.2.5 Buzz C: a member's ```outlaw-canvas``` block is the room's new canvas (a version, signed by the member).
    com.jarves.mh.outlaw.agents.BuzzCanvas.of(reply.text)?.let { page -> if (by != null) canvasStore(viewModel).update(group.id, page, by) }
    val gate = com.jarves.mh.outlaw.agents.BuzzGates.of(reply.text)
    if (gate != null && com.jarves.mh.outlaw.agents.BuzzGates.mayAlways(gate.kind) && gate.kind in workflowStore(viewModel).always(group.id)) {
        reactInRoom(viewModel, store, groups, group, reply.id, com.jarves.mh.outlaw.agents.BuzzGates.ALWAYS)
        return
    }
    if (gate == null) fireMessageWorkflows(viewModel, store, groups, group, com.jarves.mh.outlaw.agents.BuzzRoom.stripReaction(reply.text), byMember = true)
}

/**
 * Runs [w] in the room: « ⚡ « Revue » : @Jules Relis le dernier commit » (the member named, so only it answers). When it
 * must ask (the person's choice, or always for a payment or a send) the member first asks the go-ahead with its card.
 */
fun runWorkflow(
    viewModel: MainViewModel, store: PersonalAgentStore, groups: com.jarves.mh.outlaw.agents.AgentGroupStore,
    group: com.jarves.mh.outlaw.agents.AgentGroup, w: com.jarves.mh.outlaw.agents.BuzzWorkflows.Workflow,
): Boolean {
    val a = store.all().firstOrNull { it.id == w.memberId && !it.archived } ?: return false
    val text = viewModel.str(com.jarves.mh.R.string.v025_wf_run, w.name, com.jarves.mh.outlaw.agents.BuzzWorkflows.runText(w, a.name))
    val extra = if (com.jarves.mh.outlaw.agents.BuzzWorkflows.mustAsk(w))
        "Cette demande vient d’une automatisation du salon. Avant de la faire, demande le feu vert : écris seulement une phrase et le bloc ```${com.jarves.mh.outlaw.agents.BuzzGates.LANG}``` avec l’action exacte, puis arrête-toi."
    else "Cette demande vient d’une automatisation du salon que la personne a réglée pour se faire sans lui demander."
    return sendToGroup(viewModel, store, groups, group, text, extra = extra, fireWorkflows = false) > 0
}

/** The room page's automations (save / delete / test); a « Chaque jour » automation is an app schedule on the room. */
fun roomWorkflowActions(viewModel: MainViewModel, filesDir: File): com.jarves.mh.ui.buzz.RoomWorkflowActions {
    val store = agentStore(filesDir)
    val groups = com.jarves.mh.outlaw.agents.AgentGroupStore(File(filesDir, "outlaw-agents"))
    val wf = com.jarves.mh.outlaw.agents.BuzzWorkflows.Store(File(filesDir, "outlaw-agents"))
    fun group(id: String) = runCatching { groups.all().firstOrNull { it.id == id } }.getOrNull()
    fun unschedule(w: com.jarves.mh.outlaw.agents.BuzzWorkflows.Workflow) { w.scheduleId?.let { id -> com.jarves.mh.outlaw.run.Autonomy.schedules?.remove(id) } }
    return com.jarves.mh.ui.buzz.RoomWorkflowActions(
        list = { g -> wf.list(g) },
        save = save@{ g, w0 ->
            com.jarves.mh.outlaw.agents.BuzzWorkflows.problem(w0)?.let { return@save viewModel.str(com.jarves.mh.R.string.v025_wf_err_match) }
            val old = wf.list(g)
            val prev = old.firstOrNull { it.id == w0.id }
            var w = w0.copy(scheduleId = prev?.scheduleId)
            // « Chaque jour à … »: one app schedule in the room's conversation, replaced when the time or the text changes.
            if (prev != null && (prev.kind != w.kind || prev.match != w.match || prev.instruction != w.instruction || prev.memberId != w.memberId || prev.enabled != w.enabled || prev.ask != w.ask)) { unschedule(prev); w = w.copy(scheduleId = null) }
            if (w.kind == com.jarves.mh.outlaw.agents.BuzzWorkflows.TriggerKind.TIME && w.enabled && w.scheduleId == null) {
                val grp = group(g) ?: return@save viewModel.str(com.jarves.mh.R.string.v025_wf_err_no_room)
                val t = grp.thread ?: return@save viewModel.str(com.jarves.mh.R.string.v025_wf_err_no_room)
                val a = store.all().firstOrNull { it.id == w.memberId } ?: return@save viewModel.str(com.jarves.mh.R.string.v025_wf_err_member)
                val (h, m) = com.jarves.mh.outlaw.agents.BuzzWorkflows.timeOf(w) ?: return@save viewModel.str(com.jarves.mh.R.string.v025_wf_err_time)
                val schedules = com.jarves.mh.outlaw.run.Autonomy.schedules ?: return@save viewModel.str(com.jarves.mh.R.string.v025_wf_err_no_room)
                val prompt = com.jarves.mh.outlaw.agents.BuzzWorkflows.runText(w, a.name) +
                    (if (com.jarves.mh.outlaw.agents.BuzzWorkflows.mustAsk(w)) "\n\nAvant de le faire, demande le feu vert avec un bloc ```${com.jarves.mh.outlaw.agents.BuzzGates.LANG}``` (l’action exacte), puis arrête-toi." else "")
                val s = runCatching {
                    schedules.add(
                        t.projectId, t.chatId, grp.name + " · " + w.name, com.jarves.mh.outlaw.connect.KeyDetector.redact(prompt),
                        com.jarves.mh.hooks.ProjectApprovalMode.DEMANDER, h, m, com.jarves.mh.outlaw.run.ScheduleRepeat.DAILY,
                        agentId = a.id, origin = "buzz-workflow:" + w.id,
                    )
                }.getOrElse { e -> return@save e.message ?: viewModel.str(com.jarves.mh.R.string.v025_wf_err_no_room) }
                w = w.copy(scheduleId = s.id)
            }
            wf.save(g, if (prev == null) old + w else old.map { if (it.id == w.id) w else it })
            null
        },
        delete = { g, id -> val old = wf.list(g); old.firstOrNull { it.id == id }?.let { unschedule(it) }; wf.save(g, old.filterNot { it.id == id }) },
        test = { g, w -> group(g)?.let { grp -> runWorkflow(viewModel, store, groups, grp, w) } ?: false },
    )
}

/** A webhook call (the token another app sent): runs its automation in its room, opened. False when no automation has it. */
fun fireRoomHook(viewModel: MainViewModel, filesDir: File, token: String): Boolean {
    val store = agentStore(filesDir)
    val groups = com.jarves.mh.outlaw.agents.AgentGroupStore(File(filesDir, "outlaw-agents"))
    val (gid, w) = com.jarves.mh.outlaw.agents.BuzzWorkflows.Store(File(filesDir, "outlaw-agents")).byToken(token) ?: return false
    val g = runCatching { groups.all().firstOrNull { it.id == gid } }.getOrNull() ?: return false
    return runWorkflow(viewModel, store, groups, g, w)
}


// ── 0.2.5 item 5 C (Buzz): the room's shared canvas ────────────────────────────────────────────────────────────────

private fun canvasStore(viewModel: MainViewModel) =
    com.jarves.mh.outlaw.agents.BuzzCanvas.Store(File(viewModel.getApplication<android.app.Application>().filesDir, "outlaw-agents"))

/** The canvas sheet's actions: read the versions, the person writes (or puts back) a page. */
fun roomCanvasActions(filesDir: File): com.jarves.mh.ui.buzz.RoomCanvasActions {
    val s = com.jarves.mh.outlaw.agents.BuzzCanvas.Store(File(filesDir, "outlaw-agents"))
    return com.jarves.mh.ui.buzz.RoomCanvasActions(history = { g -> s.history(g) }, save = { g, t -> s.update(g, t, null) })
}


// ── 0.2.5 item 5 D (Buzz): a private message to one member of a room ───────────────────────────────────────────────

/** Opens a private chat with the member who wrote [messageId]: its own latest 1:1 chat, else a new one; the room never sees it. */
fun privateChatWith(
    viewModel: MainViewModel, store: PersonalAgentStore, groups: com.jarves.mh.outlaw.agents.AgentGroupStore,
    group: com.jarves.mh.outlaw.agents.AgentGroup, messageId: String,
): Boolean {
    val messages = viewModel.activeSession?.state?.value?.messages.orEmpty()
    val id = com.jarves.mh.outlaw.agents.GroupThread.speakers(messages)[messageId] ?: return false
    val a = store.all().firstOrNull { it.id == id && !it.archived } ?: return false
    val own = com.jarves.mh.outlaw.agents.BuzzThreads.privateChat(a.tasks) { p, c -> runCatching { groups.groupOfChat(p, c) }.getOrNull() != null }
    if (own != null) {
        viewModel.openChatFromNotification(own.projectId, own.chatId)
        if (viewModel.state.value.activeChatId == own.chatId) {
            viewModel.toast(viewModel.str(com.jarves.mh.R.string.v025_dm_opened, a.name, group.name))
            return true
        }
    }
    val (p, c) = viewModel.createAgentChat(group.thread?.projectId ?: viewModel.state.value.activeProject?.id, a.name) ?: return false
    store.recordTask(a.id, com.jarves.mh.outlaw.agents.AgentTask(p, c, viewModel.str(com.jarves.mh.R.string.v025_dm_task, group.name).take(80), System.currentTimeMillis()))
    viewModel.openChatFromNotification(p, c)
    viewModel.toast(viewModel.str(com.jarves.mh.R.string.v025_dm_opened, a.name, group.name))
    return true
}
