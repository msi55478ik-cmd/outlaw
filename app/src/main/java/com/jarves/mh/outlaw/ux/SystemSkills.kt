package com.jarves.mh.outlaw.ux

import java.io.File
import java.io.InputStream

/**
 * v24 — the skills Outlaw ships (APK assets `outlaw/skills/system/<name>/…`: Codex's bundled `review-agent`,
 * `skill-creator` and `skill-installer`, Apache-2.0; the last two carry a short Outlaw note in their SKILL.md). They are copied once per app version into a folder
 * the agent's Linux can reach (the Linux home's `.outlaw/skills-system` when the runtime is installed, else the app's
 * own files), so their scripts run as written. Only this folder is ever replaced; the person's skills are never touched.
 */
object SystemSkills {
    const val ASSET_DIR = "outlaw/skills/system"
    const val GUEST_DIR = ".outlaw/skills-system"
    private const val MARKER = ".outlaw-version"

    /**
     * Copies the bundled tree to [target] when its marker differs from [version]; returns [target], or null when the
     * copy failed (the previous copy, if any, is left as it was). [list] lists an asset folder ("" children = a file).
     */
    @Synchronized // RV-v24 SHOULD 7: two runs starting at once never interleave a delete and a rename.
    fun install(target: File, version: String, list: (String) -> List<String>, open: (String) -> InputStream?): File? = runCatching {
        val marker = File(target, MARKER)
        if (marker.isFile && marker.readText() == version) return target
        val tmp = File(target.parentFile, target.name + ".tmp")
        removeTree(tmp)
        fun copy(asset: String, dest: File) {
            val children = list(asset)
            if (children.isEmpty()) {
                val input = open(asset) ?: return
                dest.parentFile?.mkdirs()
                input.use { i -> dest.outputStream().use { o -> i.copyTo(o) } }
                if (asset.endsWith(".py")) dest.setExecutable(true, false)
            } else {
                dest.mkdirs()
                children.forEach { copy("$asset/$it", File(dest, it)) }
            }
        }
        copy(ASSET_DIR, tmp)
        if (!tmp.isDirectory) return null
        File(tmp, MARKER).writeText(version)
        removeTree(target)
        target.parentFile?.mkdirs()
        if (!tmp.renameTo(target)) return null
        target
    }.getOrNull()

    /**
     * Deletes [f] without ever following a link: a link (even to a folder) is removed itself, so a link planted in the
     * Linux home never makes the app empty its target (RV-v24 SHOULD 7).
     */
    internal fun removeTree(f: File) {
        val p = f.toPath()
        if (java.nio.file.Files.isSymbolicLink(p)) { java.nio.file.Files.deleteIfExists(p); return }
        if (!f.exists()) return
        java.nio.file.Files.walkFileTree(p, object : java.nio.file.SimpleFileVisitor<java.nio.file.Path>() {
            override fun visitFile(file: java.nio.file.Path, attrs: java.nio.file.attribute.BasicFileAttributes): java.nio.file.FileVisitResult {
                java.nio.file.Files.deleteIfExists(file); return java.nio.file.FileVisitResult.CONTINUE
            }
            override fun postVisitDirectory(dir: java.nio.file.Path, exc: java.io.IOException?): java.nio.file.FileVisitResult {
                java.nio.file.Files.deleteIfExists(dir); return java.nio.file.FileVisitResult.CONTINUE
            }
        })
    }

    /** The folder for an installed app: the Linux home's [GUEST_DIR] when there is one, else [fallback]. */
    fun forApp(context: android.content.Context, guestHome: File?, version: String): File? {
        val target = guestHome?.takeIf { it.isDirectory }?.let { File(it, GUEST_DIR) } ?: File(context.filesDir, "outlaw/skills-system")
        val assets = context.assets
        return install(target, version, { a -> runCatching { assets.list(a)?.toList() }.getOrNull().orEmpty() }, { a -> runCatching { assets.open(a) }.getOrNull() })
    }
}
