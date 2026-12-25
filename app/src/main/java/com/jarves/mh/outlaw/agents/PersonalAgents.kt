package com.jarves.mh.outlaw.agents

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * 2.0 « Agents » (Guest 2026-10-24 16:00Z, refs files/outlaw_agents_refs): named agents INSIDE Outlaw, each with an avatar,
 * a role and its own memory, listed like conversations. An agent's work is an ordinary Outlaw chat (so it runs in the
 * background like every run, with the same approvals: « Demander » still asks); what the agent adds is a persona and a
 * memory written in front of every brief, and the action cards it may propose (Envoyer / Pas maintenant).
 */
data class PersonalAgent(
    val id: String,
    val name: String,
    val role: String,
    /** One of [AgentGlyph] names: the outlined glyph on the avatar. */
    val glyph: String = AgentGlyph.BOT.name,
    /** One of [AgentHue] names: the avatar's gradient. */
    val hue: String = AgentHue.INDIGO.name,
    val createdAt: Long = 0L,
    val tasks: List<AgentTask> = emptyList(),
    /** One of [AgentMascot] names (2.0.0-beta2), or null: the gradient avatar with [glyph] is the fallback. */
    val mascot: String? = null,
    /** 2.0.0-beta2 agents B: hidden from the agents list (still reachable under « Agents masqués »). */
    val hidden: Boolean = false,
    /** The small grey tag under the name (« Designer », « Gmail »…); null = the role's first words. */
    val title: String? = null,
    /** Notify when this agent finishes or needs an answer. */
    val notify: Boolean = true,
    /** One of [AgentShape] names: a simple clay shape instead of a mascot (null = mascot or gradient avatar). */
    val shape: String? = null,
    /** One of [AgentHue] names: a colour over the mascot / shape (null = the mascot's own colours). */
    val tint: String? = null,
    /** The ids of this agent's routines (scheduled tasks in the app's schedules store). */
    val routines: List<String> = emptyList(),
    /** 2.2: the engine ([com.jarves.mh.model.AgentKind] stableId) its tasks run on; null = « Par défaut ». */
    val engine: String? = null,
    /** 2.2: the model of [engine]; null = that engine's current model. */
    val model: String? = null,
    /** 2.2: what the mascot wears ([AgentOutfit.encode]: hat, glasses, accessory); null = nothing. */
    val outfit: String? = null,
    /** 2.2: the flat avatar ([AgentFace.encode]: shape, face, colour); when set it is the agent's avatar everywhere. */
    val face: String? = null,
    /** OUTLAW 0.2.2 B2: a full-colour emoji avatar ([AgentEmoji]); when set it is the agent's avatar everywhere, never tinted. */
    val emoji: String? = null,
    /** OUTLAW 0.2.2 B3: a photo avatar — an app-private square picture ([AgentPhoto]), drawn in a circle; wins over the emoji. */
    val photo: String? = null,
    /**
     * 2.2 (Guest 09:52Z: agent chats live only in Agents and are hidden, never deleted; code critic B1 R2 M3): when the
     * person « deleted » the agent. It leaves every list; its folder, MEMORY.md and chats stay on disk, and its chats are
     * listed under Agents › « Archivés » (never in Récent). Null = a live agent.
     */
    val archivedAt: Long? = null,
    /** F7 « Cerveau »: the slug of the expert pack given to this agent ([com.jarves.mh.outlaw.brain.ExpertPacks]); null = none. */
    val brain: String? = null,
    /**
     * B4.3 (Guest 2026-10-29: every agent gets a Cerveau by its role): true once the person picked a Cerveau or cleared
     * it on purpose. An agent with no Cerveau and this false gets one by its role ([com.jarves.mh.outlaw.brain.BrainAuto]);
     * a chosen Cerveau, or a chosen « none », is never overridden.
     */
    val brainPicked: Boolean = false,
    /** 0.2.0 Éclore EC2: what this agent never does (its « anti-jobs »), shown on its page and written into its brief. */
    val never: List<String> = emptyList(),
    /** 0.2.0 N1: pinned by the person (long press › Épingler) — shown in the row at the top of Agents, at most three. */
    val pinned: Boolean = false,
    /** 0.2.0 Z2: « Personnalité » on its Identité (how it talks); null = none, the brief stays byte-for-byte. */
    val personality: String? = null,
) {
    val archived: Boolean get() = archivedAt != null
    val faceLook: AgentFace? get() = AgentFace.decode(face)
    val engineChoice: AgentEngineChoice get() = AgentEngineChoice(engine, model?.takeIf { engine != null })
    val outfitLook: AgentOutfit get() = AgentOutfit.decode(outfit)
}

