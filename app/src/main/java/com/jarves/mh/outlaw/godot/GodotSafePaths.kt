package com.jarves.mh.outlaw.godot

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

/**
 * Steer 5/6: the app reads and writes Godot files with the APP's rights, while the agent's code runs in the same Linux
 * and can plant a symlink anywhere in the project or the Linux home. So every path the app touches there is checked:
 * canonical, under its root, and no component below the root is a symlink (the root itself may be one: on Android
 * /data/user/0 links to /data/data, which is not the agent's doing).
 */
object GodotSafePaths {
    /** True when [f] is [root] or below it with no `..` and no symlink in any existing component below [root]. */
    fun inside(root: File, f: File): Boolean {
        val r = root.absoluteFile
        val a = f.absoluteFile
        val rel = runCatching { r.toPath().normalize().relativize(a.toPath().normalize()) }.getOrNull() ?: return false
        if (rel.toString().isEmpty()) return true
        if (rel.isAbsolute || rel.any { it.toString() == ".." }) return false
        // Walk the path as written (not normalized) so a `x/../` cannot hide a link either.
        if (a.toPath().any { it.toString() == ".." }) return false
        var p = r.toPath()
        for (part in rel) {
            p = p.resolve(part)
            if (Files.isSymbolicLink(p)) return false
            if (!Files.exists(p, LinkOption.NOFOLLOW_LINKS)) break
        }
        val rc = runCatching { r.canonicalFile }.getOrNull() ?: return false
        val fc = runCatching { a.canonicalFile }.getOrNull() ?: return false
        return fc == rc || fc.path.startsWith(rc.path + File.separator)
    }

    /** mkdirs [dir] below [root] only when that is safe; true when [dir] then exists as a real folder inside [root]. */
    fun ensureDir(root: File, dir: File): Boolean {
        if (!inside(root, dir)) return false
        dir.mkdirs()
        return inside(root, dir) && Files.isDirectory(dir.toPath(), LinkOption.NOFOLLOW_LINKS)
    }

    /** A regular file (not a link) inside [root]. */
    fun regularFileInside(root: File, f: File): Boolean =
        inside(root, f) && Files.isRegularFile(f.toPath(), LinkOption.NOFOLLOW_LINKS)
}
