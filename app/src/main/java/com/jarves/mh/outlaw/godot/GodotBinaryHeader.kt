package com.jarves.mh.outlaw.godot

import com.github.luben.zstd.Zstd
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Reads Godot 4.x binary-resource headers and property boundaries, never instantiates a Resource. Fail closed. */
internal object GodotBinaryHeader {
    const val MAX_BYTES = 64 * 1024 * 1024
    private const val MAX_STR = 1 shl 20
    private class Bad : RuntimeException()
    private fun reject(): Nothing = throw Bad()

    private class Reader(raw: ByteArray) {
        val data: ByteArray
        val b: ByteBuffer
        init {
            data = when (String(raw.copyOfRange(0, minOf(4, raw.size)), Charsets.US_ASCII)) {
                "RSRC" -> raw
                "RSCC" -> unpack(raw)
                else -> reject()
            }
            b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
            if (raw.size < 4 || data.size < 4) reject()
            b.position(if (raw[2] == 'C'.code.toByte()) 0 else 4)
        }
        private fun unpack(raw: ByteArray): ByteArray {
            val r = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
            if (raw.size < 16) reject()
            r.position(4)
            val mode = r.int; val block = r.int; val total = r.int
            if (mode != 2 || block != 4096 || total < 4 || total > MAX_BYTES) reject()
            val count = total / block + 1
            if (count > (raw.size - 16) / 4) reject()
            val sizes = IntArray(count) { r.int.also { n -> if (n <= 0) reject() } }
            var start = 16 + 4L * count
            val out = ByteArray(total)
            for (i in sizes.indices) {
                val n = sizes[i]
                if (start + n > raw.size) reject()
                val destSize = minOf(block, total - i * block)
                if (destSize <= 0) { if (n != 0) reject(); continue }
                val compressed = raw.copyOfRange(start.toInt(), (start + n).toInt())
                val dest = ByteArray(destSize)
                val decoded = Zstd.decompress(dest, compressed)
                if (Zstd.isError(decoded) || decoded != destSize.toLong()) reject()
                dest.copyInto(out, i * block)
                start += n
            }
            if (start != raw.size.toLong() - 4 || !raw.copyOfRange(start.toInt(), raw.size).contentEquals(byteArrayOf(82, 83, 67, 67))) reject()
            return out
        }
        fun u32(): Long { if (b.remaining() < 4) reject(); return b.int.toLong() and 0xffffffffL }
        fun u64(): Long { if (b.remaining() < 8) reject(); return b.long }
        fun skip(n: Long) { if (n < 0 || n > b.remaining()) reject(); b.position(b.position() + n.toInt()) }
        fun string(): String {
            val n = u32()
            if (n > MAX_STR) reject()
            if (n > b.remaining()) reject()
            val bytes = ByteArray(n.toInt()); b.get(bytes)
            return String(bytes, 0, if (bytes.lastOrNull() == 0.toByte()) bytes.size - 1 else bytes.size, Charsets.UTF_8)
        }
        fun seek(n: Long) { if (n < 0 || n > data.size - 8) reject(); b.position(n.toInt()) }
    }

    /** Script properties with a NIL value are Godot's generated defaults; non-NIL (or a Script dependency) refuses. */
    fun safe(file: File, importer: String): Boolean =
        file.isFile && !java.nio.file.Files.isSymbolicLink(file.toPath()) && file.length() in 100L..MAX_BYTES.toLong() &&
            runCatching { file.readBytes() }.getOrNull()?.let { safe(it, importer) } == true

