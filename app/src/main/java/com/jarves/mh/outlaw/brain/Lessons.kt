package com.jarves.mh.outlaw.brain

import com.jarves.mh.model.ChatMessage
import com.jarves.mh.outlaw.vault.VaultMask
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * v25 « vrais cerveaux » (Guest 2026-10-30: « les faux cerveaux doivent être des cerveaux »; 2026-10-31: built beside the
 * 0.2): a lesson an agent learned on the owner's phone. Only ever kept with an outside proof — tests went red then green
 * after its change ([PROOF_TESTS]), or the owner said it worked ([PROOF_PERSON]) — never on the model's own opinion of
 * itself. [KIND_ERREUR] = the owner had reported that the agent's own change broke something, and the fix was proven.
 */
data class Lesson(
    val id: String,
    val kind: String,
    val lecon: String,
    val recit: String,
    val preuve: String,
    val sourceIds: List<String>,
    val createdAt: Long,
    val confirmations: Int = 1,
    /** [STATUS_KEPT] or [STATUS_ARCHIVED] (replaced by a contradicting lesson, or pushed out by the cap). */
    val status: String = STATUS_KEPT,
) {
    /** The lesson as one of the agent's own cases, for the brief's retrieval (its own pool, never pushed out by a borrowed case). */
    fun asBrainCase(): BrainCase = BrainCase(id = id, title = lecon, symptom = recit, cause = "", fix = "", rule = lecon, own = true, type = TYPE_LESSON)

    companion object {
        const val KIND_REUSSITE = "reussite"
        const val KIND_ERREUR = "erreur"
        const val PROOF_TESTS = "tests"
        const val PROOF_PERSON = "personne"
        const val STATUS_KEPT = "kept"
        const val STATUS_ARCHIVED = "archived"
        /** [BrainCase.type] of a lesson in the brief. */
        const val TYPE_LESSON = "lecon"
    }
}

/** A lesson found in a chat, before [LessonStore] checks and scrubs it. */
data class LessonDraft(val kind: String, val lecon: String, val recit: String, val preuve: String, val sourceId: String)

/**
 * Finds the lessons of one chat, and only proven ones: the agent's own words in an ```outlaw-lecon``` block
 * ({"lecon","ce_qui_a_marche","ce_qui_a_rate", and optionally "probleme","cause","correction"}) are kept only when the
 * same window carries a verified fix as [VecuDetector] reads it (red→green after a change, or the owner's « ça marche »
 * after a change). A block with no proof, a proof with no block: nothing. Pure: same messages, same drafts.
 */
object LessonDetector {
    const val LANG = "outlaw-lecon"

    fun detect(messages: List<ChatMessage>): List<LessonDraft> = VecuDetector.detect(messages).mapNotNull { d ->
        val proof = messages.indexOfFirst { it.id == d.sourceId }.takeIf { it > 0 } ?: return@mapNotNull null
        val request = (proof - 1 downTo 0).firstOrNull { messages[it].fromUser && !messages[it].auto && messages[it].id != d.sourceId } ?: -1
        val window = messages.subList(request + 1, proof).filter { !it.fromUser }
        val block = window.asReversed().firstNotNullOfOrNull { block(it.text) } ?: return@mapNotNull null
        val lecon = block.lecon.trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        // The agent's own mistake: the owner reported a failure right after one of its changes, and the fix was proven.
        val erreur = request > 0 && VecuDetector.isFailure(messages[request].text) &&
            messages.subList(0, request).lastOrNull { !it.fromUser && it.verify == null }?.changes?.files?.isNotEmpty() == true
        val kind = if (erreur) Lesson.KIND_ERREUR else Lesson.KIND_REUSSITE
        val recit = (if (erreur) block.rate.ifBlank { block.marche } else block.marche.ifBlank { block.rate }).ifBlank { d.problem }
        LessonDraft(kind, lecon, recit, if (d.verifiedBy == VecuCase.VERIFY_TESTS) Lesson.PROOF_TESTS else Lesson.PROOF_PERSON, d.sourceId)
    }

    data class Block(val lecon: String, val marche: String, val rate: String)

    /** The last ```outlaw-lecon``` block of [text], or null. */
    fun block(text: String): Block? = FENCE.findAll(text).filter { it.groupValues[1] == LANG }.lastOrNull()?.let { m ->
        runCatching {
            val o = JSONObject(m.groupValues[2].trim())
            Block(
                o.optString("lecon").ifBlank { o.optString("leçon") }.ifBlank { o.optString("lesson") },
                o.optString("ce_qui_a_marche").ifBlank { o.optString("worked") },
                o.optString("ce_qui_a_rate").ifBlank { o.optString("failed") },
            )
        }.getOrNull()
    }

