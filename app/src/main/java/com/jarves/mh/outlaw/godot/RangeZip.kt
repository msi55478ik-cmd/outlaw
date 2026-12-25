package com.jarves.mh.outlaw.godot

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.CRC32
import java.util.zip.Inflater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Reads single entries out of a remote zip with HTTP range requests: Godot's export templates ship as one 1.28 GB .tpz,
 * but an Android export needs one 105 MB file of it and a Web export one 10 MB file (measured 2026-10-26: the
 * release host answers Range). Each entry is checked against its CRC-32 (from the zip AND pinned in [GodotDist]).
 * No zip64 (the .tpz is under 4 GB).
 */
object RangeZip {
    private const val EOCD_SIG = 0x06054b50L
    private const val CEN_SIG = 0x02014b50L
    private const val LOC_SIG = 0x04034b50L
    private const val CHUNK = 1L shl 20

    data class Entry(val name: String, val method: Int, val crc: Long, val compressed: Long, val size: Long, val localOffset: Long)

    /** [wanted]: entry name → (destination, pinned CRC). Progress 0..1 over all wanted bytes. */
    suspend fun extract(
        dl: GodotDownloader,
        url: String,
        wanted: Map<String, Pair<File, Long>>,
        onProgress: (Float) -> Unit = {},
    ) {
        val entries = directory(dl, url).associateBy { it.name }
        val list = wanted.keys.map { entries[it] ?: throw IOException("missing entry") }
        val total = list.sumOf { it.compressed }.coerceAtLeast(1L)
        var done = 0L
        for (e in list) {
            val (dest, pinned) = wanted.getValue(e.name)
            if (e.crc != pinned) throw IOException("checksum")
            val head = dl.range(url, e.localOffset, e.localOffset + 29)
            if (u32(head, 0) != LOC_SIG) throw IOException("archive")
            val dataStart = e.localOffset + 30 + u16(head, 26) + u16(head, 28)
            val part = File(dest.path + ".part")
            dest.parentFile?.mkdirs()
            val crc = CRC32()
            val inflater = if (e.method == 8) Inflater(true) else null
            try {
                part.outputStream().buffered(256 * 1024).use { out ->
                    var pos = 0L
                    val outBuf = ByteArray(256 * 1024)
                    while (pos < e.compressed) {
                        currentCoroutineContext().ensureActive()
                        val n = minOf(CHUNK, e.compressed - pos)
                        val bytes = dl.range(url, dataStart + pos, dataStart + pos + n - 1)
                        if (bytes.size.toLong() != n) throw IOException("short read")
                        pos += n
                        if (inflater == null) {
                            if (e.method != 0) throw IOException("archive")
                            out.write(bytes); crc.update(bytes)
                        } else {
                            inflater.setInput(bytes)
                            while (!inflater.needsInput() && !inflater.finished()) {
                                val k = inflater.inflate(outBuf)
                                if (k == 0 && inflater.needsDictionary()) throw IOException("archive")
                                out.write(outBuf, 0, k); crc.update(outBuf, 0, k)
                            }
                        }
                        done += n
                        onProgress((done.toFloat() / total).coerceIn(0f, 1f))
                    }
                }
            } catch (t: Throwable) {
                part.delete()   // never leave up to 105 MB of half a template behind (cancel, network, CRC)
                throw t
            } finally {
                inflater?.end()
            }
            if (crc.value != e.crc || part.length() != e.size) { part.delete(); throw IOException("checksum") }
            dest.delete()
            if (!part.renameTo(dest)) throw IOException("rename")
        }
    }

    /** The central directory, read from the end of the file (EOCD in the last 64 KB). */
    suspend fun directory(dl: GodotDownloader, url: String): List<Entry> {
        val len = dl.length(url)
        val tailLen = minOf(len, 65_557L)
        val tail = dl.range(url, len - tailLen, len - 1)
        var i = tail.size - 22
        while (i >= 0 && u32(tail, i) != EOCD_SIG) i--
        if (i < 0) throw IOException("archive")
        val count = u16(tail, i + 10)
        val cenSize = u32(tail, i + 12)
        val cenOff = u32(tail, i + 16)
        if (cenOff == 0xffffffffL || count == 0xffff) throw IOException("zip64")
        val cen = dl.range(url, cenOff, cenOff + cenSize - 1)
        val out = ArrayList<Entry>(count)
        var p = 0
        repeat(count) {
            if (u32(cen, p) != CEN_SIG) throw IOException("archive")
            val nameLen = u16(cen, p + 28)
            val extra = u16(cen, p + 30)
            val comment = u16(cen, p + 32)
            out += Entry(
                name = String(cen, p + 46, nameLen, Charsets.UTF_8),
                method = u16(cen, p + 10),
                crc = u32(cen, p + 16),
                compressed = u32(cen, p + 20),
                size = u32(cen, p + 24),
                localOffset = u32(cen, p + 42),
            )
            p += 46 + nameLen + extra + comment
        }
        return out
    }

    private fun u16(b: ByteArray, o: Int): Int = (b[o].toInt() and 0xff) or ((b[o + 1].toInt() and 0xff) shl 8)
    private fun u32(b: ByteArray, o: Int): Long = (u16(b, o).toLong()) or (u16(b, o + 2).toLong() shl 16)
}

/** The real downloads (HttpURLConnection; HTTPS only; redirects followed by hand so a redirect can't drop to http). */
class HttpGodotDownloader(private val timeoutMs: Int = 30_000) : GodotDownloader {
    private fun open(url: String, range: String? = null, head: Boolean = false): HttpURLConnection {
        var u = url
        repeat(6) {
            require(u.startsWith("https://")) { "https only" }
            val c = URL(u).openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = timeoutMs
            c.readTimeout = timeoutMs
            if (head) c.requestMethod = "HEAD"
            if (range != null) c.setRequestProperty("Range", range)
            val code = c.responseCode
            if (code in 300..399) {
                u = c.getHeaderField("Location") ?: throw IOException("redirect")
                c.disconnect()
                return@repeat
            }
            if (code !in 200..299) { c.disconnect(); throw IOException("http $code") }
            return c
        }
        throw IOException("redirects")
    }

    override suspend fun download(url: String, dest: File, onBytes: (Long, Long?) -> Unit) = withContext(Dispatchers.IO) {
        val c = open(url)
        try {
            val total = c.contentLengthLong.takeIf { it > 0 }
            c.inputStream.use { input ->
                dest.outputStream().use { out ->
                    val buf = ByteArray(256 * 1024)
                    var done = 0L
                    while (true) {
                        ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        onBytes(done, total)
                    }
                }
            }
        } finally {
            c.disconnect()
        }
    }

    override suspend fun length(url: String): Long = withContext(Dispatchers.IO) {
        val c = open(url, head = true)
        try { c.contentLengthLong.takeIf { it > 0 } ?: throw IOException("length") } finally { c.disconnect() }
    }

    override suspend fun range(url: String, from: Long, toInclusive: Long): ByteArray = withContext(Dispatchers.IO) {
        val c = open(url, range = "bytes=$from-$toInclusive")
        try {
            if (c.responseCode != 206) throw IOException("no range")
            c.inputStream.use { it.readBytes() }
        } finally {
            c.disconnect()
        }
    }
}
