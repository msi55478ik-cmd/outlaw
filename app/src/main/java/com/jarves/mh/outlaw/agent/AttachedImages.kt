package com.jarves.mh.outlaw.agent

import com.jarves.mh.model.ChatAttachment
import com.jarves.mh.outlaw.devtools.ImageBudget
import java.io.File

/**
 * HF126 LT-2: the photos the person attached to a message reach the native engine as image parts, not only as a file
 * name in the prompt. Each image is downscaled through [ImageBudget] (EXIF-rotated JPEG, at most [MAX_BYTES]) into a
 * cache copy (a re-encode carries no EXIF). When that fails twice ([MAX_BYTES], then [RETRY_BYTES]) the original is never
 * sent as is (HF126d, RV-126 #3: a camera JPEG/WebP carries EXIF, GPS location included): under the codec's 1.5 MB cap a
 * JPEG, PNG or GIF is sent as a cache copy with its metadata removed (a GIF's comment and XMP blocks too), and a WebP or
 * anything that cannot be cleaned is left out. Anything left out is named in [skipped], so the prompt says so.
 */
object AttachedImages {
    const val MAX_IMAGES = 4
    const val MAX_BYTES = 200 * 1024
    const val MAX_RAW_BYTES = 1_500_000L
    const val RETRY_BYTES = 1_000_000

    data class Prepared(val paths: List<String>, val skipped: List<String>)

    fun forTurn(hostWorkspace: File, attachments: List<ChatAttachment>, cacheDir: File = defaultCache()): Prepared {
        val images = attachments.filter { it.mimeType.lowercase().startsWith("image/") }
        if (images.isEmpty()) return Prepared(emptyList(), emptyList())
        val paths = mutableListOf<String>()
        val skipped = mutableListOf<String>()
        val root = runCatching { hostWorkspace.canonicalFile }.getOrNull() ?: return Prepared(emptyList(), images.map { it.displayName })
        images.forEachIndexed { i, a ->
            if (i >= MAX_IMAGES) { skipped += a.displayName; return@forEachIndexed }
            val src = runCatching { File(root, a.relativePath).canonicalFile }.getOrNull()
            if (src == null || !src.isFile || !src.path.startsWith(root.path + File.separator)) { skipped += a.displayName; return@forEachIndexed }
            val base = "att-" + a.id.filter { it.isLetterOrDigit() }.take(40)
            val out = File(cacheDir, "$base.jpg")
            val shrunk = shrink(src, out, MAX_BYTES) || shrink(src, out, RETRY_BYTES)
            val clean = if (shrunk || src.length() > MAX_RAW_BYTES) null else withoutMetadata(src, cacheDir, base)
            when {
                shrunk -> paths += out.absolutePath
                clean != null -> paths += clean.absolutePath
                else -> skipped += a.displayName
            }
        }
        return Prepared(paths, skipped)
    }

    /** A note for the model naming the images it will not see (never silent). */
    fun note(skipped: List<String>): String? = skipped.takeIf { it.isNotEmpty() }?.let {
        "(Images attached but not sent to the model — too large or unreadable: ${it.joinToString(", ")}. Say so to the person if they matter.)"
    }

    private fun shrink(src: File, out: File, maxBytes: Int): Boolean =
        try { ImageBudget.shrinkFile(src, out, maxBytes) && out.isFile } catch (e: Throwable) { false }

    /** HF126d: a copy of [src] that carries no EXIF/XMP/text metadata, or null when it cannot be cleaned (never the raw file for JPEG/PNG/WebP). */
    private fun withoutMetadata(src: File, cacheDir: File, base: String): File? = runCatching {
        // RV-126 b2: one bounded read (a guest-writable file that grows after the length check is refused, never
        // loaded whole), and the type is read from those same bytes.
        val bytes = src.inputStream().use { readUpTo(it, MAX_RAW_BYTES.toInt() + 1) }
        if (bytes.size > MAX_RAW_BYTES || !sniffBytes(bytes, minOf(12, bytes.size))) return null
        val head = String(bytes, 0, minOf(12, bytes.size), Charsets.ISO_8859_1)
        when {
            head.startsWith("GIF8") -> stripGif(bytes)?.let { File(cacheDir, "$base-clean.gif").apply { parentFile?.mkdirs(); writeBytes(it) } }
            bytes[0] == 0xFF.toByte() -> stripJpeg(bytes)?.let { File(cacheDir, "$base-clean.jpg").apply { parentFile?.mkdirs(); writeBytes(it) } }
            head.startsWith("\u0089PNG") -> stripPng(bytes)?.let { File(cacheDir, "$base-clean.png").apply { parentFile?.mkdirs(); writeBytes(it) } }
            else -> null // WebP (EXIF/XMP chunks + VP8X flags): left out and named rather than sent raw.
        }
    }.getOrNull()