/** 2.0.0-beta2 agents B: the simple clay shapes the creator offers beside the six mascots. */
enum class AgentShape { CIRCLE, ROUNDED, SQUIRCLE;
    companion object { fun of(name: String?): AgentShape? = name?.let { n -> entries.firstOrNull { it.name == n } } }
}

data class AgentTask(
    val projectId: String,
    val chatId: String,
    val title: String,
    val startedAt: Long,
    /** 2.0.0-beta2 agents B: the delegation this task answers (its key), or null for a task the person gave. */
    val origin: String? = null,
)

enum class AgentGlyph { BOT, HAMMER, FLASK, EYE, MAIL, BRAIN, SHIELD, TERMINAL, BINARY }

/** 0.2.0 M1: VIOLET and SKY complete the ten colours of « Personnaliser »; [CLASSIC] keeps every random pick as it was. */
enum class AgentHue { INDIGO, BLUE, TEAL, EMERALD, AMBER, CORAL, PINK, GRAPHITE, VIOLET, SKY;
    companion object { val CLASSIC: List<AgentHue> = listOf(INDIGO, BLUE, TEAL, EMERALD, AMBER, CORAL, PINK, GRAPHITE) }
}

/**
 * The six clay mascots (2.0.0-beta2, Guest 2026-10-25 « Utilise ces mascotte »): Jules the blue flower, Mariner the red
 * clover, Astra the green star, Opal the yellow pill, Stitch the blue rounded square, Whisk the green pentagon.
 */
enum class AgentMascot(val displayName: String) {
    JULES("Jules"), MARINER("Mariner"), ASTRA("Astra"), OPAL("Opal"), STITCH("Stitch"), WHISK("Whisk");

    companion object {
        fun of(name: String?): AgentMascot? = name?.let { n -> entries.firstOrNull { it.name == n } }
    }
}

/** One of the default agents a fresh Agents space starts with (the strings come from the app's resources). */
data class DefaultAgent(
    val mascot: AgentMascot?,
    val name: String,
    val role: String,
    val glyph: AgentGlyph,
    val hue: AgentHue,
    /** B4.3: the Cerveau this default ships with, pinned as picked (null = by its role, [com.jarves.mh.outlaw.brain.BrainAuto]). */
    val brain: String? = null,
    /** What the seed marker remembers it by: the mascot, or the ready-made key. */
    val key: String = mascot?.name ?: name.trim().uppercase(),
)

/** The three ready-made agents « Créer » proposes (Guest's examples: a reviewer, a tester, a watcher). */
data class AgentTemplate(val nameRes: Int, val roleRes: Int, val glyph: AgentGlyph, val hue: AgentHue)

object AgentBrief {
    /** Hard cap on the memory written in front of a brief: the newest end is kept (the 4G budget). */
    const val MEMORY_MAX_CHARS = 4_000

    /**
     * The brief an agent's task starts with: who the agent is, what it remembers, how to propose an action, then the task.
     * Pure (unit-tested): same inputs, same bytes.
     */
    fun compose(agent: PersonalAgent, memory: String, task: String, header: Labels = Labels.FR, team: List<String> = emptyList(), brain: String = ""): String =
        prefix(agent, memory, header, team, brain, need = task) + task.trim()

    /**
     * hf2: the same brief as [compose] without the task — the engine-only words in front of what the person typed.
     * `wrap(...).around(task.trim())` is byte-for-byte `connect + compose(...)`; the chat shows only the task.
     */
    const val PERSONALITY = "Ta personnalité :"

    /**
     * 0.2.4 (Guest 5 nov. 14:12, « il n'utilise pas d'emoji »): the human voice of Buzz's built-in personas (block/buzz,
     * desktop managed_agents/personas.rs, Apache-2.0: « add occasional … emoji — keep it charming, never distracting »).
     */
    const val VOICE = "un emoji parfois (jamais à chaque phrase)"

