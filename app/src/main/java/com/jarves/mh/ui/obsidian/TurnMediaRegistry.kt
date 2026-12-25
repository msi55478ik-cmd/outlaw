package com.jarves.mh.ui.obsidian

import com.jarves.mh.harness.forPerson
import com.jarves.mh.model.ChatMessage
import java.io.File
import java.security.MessageDigest

/**
 * v22-dupimg (Guest 2026-10-26 10:34, beta 2, Antigravity « Génère l'image d'un chien »: the same dog three times — the
 * generated file `brain/…/chien_1793035860458.jpg`, its copy `/workspace/p/chien.jpg` named in the next sentence, and the
 * diff card's `chien.jpg` again — then « Corrige définitivement »).
 *
 * ONE registry per turn decides every media the chat draws, in the order the person reads it, keyed by the file's CONTENT
 * (SHA-256 of its bytes), not by its name: a copy under another name is the same image. Every render path asks it:
 *  1. [Source.MARKDOWN_INLINE] — `![…](…)` drawn inside the answer's text (MarkdownText);
 *  2. [Source.TEXT_REFERENCE] — a bare path or link the answer names (the strip under the answer), this is also where a
 *     copy saved into the workspace (« enregistrée dans votre espace de travail : chien.jpg ») and a closing summary land;
 *  3. [Source.TOOL_OUTPUT] — a file a step wrote or handed over on purpose (send_file), shown under that answer;
 *  4. [Source.CHANGES_CARD] — the media of the turn's diff card (workspace diff);
 *  5. [Source.STEP_PREVIEW] — the preview inside a finished write step's card (the work details, folded by default): it
 *     comes last, so it never takes the image away from the answer the person actually sees.
 * The first path to draw a content owns it for the turn; every later one leaves it out. When a file cannot be read its
 * key is unknown and the old name rule ([ChatMediaB2.samePath]) decides instead; two readable files with different bytes
 * are never merged, even with the same name. The next turn starts a new registry (a re-made image shows again).
 * Engines do not matter: Antigravity, Claude, Codex and the native engine all land in the same [ChatMessage] timeline.
 * V22MediaRegistryGuardTest fails the build when a chat composable draws a media without this plan.
 */
object TurnMediaRegistry {
    enum class Source { MARKDOWN_INLINE, TEXT_REFERENCE, TOOL_OUTPUT, CHANGES_CARD, STEP_PREVIEW }

    /** What one timeline message draws. */
    data class MessageMedia(
        /** Under the answer, in order: the paths its text names, then the files its steps wrote or sent ([stripFiles]). */
        val strip: List<String> = emptyList(),
        /** Of [strip], the ones a step produced on purpose (shown as a file card even without a media extension). */
        val stripFiles: Set<String> = emptySet(),
        /**
         * The answer's inline images MarkdownText skips, by their ordinal among ALL the images of the text's image-only
         * lines in reading order ([inlineImages]): their content was drawn earlier in the turn, or earlier in this same
         * answer. The text itself is left as written (critic R1 M2).
         */
        val skipInline: Set<Int> = emptySet(),
        /** Under the diff card: the turn's new media the turn did not already show. */
        val cardFiles: List<String> = emptyList(),
        /** Finished write steps whose media preview may show in the work details (paths as the step names them). */
        val stepPreviews: Set<String> = emptySet(),
    )

    /**
     * The timeline's decisions, compared by value (critic R1 S5): a recomputed plan with the same decisions is EQUAL, so
     * the chat's composition local does not invalidate the timeline for nothing. [keys] are the content keys this plan
     * read (path → key, null = unreadable); the next first frame reuses them without touching the disk ([quickKeys]).
     * They are NOT part of equality (critic R2 S-C): the full plan that lands after the quick one with the same
     * decisions changes nothing on screen.
     */
    class Plan(
        private val byMessage: Map<String, MessageMedia>,
        private val steps: Map<String, Boolean> = emptyMap(),
        val keys: Map<String, String?> = emptyMap(),
    ) {
        operator fun get(messageId: String): MessageMedia = byMessage[messageId] ?: EMPTY

        /** Whether the step [itemId]'s media preview may show; null for a step the plan never saw (the live turn's). */
        fun stepPreview(itemId: String): Boolean? = steps[itemId]

        override fun equals(other: Any?): Boolean = other is Plan && byMessage == other.byMessage && steps == other.steps
        override fun hashCode(): Int = 31 * byMessage.hashCode() + steps.hashCode()
        override fun toString(): String = "Plan(byMessage=$byMessage, steps=$steps)"
    }

