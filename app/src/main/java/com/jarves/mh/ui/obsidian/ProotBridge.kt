package com.jarves.mh.ui.obsidian

import android.content.Context
import com.jarves.mh.runtime.GuestPaths
import java.io.File

/**
 * OBSIDIAN « PRoot → Host media bridge » (spec v2.0.0 bug fix 3, AUDIT v3 §2.3): a path the agent writes or names
 * inside Linux (/workspace/…, /root/…, /tmp/…, the agy brain dir) resolved to the host file the app can read, so
 * images, videos and audio render in the chat. Pure path rules in [guestPathOf] / [isMedia] (ProotBridgeTest).
 */
object ProotBridge {
    private val roots = listOf("/workspace/", "/root/", "/tmp/", "/home/", "/sdcard-outlaw/", "/pocket-bridge/")

    /** [FILE] (v2f): a deliverable with no player (PDF, archive, document): a file card. */
    enum class Media { IMAGE, SVG, VIDEO, AUDIO, HTML, MERMAID, FILE }

    fun rootfs(context: Context): File = File(context.filesDir, "runtime/ubuntu")

    /** The host file for a guest path under one of the bridged roots; null for anything else (no arbitrary host reads). */
    fun hostFile(context: Context, guestPath: String, mounts: Map<String, File> = emptyMap()): File? {
        val g = guestPathOf(guestPath) ?: return null
        // PRoot binds the project at /workspace/<slug> and the bridge at /pocket-bridge: those never live in the rootfs.
        mountedFile(g, mounts + (POCKET_BRIDGE to File(context.filesDir, "runtime-bridge")))?.let { return it }
        return runCatching { GuestPaths.resolve(rootfs(context), g) }.getOrNull()
    }

    /** The host file under a bind mount (guest dir → host dir), longest mount first, canonical containment; else null. */
    fun mountedFile(guestPath: String, mounts: Map<String, File>): File? {
        for ((guestDir, host) in mounts.entries.sortedByDescending { it.key.length }) {
            val d = guestDir.trimEnd('/')
            if (d.isEmpty() || !(guestPath == d || guestPath.startsWith("$d/"))) continue
            val rest = guestPath.removePrefix(d).trimStart('/')
            return runCatching {
                val base = host.canonicalFile
                File(base, rest).canonicalFile.takeIf { it.toPath().startsWith(base.toPath()) }
            }.getOrNull()
        }
        return null
    }

    /**
     * The project folder PRoot binds at /workspace/<slug> — filesDir/workspaces/<id>/<root> exactly as
     * [com.jarves.mh.runtime.WorkspaceCheckpoints.ensureWorkspace] builds it — keyed by its guest path.
     */
    fun projectMount(filesDir: File, projectId: String?, slug: String?, rootPath: String?): Map<String, File> {
        if (projectId.isNullOrBlank() || slug.isNullOrBlank()) return emptyMap()
        val base = File(filesDir, "workspaces/$projectId")
        val root = rootPath?.trim()?.trim('/').orEmpty()
        val dir = if (root.isEmpty() || root.contains("..")) base else File(base, root)
        return mapOf(com.jarves.mh.runtime.GuestWorkspacePath.ROOT + "/" + slug to dir)
    }

    const val POCKET_BRIDGE = "/pocket-bridge"

    /** A clean guest path (« file:// » and « sandbox: » prefixes stripped, URL-decoded) under a bridged root, else null. */
    fun guestPathOf(raw: String): String? {
        var p = raw.trim().removePrefix("file://").removePrefix("sandbox:").removePrefix("guest:")
        p = runCatching { java.net.URLDecoder.decode(p.replace("+", "%2B"), "UTF-8") }.getOrDefault(p)
        if (!p.startsWith("/")) return null
        if (p.split('/').any { it == ".." }) return null
        return p.takeIf { path -> roots.any { path.startsWith(it) } }
    }

    fun isMedia(path: String): Media? = ChatMediaB2.dataUriMedia(path) ?: when (path.substringAfterLast('.', "").lowercase()) {
        "png", "jpg", "jpeg", "webp", "gif", "bmp" -> Media.IMAGE
        "svg" -> Media.SVG
        "mp4", "webm", "mov", "m4v", "3gp" -> Media.VIDEO
        "mp3", "m4a", "aac", "ogg", "opus", "wav", "flac" -> Media.AUDIO
        "html", "htm" -> Media.HTML
        "mmd", "mermaid" -> Media.MERMAID
        in ChatMediaB2.FILE_EXTENSIONS -> Media.FILE
        else -> null
    }

    /** « ref: refs/heads/main » → main; a detached HEAD → its 7-char hash. */
    fun branchOf(head: String): String? {
        val h = head.trim()
        return when {
            h.startsWith("ref:") -> h.substringAfter("refs/heads/", h.substringAfterLast('/')).trim().ifEmpty { null }
            h.length >= 7 && h.all { it.isLetterOrDigit() } -> h.take(7)
            else -> null
        }
    }