    fun wrap(agent: PersonalAgent, memory: String, header: Labels = Labels.FR, team: List<String> = emptyList(), connect: String = "", brain: String = "", firstDays: String = "", shared: String = "", need: String = ""): com.jarves.mh.model.PromptWrap =
        com.jarves.mh.model.PromptWrap(connect + prefix(agent, memory, header, team, brain, firstDays, shared, need))

    /** F7: [brain] is the bounded « Cerveau » block ([com.jarves.mh.outlaw.brain.BrainBrief]); "" keeps the brief byte-for-byte. */
    private fun prefix(agent: PersonalAgent, memory: String, header: Labels, team: List<String>, brain: String = "", firstDays: String = "", shared: String = "", need: String = ""): String {
        val mem = memory.trim().let { if (it.length > MEMORY_MAX_CHARS) "…" + it.takeLast(MEMORY_MAX_CHARS) else it }
        return buildString {
            append(header.youAre.format(agent.name)).append('\n')
            append(header.role).append(' ').append(agent.role.trim()).append('\n')
            // 0.2.0 Z2: its personality (nothing when it has none).
            agent.personality?.trim()?.takeIf { it.isNotEmpty() }?.let { append(PERSONALITY).append(' ').append(it).append('\n') }
            // 0.2.0 EC2: its anti-jobs, one line (nothing when it has none: the brief stays byte-for-byte).
            // 0.2.0 AD3: the facts every agent shares (first name, zone, language), when the caller gives them.
            if (shared.isNotBlank()) append(shared.trimEnd()).append('\n')
            if (agent.never.isNotEmpty()) append(header.never).append(' ').append(agent.never.joinToString(" ; ")).append('\n')
            if (mem.isNotEmpty()) append(header.memory).append('\n').append(mem).append('\n')
            if (brain.isNotBlank()) append(brain.trimEnd()).append('\n')
            append(header.actions).append('\n')
            append("```outlaw-action\n{\"kind\":\"email\",\"title\":\"…\",\"body\":\"…\",\"to\":\"…\"}\n```\n")
            append(header.rememberHint).append('\n')
            append(AgentCards.briefHints(team, need)).append('\n')
            // 0.2.0 Z3/Z4: the first chat's question and the day's tip (FirstDays), only when the caller gives them.
            if (firstDays.isNotBlank()) append(firstDays.trimEnd()).append('\n')
            append('\n').append(header.task).append('\n')
        }
    }

    /**
     * hf2: splits a prompt Outlaw composed before hf2 (a chat bubble or a routine saved by 2.0.0-beta2, which carried
     * the whole brief) into the engine-only wrap and the words the person typed. Null when [prompt] is not an agent
     * brief. A delegation's framing goes into the wrap too, so only the delegated message is shown.
     */
    fun splitComposed(prompt: String, header: Labels = Labels.FR): Pair<com.jarves.mh.model.PromptWrap, String>? {
        val youAre = header.youAre.substringBefore("%s")
        val start = prompt.indexOf(youAre)
        if (start < 0) return null
        // v21 (hf2 critic S1): only a brief Outlaw composed — at the very start (or after Outlaw's connectors block),
        // its role line right under « Tu es l’agent … », its actions paragraph before « Tâche : ». A message the person
        // typed or pasted that merely contains those words is never split.
        val pre = prompt.substring(0, start)
        if (pre.isNotBlank() && !pre.trimStart().startsWith(com.jarves.mh.outlaw.connect.AgentConnectBrief.HEADER)) return null
        val lineEnd = prompt.indexOf('\n', start)
        if (lineEnd < 0 || !prompt.startsWith(header.role, lineEnd + 1)) return null
        // The actions paragraph comes after the memory notes, so « Tâche : » is searched after it (a memory note may
        // itself contain « Tâche : », STOP critic R1 S2).
        val actionsAt = prompt.indexOf(header.actions, start)
        if (actionsAt < 0) return null
        val marker = "\n\n" + header.task + "\n"
        val at = prompt.indexOf(marker, actionsAt)
        if (at < 0) return null
        val before = prompt.substring(0, at + marker.length)
        val task = prompt.substring(at + marker.length)
        val d = AgentCards.splitDelegated(task)
        return if (d != null) com.jarves.mh.model.PromptWrap(before + d.first.before, d.first.after) to d.second
        else com.jarves.mh.model.PromptWrap(before) to task
    }

