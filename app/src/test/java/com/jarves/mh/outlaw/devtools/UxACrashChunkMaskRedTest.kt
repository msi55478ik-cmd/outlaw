package com.jarves.mh.outlaw.devtools

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * UxA S2 (RV-FIX128 SHOULD-2): a crash message continued in a later logcat chunk (new millisecond stamp, same pid, tid
 * and tag) stays masked, for AndroidRuntime and for the engine bridges. Runs the real [BugLogFilter]. Red on 3f049946:
 * the trace was keyed on the timestamp, so the continuation fell out of the trace and was kept verbatim.
 */
class UxACrashChunkMaskRedTest {
    private fun crash(tag: String) = listOf(
        "10-21 06:30:00.000  4321  4321 E $tag: java.lang.IllegalStateException: résume mon prompt secret",
        "10-21 06:30:00.001  4321  4321 E $tag: deuxième morceau du texte secret",
        "10-21 06:30:00.001  4321  4321 E $tag: \tat com.jarves.mh.ui.MainViewModel.send(MainViewModel.kt:42)",
        "10-21 06:30:00.002  4321  4321 E $tag: Caused by: org.json.JSONException: Value mon-api-key at 0",
        "10-21 06:30:00.003  4321  4321 E $tag: suite de la clé secrète",
        "10-21 06:30:00.003  4321  4321 E $tag: \t... 7 more",
        "10-21 06:30:00.004  4321  4321 I $tag: process exited with code 1",
    ).joinToString("\n")

    @Test
    fun aContinuationWithANewStampStaysMaskedForAndroidRuntime() = check("AndroidRuntime")

    @Test
    fun aContinuationWithANewStampStaysMaskedForAnEngineBridge() = check("ClaudeBridge")

    private fun check(tag: String) {
        val out = BugLogFilter.nonContent(crash(tag))
        listOf("prompt secret", "texte secret", "mon-api-key", "clé secrète").forEach { assertFalse("$tag: $it\n$out", out.contains(it)) }
        assertTrue(out, out.contains("java.lang.IllegalStateException: (message masqué)"))
        assertTrue(out, out.contains("MainViewModel.kt:42"))
        assertTrue(out, out.contains("... 7 more"))
        assertTrue("the thread's next log at another priority ends the trace", out.contains("process exited with code 1"))
    }
}
