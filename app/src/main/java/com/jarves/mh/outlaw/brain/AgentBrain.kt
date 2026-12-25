package com.jarves.mh.outlaw.brain

import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.VerifyResult
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.outlaw.agents.PersonalAgentStore
import org.json.JSONArray
import java.io.File

/**
 * Glue between an agent and its brain: [learn] reads the agent's newest task chats from disk and keeps each verified fix
 * in its Vécu ([VecuDetector] → [VecuStore]); [block] is the bounded « Cerveau » text for one turn. Both run off the UI
 * thread (file reads), never throw, and need no network.
 */
object AgentBrain {
    const val MAX_CHATS = 8

    private val stores = java.util.concurrent.ConcurrentHashMap<String, VecuStore>()

    /** One store per files dir for the whole process, so its lock covers the page, the turn and the routine (critic S8). */
    fun store(filesDir: File): VecuStore = stores.getOrPut(filesDir.absolutePath) { VecuStore(File(filesDir, "outlaw-agents")) }

    private val lessonStores = java.util.concurrent.ConcurrentHashMap<String, LessonStore>()

    /** v25: the agents' lessons (APPRIS.json), one store per files dir for the whole process (same rule as [store]). */
    fun lessons(filesDir: File): LessonStore = lessonStores.getOrPut(filesDir.absolutePath) { LessonStore(File(filesDir, "outlaw-agents")) }

    /**
     * Scans up to [MAX_CHATS] of [agent]'s newest task chats; returns how many new Vécu cases were kept. v25: the same
     * pass keeps the agent's proven lessons ([LessonDetector] → [LessonStore], nothing while its learning is off).
     */
    fun learn(filesDir: File, agent: PersonalAgent, store: VecuStore = store(filesDir), lessons: LessonStore = lessons(filesDir)): Int {
        val chats = agent.tasks.sortedByDescending { it.startedAt }.distinctBy { it.chatId }.take(MAX_CHATS).map { t -> readChat(filesDir, t.projectId, t.chatId) }
        // v25: lessons oldest chat first, so when two contradict, the newer verified one is the one kept.
        if (runCatching { lessons.learning(agent.id) }.getOrDefault(false)) {
            chats.asReversed().forEach { chat -> runCatching { LessonDetector.detect(chat).forEach { lessons.propose(agent.id, it) } } }
        }
        return chats.sumOf { chat -> VecuDetector.detect(chat).count { store.add(agent.id, it) } }
    }

    /**
     * B4H2: the pack's cases stay borrowed cases in the brief (with their rule and source), minus the ones the person
     * deleted from the Vécu; the seeded copies are not counted twice, and only the agent's own cases are « ton vécu ».
     */
    fun block(
        packs: List<ExpertPack>, store: VecuStore, agent: PersonalAgent, request: String, memory: String = "", skills: List<String> = emptyList(), folder: String? = null,
        /** v25: the agent's lessons (null = none) and the trades' expert kits (the trade's exam chose the layout). */
        lessons: LessonStore? = null, kits: Map<String, ExpertKit> = emptyMap(),
    ): String {
        val pack = ExpertPacks.find(packs, agent.brain)?.let { p ->
            val gone = store.goneSeeds(agent.id)
            p.copy(cases = p.cases.filter { p.slug + "/" + it.id !in gone })
        }
        val own = runCatching { lessons?.list(agent.id).orEmpty() }.getOrDefault(emptyList())
        return BrainBrief.compose(
            pack, store.list(agent.id).filter { it.seed == null }.map { it.asBrainCase() }, request, memory = memory, skills = skills, folder = folder,
            lessons = own, expert = pack?.let { kits[it.slug] },
        )
    }

    @Volatile private var app: android.content.Context? = null

    /** Called once by the application: every agent turn (chat, delegation, routine) can then read its brain. */
    fun install(context: android.content.Context) {
        app = context.applicationContext
        // B4H2: once per start, every agent whose Cerveau came before this build gets its pack's cases and core (the
        // seeding is idempotent, so a later start finds nothing left to do). Off the main thread; never throws.
        val c = context.applicationContext
        // B4.3: first, every agent the person left without a Cerveau (and never cleared on purpose) gets one by its role.
        Thread({
            runCatching {
                val agents = PersonalAgentStore(File(c.filesDir, "outlaw-agents"))
                BrainAuto.applyAll(agents)
                val packs = ExpertPacks.load(c)
                BrainSeed.applyAll(File(c.filesDir, "outlaw-agents"), agents, store(c.filesDir), packs)
                agents.all().forEach { syncToolbox(c, it, packs) }
            }
        }, "brain-seed").start()
    }

