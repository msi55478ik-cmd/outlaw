package com.jarves.mh.tools.impl

import com.jarves.mh.runtime.Utf8ChunkDecoder
import java.io.File
import java.io.RandomAccessFile

/**
 * C1 (whole-app audit, MUST): a command's output is never read whole. A verbose build, `cat` of a big log or `yes`
 * used to be read with `readText()` before clipping, so one command could throw OutOfMemoryError (the app died, even
 * in « Auto » with nobody watching) and its log grew on disk without limit.
 *
 * - On disk: a log past [DISK_CAP_BYTES] stops the command (« sortie trop longue »).
 * - In memory: at most [MEMORY_CAP_BYTES] are read: the whole file when it fits, else its head and its tail around one
 *   marker line, read with [RandomAccessFile] like [com.jarves.mh.outlaw.tool.ProcessLedger.readTail].
 * - Live chunks are decoded with [Utf8ChunkDecoder], so an accent split across two reads stays whole.
 */
object ExecOutput {
    /** A command's log on disk may not grow past this; the command is then stopped. */
    const val DISK_CAP_BYTES: Long = 32L * 1024 * 1024

    /** At most this many bytes of a log are read into memory. */
    const val MEMORY_CAP_BYTES: Int = 2 * 1024 * 1024

    /** The share of [MEMORY_CAP_BYTES] kept from the start of a long log (the command's start); the rest is its tail. */
    const val HEAD_BYTES: Int = 512 * 1024

    /** One live read hands at most this many bytes to the listener. */
    const val CHUNK_BYTES: Int = 256 * 1024

    /** [runSplit]'s guest temp files are capped at this many 512-byte blocks (8 MiB) with `ulimit -f`. */
    const val SPLIT_FILE_CAP_BLOCKS: Int = 16_384

    /** Exit status of a command killed by SIGXFSZ (128 + 25): it passed the `ulimit -f` cap. */
    const val EXIT_FILE_TOO_BIG: Int = 153

    /**
     * The tool-card summary word for a command stopped at the cap. The chat translates it for display (like the
     * bridges' English placeholders, see AgentTurnReducer), so the person reads « sortie trop longue » in French.
     */
    const val TOO_LONG_SUMMARY: String = "output too long"

    /** The line the model reads when a command was stopped at the cap. */
    fun tooLongStatus(capBytes: Long = DISK_CAP_BYTES): String =
        "stopped: output too long (more than ${capBytes / (1024 * 1024)} MB); only the start and the end are shown"

    data class Read(val text: String, val omittedBytes: Long) {
        val clipped: Boolean get() = omittedBytes > 0
    }

    /** The file's text, whole when it is at most [memoryCap] bytes, else its head and tail around a marker line. */
    fun read(file: File, memoryCap: Int = MEMORY_CAP_BYTES, headBytes: Int = HEAD_BYTES): Read {
        if (!file.isFile) return Read("", 0)
        RandomAccessFile(file, "r").use { raf ->
            val len = raf.length()
            if (len <= memoryCap) {
                val all = ByteArray(len.toInt())
                raf.readFully(all)
                return Read(String(all, Charsets.UTF_8), 0)
            }
            val headLen = headBytes.coerceIn(0, memoryCap)
            val tailLen = memoryCap - headLen
            val head = ByteArray(headLen)
            raf.seek(0)
            raf.readFully(head)
            val tail = ByteArray(tailLen)
            raf.seek(len - tailLen)
            raf.readFully(tail)
            val headEnd = utf8HeadEnd(head)
            val tailStart = utf8TailStart(tail)
            val omitted = len - headEnd - (tailLen - tailStart)
            return Read(
                String(head, 0, headEnd, Charsets.UTF_8) +
                    "\n… [$omitted bytes omitted: output too long] …\n" +
                    String(tail, tailStart, tailLen - tailStart, Charsets.UTF_8),
                omitted,
            )
        }
    }

    /** True once [file] is longer than [cap]: the command writing it must be stopped. */
    fun overCap(file: File, cap: Long = DISK_CAP_BYTES): Boolean = file.isFile && file.length() > cap

    /**
     * Appends [chunk] to [log] while it is under [cap]; past it, writes one marker line and nothing more. False once
     * the cap is reached (the caller may stop the command).
     */
    fun appendCapped(log: File, chunk: String, cap: Long = DISK_CAP_BYTES): Boolean {
        val len = if (log.isFile) log.length() else 0L
        if (len >= cap) return false
        val bytes = chunk.toByteArray(Charsets.UTF_8)
        val room = cap - len
        return if (bytes.size <= room) {
            log.appendBytes(bytes)
            true
        } else {
            log.appendBytes(bytes.copyOf(utf8HeadEnd(bytes.copyOf(room.toInt()))))
            log.appendText("\n… [output too long: log stopped] …\n")
            false
        }
    }

    /** Reads what a growing [file] gained since the last call and hands it, decoded, to [onOutput]. */
    class LiveTail(private val file: File, private val onOutput: (String) -> Unit) {
        private val decoder = Utf8ChunkDecoder()
        var position: Long = 0
            private set

        /** Reads at most [CHUNK_BYTES]; returns the number of bytes read. */
        fun pump(): Int {
            if (!file.isFile) return 0
            val len = file.length()
            if (len <= position) return 0
            RandomAccessFile(file, "r").use { raf ->
                raf.seek(position)
                val bytes = ByteArray((len - position).coerceAtMost(CHUNK_BYTES.toLong()).toInt())
                raf.readFully(bytes)
                position += bytes.size
                val text = decoder.decode(bytes, bytes.size)
                if (text.isNotEmpty()) onOutput(text)
                return bytes.size
            }
        }
    }

    /** Index just past the last complete UTF-8 character in [b] (an incomplete sequence at the end is left out). */
    internal fun utf8HeadEnd(b: ByteArray): Int {
        var i = b.size
        var back = 0
        while (i > 0 && back < 4 && (b[i - 1].toInt() and 0xC0) == 0x80) { i--; back++ }
        if (i == 0) return b.size
        val lead = b[i - 1].toInt() and 0xFF
        if (lead < 0x80) return if (back == 0) b.size else i
        val need = when {
            lead >= 0xF0 -> 4
            lead >= 0xE0 -> 3
            lead >= 0xC0 -> 2
            else -> 1
        }
        return if (need == back + 1) b.size else i - 1
    }

    /** Index of the first byte in [b] that starts a UTF-8 character (continuation bytes at the start are skipped). */
    internal fun utf8TailStart(b: ByteArray): Int {
        var i = 0
        while (i < b.size && i < 4 && (b[i].toInt() and 0xC0) == 0x80) i++
        return i
    }
}