    data class Labels(val youAre: String, val role: String, val memory: String, val actions: String, val rememberHint: String, val task: String, val never: String = "Tu ne fais jamais :") {
        companion object {
            val FR = Labels(
                youAre = "Tu es l’agent « %s » d’Outlaw.",
                role = "Ton rôle :",
                memory = "Ta mémoire (notes des tâches précédentes) :",
                actions = "Quand tu proposes une action à valider (un message, un envoi, un paiement, un résumé), écris-la dans un bloc outlaw-action ; l’utilisateur répond avec Envoyer ou Pas maintenant :",
                rememberHint = "Ce que tu dois retenir pour la suite, écris-le dans un bloc outlaw-memory.",
                task = "Tâche :",
            )
        }
    }
}

/** A proposed action, read from an ```outlaw-action``` block of an agent's reply. */
data class AgentAction(
    val kind: String,
    val title: String,
    val body: String,
    val to: String?,
    val primary: String?,
    val secondary: String?,
    /** beta2 gauntlet M2: the `mail_draft` nonce of an email card (null for any card the tool did not mint). */
    val draft: String? = null,
    /** 0.2.0 EC3 (kind « agent »): the proposed agent's name and what it must never do. */
    val name: String? = null,
    val never: String? = null,
    /** 0.2.0 E2/L1 (kind « pay »): the exact amount (« 37.90 »), its currency and the shop. Test mode only. */
    val amount: String? = null,
    val currency: String? = null,
    val merchant: String? = null,
)

object AgentActions {
    const val LANG = "outlaw-action"
    const val MEMORY_LANG = "outlaw-memory"
    private val fence = Regex("```" + "([a-z-]+)[ \\t]*\\n(.*?)\\n?```", RegexOption.DOT_MATCHES_ALL)

    /** The action in one block's body, or null when it is not a JSON object with at least a title. Never throws. */
    fun parseBlock(body: String): AgentAction? = runCatching {
        val t = body.trim()
        if (!t.startsWith("{")) return null
        val o = JSONObject(t)
        fun s(k: String): String? = if (o.isNull(k)) null else o.opt(k)?.takeIf { it is String || it is Number || it is Boolean }?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        val title = s("title") ?: return null
        AgentAction(
            kind = (s("kind") ?: "action").lowercase().take(24),
            title = title.take(140),
            body = s("body").orEmpty().take(2_000),
            to = s("to")?.take(140),
            primary = s("primary")?.take(24),
            secondary = s("secondary")?.take(24),
            draft = s("draft")?.take(64),
            name = s("name")?.take(40),
            never = o.optJSONArray("never")?.let { arr -> (0 until arr.length()).mapNotNull { arr.optString(it).trim().takeIf(String::isNotEmpty) }.joinToString("\n") }?.takeIf { it.isNotEmpty() }
                ?: s("never")?.take(600),
            amount = s("amount")?.take(16),
            currency = s("currency")?.uppercase()?.take(3),
            merchant = s("merchant")?.take(80),
        )
    }.getOrNull()

    /** Every action block of [text], in order. */
    fun parseAll(text: String): List<AgentAction> =
        fence.findAll(text).filter { it.groupValues[1] == LANG }.mapNotNull { parseBlock(it.groupValues[2]) }.toList()

    /** The memory notes of [text] (```outlaw-memory``` blocks), joined. */
    fun memoryNotes(text: String): String =
        fence.findAll(text).filter { it.groupValues[1] == MEMORY_LANG }.joinToString("\n") { it.groupValues[2].trim() }.trim()
}

/**
 * The agents on disk: filesDir/outlaw-agents/agents.json (the list) and filesDir/outlaw-agents/<id>/MEMORY.md (each
 * agent's memory, plain text the person can read and edit). Writes are whole-file and atomic (tmp + rename).
 */
