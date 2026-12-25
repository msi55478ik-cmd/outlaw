package com.jarves.mh.runtime

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** AGY-FIX: agy is pinned at every layer (AgyPin + RuntimeInstaller + the app start). */
class AgyPinTest {
    private val pinned = AgyPin.VERSION
    private val fp = AgyPin.fingerprint(217_000_000L, 1_700_000_000_000L)

    @Test fun pinnedReleaseIsGooglesOfficialBuildWithAChecksum() {
        assertTrue(AgyPin.URL.startsWith("https://storage.googleapis.com/antigravity-public/antigravity-cli/$pinned-"))
        assertTrue(AgyPin.URL.endsWith("/linux-arm/cli_linux_arm64.tar.gz"))
        assertTrue(AgyPin.SHA512.matches(Regex("[0-9a-f]{128}")))
    }

    @Test fun unchangedPinnedBuildIsOk() {
        assertEquals(AgyPin.Action.OK, AgyPin.check(pinned, 217_000_000L, 1_700_000_000_000L, fp))
    }

    @Test fun anotherVersionIsReinstalled() {
        // Oct 14: the phone ran 1.3.5 after Outlaw's own startup update.
        assertEquals(AgyPin.Action.REINSTALL, AgyPin.check("1.3.5", 217_000_000L, 1L, fp))
        assertEquals(AgyPin.Action.REINSTALL, AgyPin.check("1.3.6", 217_000_000L, 1L, null))
    }

    @Test fun binarySwappedBehindTheMarkerIsReinstalled() {
        assertEquals(AgyPin.Action.REINSTALL, AgyPin.check(pinned, 218_500_000L, 1_700_000_000_000L, fp))
        assertEquals(AgyPin.Action.REINSTALL, AgyPin.check(pinned, 217_000_000L, 1_800_000_000_000L, fp))
    }

    @Test fun olderInstallOfThePinIsAdoptedNotReinstalled() {
        assertEquals(AgyPin.Action.ADOPT, AgyPin.check(pinned, 217_000_000L, 1L, null))
        assertEquals(AgyPin.Action.ADOPT, AgyPin.check(" $pinned\n", 217_000_000L, 1L, " "))
    }

    @Test fun missingBinaryOrMarkerIsNotInstalled() {
        assertEquals(AgyPin.Action.NOT_INSTALLED, AgyPin.check(pinned, null, null, fp))
        assertEquals(AgyPin.Action.NOT_INSTALLED, AgyPin.check(null, 10L, 1L, fp))
        assertEquals(AgyPin.Action.NOT_INSTALLED, AgyPin.check(pinned, 0L, 1L, fp))
    }

    @Test fun onlyKnownBuildsAreAcceptedAndNothingIsOfferedOnTheCurrentPin() {
        // 0.2.1: the pin is a fixed list of known builds (1.4.12 current, 1.3.4 the way back), never Google's newest.
        assertEquals(listOf("1.4.12", "1.3.4"), AgyPin.BUILDS.map { it.version })
        assertEquals(AgyPin.CURRENT.version, pinned)
        assertTrue(AgyPin.updateAllowed(pinned))
        assertTrue(AgyPin.updateAllowed("1.3.4"))
        assertFalse(AgyPin.updateAllowed("1.3.5"))
        assertFalse(AgyPin.updateAllowed("9.9.9"))
        assertNull(AgyPin.updateOffered())
        assertNull(AgyPin.updateOffered(pinned))
        assertNull(AgyPin.updateOffered("9.9.9"))
    }

    @Test fun everyKnownBuildIsGooglesOfficialArchiveWithItsOwnChecksum() {
        AgyPin.BUILDS.forEach { b ->
            assertTrue(b.url.startsWith("https://storage.googleapis.com/antigravity-public/antigravity-cli/${b.version}-"))
            assertTrue(b.url.endsWith("/linux-arm/cli_linux_arm64.tar.gz"))
            assertTrue(b.sha512.matches(Regex("[0-9a-f]{128}")))
        }
        assertEquals(AgyPin.BUILDS.size, AgyPin.BUILDS.map { it.sha512 }.toSet().size)
        assertEquals(AgyPin.CURRENT, AgyPin.Build(AgyPin.VERSION, AgyPin.URL, AgyPin.SHA512))
    }