    /**
     * The first frame's keys (critic R1 S4): the last full plan's [Plan.keys], else [PENDING] — no file, bridge or
     * canonical-path access and no hashing on the main thread. A pending inline image draws (it is the one the streaming
     * bubble already showed, by the name rule); a pending strip, card or step preview waits for the full plan.
     */
    fun quickKeys(known: Map<String, String?>): (String) -> String? = { p -> if (known.containsKey(p)) known[p] else PENDING }

    private val EMPTY = MessageMedia()

    /** A plan that draws nothing (a screen with no chat timeline). */
    val EMPTY_PLAN = Plan(emptyMap())
    const val MAX_PER_MESSAGE = 6
    const val MAX_CARD_FILES = 6

    /**
     * Every image MarkdownText draws inline for [text], in reading order: the renderer's own parser ([parseMarkdown]),
     * so only image-only lines count (an image in the middle of a sentence or in a code block stays text, and the strip
     * may show it), with every form it accepts (`<path>`, a "title"). The index in this list is what
     * [MessageMedia.skipInline] names; web images are in it too (MarkdownText numbers them the same way) but are never
     * planned — only [ProotBridge.isChatMedia] sources are drawn large.
     */
    fun inlineImages(text: String): List<String> =
        com.jarves.mh.ui.parseMarkdown(text).filterIsInstance<com.jarves.mh.ui.MarkdownBlock.Images>().flatMap { b -> b.images.map { it.src } }