    /** R8b: the check on bytes already read (the pre-flight's pinned copy), so the bytes judged are the bytes pinned. */
    fun safe(bytes: ByteArray, importer: String): Boolean = runCatching {
        val expected = when (importer) {
            "font_data_dynamic", "font_data_bmfont", "font_data_image" -> setOf("FontFile")
            "wav" -> setOf("AudioStreamWAV")
            "oggvorbisstr" -> setOf("AudioStreamOggVorbis")
            "mp3" -> setOf("AudioStreamMP3")
            "csv_translation" -> setOf("Translation", "OptimizedTranslation")
            else -> return false
        }
        if (bytes.size !in 100..MAX_BYTES) return false
        val r = Reader(bytes)
        if (r.u32() != 0L || r.u32() > 1L) reject() // endian, real64
        val major = r.u32(); r.u32(); val fmt = r.u32()
        if (major != 4L || fmt !in 1L..6L) reject()
        if (r.string() !in expected) reject()
        if (r.u64() != 0L) reject() // imported subset has no extra metadata block
        val flags = r.u32()
        if (flags and 8L != 0L || flags and 0xfffffff0L != 0L) reject() // script class or unknown flags
        r.u64() // uid
        repeat(11) { r.u32() }
        val count = r.u32()
        if (count > 65536) reject()
        val strings = List(count.toInt()) { r.string() }
        val externals = r.u32()
        if (externals != 0L) reject()
        val internals = r.u32()
        if (internals == 0L || internals > 4096L) reject()
        val offsets = List(internals.toInt()) { r.string(); r.u64() }
        val footer = r.data.size - 4
        if (footer < 0 || !r.data.copyOfRange(footer, r.data.size).contentEquals("RSRC".toByteArray())) reject()
        if (offsets.any { it < 0 || it >= footer } || offsets.zipWithNext().any { it.first >= it.second }) reject()
        val allowedSub = if (importer == "oggvorbisstr") setOf("OggPacketSequence") else emptySet()
        for ((index, offset) in offsets.withIndex()) {
            r.seek(offset)
            val type = r.string()
            if (type !in (if (index == offsets.lastIndex) expected else allowedSub)) reject()
            val propertyCount = r.u32()
            if (propertyCount > 100000L) reject()
            repeat(propertyCount.toInt()) {
                val name = readName(r, strings)
                val pos = r.b.position()
                val kind = r.u32()
                r.b.position(pos)
                if (name == "script" && kind != 1L) reject()
                skipVariant(r, strings, 0, fmt.toInt(), if (flags and 4L != 0L) 8 else 4, index)
            }
            if (r.b.position().toLong() != (offsets.getOrNull(index + 1) ?: footer.toLong())) reject()
        }
        true
    }.getOrDefault(false)

    private fun readName(r: Reader, strings: List<String>): String {
        val id = r.u32()
        if (id and 0x80000000L != 0L) {
            val n = id and 0x7fffffffL
            if (n > MAX_STR || n > r.b.remaining()) reject()
            val bytes = ByteArray(n.toInt()); r.b.get(bytes)
            return String(bytes, 0, if (bytes.lastOrNull() == 0.toByte()) bytes.size - 1 else bytes.size, Charsets.UTF_8)
        }
        if (id >= strings.size) reject()
        return strings[id.toInt()]
    }

    private fun skipVariant(r: Reader, strings: List<String>, depth: Int, fmt: Int, real: Int, currentIndex: Int) {
        if (depth > 32) reject()
        val type = r.u32().toInt()
        when (type) {
            1, 42, 43 -> Unit // NIL, callable, signal
            2, 3, 23 -> r.skip(4)
            4 -> r.skip(real.toLong())
            5, 44 -> r.string()
            10 -> r.skip((2 * real).toLong())
            11, 50 -> r.skip((4 * real).toLong())
            12 -> r.skip((3 * real).toLong())
            13, 14 -> r.skip((4 * real).toLong()) // Plane has d, Quaternion has w
            15, 18 -> r.skip((6 * real).toLong())
            16 -> r.skip((9 * real).toLong())
            17 -> r.skip((12 * real).toLong())
            52 -> r.skip((16 * real).toLong())
            20 -> r.skip(16)
            40, 41, 45 -> r.skip(8)
            46 -> r.skip(16)
            47 -> r.skip(12)
            51 -> r.skip(16)
            22 -> {
                val n = r.u32()
                val nodes = n and 0xffffL
                val sub = ((n shr 16) and 0x7fffL) + if (fmt < 3) 1L else 0L
                if (nodes + sub > 100000) reject()
                repeat((nodes + sub).toInt()) { readName(r, strings) }
            }
            24 -> when (r.u32()) {
                0L -> Unit
                2L -> { val index = r.u32(); if (index >= currentIndex) reject() }
                1L, 3L -> reject() // inline / indexed external resource, even when table count was zero
                else -> reject()
            }
            26, 30 -> {
                val n = r.u32() and 0x7fffffffL
                if (n > 100000) reject()
                val times = n * if (type == 26) 2 else 1
                repeat(times.toInt()) { skipVariant(r, strings, depth + 1, fmt, real, currentIndex) }
            }
            31 -> { val n = r.u32(); r.skip(n + ((4 - n % 4) % 4)) }
            32, 33, 36, 48, 49 -> { val n = r.u32(); val unit = when (type) {32, 33 -> 4; 36 -> 16; else -> 8}; r.skip(n * unit) }
            35, 37, 53 -> { val n = r.u32(); val unit = when (type) {35 -> 3; 37 -> 2; else -> 4}; r.skip(n * unit * real) }
            34 -> { val n = r.u32(); if (n > 100000) reject(); repeat(n.toInt()) { r.string() } }
            else -> reject()
        }
    }
}