class PersonalAgentStore(private val root: File, private val clock: () -> Long = System::currentTimeMillis) {
    private val list = File(root, "agents.json")

    /** The live agents (archived ones are left out: see [archived]). */
    @Synchronized
    fun all(): List<PersonalAgent> = everything().filterNot { it.archived }

    /** The agents the person deleted: kept on disk with their memory and chats, listed under Agents › « Archivés ». */
    @Synchronized
    fun archived(): List<PersonalAgent> = everything().filter { it.archived }

    /** Tells [AgentChats] every agent's chats, archived agents' included (app start). */
    @Synchronized
    fun publishChats() = AgentChats.publish(everything())

    /** Every agent on disk, archived ones included: what each write starts from, so an archive is never lost. */
    private fun everything(): List<PersonalAgent> = runCatching {
        if (!list.isFile) emptyList() else decode(list.readText())
    }.getOrDefault(emptyList())

    @Synchronized
    fun create(
        name: String,
        role: String,
        glyph: AgentGlyph,
        hue: AgentHue,
        mascot: AgentMascot? = null,
        outfit: AgentOutfit = AgentOutfit(),
        tint: AgentHue? = null,
        face: AgentFace? = null,
        engine: AgentEngineChoice = AgentEngineChoice(),
        emoji: String? = null,
        title: String? = null,
        photo: String? = null,
        never: List<String> = emptyList(),
    ): PersonalAgent {
        val agent = PersonalAgent(
            id = UUID.randomUUID().toString().take(12),
            name = name.trim().take(40).ifEmpty { "Agent" },
            role = role.trim().take(600),
            glyph = glyph.name,
            hue = hue.name,
            createdAt = clock(),
            mascot = mascot?.name,
            outfit = outfit.encode(),
            tint = tint?.name,
            face = face?.encode(),
            emoji = emoji?.takeIf { AgentEmoji.isEmoji(it) },
            photo = photo?.takeIf { AgentPhoto.isPhoto(it) },
            engine = engine.engine,
            model = engine.model?.trim()?.takeIf { engine.engine != null && it.isNotEmpty() },
            title = title?.trim()?.take(40)?.takeIf { it.isNotEmpty() },
            // B4.3: a new agent gets its Cerveau by its role (the person can change or clear it on its page).
            brain = com.jarves.mh.outlaw.brain.BrainAuto.match(name, role, title),
            never = never.map { it.trim().take(80) }.filter { it.isNotEmpty() }.take(Hatch.MAX_NEVER),
        )
        save(everything() + agent)
        return agent
    }

    /**
     * Adds the default agents once per install (2.0.0-beta2). B4.3: once per default — the marker lists the keys seeded,
     * so a default that ships later arrives once beside the person's agents, the way the six did. Never touches an agent
     * the person already has: a default whose name is already taken is skipped, and once seeded a deleted default stays
     * deleted. A default that names its Cerveau ([DefaultAgent.brain]) gets it as picked. Returns the agents added.
     */
    @Synchronized
    fun seedDefaults(defaults: List<DefaultAgent>): List<PersonalAgent> {
        val marker = File(root, SEED_MARKER)
        val seeded = if (marker.isFile) seededKeys(marker.readText()) else emptySet()
        val due = defaults.filter { it.key !in seeded }
        if (due.isEmpty()) return emptyList()
        val existing = everything()
        val taken = existing.map { it.name.trim().lowercase() }.toSet()
        val now = clock()
        val added = due.filter { it.name.trim().lowercase() !in taken }.mapIndexed { i, d ->
            PersonalAgent(
                id = "m-" + d.key.lowercase() + "-" + UUID.randomUUID().toString().take(6),
                name = d.name.trim().take(40),
                role = d.role.trim().take(600),
                glyph = d.glyph.name,
                hue = d.hue.name,
                // Older first in the list: the defaults keep their order under « last activity first ».
                createdAt = now - i,
                mascot = d.mascot?.name,
                brain = d.brain ?: com.jarves.mh.outlaw.brain.BrainAuto.match(d.name, d.role),
                brainPicked = d.brain != null,
            )
        }
        save(existing + added)
        atomicWrite(marker, (listOf("seeded $now") + (seeded + due.map { it.key })).joinToString("\n"))
        return added
    }

