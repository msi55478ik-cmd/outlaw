package com.jarves.mh.ui.obsidian

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v22-dupimg (Guest « Corrige définitivement »): the duplicate image came back three times because each render path
 * kept its own rule. Every chat composable that draws a media must take what [TurnMediaRegistry] planned for it; a new
 * path that draws media on its own fails here, in CI, before it reaches a phone. Reads the sources (JVM test, app/ dir).
 *
 * critic R1 S10 / R3 S1: the scan is made on code only (comments and string literals blanked, line breaks kept), and each
 * call is pinned to the function that encloses it, so a second draw added inside an allowed file, or a call hidden behind
 * a comment, fails too.
 */
class V22MediaRegistryGuardTest {
    private val main = File("src/main/java/com/jarves/mh").let { if (it.isDirectory) it else File("app/src/main/java/com/jarves/mh") }
    private fun sources() = main.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
    private fun code(file: File) = codeOnly(file.readText())

    /** Where a media card may be drawn — "file/function" — and why each place is fed by the registry. */
    private val mediaCardCallers = mapOf(
        "ObsidianMedia.kt/MediaStrip" to "draws the planned strip",
        "ChatMediaB2Ui.kt/TurnFilesStrip" to "draws the planned card files",
        "MarkdownText.kt/ImagesBlock" to "skips the inline images the registry says were shown (LocalMarkdownSkipImages)",
        "ChatScreen.kt/WorkCards" to "the write step's preview, only when stepPreviews has it",
    )

    /**
     * In the chat's own files, every place that turns bytes into a picture or draws one — "file/function" for each pattern.
     * Anything else is a new draw path (critic R4 S-2: by call, not by how the argument happens to be spelled).
     */
    private val pictureMakers = mapOf(
        "(?<!\\.)\\bImage\\(" to setOf(
            "ChatMediaB2Ui.kt/AttachmentThumb", // the person's own attachment chip, not agent output
            "MarkdownText.kt/MarkdownThumbnail", // the inline image ImagesBlock already filtered
            "ObsidianComposerMedia.kt/AnnotationEditor", // the composer's annotation editor, before sending
            "ObsidianMedia.kt/ImageCard", "ObsidianMedia.kt/Lightbox", // the card itself and its full-screen view
            "ObsidianMediaPlayers.kt/VideoCard", // the card's poster
        ),
        "asImageBitmap\\(" to setOf("ChatMediaB2Ui.kt/videoFrame", "MarkdownText.kt/decodeThumbnail", "ObsidianComposerMedia.kt/AnnotationEditor", "ObsidianMediaPlayers.kt/read"),
        "getFrameAtTime\\(" to setOf("ChatMediaB2Ui.kt/videoFrame", "ObsidianComposerMedia.kt/extract", "ObsidianMediaPlayers.kt/read"),
        "BitmapFactory\\.decode" to setOf("MarkdownText.kt/decodeThumbnail", "ObsidianComposerMedia.kt/loadForAnnotation"),
        "\\bAsyncImage\\(" to emptySet(),
        "\\brememberAsyncImagePainter\\(" to emptySet(),
    )
    private fun chatFile(f: File) = f.parentFile?.name == "obsidian" || f.name in setOf("ChatScreen.kt", "MarkdownText.kt")

    private fun callSites(name: String, files: List<File> = sources()): Set<String> = files.flatMap { f ->
        val t = code(f)
        Regex(name).findAll(t).filterNot { m -> isDeclaration(t, m.range.first) }.map { m -> "${f.name}/${enclosingFun(t, m.range.first)}" }.toList()
    }.toSet()

    @Test fun mediaCardsAreDrawnOnlyFromPlannedPlaces() {
        assertEquals("MediaCard( is called from an unplanned place", mediaCardCallers.keys, callSites("\\bMediaCard\\("))
    }

    @Test fun picturesAreMadeOnlyInTheKnownPlaces() {
        val chat = sources().filter(::chatFile)
        pictureMakers.forEach { (pattern, allowed) ->
            assertEquals("$pattern in a chat file outside the planned places", emptySet<String>(), callSites(pattern, chat) - allowed)
        }
        // The shared decoder anywhere in the app (a new screen that re-draws chat media would start here).
        val decoders = setOf("ChatMediaB2Ui.kt/AttachmentThumb", "MarkdownText.kt/MarkdownThumbnail", "ObsidianMedia.kt/Lightbox", "ObsidianMedia.kt/MediaCard")
        assertEquals("decodeThumbnail( outside the planned places", emptySet<String>(), callSites("\\bdecodeThumbnail\\(") - decoders)
    }

    @Test fun theCardsBehindMediaCardAreOnlyReachedThroughIt() {
        // VideoCard, AudioCard, SvgCard… are internal: a direct call would draw agent media without the registry.
        val inner = callSites("\\b(?:ImageCard|VideoCard|AudioCard|SvgCard|FileMediaCard|MermaidCard|Lightbox)\\(")
        val allowed = setOf(
            "ObsidianMedia.kt/MediaCard", "ObsidianMedia.kt/ImageCard", // MediaCard picks the card; a card opens its lightbox
            "MarkdownText.kt/MarkdownText", // MermaidCard of a ```mermaid code block: a diagram written in the text, not a file
        )
        assertEquals("a card behind MediaCard is called directly", emptySet<String>(), inner - allowed)
    }

