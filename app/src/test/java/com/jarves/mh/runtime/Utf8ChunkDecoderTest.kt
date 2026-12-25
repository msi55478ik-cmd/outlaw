package com.jarves.mh.runtime

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Test

/** AUDIT-1 #5: French text and emoji split across 16 KB reads must not turn into U+FFFD. */
class Utf8ChunkDecoderTest {
    @Test
    fun anyChunkingDecodesToTheOriginalText() {
        val text = "Voilà « l'été » à Abidjan — ça marche ! 😀🇫🇷 ünïcødé 中文 ".repeat(40)
        val bytes = text.encodeToByteArray()
        val random = Random(41)
        repeat(300) {
            val decoder = Utf8ChunkDecoder()
            val out = StringBuilder()
            var offset = 0
            while (offset < bytes.size) {
                val size = minOf(bytes.size - offset, 1 + random.nextInt(7))
                val chunk = ByteArray(16) { 0x55 }
                bytes.copyInto(chunk, 0, offset, offset + size)
                out.append(decoder.decode(chunk, size))
                offset += size
            }
            assertEquals(text, out.toString())
        }
    }
}
