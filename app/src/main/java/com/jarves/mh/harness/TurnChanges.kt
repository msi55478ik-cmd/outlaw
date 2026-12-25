package com.jarves.mh.harness

import com.jarves.mh.model.DiffLine
import com.jarves.mh.model.DiffLineType
import org.json.JSONArray
import org.json.JSONObject

/**
 * How agy may act on the project (critique B2), chosen per project in the model sheet:
 * - [PLAN]: `--mode plan`, read-only, proposes a plan first.
 * - [REVIEW] ("Valider"): `--mode accept-edits`; the turn's file changes then wait for Garder/Annuler.
 * - [AUTO]: permissions skipped; changes are kept at once and shown with Undo.
 */
enum class AgyMode(val key: String) {
    PLAN("plan"),
    REVIEW("review"),
    AUTO("auto");

    val isPlan: Boolean get() = this == PLAN

    companion object {
        fun fromKey(key: String?): AgyMode? = entries.firstOrNull { it.key == key }
    }
}

enum class FileChangeKind { ADDED, MODIFIED, DELETED }

/** What the person decided for one file of a turn. PENDING exists only in [AgyMode.REVIEW]. */
enum class FileDecision { PENDING, KEPT, REVERTED }

/** One file a turn changed: hashes point into the turn checkpoints (before = pre-turn, after = post-turn). */
data class TurnFileChange(
    val path: String,
    val kind: FileChangeKind,
    val additions: Int,
    val deletions: Int,
    val beforeSha: String?,
    val afterSha: String?,
    val binary: Boolean = false,
    val decision: FileDecision = FileDecision.KEPT,
)

/** The files one turn changed, between its pre-turn and post-turn checkpoints. */
data class TurnChanges(
    val beforeCheckpointId: String,
    val afterCheckpointId: String,
    val mode: AgyMode,
    val files: List<TurnFileChange>,
    /** N-M4: files that were still waiting (Valider) and got kept because the next message was sent. */
    val keptOnSend: Int = 0,
) {
    val pending: Boolean get() = files.any { it.decision == FileDecision.PENDING }
    val additions: Int get() = files.sumOf { it.additions }
    val deletions: Int get() = files.sumOf { it.deletions }

    /** The next message was sent while files waited: they are kept, and the card says so (never silently). */
    fun keptBySending(): TurnChanges {
        val waiting = files.count { it.decision == FileDecision.PENDING }
        if (waiting == 0) return this
        return withDecision(null, FileDecision.KEPT, setOf(FileDecision.PENDING)).copy(keptOnSend = waiting)
    }

    fun withDecision(path: String?, decision: FileDecision, onlyFrom: Set<FileDecision>? = null): TurnChanges =
        copy(files = files.map {
            if ((path == null || it.path == path) && (onlyFrom == null || it.decision in onlyFrom)) it.copy(decision = decision) else it
        })

    fun toJson(): JSONObject = JSONObject()
        .put("before", beforeCheckpointId)
        .put("after", afterCheckpointId)
        .put("mode", mode.key)
        .put("keptOnSend", keptOnSend)
        .put("files", JSONArray().apply {
            files.forEach { f ->
                put(JSONObject().put("path", f.path).put("kind", f.kind.name).put("add", f.additions).put("del", f.deletions)
                    .put("b", f.beforeSha ?: "").put("a", f.afterSha ?: "").put("bin", f.binary).put("d", f.decision.name))
            }
        })

    companion object {
        fun fromJson(o: JSONObject): TurnChanges? = runCatching {
            val array = o.getJSONArray("files")
            TurnChanges(
                beforeCheckpointId = o.getString("before"),
                afterCheckpointId = o.getString("after"),
                mode = AgyMode.fromKey(o.optString("mode")) ?: AgyMode.AUTO,
                keptOnSend = o.optInt("keptOnSend"),
                files = (0 until array.length()).map { i ->
                    val f = array.getJSONObject(i)
                    TurnFileChange(
                        path = f.getString("path"),
                        kind = FileChangeKind.valueOf(f.getString("kind")),
                        additions = f.optInt("add"),
                        deletions = f.optInt("del"),
                        beforeSha = f.optString("b").takeIf(String::isNotEmpty),
                        afterSha = f.optString("a").takeIf(String::isNotEmpty),
                        binary = f.optBoolean("bin"),
                        decision = runCatching { FileDecision.valueOf(f.optString("d")) }.getOrDefault(FileDecision.KEPT),
                    )
                },
            )
        }.getOrNull()
    }
}