    @Test fun theOldPerPathRulesAreOnlyUsedInsideTheRegistry() {
        val allowed = setOf("TurnMediaRegistry.kt", "ChatMediaB2.kt")
        listOf("stripPaths", "turnFiles", "shownInTurn", "turnOutputs").forEach { fn ->
            val users = callSites("\\b$fn\\(").map { it.substringBefore('/') }.filter { it !in allowed }
            assertEquals("$fn( used outside the registry", emptyList<String>(), users)
        }
    }

    @Test fun theStripsTakePlannedPathsNotText() {
        val media = code(File(main, "ui/obsidian/ObsidianMedia.kt"))
        assertTrue("MediaStrip must take the registry's paths", Regex("fun MediaStrip\\(\\s*paths: List<String>").containsMatchIn(media))
        val ui = code(File(main, "ui/obsidian/ChatMediaB2Ui.kt"))
        assertTrue("TurnFilesStrip must take the registry's files", Regex("fun TurnFilesStrip\\(\\s*files: List<String>").containsMatchIn(ui))
    }

    @Test fun theChatConsultsTheRegistryOnEveryPath() {
        val chat = code(File(main, "ui/ChatScreen.kt"))
        assertTrue("one plan for the timeline", chat.contains("rememberTurnMediaPlan("))
        assertTrue("inline images already shown are skipped by the renderer, the text is left as written (critic R1 M2)",
            chat.contains("LocalMarkdownSkipImages provides") && !chat.contains("withoutImages("))
        val md = code(File(main, "ui/MarkdownText.kt"))
        assertTrue("MarkdownText reads the skip set", md.contains("LocalMarkdownSkipImages.current"))
        assertTrue("the card strip draws cardFiles", chat.contains(".cardFiles"))
        assertTrue("the answer strip draws strip", chat.contains(".strip"))
        // The step preview's MediaCard sits behind the stepPreviews check (code only, so a comment cannot satisfy it).
        val lines = chat.lines()
        lines.forEachIndexed { i, line ->
            if (Regex("\\bMediaCard\\(").containsMatchIn(line) && !line.contains("fun MediaCard(")) {
                val around = lines.subList(maxOf(0, i - 6), i + 1).joinToString("\n")
                assertTrue("ChatScreen.kt:${i + 1} draws a MediaCard without the registry's stepPreviews", around.contains("stepPreviews"))
            }
        }
    }

    /** The scanner itself: a call in a comment or a string is not a call; a call is pinned to the right function. */
    @Test fun theScannerReadsCodeNotCommentsOrStrings() {
        val src = """
            |// MediaCard(a) in a line comment
            |/* MediaCard(b)
            | * in a block comment */
            |fun Allowed() { MediaCard(x) }
            |val s = "MediaCard(c) in a string"
            |val raw = ${"\"\"\""}MediaCard(d)${"\"\"\""}
            |val q = '"'; val e = '\''; val u = '\u0022'; fun Quoted() { MediaCard(z) }
            |fun Sneaky(): Unit {
            |    val y = 1
            |    MediaCard(y)
            |}
        """.trimMargin()
        val t = codeOnly(src)
        assertEquals("line breaks are kept", src.lines().size, t.lines().size)
        val found = Regex("\\bMediaCard\\(").findAll(t).map { enclosingFun(t, it.range.first) }.toList()
        assertEquals(listOf("Allowed", "Quoted", "Sneaky"), found)
    }

    companion object {
        private val FUN = Regex("\\bfun\\s+(?:<[^>]*>\\s*)?(?:[\\w.]+\\.)?(\\w+)\\s*\\(")

        /** Comments and string literals become spaces (line breaks kept), so positions and line numbers still match. */
        fun codeOnly(text: String): String {
            val out = StringBuilder(text.length)
            var i = 0
            fun blank(until: Int) { while (i < until && i < text.length) { out.append(if (text[i] == '\n') '\n' else ' '); i++ } }
            while (i < text.length) {
                when {
                    text.startsWith("/*", i) -> blank(text.indexOf("*/", i + 2).let { if (it < 0) text.length else it + 2 })
                    text.startsWith("//", i) -> blank(text.indexOf('\n', i).let { if (it < 0) text.length else it })
                    text.startsWith("\"\"\"", i) -> blank(text.indexOf("\"\"\"", i + 3).let { if (it < 0) text.length else it + 3 })
                    text[i] == '\'' && charLiteralEnd(text, i) > 0 -> blank(charLiteralEnd(text, i))
                    text[i] == '"' -> {
                        var j = i + 1
                        while (j < text.length && text[j] != '"' && text[j] != '\n') j += if (text[j] == '\\') 2 else 1
                        blank(minOf(text.length, j + 1))
                    }
                    else -> { out.append(text[i]); i++ }
                }
            }
            return out.toString()
        }

        /** The end of a char literal starting at [at] ('x', '\\'', '\\u0022'), or -1 when it is not one. */
        private fun charLiteralEnd(text: String, at: Int): Int {
            if (at + 2 >= text.length) return -1
            if (text[at + 1] != '\\') return if (text[at + 1] != '\n' && text[at + 2] == '\'') at + 3 else -1
            val close = if (text[at + 2] == 'u') at + 7 else at + 3
            return if (close < text.length && text[close] == '\'') close + 1 else -1
        }

        fun isDeclaration(code: String, at: Int) = Regex("(?:fun|class)\\s+(?:[\\w.]+\\.)?$").containsMatchIn(code.substring(maxOf(0, at - 40), at))

        /** The nearest function declared before [at] (Compose code here has no nested named functions around draws). */
        fun enclosingFun(code: String, at: Int): String = FUN.findAll(code.substring(0, at)).lastOrNull()?.groupValues?.get(1) ?: "<top>"
    }
}