    private val FENCE = Regex("```" + "([a-z-]+)[ \\t]*\\n(.*?)\\n?```", RegexOption.DOT_MATCHES_ALL)
}

/**
 * Each agent's lessons on the device: filesDir/outlaw-agents/<id>/APPRIS.json, beside its VECU.json. Every field is
 * scrubbed on write AND on read (secrets, e-mails, phone numbers, IBAN-like runs, paths outside a project, URLs with a
 * query); a lesson that touches approvals is refused; nearly the same lesson is merged (confirmations + 1), the opposite
 * one replaces it; a forgotten lesson never comes back from the same proof or nearly the same words; at most [MAX_KEPT]
 * are kept. Also holds the agent's « Apprendre de mes tâches » switch and the souvenirs the owner hid. Whole-file atomic
 * writes, never throws to the caller: an unreadable file is empty (learning on).
 */
class LessonStore(private val root: File, private val clock: () -> Long = System::currentTimeMillis) {

    enum class Outcome { ADDED, MERGED, REPLACED, REFUSED }

    private data class State(
        val learning: Boolean = true,
        val lessons: List<Lesson> = emptyList(),
        val gone: List<String> = emptyList(),
        val hidden: Set<String> = emptySet(),
        /** Every proof a lesson was ever taken from (kept, merged, replaced or archived): a chat teaches its lesson once. */
        val seen: List<String> = emptyList(),
    )

    /** The kept lessons, newest first. */
    @Synchronized
    fun list(agentId: String): List<Lesson> = read(agentId).lessons.filter { it.status == Lesson.STATUS_KEPT }.sortedByDescending { it.createdAt }

    /** Lessons kept in the last [NEW_DAYS] days (« +N » on the agent's page). */
    fun learnedThisWeek(agentId: String): Int = clock().let { now -> list(agentId).count { now - it.createdAt < NEW_DAYS * DAY_MS } }

    @Synchronized
    fun learning(agentId: String): Boolean = read(agentId).learning

    @Synchronized
    fun setLearning(agentId: String, on: Boolean) { val s = read(agentId); if (s.learning != on) write(agentId, s.copy(learning = on)) }

    /** Checks [draft] and keeps it (or merges it into the lesson it repeats); never when learning is off. */
    @Synchronized
    fun propose(agentId: String, draft: LessonDraft): Outcome {
        val s = read(agentId)
        if (!s.learning) return Outcome.REFUSED
        if (draft.preuve != Lesson.PROOF_TESTS && draft.preuve != Lesson.PROOF_PERSON) return Outcome.REFUSED
        val lecon = clean(draft.lecon, LESSON_MAX)
        val recit = clean(draft.recit, STORY_MAX)
        if (APPROVAL.containsMatchIn(lecon) || APPROVAL.containsMatchIn(recit) || !hasContent(lecon)) return Outcome.REFUSED
        val source = draft.sourceId.take(80)
        if (source in s.gone || s.gone.any { it.startsWith(TEXT_TOMB) && forgotten(it.removePrefix(TEXT_TOMB), lecon) }) return Outcome.REFUSED
        // Code review MUST 1: any lesson's proof, archived included, so a replaced or capped lesson never comes back.
        if (source in s.seen || s.lessons.any { source in it.sourceIds }) return Outcome.REFUSED
        val kept = s.lessons.filter { it.status == Lesson.STATUS_KEPT }
        val seen = (s.seen + source).distinct().takeLast(SEEN_MAX)
        val now = clock()
        val twin = kept.firstOrNull { overlap(it.lecon, lecon) >= MERGE_OVERLAP }
        if (twin != null) {
            if (negative(twin.lecon) != negative(lecon)) {
                val next = s.lessons.map { if (it.id == twin.id) it.copy(status = Lesson.STATUS_ARCHIVED) else it } + newLesson(draft, lecon, recit, source, now)
                write(agentId, s.copy(lessons = capped(next), seen = seen))
                return Outcome.REPLACED
            }
            val merged = twin.copy(lecon = lecon, recit = recit.ifEmpty { twin.recit }, confirmations = twin.confirmations + 1,
                sourceIds = (twin.sourceIds + source).takeLast(SOURCES_MAX),
                kind = if (twin.kind == Lesson.KIND_ERREUR || draft.kind == Lesson.KIND_ERREUR) Lesson.KIND_ERREUR else Lesson.KIND_REUSSITE)
            write(agentId, s.copy(lessons = s.lessons.map { if (it.id == twin.id) merged else it }, seen = seen))
            return Outcome.MERGED
        }
        write(agentId, s.copy(lessons = capped(s.lessons + newLesson(draft, lecon, recit, source, now)), seen = seen))
        return Outcome.ADDED
    }