/**
 * Turn diffs (critique B2): which files a turn changed, with +N/−M counts, and a readable
 * unified diff for one file. Pure: bytes come from a reader, so it is unit-tested on the JVM.
 */
object TurnDiff {
    /** Files above this many lines get counts from a cheap estimate and no inline diff. */
    const val MAX_LINES = 20_000
    /** Myers search bound: past this many edits a file is shown as replaced as a whole. */
    private const val MAX_EDITS = 1_500
    const val CONTEXT = 3

    /**
     * The files that differ between two checkpoint manifests (path -> content sha).
     * [read] returns a stored body by sha (null when missing, e.g. pruned).
     */
    fun compute(
        before: Map<String, String>,
        after: Map<String, String>,
        read: (String) -> ByteArray?,
        decision: FileDecision,
    ): List<TurnFileChange> {
        val paths = (before.keys + after.keys).toSortedSet()
        return paths.mapNotNull { path ->
            val b = before[path]
            val a = after[path]
            if (b == a) return@mapNotNull null
            val kind = when {
                b == null -> FileChangeKind.ADDED
                a == null -> FileChangeKind.DELETED
                else -> FileChangeKind.MODIFIED
            }
            val beforeBytes = b?.let(read) ?: ByteArray(0)
            val afterBytes = a?.let(read) ?: ByteArray(0)
            val binary = isBinary(beforeBytes) || isBinary(afterBytes)
            val (add, del) = if (binary) 0 to 0 else counts(lines(beforeBytes), lines(afterBytes))
            TurnFileChange(path, kind, add, del, b, a, binary, decision)
        }
    }

    fun isBinary(bytes: ByteArray): Boolean = bytes.take(8_000).any { it == 0.toByte() }

    fun lines(bytes: ByteArray): List<String> {
        if (bytes.isEmpty()) return emptyList()
        val all = bytes.decodeToString().split('\n').map { it.removeSuffix("\r") }
        return if (all.last().isEmpty()) all.dropLast(1) else all
    }

    /** (+additions, -deletions) between two line lists. */
    fun counts(before: List<String>, after: List<String>): Pair<Int, Int> {
        val ops = edits(before, after)
        return ops.count { it.type == DiffLineType.ADDITION } to ops.count { it.type == DiffLineType.DELETION }
    }

    /**
     * Unified diff lines for one file: hunks of changes with [context] unchanged lines around them,
     * each hunk opened by an INFO "@@ -a,b +c,d @@" line. Empty when the contents are equal.
     */
    fun unified(before: List<String>, after: List<String>, context: Int = CONTEXT): List<DiffLine> {
        val all = edits(before, after)
        val changed = all.indices.filter { all[it].type != DiffLineType.CONTEXT }
        if (changed.isEmpty()) return emptyList()
        // Group changes whose context windows touch into one hunk.
        val hunks = mutableListOf<IntRange>()
        var start = maxOf(0, changed.first() - context)
        var end = minOf(all.lastIndex, changed.first() + context)
        for (i in changed.drop(1)) {
            if (i - context <= end + 1) {
                end = minOf(all.lastIndex, i + context)
            } else {
                hunks += start..end
                start = maxOf(0, i - context)
                end = minOf(all.lastIndex, i + context)
            }
        }
        hunks += start..end
        val out = mutableListOf<DiffLine>()
        for (range in hunks) {
            val slice = all.subList(range.first, range.last + 1)
            val oldStart = slice.firstNotNullOfOrNull { it.oldLine } ?: ((all.take(range.first).lastOrNull { it.oldLine != null }?.oldLine) ?: 0)
            val newStart = slice.firstNotNullOfOrNull { it.newLine } ?: ((all.take(range.first).lastOrNull { it.newLine != null }?.newLine) ?: 0)
            val oldCount = slice.count { it.oldLine != null }
            val newCount = slice.count { it.newLine != null }
            out += DiffLine(DiffLineType.INFO, "@@ -$oldStart,$oldCount +$newStart,$newCount @@")
            out += slice
        }
        return out
    }