    /** B4H2: seeds [agent] for its Cerveau now ([BrainSeed.apply]): its pack's cases in its Vécu, its core in its Mémoire. */
    fun seed(context: android.content.Context, agents: PersonalAgentStore, agent: PersonalAgent): BrainSeed.Result =
        runCatching {
            val packs = ExpertPacks.load(context)
            BrainSeed.apply(File(context.filesDir, "outlaw-agents"), agents, store(context.filesDir), agent, packs)
                .also { syncToolbox(context, agent, packs) }
        }.getOrDefault(BrainSeed.Result(false, false))

    /**
     * B4.3: the agent's skill files (and MCP list) follow its Cerveau, in its Linux folder ([AgentToolbox.syncFiles]);
     * nothing when Linux is not installed. Never throws.
     */
    fun syncToolbox(context: android.content.Context, agent: PersonalAgent, packs: List<ExpertPack>) {
        val home = guestHome(context) ?: return
        val pack = ExpertPacks.find(packs, agent.brain)
        if (agent.brain != null && pack == null) return
        runCatching { AgentToolbox.syncFiles(home, agent.id, pack) }
    }

    /** The guest's /root on the phone, or null while Linux is not installed. */
    fun guestHome(context: android.content.Context): File? = runCatching {
        val ri = com.jarves.mh.runtime.RuntimeInstaller(context.applicationContext)
        if (ri.isInstalled()) File(ri.installedRuntime().rootfs, "root").takeIf { it.isDirectory } else null
    }.getOrNull()

    /** The « Cerveau » block for [agent]'s turn on [request]; "" when not installed, no pack and no Vécu, or unreadable. */
    fun blockFor(agent: PersonalAgent, request: String): String {
        val c = app ?: return ""
        return runCatching {
            // B4.3: what the Mémoire already says in front of this turn (its newest end, as the brief keeps it) is not repeated.
            val memory = PersonalAgentStore(File(c.filesDir, "outlaw-agents")).memory(agent.id).takeLast(com.jarves.mh.outlaw.agents.AgentBrief.MEMORY_MAX_CHARS)
            // B4.3: the agent's skills by path, and its folder, so the engine can open them.
            val home = guestHome(c)
            val skills = home?.let { AgentToolbox.skillLines(it, agent.id) }.orEmpty()
            val folder = home?.let { AgentToolbox.hostDir(it, agent.id) }?.takeIf { it.isDirectory }?.let { AgentToolbox.guestDir(agent.id) }
            block(ExpertPacks.load(c), store(c.filesDir), agent, request, memory, skills, folder, lessons(c.filesDir), ExpertKits.load(c))
        }.getOrDefault("")
    }

    /** The messages of one chat's live file (filesDir/chats/<project>/<chat>.json); unreadable = empty. */
    fun readChat(filesDir: File, projectId: String, chatId: String): List<ChatMessage> = runCatching {
        if (!safe(projectId) || !safe(chatId)) return emptyList()
        val f = File(File(File(filesDir, "chats"), projectId), "$chatId.json")
        if (!f.isFile || f.length() > MAX_CHAT_BYTES) return emptyList()
        val arr = JSONArray(f.readText())
        (0 until arr.length()).mapNotNull { i ->
            runCatching {
                val o = arr.getJSONObject(i)
                ChatMessage(
                    id = o.optString("id").ifBlank { "$chatId:m$i" },
                    fromUser = o.getBoolean("fromUser"),
                    text = o.optString("text"),
                    auto = o.optBoolean("auto", false),
                    welcome = o.optBoolean("welcome", false),
                    changes = o.optJSONObject("changes")?.let(com.jarves.mh.harness.TurnChanges::fromJson),
                    verify = o.optJSONObject("verify")?.let { v ->
                        VerifyResult(v.optString("command"), v.optInt("exit"), v.optString("log"), v.optLong("ms"), v.optInt("attempt", 1), v.optBoolean("timedOut"))
                    },
                )
            }.getOrNull()
        }
    }.getOrDefault(emptyList())

    private const val MAX_CHAT_BYTES = 8L * 1024 * 1024
    private fun safe(s: String) = s.isNotBlank() && '/' !in s && '\\' !in s && ".." !in s
}