    /** The keys a seed marker lists; a marker written before B4.3 (« seeded <time> » alone) seeded the six mascots. */
    private fun seededKeys(text: String): Set<String> =
        text.lineSequence().drop(1).map(String::trim).filter(String::isNotEmpty).toSet().ifEmpty { AgentMascot.entries.map { it.name }.toSet() }

    /** Changes one agent in place (settings page, hide/show); unknown ids change nothing. */
    @Synchronized
    fun update(id: String, change: (PersonalAgent) -> PersonalAgent) {
        save(everything().map { if (it.id == id) change(it).copy(id = it.id, tasks = it.tasks, archivedAt = it.archivedAt) else it })
    }

    /**
     * « Supprimer l’agent » (code critic B1 R2 M3): the agent is ARCHIVED, never erased. It leaves the list; its folder
     * (MEMORY.md) and its chats are kept, and the chats stay out of Récent ([AgentChats] still counts them). Unknown or
     * already archived ids change nothing.
     */
    @Synchronized
    fun archive(id: String) {
        val now = clock()
        save(everything().map { if (it.id == id && !it.archived) it.copy(archivedAt = now) else it })
    }

    /** F5 (AUDIT A P1 #27): « Restaurer » in Agents › Archivés — the agent is back in the list with its memory and chats. */
    @Synchronized
    fun restore(id: String) {
        save(everything().map { if (it.id == id && it.archived) it.copy(archivedAt = null) else it })
    }

    @Synchronized
    fun recordTask(id: String, task: AgentTask) {
        // beta2 gauntlet R2 (code M5): a task title is the first line of what the person typed — a key pasted there is
        // masked before it reaches the disk or the agent's task list (every caller: agent card, group, delegation).
        val safe = task.copy(title = com.jarves.mh.outlaw.connect.KeyDetector.redact(task.title))
        save(everything().map { if (it.id == id) it.copy(tasks = (it.tasks + safe).takeLast(MAX_TASKS)) else it })
    }

    fun memory(id: String): String = runCatching { File(File(root, safe(id)), "MEMORY.md").takeIf { it.isFile }?.readText() }.getOrNull().orEmpty()

    @Synchronized
    fun setMemory(id: String, text: String) {
        val dir = File(root, safe(id)).apply { mkdirs() }
        atomicWrite(File(dir, "MEMORY.md"), text.take(MEMORY_FILE_MAX))
    }

    /** Appends notes (an agent's outlaw-memory block) under a dated line; the file keeps its newest [MEMORY_FILE_MAX] chars. */
    @Synchronized
    fun appendMemory(id: String, notes: String, stamp: String) {
        if (notes.isBlank()) return
        val next = (memory(id).trimEnd() + "\n\n## " + stamp + "\n" + notes.trim()).trim()
        setMemory(id, if (next.length > MEMORY_FILE_MAX) next.takeLast(MEMORY_FILE_MAX) else next)
    }

    private fun save(agents: List<PersonalAgent>) {
        root.mkdirs()
        atomicWrite(list, encode(agents))
        // 2.2: the normal part leaves an agent's chats out (AgentChats); it learns of a new task the moment it is saved.
        AgentChats.publish(agents)
    }

    private fun encode(agents: List<PersonalAgent>): String = JSONArray().apply {
        agents.forEach { a ->
            put(
                JSONObject()
                    .put("id", a.id).put("name", a.name).put("role", a.role).put("glyph", a.glyph).put("hue", a.hue).put("createdAt", a.createdAt).put("mascot", a.mascot ?: JSONObject.NULL)
                    .put("hidden", a.hidden).put("title", a.title ?: JSONObject.NULL).put("notify", a.notify)
                    .put("shape", a.shape ?: JSONObject.NULL).put("tint", a.tint ?: JSONObject.NULL)
                    .put("routines", JSONArray().apply { a.routines.forEach { put(it) } })
                    .put("engine", a.engine ?: JSONObject.NULL).put("model", a.model ?: JSONObject.NULL).put("outfit", a.outfit ?: JSONObject.NULL).put("face", a.face ?: JSONObject.NULL).put("emoji", a.emoji ?: JSONObject.NULL).put("photo", a.photo ?: JSONObject.NULL)
                    .put("archivedAt", a.archivedAt ?: JSONObject.NULL)
                    .put("brain", a.brain ?: JSONObject.NULL).put("brainPicked", a.brainPicked)
                    .put("never", JSONArray().apply { a.never.forEach { put(it) } })
                    .put("pinned", a.pinned)
                    .put("personality", a.personality ?: JSONObject.NULL)
                    .put("tasks", JSONArray().apply { a.tasks.forEach { t -> put(JSONObject().put("projectId", t.projectId).put("chatId", t.chatId).put("title", t.title).put("startedAt", t.startedAt).put("origin", t.origin ?: JSONObject.NULL)) } }),
            )
        }
    }.toString()