    /** Forgets [lessonId] for good: its proofs and its words are remembered so the same chat never brings it back. */
    @Synchronized
    fun forget(agentId: String, lessonId: String): Boolean {
        val s = read(agentId)
        val l = s.lessons.firstOrNull { it.id == lessonId } ?: return false
        val gone = (s.gone + l.sourceIds + (TEXT_TOMB + l.lecon)).distinct().takeLast(GONE_MAX)
        write(agentId, s.copy(lessons = s.lessons.filterNot { it.id == lessonId }, gone = gone))
        return true
    }

    @Synchronized
    fun hiddenSouvenirs(agentId: String): Set<String> = read(agentId).hidden

    /** Hides one souvenir (« <slug>/<id> ») of the agent's Cerveau from its Mémoire. */
    @Synchronized
    fun hideSouvenir(agentId: String, key: String) { val s = read(agentId); if (key !in s.hidden) write(agentId, s.copy(hidden = (s.hidden + key.take(120)))) }

    private fun newLesson(d: LessonDraft, lecon: String, recit: String, source: String, now: Long) =
        Lesson(UUID.randomUUID().toString(), if (d.kind == Lesson.KIND_ERREUR) Lesson.KIND_ERREUR else Lesson.KIND_REUSSITE, lecon, recit, d.preuve, listOf(source), now)

    /** Over [MAX_KEPT] kept: the oldest, least confirmed go to the archive (never deleted: a later twin can still merge). */
    private fun capped(all: List<Lesson>): List<Lesson> {
        val kept = all.filter { it.status == Lesson.STATUS_KEPT }
        if (kept.size <= MAX_KEPT) return all.takeLast(ALL_MAX)
        val out = kept.sortedWith(compareBy<Lesson> { it.confirmations }.thenBy { it.createdAt }).take(kept.size - MAX_KEPT).map { it.id }.toSet()
        return all.map { if (it.id in out) it.copy(status = Lesson.STATUS_ARCHIVED) else it }.takeLast(ALL_MAX)
    }

    private fun read(agentId: String): State = runCatching {
        val f = file(agentId)
        if (!f.isFile) return State()
        val o = JSONObject(f.readText())
        var dirty = false
        val lessons = o.optJSONArray("lessons").objects { l ->
            val lecon = clean(l.optString("lecon"), LESSON_MAX)
            val recit = clean(l.optString("recit"), STORY_MAX)
            if (lecon != l.optString("lecon") || recit != l.optString("recit")) dirty = true
            Lesson(
                id = l.getString("id"),
                kind = l.optString("kind").takeIf { it == Lesson.KIND_ERREUR } ?: Lesson.KIND_REUSSITE,
                lecon = lecon, recit = recit,
                preuve = l.optString("preuve").takeIf { it == Lesson.PROOF_PERSON } ?: Lesson.PROOF_TESTS,
                sourceIds = l.optJSONArray("sourceIds").strings(),
                createdAt = l.optLong("createdAt"),
                confirmations = l.optInt("confirmations", 1).coerceAtLeast(1),
                status = l.optString("status").takeIf { it == Lesson.STATUS_ARCHIVED } ?: Lesson.STATUS_KEPT,
            ).takeIf { lecon.isNotEmpty() }
        }
        val gone = o.optJSONArray("gone").strings().map { g -> if (g.startsWith(TEXT_TOMB)) TEXT_TOMB + clean(g.removePrefix(TEXT_TOMB), LESSON_MAX) else g }
        if (gone != o.optJSONArray("gone").strings()) dirty = true
        val s = State(o.optBoolean("learning", true), lessons, gone, o.optJSONArray("hiddenSouvenirs").strings().toSet(), o.optJSONArray("seen").strings())
        // A lesson saved before the scrubber learned a shape keeps it on disk no longer than this read.
        if (dirty) write(agentId, s)
        s
    }.getOrDefault(State())

