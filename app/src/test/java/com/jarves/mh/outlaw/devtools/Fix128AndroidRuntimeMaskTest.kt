package com.jarves.mh.outlaw.devtools

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * FIX128 (RV-ARCHH SHOULD-6): an AndroidRuntime crash in the bug report's logcat keeps its class, « FATAL EXCEPTION »,
 * the process line and the stack frames, never the exception message (which can echo a prompt or a provider error).
 * Runs the real [BugLogFilter]. Red on c0cf1dec: AndroidRuntime was not masked and kept the message.
 */
class Fix128AndroidRuntimeMaskTest {
    @Test
    fun anAndroidRuntimeCrashKeepsItsClassAndFramesButNotItsMessage() {
        val crash = listOf(
            "10-21 06:30:00.000  4321  4321 E AndroidRuntime: FATAL EXCEPTION: main",
            "10-21 06:30:00.000  4321  4321 E AndroidRuntime: Process: com.jarves.mh, PID: 4321",
            "10-21 06:30:00.000  4321  4321 E AndroidRuntime: java.lang.IllegalArgumentException: résume mon prompt secret",
            "10-21 06:30:00.000  4321  4321 E AndroidRuntime: suite du texte secret",
            "10-21 06:30:00.000  4321  4321 E AndroidRuntime: \tat com.jarves.mh.ui.MainViewModel.send(MainViewModel.kt:42)",
            "10-21 06:30:00.000  4321  4321 E AndroidRuntime: Caused by: org.json.JSONException: Value mon-api-key at 0",
            "10-21 06:30:00.000  4321  4321 E AndroidRuntime: \t... 7 more",
        ).joinToString("\n")
        val out = BugLogFilter.nonContent(crash)
        listOf("prompt secret", "suite du texte secret", "mon-api-key").forEach { assertFalse(it, out.contains(it)) }
        assertTrue(out, out.contains("FATAL EXCEPTION: main"))
        assertTrue(out, out.contains("Process: com.jarves.mh, PID: 4321"))
        assertTrue(out, out.contains("java.lang.IllegalArgumentException: (message masqué)"))
        assertTrue(out, out.contains("Caused by: org.json.JSONException: (message masqué)"))
        assertTrue(out, out.contains("MainViewModel.kt:42"))
        assertTrue(out, out.contains("... 7 more"))
    }
}
