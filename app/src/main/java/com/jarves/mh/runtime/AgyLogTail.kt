package com.jarves.mh.runtime

import java.io.File
import java.io.RandomAccessFile

/** v2j: the tail of an agy log file, never before [AgyLogTail.since]'s offset (what the file held when the turn began). Pure. */
internal object AgyLogTail {
    /**
     * At most [maxBytes] from the end of [file], and nothing before [fromOffset] (a file shorter than it was rotated: read
     * from 0). When the size bound cuts mid-line, the text starts at the next whole line; with no line break in the window,
     * at the next UTF-8 character boundary (never half a character).
     */
    fun since(file: File, fromOffset: Long, maxBytes: Int): String {
        val length = file.length()
        val floor = if (fromOffset in 0..length) fromOffset else 0L
        val start = floor.coerceAtLeast(length - maxBytes)
        if (start >= length) return ""
        return RandomAccessFile(file, "r").use { raf ->
            val cutMidLine = start > floor && start > 0L && raf.run { seek(start - 1); read() } != '\n'.code
            raf.seek(start)
            val bytes = ByteArray((length - start).toInt())
            raf.readFully(bytes)
            val newline = bytes.indexOf('\n'.code.toByte())
            val from = when {
                !cutMidLine -> 0
                // A line break before the last byte: start on the next whole line.
                newline in 0 until bytes.size - 1 -> newline + 1
                // No usable line break (one huge last line): start at the next UTF-8 character boundary.
                else -> bytes.indexOfFirst { (it.toInt() and 0xC0) != 0x80 }.coerceAtLeast(0)
            }
            String(bytes, from, bytes.size - from, Charsets.UTF_8)
        }
    }
}