    /**
     * Keeps a JPEG's image segments only: APP1 (EXIF, XMP), APP3–APP13, APP15 and comments are dropped; APP0 (JFIF), an
     * ICC APP2 and APP14 (Adobe colour) are kept, before the first scan and between scans alike; everything after the first EOI (multi-picture extras with their own EXIF)
     * is cut. Null when the stream is not a well-formed JPEG.
     */
    internal fun stripJpeg(b: ByteArray): ByteArray? {
        if (b.size < 4 || b[0] != 0xFF.toByte() || b[1] != 0xD8.toByte()) return null
        val out = java.io.ByteArrayOutputStream(b.size)
        out.write(b, 0, 2)
        var i = 2
        var scanned = false
        while (i + 1 < b.size) {
            if (b[i] != 0xFF.toByte()) return null
            val marker = b[i + 1].toInt() and 0xFF
            when {
                marker == 0xFF -> { i++; continue }
                marker == 0xDA -> {
                    // RV-126 b1: the scan header, then its entropy-coded data (FF00 stuffing and RSTn stay inside it),
                    // then back to walking markers — a progressive JPEG has APPn/COM segments between its scans, and
                    // those are dropped like the ones before the first scan.
                    if (i + 3 >= b.size) return null
                    val hl = ((b[i + 2].toInt() and 0xFF) shl 8) or (b[i + 3].toInt() and 0xFF)
                    if (hl < 2 || i + 2 + hl > b.size) return null
                    val data = i + 2 + hl
                    var j = data
                    while (j < b.size) {
                        if (b[j] == 0xFF.toByte()) {
                            if (j + 1 >= b.size) return null
                            val n = b[j + 1].toInt() and 0xFF
                            if (n == 0x00 || n in 0xD0..0xD7) { j += 2; continue }
                            break
                        }
                        j++
                    }
                    if (j >= b.size) return null
                    out.write(b, i, j - i)
                    scanned = true
                    i = j
                    continue
                }
                marker == 0xD9 -> {
                    if (!scanned) return null
                    out.write(b, i, 2)
                    return out.toByteArray()
                }
                marker == 0x01 || marker in 0xD0..0xD7 -> { out.write(b, i, 2); i += 2; continue }
            }
            if (i + 3 >= b.size) return null
            val len = ((b[i + 2].toInt() and 0xFF) shl 8) or (b[i + 3].toInt() and 0xFF)
            if (len < 2 || i + 2 + len > b.size) return null
            val iccApp2 = marker == 0xE2 && String(b, i + 4, minOf(11, len - 2), Charsets.ISO_8859_1) == "ICC_PROFILE"
            val drop = marker == 0xFE || (marker in 0xE1..0xEF && marker != 0xEE && !iccApp2)
            if (!drop) out.write(b, i, 2 + len)
            i += 2 + len
        }
        return null
    }

    /** Drops a PNG's metadata chunks (eXIf, tEXt, iTXt, zTXt, tIME); null when the stream is not a well-formed PNG. */
    internal fun stripPng(b: ByteArray): ByteArray? {
        if (b.size < 8) return null
        val out = java.io.ByteArrayOutputStream(b.size)
        out.write(b, 0, 8)
        var i = 8
        while (i + 12 <= b.size) {
            val len = ((b[i].toInt() and 0xFF) shl 24) or ((b[i + 1].toInt() and 0xFF) shl 16) or ((b[i + 2].toInt() and 0xFF) shl 8) or (b[i + 3].toInt() and 0xFF)
            if (len < 0 || i.toLong() + 12 + len > b.size) return null
            val type = String(b, i + 4, 4, Charsets.ISO_8859_1)
            if (type !in PNG_METADATA) out.write(b, i, 12 + len)
            i += 12 + len
            if (type == "IEND") return out.toByteArray()
        }
        // No IEND but every chunk walked to the exact end: what is left carries no metadata chunk either.
        return if (i == b.size) out.toByteArray() else null
    }

