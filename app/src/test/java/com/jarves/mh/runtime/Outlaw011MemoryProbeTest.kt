package com.jarves.mh.runtime

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Outlaw 0.1.1 J — perf audit P0-3: Android 14+ never sends RUNNING_LOW/CRITICAL, so Outlaw reads the memory itself
 * (on every send, and when the app leaves the screen) and answers with the same trims; a phone under 6 Go keeps a
 * 1 M-character encode cache, not 8 M. RED on fee097c7 (no reading at all).
 */
class Outlaw011MemoryProbeTest {
    private val gb = 1024L * 1024 * 1024

    @Test fun theReadingBecomesATrimLevel() {
        assertEquals(15, MemoryProbe.levelFor(availMem = 200L shl 20, threshold = 216L shl 20, lowMemory = true))
        assertEquals(10, MemoryProbe.levelFor(availMem = 300L shl 20, threshold = 216L shl 20, lowMemory = false))
        assertNull(MemoryProbe.levelFor(availMem = 2 * gb, threshold = 216L shl 20, lowMemory = false))
    }

    @Test fun aSmallPhoneKeepsASmallerCache() {
        assertEquals(1_000_000L, MemoryProbe.encodeCacheMaxChars(4 * gb))
        assertEquals(8_000_000L, MemoryProbe.encodeCacheMaxChars(8 * gb))
        assertEquals(1_000_000L, MemoryProbe.encodeCacheMaxChars(0))
    }

    @Test fun sendingAndLeavingTheScreenReadTheMemory() {
        val main = listOf(File("src/main/java/com/jarves/mh"), File("app/src/main/java/com/jarves/mh")).first { it.isDirectory }
        val vm = File(main, "ui/MainViewModel.kt").readText()
        val send = vm.substring(vm.indexOf("    fun sendPrompt(prompt: String) {"), vm.indexOf("    fun sendPrompt(prompt: String) {") + 200)
        assertTrue(send.contains("probeMemory()"))
        assertTrue(File(main, "MainActivity.kt").readText().contains("mainViewModel.probeMemory()"))
        assertTrue(File(main, "data/AppPreferences.kt").readText().contains("while (encodedChars > encodeCacheMaxChars"))
    }
}