    /** Media paths a message names: markdown images/links and bare guest paths with a media extension. */
    fun mediaPathsIn(text: String): List<String> {
        val out = LinkedHashSet<String>()
        Regex("!?\\[[^\\]]*]\\(([^)\\s]+)\\)").findAll(text).forEach { m -> m.groupValues[1].let { if (isMedia(it) != null && guestPathOf(it) != null) out += guestPathOf(it)!! } }
        Regex("(?<![\\w/])(/(?:workspace|root|tmp|home)/[\\w./@+\\-]+\\.[A-Za-z0-9]{2,5})").findAll(text).forEach { m ->
            val p = m.groupValues[1].trimEnd('.', ',', ')')
            if (isMedia(p) != null) out += p
        }
        // Project-relative media links (« [démo](out/demo.mp4) », « ![](screens/login.png) »): resolved against the
        // open project's folder by [resolveRelative]; never a scheme, never « .. ».
        Regex("!?\\[[^\\]]*]\\(([^)\\s]+)\\)").findAll(text).forEach { m ->
            val p = m.groupValues[1]
            if (!p.startsWith("/") && !p.contains(':') && p.split('/').none { it == ".." } && isMedia(p) != null) out += p
        }
        return out.toList()
    }

    /**
     * The answer's text as the person reads it: a Linux path the agent writes in prose (« /root/.gemini/antigravity-cli/
     * brain/7f3c/demo.mp4 », « /workspace/outlaw-web/out/accueil.png ») shows as its short name — the file's name, or
     * its path inside the project — never the raw PRoot path (Guest 2026-10-24). Markdown link targets keep the full
     * path (the media card and the tap still resolve it); fenced code blocks are left exactly as written (commands).
     */
    fun shortGuestPaths(text: String): String {
        if (!text.contains("/workspace/") && !text.contains("/root/") && !text.contains("/tmp/") && !text.contains("/home/")) return text
        val out = StringBuilder()
        var inFence = false
        text.split("\n").forEachIndexed { i, line ->
            if (i > 0) out.append('\n')
            if (line.trimStart().startsWith("```")) { inFence = !inFence; out.append(line); return@forEachIndexed }
            out.append(if (inFence) line else BARE_GUEST_PATH.replace(line) { m -> shortName(m.groupValues[1]) + m.value.substring(m.groupValues[1].length) })
        }
        return out.toString()
    }

    /**
     * 0.2.0 P5: a bare project file path in prose (« /workspace/<projet>/out/rapport.pdf ») becomes a link that opens the
     * file (the label is its short name). Only /workspace/ files with a name and an extension; code (fenced or inline)
     * and existing link targets are left as written. The tap still refuses anything outside the open project
     * ([com.jarves.mh.ui.workspaceRelativePath]).
     */
    fun linkGuestPaths(text: String): String {
        if (!text.contains("/workspace/")) return text
        val out = StringBuilder()
        var inFence = false
        text.split("\n").forEachIndexed { i, line ->
            if (i > 0) out.append('\n')
            if (line.trimStart().startsWith("```")) { inFence = !inFence; out.append(line); return@forEachIndexed }
            if (inFence) { out.append(line); return@forEachIndexed }
            line.split('`').forEachIndexed { k, part ->
                if (k > 0) out.append('`')
                out.append(if (k % 2 == 1) part else BARE_GUEST_PATH.replace(part) { m ->
                    val p = m.groupValues[1]
                    val name = p.substringAfterLast('/')
                    if (p.startsWith("/workspace/") && p.count { it == '/' } >= 3 && '.' in name.drop(1) && ".." !in p.split('/')) "[" + shortName(p) + "](" + p + ")" + m.value.substring(p.length)
                    else m.value
                })
            }
        }
        return out.toString()
    }

    /** « /workspace/<projet>/out/a.png » → « out/a.png »; any other guest path → its file name. */
    fun shortName(path: String): String {
        val ws = com.jarves.mh.runtime.GuestWorkspacePath.ROOT + "/"
        if (path.startsWith(ws)) {
            val rest = path.removePrefix(ws).substringAfter('/', "")
            if (rest.isNotEmpty()) return rest
        }
        return path.trimEnd('/').substringAfterLast('/').ifEmpty { path }
    }

    /**
     * A bare guest path in prose: not a markdown link target « ](…) » nor its `<…>` form « ](<…>) » (critic R2 S-B: the
     * renderer and the media plan read that src as written), not inside a longer path or a word.
     */
    private val BARE_GUEST_PATH = Regex("(?<![\\w/(\\]:.<\\-])(/(?:workspace|root|tmp|home)/[\\w./@+\\-]*[\\w@+\\-])")

    /** A media path the chat shows in a large card: a bridged guest path, or a project-relative file (no scheme, no « .. »). */
    fun isChatMedia(src: String): Boolean {
        if (src.startsWith("data:", ignoreCase = true)) return ChatMediaB2.dataUriMedia(src) == Media.IMAGE
        if (isMedia(src.substringBefore('?')) == null) return false
        guestPathOf(src)?.let { return true }
        return !src.startsWith("/") && !src.contains(':') && src.split('/').none { it == ".." }
    }

    /** A project-relative path inside [root] (canonical containment, regular file), else null. */
    fun resolveRelative(root: File?, rel: String): File? {
        if (root == null || rel.isBlank() || rel.startsWith("/") || rel.contains(':')) return null
        return runCatching {
            val base = root.canonicalFile
            val f = File(base, rel).canonicalFile
            f.takeIf { it.toPath().startsWith(base.toPath()) && it.isFile }
        }.getOrNull()
    }
}
