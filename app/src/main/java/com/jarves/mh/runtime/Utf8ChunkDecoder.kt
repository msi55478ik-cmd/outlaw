package com.jarves.mh.runtime

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction

/**
 * Decodes UTF-8 read in fixed-size chunks from an agent's output file. A chunk boundary can
 * fall inside a multi-byte character (é, à, «, emoji); decoding each chunk on its own turned
 * those into U+FFFD in the chat. The incomplete tail is held back until the next chunk.
 *
 * AGYCUT2 (1.4.2, Guest spec v2 bug fix 4): a STRICT incremental decoder. Malformed bytes (a stray framing byte, a
 * broken sequence) are dropped — never turned into U+FFFD or a look-alike character in the reply — and counted in
 * [droppedBytes]; a sequence cut by the chunk boundary waits for its continuation bytes.
 */
internal class Utf8ChunkDecoder {
    private val decoder = Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
    private var carry = ByteArray(0)

    /** Malformed bytes dropped so far (for the journal). */
    var droppedBytes: Long = 0
        private set

    fun decode(bytes: ByteArray, count: Int): String {
        val all = if (carry.isEmpty()) bytes.copyOf(count) else carry + bytes.copyOf(count)
        val input = ByteBuffer.wrap(all)
        var out = CharBuffer.allocate(all.size + 2)
        decoder.reset()
        while (true) {
            val r = decoder.decode(input, out, false)
            when {
                r.isUnderflow -> break
                r.isOverflow -> out = CharBuffer.allocate(out.capacity() * 2).also { bigger -> out.flip(); bigger.put(out) }
                r.isMalformed || r.isUnmappable -> { input.position(input.position() + r.length()); droppedBytes += r.length() }
            }
        }
        // What is left is an incomplete sequence (at most 3 bytes) waiting for the next chunk.
        carry = ByteArray(input.remaining()).also { input.get(it) }
        if (carry.size > 3) { droppedBytes += carry.size; carry = ByteArray(0) }
        out.flip()
        return out.toString()
    }
}
