package com.jarves.mh.runtime.mausbot

import android.content.Context
import android.system.Os
import com.jarves.mh.runtime.RuntimeInstallEvent
import com.jarves.mh.runtime.RuntimeInstallProgress
import com.jarves.mh.runtime.RuntimeInstaller
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream

/**
 * ENG-M: on-demand install of Node 24 + openmausbot inside the Ubuntu PRoot, like OpenCode's: sha256-pinned downloads
 * that resume over slow 4G (.part + Range), cancel = coroutine cancellation (the .part stays for « Reprendre »).
 * No `browser install`, no Docker, no npm at all (the published package serves with no dependencies).
 */
class MausBotInstaller(private val context: Context, private val installer: RuntimeInstaller) {
    private val downloads = File(context.cacheDir, "mausbot-downloads")

    private fun rootfs(): File = installer.installedRuntime().rootfs
    private fun marker(): File = File(rootfs(), ".outlaw-mausbot-version")
    private fun patchMarker(): File = File(rootfs(), ".outlaw-mausbot-patch")
    private fun packageRoot(): File = File(rootfs(), MausBotPins.PACKAGE_GUEST_DIR.removePrefix("/"))

    /** ENGM3-a: the installed package carries exactly the pinned session-less allow-list patch (hashes the files: call off the main thread). */
    fun isPatchVerified(): Boolean = MausBotPatch.verify(packageRoot())

    fun isInstalled(): Boolean = runCatching {
        val root = rootfs()
        File(root, MausBotPins.NODE_GUEST_PATH.removePrefix("/")).canExecute() &&
            File(root, MausBotPins.SERVER_GUEST_ENTRY.removePrefix("/")).isFile &&
            marker().readText().trim() == MausBotPins.VERSION &&
            patchMarker().readText().trim() == MausBotPatch.MARK
    }.getOrDefault(false)

    fun installedVersion(): String? = runCatching { marker().readText().trim().ifBlank { null } }.getOrNull()

    suspend fun install(onProgress: suspend (RuntimeInstallProgress) -> Unit) {
        val root = rootfs()
        downloads.mkdirs()
        val total = MausBotPins.downloads.sumOf { it.bytes }
        var before = 0L
        val files = MausBotPins.downloads.map { d ->
            val file = File(downloads, d.fileName)
            installer.downloadVerified(d.url, file, d.sha256) { bytes, _ ->
                onProgress(
                    RuntimeInstallProgress(d.name, ((before + bytes).toFloat() / total) * 0.85f, before + bytes, total, event = RuntimeInstallEvent.DOWNLOAD),
                )
            }
            before += d.bytes
            file
        }
        currentCoroutineContext().ensureActive()
        onProgress(RuntimeInstallProgress("MausBot", 0.88f, indeterminate = true))
        extractNode(files[0], File(root, MausBotPins.NODE_GUEST_PATH.removePrefix("/")))
        extractPackage(files[1], File(root, MausBotPins.PACKAGE_GUEST_DIR.removePrefix("/")))
        File(root, MausBotPins.DATA_GUEST_DIR.removePrefix("/")).mkdirs()
        patchMarker().writeText(MausBotPatch.MARK)
        marker().writeText(MausBotPins.VERSION)
        files.forEach { it.delete() }
        onProgress(RuntimeInstallProgress("MausBot", 1f))
    }

    fun uninstall() {
        val root = rootfs()
        File(root, MausBotPins.PACKAGE_GUEST_DIR.removePrefix("/")).deleteRecursively()
        File(root, MausBotPins.NODE_GUEST_PATH.removePrefix("/")).parentFile?.parentFile?.deleteRecursively()
        marker().delete()
        patchMarker().delete()
        downloads.deleteRecursively()
        // The person's MausBot data (~/.openmausbot, SQLite) is kept: removing the engine is not deleting their chats.
    }

    private suspend fun extractNode(archive: File, destination: File) {
        destination.parentFile?.mkdirs()
        var found = false
        TarArchiveInputStream(GzipCompressorInputStream(BufferedInputStream(archive.inputStream()))).use { tar ->
            var entry = tar.nextEntry
            while (entry != null) {
                currentCoroutineContext().ensureActive()
                val name = entry.name.removePrefix("./")
                if (entry.isFile && name == MausBotPins.NODE_LICENSE_ENTRY) {
                    // ENGM3-g (SHOULD-7): Node's MIT notice travels with the binary, beside bin/.
                    destination.parentFile?.parentFile?.let { home -> FileOutputStream(File(home, "LICENSE")).use { tar.copyTo(it) } }
                } else if (entry.isFile && name == MausBotPins.NODE_ARCHIVE_ENTRY) {
                    val staged = File(destination.parentFile, ".node.installing")
                    FileOutputStream(staged).use { tar.copyTo(it) }
                    Os.chmod(staged.absolutePath, 0b111101101)
                    Os.rename(staged.absolutePath, destination.absolutePath)
                    found = true
                }
                entry = tar.nextEntry
            }
        }
        check(found) { "Node archive is incomplete" }
    }

    private suspend fun extractPackage(archive: File, destination: File) {
        val staging = File(destination.parentFile, ".openmausbot-${MausBotPins.VERSION}.installing")
        staging.deleteRecursively()
        staging.mkdirs()
        TarArchiveInputStream(GzipCompressorInputStream(BufferedInputStream(archive.inputStream()))).use { tar ->
            var entry = tar.nextEntry
            while (entry != null) {
                currentCoroutineContext().ensureActive()
                val relative = MausBotArchive.relativePath(entry.name)
                if (relative != null) {
                    val out = File(staging, relative)
                    when {
                        entry.isDirectory -> out.mkdirs()
                        entry.isSymbolicLink -> Unit // the published package has none; never follow one
                        entry.isFile -> {
                            out.parentFile?.mkdirs()
                            FileOutputStream(out).use { tar.copyTo(it) }
                            if (entry.mode and 0b001001001 != 0) Os.chmod(out.absolutePath, 0b111101101)
                        }
                    }
                }
                entry = tar.nextEntry
            }
        }
        check(File(staging, "dist-server/index.js").isFile) { "OpenMausBot package is incomplete" }
        // ENGM3-a (MUST-1): lock the session-less allow-list down BEFORE the package is ever in place to start;
        // any mismatch with the second pin throws and leaves nothing installed.
        try {
            MausBotPatch.patchInPlace(staging)
        } catch (e: Exception) {
            staging.deleteRecursively()
            throw e
        }
        destination.deleteRecursively()
        Os.rename(staging.absolutePath, destination.absolutePath)
    }
}

/** Pure path rules for the npm tarball (tested): only `package/…`, never absolute or `..`, never `enterprise/`. */
object MausBotArchive {
    fun relativePath(entryName: String): String? {
        val name = entryName.removePrefix("./")
        if (!name.startsWith("package/")) return null
        val rest = name.removePrefix("package/").trimEnd('/')
        if (rest.isEmpty() || rest.startsWith("/") || rest.split('/').any { it == ".." || it == "." }) return null
        // ENGM3-g (SHOULD-7): the top-level enterprise/ tree (OpenMausBot Enterprise License) is never used by Outlaw.
        if (rest == "enterprise" || rest.startsWith("enterprise/")) return null
        return rest
    }
}
