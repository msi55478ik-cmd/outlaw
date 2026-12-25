package com.jarves.mh.ui.obsidian

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * Outlaw 0.1.1 R3 (Guest's design review 2026-10-31 10:47): a failed step never says the harness's own names
 * (« JSON hook "jsonhook__outlaw-app…" », hook ids, raw exceptions) — it says what happened in plain words; the raw
 * text stays one tap away.
 */
class Outlaw011HumanErrorsTest {
    private fun reason(out: String) = ToolFailure.explain("run_command", out, "npm test").reason.name

    @Test fun anApprovalHookThatTimedOutIsAnExpiredApproval() {
        assertEquals("APPROVAL_TIMEOUT", reason("JSON hook \"jsonhook__outlaw-approval\" timed out after 600s"))
        assertEquals("APPROVAL_TIMEOUT", reason("hook jsonhook__outlaw-app: deadline exceeded"))
    }

    @Test fun harnessInternalsAndExceptionsAreAnInterruptedAction() {
        assertEquals("INTERRUPTED", reason("JSON hook \"jsonhook__outlaw-app\" failed: unexpected end of JSON input"))
        assertEquals("INTERRUPTED", reason("java.lang.IllegalStateException: stream closed\n\tat com.jarves.mh.runtime.X.run(X.kt:12)"))
        assertEquals("INTERRUPTED", reason("Traceback (most recent call last):\n  File \"x.py\", line 1"))
    }

    @Test fun theWordsArePlainInEveryLanguage() {
        val res = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }
        val dirs = listOf("values", "values-fr", "values-es", "values-ar", "values-hi", "values-ru", "values-zh")
        for (d in dirs) {
            val xml = File(res, d).listFiles()!!.filter { it.name.endsWith(".xml") }.joinToString("\n") { it.readText() }
            for (name in listOf("chatfix_fail_approval_timeout", "chatfix_fail_interrupted")) {
                val v = Regex("<string name=\"$name\">([^<]*)</string>").find(xml)?.groupValues?.get(1)
                assertFalse("$d/$name missing", v.isNullOrBlank())
                for (bad in listOf("hook", "json", "exception", "stack", "timeout")) assertFalse("$d/$name « $v »", v!!.contains(bad, ignoreCase = true))
            }
        }
        assertEquals("Délai d’autorisation expiré", Regex("<string name=\"chatfix_fail_approval_timeout\">([^<]*)</string>")
            .find(File(res, "values-fr").listFiles()!!.joinToString("\n") { it.readText() })?.groupValues?.get(1))
    }
}