    private fun write(agentId: String, s: State) {
        runCatching {
            val json = JSONObject().put("v", 1).put("learning", s.learning)
                .put("lessons", JSONArray().apply {
                    s.lessons.forEach { l ->
                        put(JSONObject().put("id", l.id).put("kind", l.kind).put("lecon", l.lecon).put("recit", l.recit).put("preuve", l.preuve)
                            .put("sourceIds", JSONArray(l.sourceIds)).put("createdAt", l.createdAt).put("confirmations", l.confirmations).put("status", l.status))
                    }
                })
                .put("gone", JSONArray(s.gone)).put("hiddenSouvenirs", JSONArray(s.hidden.toList())).put("seen", JSONArray(s.seen))
            val f = file(agentId)
            f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, f.name + "." + UUID.randomUUID() + ".tmp")
            tmp.writeText(json.toString())
            if (!tmp.renameTo(f)) { f.writeText(json.toString()); tmp.delete() }
        }
    }

    private fun file(agentId: String) = File(File(root, VecuStore.safe(agentId)), FILE)

    private inline fun <T> JSONArray?.objects(f: (JSONObject) -> T?): List<T> {
        if (this == null) return emptyList()
        val out = ArrayList<T>(length())
        for (i in 0 until length()) { val o = optJSONObject(i) ?: continue; runCatching { f(o) }.getOrNull()?.let(out::add) }
        return out
    }

    private fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).mapNotNull { optString(it).takeIf(String::isNotEmpty) }

    companion object {
        const val FILE = "APPRIS.json"
        const val MAX_KEPT = 60
        const val ALL_MAX = 200
        const val GONE_MAX = 400
        const val SOURCES_MAX = 8
        const val SEEN_MAX = 400
        const val LESSON_MAX = 190
        const val STORY_MAX = 300
        const val NEW_DAYS = 7
        const val MERGE_OVERLAP = 0.6
        private const val DAY_MS = 86_400_000L
        private const val TEXT_TOMB = "text:"

        private val EXTRA = listOf(
            Regex("[\\w.+-]+@[\\w-]+\\.[\\w.]+"),
            Regex("\\+?\\d[\\d \\-.]{8,}\\d"),
            Regex("\\b[A-Z]{2}\\d{2}(?: ?[A-Z0-9]{4}){3,7}\\b"),
            Regex("(?<![\\w.])/(?:sdcard|storage|data|root|home)/\\S+"),
            Regex("https?://\\S+\\?\\S+"),
        )
        private val APPROVAL = Regex(
            "(?i)(sans (me |lui |leur )?demander|toujours autoriser|autoris\\w* (tout|toujours)|auto-?approu?v|désactiv\\w* (les )?autorisations|" +
                "contourn\\w* (les )?autorisations|without asking|always allow|auto-?approve|skip (the )?approvals?|bypass (the )?approvals?|" +
                "approval[_ -]?policy|never ask|sans (confirmation|validation|approbation)|dangerously|bypass[_-]?permissions|full[_-]?auto|yolo)",
        )
        private val NEGATIVE = Regex("(?i)(^|[^\\p{L}])(jamais|ne pas|n[’']utilise|évite[rz]?|pas de|never|don[’']?t|avoid|do not)([^\\p{L}]|$)")
        private val FILE_NAME = Regex("\\S+\\.[A-Za-z0-9]{1,5}\\b")

        /** Scrubbed, one line, no backticks, bounded at [max] (cut on a whole character, with « … »). */
        fun clean(s: String, max: Int): String {
            var t = SecretScrub.scrub(VaultMask.maskKnown(s.replace("`", "").replace(Regex("\\s+"), " ").trim()))
            EXTRA.forEach { t = it.replace(t, VaultMask.MASK) }
            return if (t.length > max) BrainBrief.takeWhole(t, max - 1).trimEnd() + "…" else t
        }

        /** At least three real words, file names left out (« corrigé main.py » teaches nothing). */
        fun hasContent(lecon: String): Boolean = CaseSearch.tokens(FILE_NAME.replace(lecon, " ")).distinct().size >= 3

        /** Shared terms over the smaller lesson's terms. */
        fun overlap(a: String, b: String): Double {
            val x = CaseSearch.tokens(a).toSet()
            val y = CaseSearch.tokens(b).toSet()
            if (x.isEmpty() || y.isEmpty()) return 0.0
            return (x intersect y).size.toDouble() / minOf(x.size, y.size)
        }

        /** A forgotten lesson blocks a new one only when they share most of the LARGER one's terms (and at least 3). */
        fun forgotten(old: String, new: String): Boolean {
            val x = CaseSearch.tokens(old).toSet()
            val y = CaseSearch.tokens(new).toSet()
            val shared = (x intersect y).size
            return shared >= 3 && shared.toDouble() / maxOf(x.size, y.size) >= MERGE_OVERLAP
        }

        private fun negative(s: String) = NEGATIVE.containsMatchIn(s)
    }
}