    @Test fun goingBackIsOneGestureAndTheStartCheckKeepsIt() {
        assertEquals("1.3.4", AgyPin.rollbackOffered(pinned))
        assertNull(AgyPin.rollbackOffered("1.3.4"))
        // After « Revenir », 1.3.4 is the target: the start check keeps it and offers the update.
        val old = AgyPin.fingerprint(217_000_000L, 1L, "1.3.4")
        assertEquals(AgyPin.Action.OK, AgyPin.check("1.3.4", 217_000_000L, 1L, old, chosen = "1.3.4"))
        assertEquals(pinned, AgyPin.updateOffered("1.3.4"))
        // Without a recorded choice, an old 1.3.4 install is moved to the current pin (the app update).
        assertEquals(AgyPin.Action.REINSTALL, AgyPin.check("1.3.4", 217_000_000L, 1L, old))
        // An unknown recorded choice never selects anything but the current pin.
        assertEquals(AgyPin.CURRENT, AgyPin.target("6.6.6"))
    }

    private val main: File = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
    private fun source(path: String) = File(main, "java/com/jarves/mh/$path").readText()

    /**
     * 0.2.1 (Guest « un système pour pouvoir mettre à jour les moteurs »): Google's manifest is now read — but only through
     * EngineUpdateSources, only when the person checks or taps « Mettre à jour », never by the start check (which still
     * holds the recorded build), and its answer must pass the same checks as a known build.
     */
    @Test fun googlesManifestIsReadOnlyOnThePersonsCheckOrUpdate() {
        val installer = source("runtime/RuntimeInstaller.kt")
        assertFalse(installer.contains("antigravity-cli-auto-updater"))
        assertFalse(installer.contains("manifests/linux_arm64"))
        val reads = Regex("EngineUpdateSources\\.AGY_MANIFEST_URL").findAll(installer).map { it.range.first }.toList()
        assertEquals(2, reads.size)
        fun owner(at: Int) = Regex("fun (\\w+)\\(").findAll(installer.substring(0, at)).last().groupValues[1]
        assertEquals(setOf("checkAgentUpdates", "updateAgy"), reads.map(::owner).toSet())
        val enforce = installer.substring(installer.indexOf("fun enforceAgyPin("))
        val enforceBody = enforce.substring(0, enforce.indexOf("\n    }\n"))
        assertFalse(enforceBody.contains("EngineUpdateSources"))
        assertFalse(enforceBody.contains("fetchText"))
        assertTrue(installer.contains("AgyPin.updateAllowed(expectedVersion, offered)"))
    }

    @Test fun aNewerBuildFromGooglesManifestIsRecordedAndHeldByTheStartCheck() {
        val newer = AgyPin.Build("1.5.0", "https://storage.googleapis.com/antigravity-public/antigravity-cli/1.5.0-123/linux-arm/cli_linux_arm64.tar.gz", "a".repeat(128))
        val choice = AgyPin.choiceOf(newer)
        assertEquals(newer, AgyPin.target(choice))
        assertEquals("1.3.4", AgyPin.choiceOf(AgyPin.PREVIOUS))
        assertTrue(AgyPin.updateAllowed("1.5.0", newer))
        assertFalse(AgyPin.updateAllowed("1.5.1", newer))
        // A tampered record (another host) falls back to the current pin.
        assertEquals(AgyPin.CURRENT, AgyPin.target(choice.replace("storage.googleapis.com", "evil.example")))
    }

    @Test fun agyOwnUpdaterOffIsSetAfterTheCallersEnvironment() {
        val installer = source("runtime/RuntimeInstaller.kt")
        val putAll = installer.indexOf("putAll(environment)")
        val off = installer.indexOf("put(\"AGY_CLI_DISABLE_AUTO_UPDATE\", \"true\")")
        assertTrue(putAll > 0 && off > putAll)
        assertEquals(1, Regex("AGY_CLI_DISABLE_AUTO_UPDATE").findAll(installer).count())
    }

    @Test fun appStartEnforcesThePinInsteadOfUpdating() {
        val vm = source("ui/MainViewModel.kt")
        val start = vm.substring(vm.indexOf("private fun refreshAntigravityAtStartup()"))
        val body = start.substring(0, start.indexOf("\n    }\n") + 6)
        assertTrue(body.contains("installer.enforceAgyPin()"))
        assertFalse(body.contains("updateAgent("))
        assertFalse(vm.contains("latestAgyVersionOrNull"))
    }

    @Test fun guestResolversListsNameserversOnly() {
        val root = Files.createTempDirectory("agy-resolv").toFile()
        try {
            assertEquals("(unreadable)", guestResolvers(root))
            File(root, "etc").mkdirs()
            File(root, "etc/resolv.conf").writeText("# x\nnameserver 10.0.0.1\nnameserver 8.8.8.8\noptions a\n")
            assertEquals("10.0.0.1, 8.8.8.8", guestResolvers(root))
            File(root, "etc/resolv.conf").writeText("\n")
            assertEquals("(none)", guestResolvers(root))
        } finally {
            root.deleteRecursively()
        }
    }
}
