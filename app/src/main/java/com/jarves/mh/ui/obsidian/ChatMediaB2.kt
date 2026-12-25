package com.jarves.mh.ui.obsidian

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.core.content.FileProvider
import com.jarves.mh.harness.FileChangeKind
import com.jarves.mh.harness.FileDecision
import com.jarves.mh.harness.TurnChanges
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ChatAttachment
import com.jarves.mh.model.ChatMessage
import java.io.File
import java.security.MessageDigest
import java.util.Base64

/**
 * v2f (Guest 2026-10-25 08:31Z « Elle ne peut pas recevoir de vidéos et fichiers, et il y a un bug : quand je donne une
 * image à l’agent il la renvoie en fin de message, et aussi l’agent ne peut pas me donner d’image, de fichier et vidéos »):
 * media in and out of the chat, as pure rules (ChatMediaEchoTest, ChatMediaB2Test).
 *
 * Echo bug: a file the person attaches is copied to `.outlaw/attachments/<chatId>/<name>` in the project and named in the prompt
 * by its guest path (ChatSession <attached_files>); when the answer named that path back (« j’ai regardé
 * /workspace/p/attachments/c/photo.png »), [ProotBridge.mediaPathsIn] found it and [MediaStrip] showed the person's own
 * image again under the answer. The person's inputs are not the agent's output: [stripPaths] leaves them out.
 */
object ChatMediaB2 {
    // ---- in: what the person attaches ----

    /**
     * Where a chat's attachments are copied, under the project's workspace root: `.outlaw/attachments/<chatId>/`, out of
     * the person's own files and the turn's diff. Chats from before v2f keep theirs at the stored path ([LEGACY_ATTACH_DIR]).
     */
    const val ATTACH_DIR = ".outlaw/attachments"
    const val LEGACY_ATTACH_DIR = "attachments"

    /** The chat's attachment folders, relative to the workspace root: the current one first, then the pre-v2f one. */
    fun attachmentDirs(chatId: String): List<String> = listOf("$ATTACH_DIR/$chatId", "$LEGACY_ATTACH_DIR/$chatId")

    /** Videos and audio may be long recordings; everything else (documents, archives, images) stays smaller. */
    const val MAX_VIDEO_BYTES = 200L * 1024 * 1024
    const val MAX_FILE_BYTES = 50L * 1024 * 1024

    /** The size cap for one attachment of type [mimeType]. Any type is accepted; only the size is bounded. */
    fun attachmentCap(mimeType: String): Long {
        val m = mimeType.lowercase()
        return if (m.startsWith("video/") || m.startsWith("audio/")) MAX_VIDEO_BYTES else MAX_FILE_BYTES
    }

    /** One line of the prompt's <attached_files> block: name, guest path, type and size (the engine reads it from there). */
    fun promptLine(attachment: ChatAttachment, guestRoot: String): String =
        "- ${attachment.displayName}: $guestRoot/${attachment.relativePath} (${attachment.mimeType}, ${humanBytes(attachment.sizeBytes)})"