    /** One message's last parse: id → (text, its [inlineImages]); bounded, shared by the main thread and the planner. */
    private val inlineMemo = object : LinkedHashMap<String, Pair<String, List<String>>>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<String, List<String>>>?): Boolean = size > 512
    }

    /**
     * [inlineImages] of a committed message, parsed once per (id, text) (critic R2 S-C): a timeline re-plan after each
     * commit re-parses only the messages whose text changed, not the whole chat.
     */
    fun inlineImages(messageId: String, text: String): List<String> {
        synchronized(inlineMemo) { inlineMemo[messageId]?.takeIf { it.first == text }?.let { return it.second } }
        val images = inlineImages(text)
        synchronized(inlineMemo) { inlineMemo[messageId] = text to images }
        return images
    }

    /** The media a streaming answer already shows or names (its inline images and the paths in its text), by name. */
    fun mediaNamedIn(text: String): List<String> =
        if (text.isBlank()) emptyList() else (inlineImages(text).filter { ProotBridge.isChatMedia(it) }.map { ProotBridge.guestPathOf(it) ?: it } + ProotBridge.mediaPathsIn(text)).distinct()

    /**
     * Where a streaming [text]'s completed lines end (critic R2 S-D): the live answer is re-read for media only when this
     * moves, i.e. once per finished line, never per token; the line still being typed waits for its newline — unless it
     * is already a whole image line (`![…](…)`, closing parenthesis included): an answer that ends on its image counts it
     * at once, so the live write step does not preview the same file meanwhile (critic R3 N2).
     */
    fun completedEnd(text: String): Int {
        val newline = text.lastIndexOf('\n')
        // Only a line whose last visible character closes a parenthesis can be a whole image: no copy, no regex otherwise
        // (a long line being typed costs O(1) per token, critic R4 N-1).
        if (text.lastOrNull { !it.isWhitespace() } != ')') return newline.coerceAtLeast(0)
        val typing = text.substring(newline + 1)
        return if (typing.isNotBlank() && COMPLETE_IMAGE_LINE.matches(typing)) text.length else newline.coerceAtLeast(0)
    }

    private val COMPLETE_IMAGE_LINE = Regex("""\s*!\[[^\]\n]*]\((?:<[^>\n]*>|[^)\s]+)(?:\s+"[^"\n]*")?\)\s*""")

    /** Whether a live step's preview [path] is not among [named] (the live answer's media, [mediaNamedIn]). */
    fun notNamed(path: String, named: List<String>): Boolean = named.none { ChatMediaB2.samePath(it, path) || ChatMediaB2.samePath(path, it) }

    /** The media path a finished write/edit step previews in its card, or null (the rule ChatScreen's work cards use). */
    fun stepPreviewPath(item: com.jarves.mh.model.ActivityItem): String? {
        if (item.failed) return null
        val kind = SmartTool.kind(item.tool, item.isCommand, item.detail)
        if (kind != SmartTool.Kind.WRITE && kind != SmartTool.Kind.EDIT) return null
        return SmartTool.fullPath(item.detail)?.let { ProotBridge.guestPathOf(it) }?.takeIf { ProotBridge.isMedia(it) != null }
    }

    /**
     * The whole timeline's plan. [contentKey] names a path's content (null when it cannot be read: the name rule then
     * decides); [inputs] are the person's own attachments, never drawn as the agent's media.
     */
    fun plan(messages: List<ChatMessage>, inputs: Set<String>, contentKey: (String) -> String?): Plan {
        val out = HashMap<String, MessageMedia>()
        val steps = HashMap<String, Boolean>()
        val keys = LinkedHashMap<String, String?>()
        var start = 0
        while (start < messages.size) {
            var end = start + 1
            while (end < messages.size && !messages[end].fromUser) end++
            planTurn(messages, start, end, inputs, contentKey, out, steps, keys)
            start = end
        }
        return Plan(out, steps, keys)
    }

    /** One turn's registry; [memo] is the plan's key table, shared across turns (a path is read once per plan). */
    private class Seen(private val key: (String) -> String?, private val memo: MutableMap<String, String?>) {
        private val entries = ArrayList<Pair<String, String?>>()
        private fun keyOf(p: String): String? = if (memo.containsKey(p)) memo[p] else runCatching { key(p) }.getOrNull().also { memo[p] = it }
        private fun known(p: String): String? = keyOf(p)?.takeUnless { it == PENDING }

        /**
         * True (and remembered) when [path]'s content was not drawn yet this turn. A key still being read ([PENDING],
         * first frame only) draws an [inline] image by the name rule (critic R1 S2: the image the stream showed stays)
         * and makes everything else wait.
         */
        fun claim(path: String, inline: Boolean = false): Boolean {
            if (keyOf(path) == PENDING && !inline) return false
            if (isShown(path)) return false
            entries += path to known(path)
            return true
        }

        fun isShown(path: String): Boolean {
            val k = known(path)
            return entries.any { (p, ek) -> if (k != null && ek != null) k == ek else ChatMediaB2.samePath(p, path) }
        }

        /** The person's own file: its content counts as shown (an agent copy of it under another name is still an echo). */
        fun own(path: String) {
            entries += path to known(path)
        }
    }

    private fun planTurn(
        messages: List<ChatMessage>, start: Int, end: Int, inputs: Set<String>, contentKey: (String) -> String?,
        out: MutableMap<String, MessageMedia>, steps: MutableMap<String, Boolean>, keys: MutableMap<String, String?>,
    ) {
        val seen = Seen(contentKey, keys)
        val first = messages[start]
        if (first.fromUser) first.attachments.forEach { a -> if (a.relativePath.isNotBlank()) seen.own(a.relativePath) }
        val notTheAgents = notTheAgentsMedia(messages, start, end)
        // Pass 1: what the person reads, top to bottom.
        for (i in start until end) {
            val m = messages[i]
            if (m.fromUser || m.contextSummary != null || m.verify != null || m.welcome) continue
            val changes = m.changes
            if (changes != null) {
                val files = ChatMediaB2.turnFiles(changes.forPerson(), inputs, emptyList())
                    .filter { seen.claim(it) }.take(MAX_CARD_FILES)
                if (files.isNotEmpty()) out[m.id] = (out[m.id] ?: EMPTY).copy(cardFiles = files)
                continue
            }
            if (m.text.isBlank()) continue
            val inline = inlineImages(m.id, m.text)
            val skip = LinkedHashSet<Int>()
            val drawnHere = HashSet<String>()
            inline.forEachIndexed { i, src ->
                if (!ProotBridge.isChatMedia(src)) return@forEachIndexed
                val p = ProotBridge.guestPathOf(src) ?: src
                // critic R1 S1: the same src written twice in one answer draws the first one, not none.
                val draw = p !in drawnHere && !ChatMediaB2.isEchoedInput(p, inputs) && !notTheAgents(p) && seen.claim(p, inline = true)
                if (draw) drawnHere += p else skip += i
            }
            if (m.planMode) {
                // critic R1 S8: a plan's card draws its inline images, never a strip; it claims nothing else.
                if (skip.isNotEmpty()) out[m.id] = (out[m.id] ?: EMPTY).copy(skipInline = skip)
                continue
            }
            val outputs = ChatMediaB2.turnOutputs(m.workItems)
            val strip = ArrayList<String>()
            candidates(m.text, inline.toSet(), inputs, outputs).forEach { p ->
                if (strip.size < MAX_PER_MESSAGE && !notTheAgents(p) && seen.claim(p)) strip += p
            }
            if (strip.isNotEmpty() || skip.isNotEmpty()) {
                out[m.id] = (out[m.id] ?: EMPTY).copy(strip = strip, stripFiles = strip.filterTo(HashSet()) { it in outputs }, skipInline = skip)
            }
        }
        // Pass 2: the work details' previews, only for what the answers did not show.
        for (i in start until end) {
            val m = messages[i]
            if (m.fromUser || m.workItems.isEmpty()) continue
            val previews = LinkedHashSet<String>()
            m.workItems.forEach { item ->
                val p = stepPreviewPath(item) ?: return@forEach
                val show = !ChatMediaB2.isEchoedInput(p, inputs) && seen.claim(p)
                steps[item.id] = show
                if (show) previews += p
            }
            if (previews.isNotEmpty()) out[m.id] = (out[m.id] ?: EMPTY).copy(stepPreviews = previews)
        }
    }

    /**
     * Outlaw 0.1.1 D (Guest 2026-10-31: the agent read his screenshots and the chat drew them as if it had sent them):
     * media the agent only READ this turn (read_file / view_file…, never written, edited or sent by a step of the turn)
     * and the person's own attachments (`.outlaw/attachments/`) are not the agent's media — named in its text or not.
     */
    private fun notTheAgentsMedia(messages: List<ChatMessage>, start: Int, end: Int): (String) -> Boolean {
        val read = ArrayList<String>()
        val made = ArrayList<String>()
        for (i in start until end) {
            val m = messages[i]
            if (m.fromUser) continue
            made += ChatMediaB2.turnOutputs(m.workItems)
            m.workItems.forEach { item ->
                val path = SmartTool.fullPath(item.detail) ?: return@forEach
                when (SmartTool.kind(item.tool, item.isCommand, item.detail)) {
                    SmartTool.Kind.READ -> read += path
                    SmartTool.Kind.WRITE, SmartTool.Kind.EDIT -> made += path
                    else -> Unit
                }
            }
        }
        fun same(a: String, b: String) = ChatMediaB2.samePath(a, b) || ChatMediaB2.samePath(b, a)
        val onlyRead = read.filter { r -> made.none { same(it, r) } }
        return { p -> isAttachment(p) || onlyRead.any { same(it, p) } }
    }

    private fun isAttachment(path: String): Boolean {
        val p = ChatMediaB2.plainPath(path).replace('\\', '/')
        return p.startsWith(ChatMediaB2.ATTACH_DIR + "/") || p.contains("/" + ChatMediaB2.ATTACH_DIR + "/")
    }

    /**
     * What an answer's strip may draw, in order: the paths its text names, then its steps' outputs — minus its own
     * image-only-line images ([inlineImages], MarkdownText draws those) and the person's inputs. Exact paths only: deciding that two names are
     * the same picture is [Seen]'s job, by content (the old suffix rule merged `chat.jpg` with `brain/…/chat.jpg`).
     */
    private fun candidates(text: String, inline: Set<String>, inputs: Set<String>, outputs: List<String>): List<String> {
        fun norm(p: String) = ProotBridge.guestPathOf(p) ?: ChatMediaB2.plainPath(p)
        val inlineNames = inline.mapTo(HashSet()) { norm(it) }
        val seenNames = HashSet<String>()
        // 0.2.2 B3: the local pictures of the answer's « images » widget are the answer's media too — planned here like
        // the rest (never the person's own, never twice), drawn by the strip, never decoded inside the widget.
        val widget = com.jarves.mh.outlaw.smartui.SmartUi.localImagesIn(text).filter { ProotBridge.isMedia(it) != null }
        return (ProotBridge.mediaPathsIn(text) + widget + outputs).filter { p ->
            val n = norm(p)
            n !in inlineNames && !ChatMediaB2.isEchoedInput(p, inputs) && !ChatMediaB2.isEchoedInput(n, inputs) && seenNames.add(n)
        }
    }

    // ---- content keys ----

    /** Files above this are keyed by size + their first and last MiB (a video is not read whole to compare it). */
    private const val FULL_HASH_BYTES = 64L * 1024 * 1024
    private const val SAMPLE_BYTES = 1024 * 1024
    private val cache = object : LinkedHashMap<String, String>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > 1024
    }

    /**
     * The content key of a path the chat draws: a guest path through [bridge] (PRoot → host file), a project-relative
     * path inside [projectRoot], a `data:` image by its own bytes. Null when nothing readable is there.
     */
    fun fileKeys(bridge: ((String) -> File?)?, projectRoot: File?): (String) -> String? = { path -> contentKey(path, bridge, projectRoot) }

    private fun contentKey(path: String, bridge: ((String) -> File?)?, projectRoot: File?): String? {
        if (path.startsWith("data:", ignoreCase = true)) return "data:" + sha(path.substringAfter(',').trim().toByteArray())
        val plain = ChatMediaB2.plainPath(path)
        val file = when {
            plain.startsWith("/") -> bridge?.invoke(path) ?: bridge?.invoke(plain)
            else -> ProotBridge.resolveRelative(projectRoot, plain)
        } ?: return null
        return fileKey(file)
    }

    /** A key not read yet: the first frame, before the full plan ([quickKeys]). */
    const val PENDING = "pending"

    /** SHA-256 of [file]'s bytes (sampled past [FULL_HASH_BYTES]), cached by path, size and modification time. */
    fun fileKey(file: File): String? {
        if (!file.isFile) return null
        val len = file.length()
        if (len <= 0L) return null
        val id = "${file.absolutePath}|$len|${file.lastModified()}"
        synchronized(cache) { cache[id] }?.let { return it }
        val key = runCatching {
            val md = MessageDigest.getInstance("SHA-256")
            if (len <= FULL_HASH_BYTES) {
                file.inputStream().use { input ->
                    val buf = ByteArray(64 * 1024)
                    while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
                }
            } else {
                md.update(len.toString().toByteArray())
                java.io.RandomAccessFile(file, "r").use { raf ->
                    val buf = ByteArray(SAMPLE_BYTES)
                    raf.readFully(buf); md.update(buf)
                    raf.seek(len - SAMPLE_BYTES); raf.readFully(buf); md.update(buf)
                }
            }
            "sha256:" + md.digest().joinToString("") { "%02x".format(it) }
        }.getOrNull() ?: return null
        synchronized(cache) { cache[id] = key }
        return key
    }

    private fun sha(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
