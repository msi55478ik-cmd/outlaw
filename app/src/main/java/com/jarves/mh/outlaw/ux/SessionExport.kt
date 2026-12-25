package com.jarves.mh.outlaw.ux

import com.jarves.mh.outlaw.context.SecretRedaction
import com.jarves.mh.outlaw.core.ModelMessage
import com.jarves.mh.outlaw.run.FileRunJournal
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Scope 36 — one `.outlaw-session` zip per run: the run journal (events, status, engine record), the transcript and the
 * checkpoint refs, every text entry passed through [SecretRedaction] (keys and tokens never leave the phone). Import
 * puts it under a NEW run id; the chat resumes it as a new native run from the transcript (a CLI session is
 * read-only: transcript only).
 */
object SessionExport {
    const val EXTENSION = ".outlaw-session"
    const val FORMAT = 1
    private const val MANIFEST = "manifest.json"
    private const val MAX_ENTRY = 8L * 1024 * 1024
    /** A13 (2.1 audit): a session file holds at most this many entries and this many bytes in all (zip bomb). */
    private const val MAX_ENTRIES = 1_000
    private const val MAX_TOTAL = 32L * 1024 * 1024
    private val NAME_OK = Regex("""^[A-Za-z0-9._-]{1,80}$""")

    data class Imported(val runId: String, val engine: String, val title: String, val transcript: List<ModelMessage>, val readOnly: Boolean)

    fun export(journal: FileRunJournal, runId: String, out: File, engine: String, title: String, checkpointRefs: List<String> = emptyList()): File {
        val dir = journal.dir(runId)
        out.parentFile?.mkdirs()
        ZipOutputStream(out.outputStream().buffered()).use { zip ->
            val manifest = JSONObject().put("format", FORMAT).put("runId", runId).put("engine", engine).put("title", title)
                .put("exportedAt", System.currentTimeMillis()).put("checkpoints", org.json.JSONArray(checkpointRefs))
            zip.putNextEntry(ZipEntry(MANIFEST)); zip.write(manifest.toString().toByteArray()); zip.closeEntry()
            dir.listFiles()?.filter { it.isFile && NAME_OK.matches(it.name) && it.length() <= MAX_ENTRY }?.sortedBy { it.name }?.forEach { f ->
                zip.putNextEntry(ZipEntry("run/" + f.name))
                zip.write(com.jarves.mh.outlaw.vault.VaultMask.scrub(f.readText()).toByteArray())
                zip.closeEntry()
            }
        }
        return out
    }

    /** Unpacks [zipFile] as run [newRunId] of [journal]; null when it is not a valid session file. */
    fun import(zipFile: File, journal: FileRunJournal, newRunId: String): Imported? {
        var manifest: JSONObject? = null
        val files = LinkedHashMap<String, ByteArray>()
        var entries = 0
        var total = 0L
        runCatching {
            ZipInputStream(zipFile.inputStream().buffered()).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    if (++entries > MAX_ENTRIES) return null
                    if (e.isDirectory) continue
                    val bytes = readCapped(zip, minOf(MAX_ENTRY, MAX_TOTAL - total)) ?: return null
                    total += bytes.size
                    when {
                        e.name == MANIFEST -> manifest = runCatching { JSONObject(String(bytes)) }.getOrNull()
                        e.name.startsWith("run/") && NAME_OK.matches(e.name.removePrefix("run/")) -> files[e.name.removePrefix("run/")] = bytes
                    }
                }
            }
        }.getOrElse { return null }
        val m = manifest ?: return null
        if (m.optInt("format") != FORMAT) return null
        val dir = journal.dir(newRunId)
        dir.mkdirs()
        files.forEach { (name, bytes) -> File(dir, name).writeBytes(bytes) }
        val engine = m.optString("engine")
        return Imported(newRunId, engine, m.optString("title"), runCatching { journal.loadTranscript(newRunId) }.getOrDefault(emptyList()), readOnly = engine != "outlaw")
    }

    private fun readCapped(zip: ZipInputStream, cap: Long): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (true) {
            val n = zip.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > cap) return null
        }
        return out.toByteArray()
    }
}
