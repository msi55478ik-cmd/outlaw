package com.jarves.mh.runtime.codync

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
 * ENG-C: on-demand install of codync-host inside the Ubuntu PRoot, like MausBot's: one sha256-pinned download that
 * resumes over slow 4G (.part + Range), re-hashed before extraction (fail closed), then only the binary and its
 * Apache-2.0 LICENSE are kept. No systemd, no `codync-host install`, no network service left behind.
 */
class CodyncInstaller(private val context: Context, private val installer: RuntimeInstaller) {
    private val downloads = File(context.cacheDir, "codync-downloads")

    private fun rootfs(): File = installer.installedRuntime().rootfs
    private fun guestDir(): File = File(rootfs(), CodyncPins.GUEST_DIR.removePrefix("/"))
    private fun marker(): File = File(guestDir(), ".outlaw-codync-version")

    fun isInstalled(): Boolean = runCatching {
        File(rootfs(), CodyncPins.BINARY_GUEST_PATH.removePrefix("/")).canExecute() && marker().readText().trim() == CodyncPins.VERSION
    }.getOrDefault(false)

    fun installedVersion(): String? = runCatching { marker().readText().trim().ifBlank { null } }.getOrNull()

    suspend fun install(onProgress: suspend (RuntimeInstallProgress) -> Unit) {
        downloads.mkdirs()
        val file = File(downloads, CodyncPins.ARCHIVE_FILE)
        val total = CodyncPins.ARCHIVE_BYTES
        installer.downloadVerified(CodyncPins.ARCHIVE_URL, file, CodyncPins.ARCHIVE_SHA256) { bytes, _ ->
            onProgress(RuntimeInstallProgress("Codync ${CodyncPins.VERSION}", (bytes.toFloat() / total) * 0.9f, bytes, total, event = RuntimeInstallEvent.DOWNLOAD))
        }
        currentCoroutineContext().ensureActive()
        onProgress(RuntimeInstallProgress("Codync", 0.92f, indeterminate = true))
        try {
            CodyncArchive.requirePinned(CodyncArchive.sha256(file))
        } catch (e: CodyncShaMismatch) {
            file.delete()
            throw e
        }
        extract(file)
        file.delete()
        onProgress(RuntimeInstallProgress("Codync", 1f))
    }

    fun uninstall() {
        guestDir().deleteRecursively()
        downloads.deleteRecursively()
        // The person's Codync data (/root/.codync: database, token) is kept: removing the engine is not deleting their bots.
    }

    private suspend fun extract(archive: File) {
        val destination = guestDir()
        val staging = File(destination.parentFile, ".codync-${CodyncPins.VERSION}.installing")
        staging.deleteRecursively()
        staging.mkdirs()
        TarArchiveInputStream(GzipCompressorInputStream(BufferedInputStream(archive.inputStream()))).use { tar ->
            var entry = tar.nextEntry
            while (entry != null) {
                currentCoroutineContext().ensureActive()
                val keep = if (entry.isFile) CodyncArchive.keep(entry.name) else null
                if (keep != null) {
                    val out = File(staging, keep)
                    FileOutputStream(out).use { tar.copyTo(it) }
                    if (keep == "codync-host") Os.chmod(out.absolutePath, 0b111101101)
                }
                entry = tar.nextEntry
            }
        }
        if (!File(staging, "codync-host").isFile) {
            staging.deleteRecursively()
            error("Codync archive is incomplete")
        }
        File(staging, ".outlaw-codync-version").writeText(CodyncPins.VERSION)
        destination.deleteRecursively()
        Os.rename(staging.absolutePath, destination.absolutePath)
    }
}