    /** Sizes for the model (English units, not the person's locale). */
    fun humanBytes(bytes: Long): String = when {
        bytes < 0 -> "unknown size"
        bytes < 1024 -> "$bytes B"
        bytes < 1024L * 1024 -> String.format(java.util.Locale.ROOT, "%.1f KB", bytes / 1024.0)
        bytes < 1024L * 1024 * 1024 -> String.format(java.util.Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024))
        else -> String.format(java.util.Locale.ROOT, "%.1f GB", bytes / (1024.0 * 1024 * 1024))
    }

    /** A camera video goes where the camera photos go (the app's FileProvider « camera » cache), copied into the project after. */
    fun createCameraVideoUri(context: Context): Uri {
        val folder = File(context.cacheDir, "camera").apply { mkdirs() }
        val file = File(folder, "video-${System.currentTimeMillis()}.mp4")
        return FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    }

    // ---- the echo ----

    /** The project-relative paths of everything the person attached in this chat (user messages only). */
    fun inputsOf(messages: List<ChatMessage>): Set<String> =
        messages.asSequence().filter { it.fromUser }.flatMap { it.attachments.asSequence() }.map { it.relativePath }.filter { it.isNotBlank() }.toSet()

    /** True when [path] (a guest path, or project-relative) is one of the person's attachments [inputs]. */
    fun isEchoedInput(path: String, inputs: Set<String>): Boolean {
        if (inputs.isEmpty()) return false
        val p = path.substringBefore('?').trim().trimEnd('/')
        return inputs.any { rel -> p == rel || p.endsWith("/$rel") }
    }

    /**
     * Same file, written as a guest path or project-relative (« /workspace/p/out/a.png » and « out/a.png »).
     * v22-chatfix: also when one side is percent-encoded (« Mon%20rendu.png », a markdown link) or carries `./`, `file://`
     * or `sandbox:` and the other does not (the workspace diff's path is always plain).
     */
    fun samePath(a: String, b: String): Boolean {
        if (a == b || a.endsWith("/$b") || b.endsWith("/$a")) return true
        val x = plainPath(a)
        val y = plainPath(b)
        return x.isNotEmpty() && y.isNotEmpty() && (x == y || x.endsWith("/$y") || y.endsWith("/$x"))
    }

    /** A path as the file system names it: no scheme, no `./`, no query, percent-escapes decoded. */
    internal fun plainPath(p: String): String {
        var s = p.trim().removePrefix("file://").removePrefix("sandbox:").removePrefix("guest:").substringBefore('?').substringBefore('#')
        if ('%' in s) s = runCatching { java.net.URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") }.getOrDefault(s)
        while (s.startsWith("./")) s = s.removePrefix("./")
        return s.trimEnd('/')
    }

    /**
     * v22-chatfix (Guest 2026-10-26 13:08Z « quand l'agent me répond avec une image ou un fichier il la renvoie encore à la
     * fin »): a turn's answer is several timeline messages — a text, a work block, more text (AgentTurnReducer) — and the
     * diff card comes last. What the person already saw is every media the answers of THIS turn showed before [index]
     * (back to the person's own message), not only the one message right above: the diff card and a later answer
     * segment leave those out instead of showing them a second time at the end.
     */
    fun shownInTurn(messages: List<ChatMessage>, index: Int, inputs: Set<String>): List<String> {
        val out = ArrayList<String>()
        var i = (index - 1).coerceAtMost(messages.size - 1)
        while (i >= 0) {
            val m = messages[i]
            if (m.fromUser || m.changes != null) break
            if (m.text.isNotBlank() && m.contextSummary == null) {
                stripPaths(m.text, emptySet(), inputs).forEach { p -> if (out.none { samePath(it, p) }) out += p }
            }
            i--
        }
        return out
    }

    /**
     * The media [MediaStrip] shows under an answer: the paths its text names, then the files the turn wrote or sent on
     * purpose ([extra]), minus what the text already shows inline ([exclude]) and minus the person's own inputs.
     */
    fun stripPaths(text: String, exclude: Set<String>, inputs: Set<String>, extra: List<String> = emptyList()): List<String> {
        val out = ArrayList<String>()
        (ProotBridge.mediaPathsIn(text) + extra).forEach { p ->
            if (p in exclude || isEchoedInput(p, inputs) || isEchoedInput(plainPath(p), inputs) || out.any { samePath(it, p) } || exclude.any { samePath(it, p) }) return@forEach
            out += p
        }
        return out
    }

    // ---- out: what the agent gives ----

    /**
     * Deliverables that are not media (no player): a file card with its size, Ouvrir / Partager / Enregistrer. An APK
     * named in prose stays out (the build card installs it, ObsidianMediaBridgeTest); one handed over with `send_file`
     * still gets its file card.
     */
    val FILE_EXTENSIONS = setOf(
        "pdf", "zip", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "ods", "odp", "rtf", "epub",
        "tar", "gz", "tgz", "7z", "rar", "csv",
    )

    /** The native tool and the CLI engines' MCP tool that hand a file over on purpose. */
    const val SEND_FILE_TOOL = "send_file"

    /** The path a `send_file` call named (any engine's spelling of the tool: send_file, mcp__outlaw-files__send_file…). */
    fun sentFilePath(tool: String?, detail: String): String? {
        val t = tool?.trim()?.lowercase() ?: return null
        if (!(t == SEND_FILE_TOOL || t.endsWith("__$SEND_FILE_TOOL") || t.endsWith(":$SEND_FILE_TOOL") || t.endsWith(" $SEND_FILE_TOOL") || t.startsWith("$SEND_FILE_TOOL:"))) return null
        val raw = SmartTool.fullPath(detail) ?: Regex("\"path\"\\s*:\\s*\"([^\"]+)\"").find(detail)?.groupValues?.get(1) ?: return null
        return cleanPath(raw)
    }

    /** 2.2 « Blender sur ce téléphone »: the native tool whose card summary is the render it saved in the project. */
    const val BLENDER_RENDER_TOOL = "blender_render_preview"

    /** The project-relative PNG a `blender_render_preview` call saved (its summary), or null. Only inside the render folder. */
    fun blenderRenderPath(tool: String?, summary: String?): String? {
        if (tool?.trim()?.lowercase() != BLENDER_RENDER_TOOL) return null
        val p = summary?.trim().orEmpty()
        val dir = com.jarves.mh.outlaw.tool.builtin.BlenderPhone.RENDER_DIR + "/"
        if (!p.startsWith(dir) || !p.endsWith(".png") || p.contains("..") || p.substringAfter(dir).contains('/')) return null
        return p
    }

    /** What a finished turn produced for the person, from its tool events: files sent on purpose, media and deliverables written. */
    fun turnOutputs(items: List<ActivityItem>): List<String> {
        val out = ArrayList<String>()
        items.forEach { item ->
            if (!item.isComplete || item.failed) return@forEach
            val sent = sentFilePath(item.tool, item.detail) ?: blenderRenderPath(item.tool, item.output ?: item.detail)
                ?: com.jarves.mh.outlaw.godot.GodotTools.outputPath(item.tool, item.output ?: item.detail)
            val path = sent ?: run {
                val kind = SmartTool.kind(item.tool, item.isCommand, item.detail)
                if (kind != SmartTool.Kind.WRITE && kind != SmartTool.Kind.EDIT) return@forEach
                SmartTool.fullPath(item.detail)?.let(::cleanPath)?.takeIf { ProotBridge.isMedia(it) != null }
            } ?: return@forEach
            if (out.none { samePath(it, path) }) out += path
        }
        return out
    }

    /** The workspace diff's new or changed media / deliverables (project-relative), not the inputs, not already shown above. */
    fun turnFiles(changes: TurnChanges, inputs: Set<String>, shownAbove: List<String>): List<String> =
        changes.files.asSequence()
            .filter { it.kind != FileChangeKind.DELETED && it.decision != FileDecision.REVERTED }
            .map { it.path.trim().trimStart('/') }
            .filter { ProotBridge.isMedia(it) != null && !isEchoedInput(it, inputs) && shownAbove.none { s -> samePath(s, it) } }
            .take(MAX_TURN_FILES)
            .toList()

    private const val MAX_TURN_FILES = 6

    /** A guest path stays a guest path; a project-relative one stays relative (MediaCard resolves both); anything else is dropped. */
    private fun cleanPath(raw: String): String? {
        val p = raw.trim()
        if (p.isEmpty()) return null
        if (p.startsWith("/") || p.startsWith("file://")) return ProotBridge.guestPathOf(p)
        val rel = p.removePrefix("./")
        return rel.takeIf { !it.contains(':') && it.split('/').none { s -> s == ".." } }
    }

    // ---- data: URIs (an image the agent writes inline) ----

    private val DATA_URI = Regex("^data:(image|video|audio)/([a-z0-9.+-]+);base64,([A-Za-z0-9+/=\\s]+)$", RegexOption.IGNORE_CASE)
    private const val MAX_DATA_URI_BYTES = 16 * 1024 * 1024

    fun dataUriMedia(src: String): ProotBridge.Media? {
        if (!src.startsWith("data:", ignoreCase = true)) return null
        val m = DATA_URI.find(src.trim()) ?: return null
        return when (m.groupValues[1].lowercase()) {
            "image" -> if (m.groupValues[2].lowercase().startsWith("svg")) null else ProotBridge.Media.IMAGE
            "video" -> ProotBridge.Media.VIDEO
            else -> ProotBridge.Media.AUDIO
        }
    }

    /** The data: URI decoded once into the app cache (named by its hash), or null (not media, not base64, too large). */
    fun dataUriFile(cacheDir: File, src: String): File? {
        if (dataUriMedia(src) == null) return null
        val m = DATA_URI.find(src.trim()) ?: return null
        val bytes = runCatching { Base64.getMimeDecoder().decode(m.groupValues[3]) }.getOrNull() ?: return null
        if (bytes.isEmpty() || bytes.size > MAX_DATA_URI_BYTES) return null
        val ext = m.groupValues[2].lowercase().substringBefore('+').let { if (it == "jpeg") "jpg" else it }.filter { it.isLetterOrDigit() }.take(5)
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }.take(24)
        val dir = File(cacheDir, "outlaw/data-uri").apply { mkdirs() }
        val f = File(dir, "inline-$hash.$ext")
        if (!f.isFile || f.length() != bytes.size.toLong()) f.writeBytes(bytes)
        return f
    }
}

/** The person's attachments in the open chat (project-relative); the chat provides it, the media strip reads it. */
val LocalChatInputMedia = staticCompositionLocalOf<Set<String>> { emptySet() }