    private fun decode(text: String): List<PersonalAgent> {
        val arr = JSONArray(text)
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val ts = o.optJSONArray("tasks")
            PersonalAgent(
                id = id,
                name = o.optString("name"),
                role = o.optString("role"),
                glyph = o.optString("glyph", AgentGlyph.BOT.name),
                hue = o.optString("hue", AgentHue.INDIGO.name),
                createdAt = o.optLong("createdAt", 0L),
                mascot = if (o.isNull("mascot")) null else o.optString("mascot").takeIf { it.isNotBlank() },
                hidden = o.optBoolean("hidden", false),
                title = optNullable(o, "title"),
                notify = o.optBoolean("notify", true),
                shape = optNullable(o, "shape"),
                tint = optNullable(o, "tint"),
                engine = optNullable(o, "engine"),
                model = optNullable(o, "model"),
                outfit = optNullable(o, "outfit"),
                face = optNullable(o, "face"),
                emoji = optNullable(o, "emoji")?.takeIf { AgentEmoji.isEmoji(it) },
                photo = optNullable(o, "photo")?.takeIf { AgentPhoto.isPhoto(it) },
                archivedAt = if (!o.has("archivedAt") || o.isNull("archivedAt")) null else o.optLong("archivedAt").takeIf { it > 0L },
                brain = if (o.isNull("brain")) null else o.optString("brain").takeIf { it.isNotBlank() },
                brainPicked = o.optBoolean("brainPicked", false),
                never = o.optJSONArray("never")?.let { r -> (0 until r.length()).mapNotNull { k -> r.optString(k).takeIf { it.isNotBlank() } } } ?: emptyList(),
                pinned = o.optBoolean("pinned", false),
                personality = optNullable(o, "personality"),
                routines = o.optJSONArray("routines")?.let { r -> (0 until r.length()).mapNotNull { k -> r.optString(k).takeIf { it.isNotBlank() } } } ?: emptyList(),
                tasks = if (ts == null) emptyList() else (0 until ts.length()).mapNotNull { j ->
                    ts.optJSONObject(j)?.let { t -> AgentTask(t.optString("projectId"), t.optString("chatId"), t.optString("title"), t.optLong("startedAt", 0L), optNullable(t, "origin")) }
                },
            )
        }
    }

    /** A string field that may be absent, JSON null or blank (older files): null in all three cases. */
    private fun optNullable(o: JSONObject, key: String): String? =
        if (!o.has(key) || o.isNull(key)) null else o.optString(key).trim().takeIf { it.isNotEmpty() }

    private fun atomicWrite(f: File, text: String) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(f)) { f.writeText(text); tmp.delete() }
    }

    /** An id never leaves the store's folder (no separators, no dots). */
    private fun safe(id: String) = id.filter { it.isLetterOrDigit() || it == '-' }.ifEmpty { "x" }

    companion object {
        const val MAX_TASKS = 50
        const val SEED_MARKER = ".defaults-v26"
        const val MEMORY_FILE_MAX = 32_000
    }
}

/** 0.2.0 Y1 « Dupliquer »: [fresh] (its own id, name and date) wearing [a]'s look, role, title, engine and never-list — no tasks, no memory, unpinned. */
fun duplicateOf(a: PersonalAgent, fresh: PersonalAgent): PersonalAgent = a.copy(
    id = fresh.id, name = fresh.name, createdAt = fresh.createdAt, tasks = emptyList(), routines = emptyList(), pinned = false, hidden = false,
)
