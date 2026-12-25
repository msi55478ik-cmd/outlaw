package com.jarves.mh.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** OUTLAW 0.2.1 engine updates: what a newer engine is read from, and the checks its answer must pass. */
class EngineUpdateSourcesTest {
    private val sha = "7cae317f" + "0".repeat(112) + "00f374c7"
    private fun manifest(v: String = "1.5.0", url: String = "https://storage.googleapis.com/antigravity-public/antigravity-cli/$v-5544/linux-arm/cli_linux_arm64.tar.gz", s: String = sha) =
        """{"version":"$v","url":"$url","sha512":"$s"}"""

    @Test fun googlesManifestBecomesABuildOnlyWhenEveryFieldChecksOut() {
        val b = EngineUpdateSources.parseAgyManifest(manifest())!!
        assertEquals("1.5.0", b.version)
        assertEquals(sha, b.sha512)
        assertNull(EngineUpdateSources.parseAgyManifest(manifest(url = "https://evil.example/antigravity-cli/1.5.0-1/linux-arm/cli_linux_arm64.tar.gz")))
        assertNull(EngineUpdateSources.parseAgyManifest(manifest(url = "https://storage.googleapis.com/antigravity-public/antigravity-cli/1.5.0-1/darwin/cli.tar.gz")))
        assertNull(EngineUpdateSources.parseAgyManifest(manifest(url = "https://storage.googleapis.com/antigravity-public/antigravity-cli/1.4.0-1/linux-arm/cli_linux_arm64.tar.gz")))
        assertNull(EngineUpdateSources.parseAgyManifest(manifest(s = "abc")))
        assertNull(EngineUpdateSources.parseAgyManifest(manifest(v = "1.5.0-rc1")))
        assertNull(EngineUpdateSources.parseAgyManifest("<html>"))
        assertNull(EngineUpdateSources.parseAgyManifest(null))
    }

    @Test fun npmLatestIsAPlainReleaseOrNothing() {
        assertEquals("2.6.0", EngineUpdateSources.parseNpmLatest("""{"name":"x","version":"2.6.0"}"""))
        assertNull(EngineUpdateSources.parseNpmLatest("""{"version":"2.6.0-beta.1"}"""))
        assertNull(EngineUpdateSources.parseNpmLatest("oops"))
    }

    @Test fun newerComparesNumbersNotText() {
        assertTrue(EngineUpdateSources.newer("1.4.12", "1.4.9"))
        assertTrue(EngineUpdateSources.newer("2.0.0", "1.99.99"))
        assertFalse(EngineUpdateSources.newer("1.4.12", "1.4.12"))
        assertFalse(EngineUpdateSources.newer("1.3.4", "1.4.12"))
        assertFalse(EngineUpdateSources.newer("nope", "1.0.0"))
    }

    @Test fun theQuietCheckRunsAtMostOnceADay() {
        val day = EngineUpdateSources.CHECK_EVERY_MS
        assertTrue(EngineUpdateSources.dailyCheckDue(0L, 1_000L))
        assertFalse(EngineUpdateSources.dailyCheckDue(10_000L, 10_000L + day - 1))
        assertTrue(EngineUpdateSources.dailyCheckDue(10_000L, 10_000L + day))
        assertTrue(EngineUpdateSources.dailyCheckDue(10_000L, 5_000L))
    }
}
