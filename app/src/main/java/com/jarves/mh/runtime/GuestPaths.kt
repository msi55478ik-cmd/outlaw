package com.jarves.mh.runtime

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/**
 * Path resolution as the guest (PRoot) sees it, done from the Android host.
 *
 * A Linux bundle can carry absolute symlinks such as `usr/local/bin/node ->
 * /usr/local/lib/nodejs/current/bin/node`. `java.io.File` follows them against
 * Android's real root, so `File(rootfs, "usr/local/bin/node").exists()` is false
 * on a phone even though node works inside PRoot (the 0.4.0 « Étape 3 » bug).
 * [resolve] follows every link itself: an absolute target is re-rooted at the
 * rootfs, a relative one resolves from the link's directory, `..` never climbs
 * above the rootfs, and a link loop gives up after [MAX_LINK_HOPS] hops.
 */
object GuestPaths {
    const val MAX_LINK_HOPS = 40

    /**
     * The host file the guest path [guestPath] ends at inside [rootfs], with every
     * symlink resolved the way the guest kernel would. Returns the unresolvable
     * path as-is (so `exists()` is false) when a link loop or a dangling link is met.
     */
    fun resolve(rootfs: File, guestPath: String): File {
        val pending = ArrayDeque<String>()
        pushComponents(pending, guestPath)
        val current = ArrayList<String>()
        var hops = 0
        while (pending.isNotEmpty()) {
            val name = pending.removeFirst()
            when (name) {
                "", "." -> continue
                ".." -> { if (current.isNotEmpty()) current.removeAt(current.lastIndex); continue }
            }
            current += name
            val host = hostFile(rootfs, current)
            val path = host.toPath()
            if (!Files.isSymbolicLink(path)) continue
            if (++hops > MAX_LINK_HOPS) return hostFile(rootfs, current + pending.toList())
            val target = try {
                Files.readSymbolicLink(path).toString()
            } catch (unreadable: IOException) {
                return hostFile(rootfs, current + pending.toList())
            }
            current.removeAt(current.lastIndex)
            if (target.startsWith("/")) current.clear()
            val rest = pending.toList()
            pending.clear()
            pushComponents(pending, target)
            pending.addAll(rest)
        }
        return hostFile(rootfs, current)
    }

    /** [resolve] for a path relative to [rootfs] (`usr/local/bin/node`) or absolute in the guest. */
    fun file(rootfs: File, path: String): File = resolve(rootfs, if (path.startsWith("/")) path else "/$path")

    fun exists(rootfs: File, path: String): Boolean = file(rootfs, path).exists()
    fun isFile(rootfs: File, path: String): Boolean = file(rootfs, path).isFile
    fun canExecute(rootfs: File, path: String): Boolean = file(rootfs, path).let { it.isFile && it.canExecute() }

    /**
     * Rewrites every absolute symlink below [rootfs]/[relativeDir] into the equivalent
     * relative link, so that plain `java.io.File` checks and any host-side tool see the
     * same tree as the guest. Directories reached through a symlink are not entered.
     * Only normalised targets (no `.`/`..` components) are rewritten; the swap is atomic
     * (a sibling link is renamed over the old one). Returns the number of links rewritten.
     */
    fun relativizeAbsoluteLinks(rootfs: File, relativeDir: String): Int {
        val top = File(rootfs, relativeDir)
        if (!top.isDirectory || Files.isSymbolicLink(top.toPath())) return 0
        val rootPath = rootfs.absoluteFile.toPath().normalize()
        var rewritten = 0
        val stack = ArrayDeque<File>()
        stack.addLast(top.absoluteFile)
        while (stack.isNotEmpty()) {
            val dir = stack.removeLast()
            val children = dir.listFiles() ?: continue
            for (child in children) {
                val path = child.toPath()
                if (Files.isSymbolicLink(path)) {
                    val target = runCatching { Files.readSymbolicLink(path).toString() }.getOrNull() ?: continue
                    val relative = relativeTarget(rootPath, path, target) ?: continue
                    if (replaceLink(path, relative)) rewritten++
                } else if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
                    stack.addLast(child)
                }
            }
        }
        return rewritten
    }

    /**
     * The relative form of the absolute guest [target] for a link stored at host [link]
     * inside [rootPath], or null when [target] is not absolute or not normalised.
     */
    internal fun relativeTarget(rootPath: Path, link: Path, target: String): String? {
        if (!target.startsWith("/")) return null
        val targetParts = target.split('/').filter { it.isNotEmpty() }
        if (targetParts.isEmpty() || targetParts.any { it == "." || it == ".." }) return null
        val linkRelative = rootPath.relativize(link.toAbsolutePath().normalize())
        if (linkRelative.startsWith("..")) return null
        val linkParts = linkRelative.map { it.toString() }
        val linkDir = linkParts.dropLast(1)
        var common = 0
        while (common < linkDir.size && common < targetParts.size && linkDir[common] == targetParts[common]) common++
        val ups = List(linkDir.size - common) { ".." }
        val parts = ups + targetParts.drop(common)
        return if (parts.isEmpty()) "." else parts.joinToString("/")
    }

    private fun replaceLink(link: Path, relative: String): Boolean = runCatching {
        val sibling = link.resolveSibling(".${link.fileName}.outlaw-rel")
        Files.deleteIfExists(sibling)
        Files.createSymbolicLink(sibling, java.nio.file.Paths.get(relative))
        try {
            Files.move(sibling, link, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (error: IOException) {
            Files.deleteIfExists(sibling)
            throw error
        }
        true
    }.getOrDefault(false)

    private fun pushComponents(queue: ArrayDeque<String>, path: String) {
        path.split('/').forEach { if (it.isNotEmpty()) queue.addLast(it) }
    }

    private fun hostFile(rootfs: File, components: List<String>): File =
        if (components.isEmpty()) rootfs else File(rootfs, components.joinToString("/"))
}