    /**
     * Every line of both versions as context/addition/deletion, in order (Myers O(ND), with the
     * common prefix and suffix trimmed first). Past [MAX_EDITS] the middle counts as replaced whole.
     */
    fun edits(before: List<String>, after: List<String>): List<DiffLine> {
        var prefix = 0
        while (prefix < before.size && prefix < after.size && before[prefix] == after[prefix]) prefix++
        var suffix = 0
        while (suffix < before.size - prefix && suffix < after.size - prefix &&
            before[before.size - 1 - suffix] == after[after.size - 1 - suffix]
        ) suffix++
        val a = before.subList(prefix, before.size - suffix)
        val b = after.subList(prefix, after.size - suffix)
        val out = ArrayList<DiffLine>(before.size + b.size)
        for (i in 0 until prefix) out += DiffLine(DiffLineType.CONTEXT, before[i], i + 1, i + 1)
        val middle = if (a.size > MAX_LINES || b.size > MAX_LINES) null else myers(a, b)
        if (middle == null) {
            a.forEachIndexed { i, line -> out += DiffLine(DiffLineType.DELETION, line, prefix + i + 1, null) }
            b.forEachIndexed { i, line -> out += DiffLine(DiffLineType.ADDITION, line, null, prefix + i + 1) }
        } else {
            middle.forEach { op ->
                out += op.copy(oldLine = op.oldLine?.plus(prefix), newLine = op.newLine?.plus(prefix))
            }
        }
        for (k in 0 until suffix) {
            val oi = before.size - suffix + k
            val ni = after.size - suffix + k
            out += DiffLine(DiffLineType.CONTEXT, before[oi], oi + 1, ni + 1)
        }
        return out
    }

    /** Myers' greedy diff; returns null when more than [MAX_EDITS] edits would be needed. */
    private fun myers(a: List<String>, b: List<String>): List<DiffLine>? {
        val n = a.size
        val m = b.size
        val max = minOf(n + m, MAX_EDITS)
        val offset = max + 1
        val v = IntArray(2 * max + 3)
        // Frontier before step d, only its live window k in [-d-1, d+1] (keeps memory O(D²) small).
        val trace = ArrayList<IntArray>()
        var found = -1
        for (d in 0..max) {
            trace += v.copyOfRange(offset - d - 1, offset + d + 2)
            var k = -d
            while (k <= d) {
                var x = if (k == -d || (k != d && v[offset + k - 1] < v[offset + k + 1])) v[offset + k + 1] else v[offset + k - 1] + 1
                var y = x - k
                while (x < n && y < m && a[x] == b[y]) { x++; y++ }
                v[offset + k] = x
                if (x >= n && y >= m) { found = d; break }
                k += 2
            }
            if (found >= 0) break
        }
        if (found < 0) return null
        // Backtrack through the saved frontiers.
        val ops = ArrayList<DiffLine>(n + m)
        var x = n
        var y = m
        for (d in found downTo 1) {
            val saved = trace[d]
            fun at(k: Int) = saved[k + d + 1]
            val k = x - y
            val prevK = if (k == -d || (k != d && at(k - 1) < at(k + 1))) k + 1 else k - 1
            val prevX = at(prevK)
            val prevY = prevX - prevK
            while (x > prevX && y > prevY) { x--; y--; ops += DiffLine(DiffLineType.CONTEXT, a[x], x + 1, y + 1) }
            if (x == prevX) { y--; ops += DiffLine(DiffLineType.ADDITION, b[y], null, y + 1) } else { x--; ops += DiffLine(DiffLineType.DELETION, a[x], x + 1, null) }
        }
        while (x > 0 && y > 0) { x--; y--; ops += DiffLine(DiffLineType.CONTEXT, a[x], x + 1, y + 1) }
        ops.reverse()
        return ops
    }
}
