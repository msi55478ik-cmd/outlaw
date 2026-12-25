package com.jarves.mh.outlaw.devtools

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ARCH-H (RV-125b #6): under the engine tags, a throwable header whose class does not end in Exception/Error/Throwable
 * (a provider's own failure type) kept its message, which can echo a prompt. Any `<fqcn>: …` is now masked.
 * Runs the real filter. Old public API only: RED on b71660fc.
 */
class ArchHBugLogFqcnMaskTest {
    @Test fun anOddlyNamedThrowableUnderAnEngineTagLosesItsMessage() {
        val log = "10-21 02:00:00.000  123  456 E ClaudeBridge: com.example.provider.ProviderFailure: my secret prompt text\n" +
            "10-21 02:00:00.000  123  456 E ClaudeBridge: \tat com.example.provider.Http.call(Http.kt:12)"
        val out = BugLogFilter.nonContent(log)
        assertFalse(out, out.contains("secret prompt"))
        assertTrue(out, out.contains("com.example.provider.ProviderFailure: (message masqué)"))
        assertTrue("stack frames stay", out.contains("Http.call(Http.kt:12)"))
    }

    @Test fun ordinaryEngineLinesAndOtherTagsAreUntouched() {
        val log = "10-21 02:00:00.000  123  456 I ClaudeBridge: exit code 1 after 3 s\n" +
            "10-21 02:00:00.000  123  456 I RuntimeInstaller: com.jarves.mh.Step: unpacked 3 files"
        val out = BugLogFilter.nonContent(log)
        assertTrue(out, out.contains("exit code 1 after 3 s"))
        assertTrue("not an engine tag: kept as is", out.contains("com.jarves.mh.Step: unpacked 3 files"))
    }
}