    private val PNG_METADATA = setOf("eXIf", "tEXt", "iTXt", "zTXt", "tIME")

    /**
     * RV-126 b3: a GIF's blocks with its comment extensions (0x21 0xFE) and application extensions (XMP and any other)
     * dropped; the looping blocks NETSCAPE2.0 / ANIMEXTS1.0, graphic control, plain text and image data are kept.
     * Anything after the trailer is cut. Null when the stream is not a well-formed GIF.
     */
    internal fun stripGif(b: ByteArray): ByteArray? {
        if (b.size < 13) return null
        val sig = String(b, 0, 6, Charsets.ISO_8859_1)
        if (sig != "GIF87a" && sig != "GIF89a") return null
        val packed = b[10].toInt() and 0xFF
        var i = 13 + if ((packed and 0x80) != 0) 3 * (1 shl ((packed and 7) + 1)) else 0
        if (i > b.size) return null
        val out = java.io.ByteArrayOutputStream(b.size)
        out.write(b, 0, i)
        while (i < b.size) {
            when (b[i].toInt() and 0xFF) {
                0x3B -> { out.write(0x3B); return out.toByteArray() }
                0x21 -> {
                    if (i + 1 >= b.size) return null
                    val label = b[i + 1].toInt() and 0xFF
                    val end = gifSubBlocksEnd(b, i + 2) ?: return null
                    val keep = when (label) {
                        0xFE -> false
                        0xFF -> i + 3 + 11 <= end && (b[i + 2].toInt() and 0xFF) == 11 && String(b, i + 3, 11, Charsets.ISO_8859_1) in GIF_KEPT_APPS
                        else -> true
                    }
                    if (keep) out.write(b, i, end - i)
                    i = end
                }
                0x2C -> {
                    if (i + 10 > b.size) return null
                    val p = b[i + 9].toInt() and 0xFF
                    val lzw = i + 10 + if ((p and 0x80) != 0) 3 * (1 shl ((p and 7) + 1)) else 0
                    if (lzw >= b.size) return null
                    val end = gifSubBlocksEnd(b, lzw + 1) ?: return null
                    out.write(b, i, end - i)
                    i = end
                }
                else -> return null
            }
        }
        // Every block walked to the exact end with no trailer: close it.
        out.write(0x3B)
        return out.toByteArray()
    }

    private fun gifSubBlocksEnd(b: ByteArray, start: Int): Int? {
        var k = start
        while (k < b.size) {
            val n = b[k].toInt() and 0xFF
            if (n == 0) return k + 1
            k += 1 + n
        }
        return null
    }

    private val GIF_KEPT_APPS = setOf("NETSCAPE2.0", "ANIMEXTS1.0")

    /** At most [max] bytes of [s] (InputStream.readNBytes needs API 33; minSdk is 28). */
    internal fun readUpTo(s: java.io.InputStream, max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (out.size() < max) {
            val n = s.read(buf, 0, minOf(buf.size, max - out.size()))
            if (n < 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    internal fun sniffImage(f: File): Boolean = runCatching {
        val h = ByteArray(12); val n = f.inputStream().use { it.read(h) }
        sniffBytes(h, n)
    }.getOrDefault(false)

    private fun sniffBytes(h: ByteArray, n: Int): Boolean =
        n >= 4 && ((h[0] == 0xFF.toByte() && h[1] == 0xD8.toByte()) ||
            (h[0] == 0x89.toByte() && h[1] == 'P'.code.toByte() && h[2] == 'N'.code.toByte() && h[3] == 'G'.code.toByte()) ||
            (n >= 12 && String(h, 0, 4, Charsets.ISO_8859_1) == "RIFF" && String(h, 8, 4, Charsets.ISO_8859_1) == "WEBP") ||
            String(h, 0, 4, Charsets.ISO_8859_1) == "GIF8")

    private fun defaultCache(): File = File(System.getProperty("java.io.tmpdir") ?: "/tmp", "outlaw-attach")
}
