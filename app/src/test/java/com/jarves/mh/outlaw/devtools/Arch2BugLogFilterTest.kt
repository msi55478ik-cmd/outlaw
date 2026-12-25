package com.jarves.mh.outlaw.devtools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ARCH-2: the shared bug report keeps Outlaw's own diagnostic lines and drops everything that can carry content. */
class Arch2BugLogFilterTest {
    private val raw = listOf(
        "--------- beginning of main",
        "10-20 19:35:01.100  1234  1250 D ClaudeBridge: Process exited with code 0",
        "10-20 19:35:01.101  1234  1250 D ClaudeBridge: OUTPUT: {\"type\":\"assistant\",\"text\":\"mon code secret\"}",
        "10-20 19:35:01.102  1234  1250 D ClaudeBridge: TRAILING OUTPUT: la fin du message",
        "10-20 19:35:01.103  1234  1250 D ClaudeBridge: Launching command: [claude, -p, ma question privee]",
        "10-20 19:35:01.104  1234  1250 D DshBridge: Changed files: [src/secret.kt]",
        "10-20 19:35:01.105  1234  1250 W RuntimeInstaller: Checksum mismatch from the mirror; fetching from upstream",
        "10-20 19:35:01.106  1234  1251 I chromium: [INFO:CONSOLE] page text with user data",
        "10-20 19:35:01.107  1234  1252 D OkHttp: {\"messages\":[{\"content\":\"prompt\"}]}",
        "10-20 19:35:01.108  1234  1234 E AndroidRuntime: FATAL EXCEPTION: main",
        "10-20 19:35:01.109  1234  1234 E AndroidRuntime: java.lang.IllegalStateException: boom",
    ).joinToString("\n")

    @Test
    fun keepsOwnDiagnosticsAndCrashes() {
        val out = BugLogFilter.nonContent(raw)
        assertTrue(out, out.contains("Process exited with code 0"))
        assertTrue(out, out.contains("Checksum mismatch"))
        assertTrue(out, out.contains("FATAL EXCEPTION: main"))
        assertTrue(out, out.contains("java.lang.IllegalStateException: (message masqué)")) // FIX128 SHOULD-6
        assertFalse(out, out.contains("boom"))
    }

    @Test
    fun dropsEngineOutputPromptsFileListsAndForeignTags() {
        val out = BugLogFilter.nonContent(raw)
        listOf("mon code secret", "la fin du message", "ma question privee", "src/secret.kt", "page text with user data", "\"prompt\"")
            .forEach { assertFalse(it, out.contains(it)) }
    }

    /** SEC-P5e (RV-125 #6): a bridge's error trace keeps its class and frames, never its message. */
    @Test
    fun engineBridgeErrorMessagesAreMasked() {
        val trace = listOf(
            "10-20 19:36:00.000  1234  1260 E ClaudeBridge: Session failed",
            "10-20 19:36:00.000  1234  1260 E ClaudeBridge: java.lang.IllegalStateException: API error: mon prompt prive",
            "10-20 19:36:00.000  1234  1260 E ClaudeBridge: suite du message prive",
            "10-20 19:36:00.000  1234  1260 E ClaudeBridge: \tat com.jarves.mh.runtime.ClaudeRuntimeBridge.run(ClaudeRuntimeBridge.kt:288)",
            "10-20 19:36:00.000  1234  1260 E ClaudeBridge: Caused by: java.io.IOException: reponse avec texte prive",
            "10-20 19:36:00.000  1234  1260 E ClaudeBridge: \t... 3 more",
            "10-20 19:36:00.200  1234  1261 E DshBridge: kotlin.NotImplementedError: echo du message prive",
            "10-20 19:36:00.300  1234  1261 D DshBridge: SDK process exited with code 1",
        ).joinToString("\n")
        val out = BugLogFilter.nonContent(trace)
        listOf("mon prompt prive", "suite du message prive", "reponse avec texte prive", "echo du message prive")
            .forEach { assertFalse(it, out.contains(it)) }
        assertTrue(out, out.contains("ClaudeBridge: Session failed"))
        assertTrue(out, out.contains("java.lang.IllegalStateException: (message masqué)"))
        assertTrue(out, out.contains("Caused by: java.io.IOException: (message masqué)"))
        assertTrue(out, out.contains("ClaudeRuntimeBridge.kt:288"))
        assertTrue(out, out.contains("... 3 more"))
        assertTrue(out, out.contains("SDK process exited with code 1"))
    }

    @Test
    fun saysHowManyLinesWereLeftOut() {
        val out = BugLogFilter.nonContent(raw)
        assertTrue(out, out.contains("7 lignes")) // FIX128 SHOULD-6: the AndroidRuntime message is masked too (was 6)
        assertEquals("", BugLogFilter.nonContent(""))
    }
}
