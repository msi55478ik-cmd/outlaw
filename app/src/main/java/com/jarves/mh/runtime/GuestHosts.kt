package com.jarves.mh.runtime

import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption

/**
 * AGY2: the guest's name-service files for loopback. Outlaw's own Ubuntu 24.04 core
 * (outlaw-core-arm64-2026.10.1, every fresh install of ci.outlaw.harness) ships an EMPTY
 * /etc/hosts. agy 1.3.4 listens on "localhost:<port>" at start, so its Go resolver found no
 * local entry, asked the guest's DNS (8.8.8.8 on the phone) for "localhost" and exited with
 * code 1 before printing its sign-in URL:
 *   Failed to start: listen tcp: lookup localhost on 8.8.8.8:53: no such host
 * Repaired before every guest process (existing installs too) and after every resolv.conf write.
 */
object GuestHosts {
    const val LOOPBACK_LINES = "127.0.0.1\tlocalhost\n::1\tlocalhost ip6-localhost ip6-loopback\n"

    /** New /etc/hosts text when [current] maps no IPv4 loopback address to "localhost", else null. Other lines are kept. */
    fun repairedHosts(current: String?): String? {
        if (current != null && hasIpv4Localhost(current)) return null
        val kept = current.orEmpty().trimEnd()
        return LOOPBACK_LINES + if (kept.isEmpty()) "" else kept + "\n"
    }

    /** New nsswitch.conf text when its `hosts:` line does not consult files first, else null. */
    fun repairedNsswitch(current: String?): String? {
        if (current == null) return "hosts:          files dns\n"
        val lines = current.lines()
        val index = lines.indexOfFirst { it.trimStart().startsWith("hosts:") }
        if (index < 0) return current.trimEnd() + "\nhosts:          files dns\n"
        val tokens = lines[index].substringAfter("hosts:").substringBefore('#').trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        // RV-AGY2 S5: `[STATUS=action]` tokens are not sources: « files first » is judged on sources only, and an action
        // never changes owner. `files` moves to the front bare; its own actions are dropped (moved with it, a
        // `[NOTFOUND=return]` would stop every lookup before DNS); every other source keeps its actions.
        fun isAction(t: String) = t.startsWith("[")
        if (tokens.firstOrNull { !isAction(it) } == "files") return null
        var inFiles = false
        val rest = tokens.filter { t -> if (!isAction(t)) inFiles = t == "files"; !inFiles }
        val fixed = "hosts:          " + (listOf("files") + rest).joinToString(" ")
        return lines.toMutableList().also { it[index] = fixed }.joinToString("\n")
    }

    /** True when glibc/Go would answer "localhost" from the rootfs's own files (no DNS asked). */
    fun resolvesLocalhostLocally(rootfs: File): Boolean {
        val nss = read(File(rootfs, "etc/nsswitch.conf"))
        val hosts = read(File(rootfs, "etc/hosts")) ?: return false
        return repairedNsswitch(nss) == null && hasIpv4Localhost(hosts)
    }

    /** Repairs the rootfs's /etc/hosts and /etc/nsswitch.conf in place; returns the paths rewritten. */
    fun ensure(rootfs: File): List<String> {
        val written = mutableListOf<String>()
        val etc = File(rootfs, "etc")
        if (!etc.isDirectory) return written
        repairedHosts(read(File(etc, "hosts")))?.let { write(File(etc, "hosts"), it); written += "etc/hosts" }
        repairedNsswitch(read(File(etc, "nsswitch.conf")))?.let { write(File(etc, "nsswitch.conf"), it); written += "etc/nsswitch.conf" }
        return written
    }

    private fun hasIpv4Localhost(hosts: String): Boolean = hosts.lineSequence()
        .map { it.substringBefore('#').trim() }
        .map { it.split(Regex("\\s+")) }
        .any { fields -> fields.size >= 2 && fields[0].startsWith("127.") && fields.drop(1).any { it.equals("localhost", true) } }

    // RV-AGY2 S2: never follow a guest symlink on the HOST (an absolute link resolves against Android's root, not the
    // rootfs): a symlink reads as absent, so it is repaired (write() replaces it with a regular file).
    private fun read(file: File): String? = runCatching {
        if (Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS)) file.readText() else null
    }.getOrNull()

    // A symlink (e.g. to a host path that does not exist in the guest) is replaced by a regular file.
    // RV-AGY2 S1: the temp file is unique per write (two processes repairing at the same instant never share it) and is
    // moved over the target atomically, so a reader never sees a half-written file.
    private fun write(file: File, text: String) {
        if (Files.isSymbolicLink(file.toPath())) Files.delete(file.toPath())
        val dir = file.absoluteFile.parentFile ?: throw java.io.IOException("no parent for ${file.path}")
        val tmp = Files.createTempFile(dir.toPath(), ".${file.name}.", ".outlaw-tmp")
        try {
            Files.write(tmp, text.toByteArray())
            try {
                Files.move(tmp, file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (e: AtomicMoveNotSupportedException) {
                Files.move(tmp, file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(tmp)
        }
    }
}
