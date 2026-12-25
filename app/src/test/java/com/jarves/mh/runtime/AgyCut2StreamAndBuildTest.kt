package com.jarves.mh.runtime

import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** AGYCUT2 (1.4.2): bug fix 4 (clean stream text), zero-config `outlaw-build`, and the slim workspace snapshot. */
class AgyCut2StreamAndBuildTest {
    private val tmp: File = Files.createTempDirectory("agycut2-sb").toFile()
    @After fun tearDown() { tmp.deleteRecursively() }

    @Test fun multiByteCharactersSplitAcrossReadsAreNeverBroken() {
        val text = "Je vérifie le café — 점검 ✓ 🚀\n"
        val bytes = text.toByteArray(Charsets.UTF_8)
        for (cut in 1 until bytes.size) {
            val d = Utf8ChunkDecoder()
            val a = d.decode(bytes.copyOfRange(0, cut), cut)
            val rest = bytes.copyOfRange(cut, bytes.size)
            val b = d.decode(rest, rest.size)
            assertEquals("split at byte $cut", text, a + b)
            assertFalse("no U+FFFD at byte $cut", '\uFFFD' in a + b)
        }
    }

    @Test fun controlAndReplacementCharactersAreStripped() {
        assertEquals("Bonjour\ttout le monde\n", AgyTextGuard.sanitize("Bon\u0000jour\u001B\ttout\u200B le \uFFFDmonde\r\n\uFEFF"))
        assertEquals("점검 ✓", AgyTextGuard.sanitize("점검 ✓"))
    }

    @Test fun aStrayFragmentRightBeforeAToolCallIsDropped_theReplyIsKept() {
        val g = AgyTextGuard()
        val shown = StringBuilder()
        listOf("Je lance ", "la compilation.").forEach { g.onText(it)?.let(shown::append) }
        g.release()?.let(shown::append)
        g.onText("]\$!]ϵ")?.let(shown::append)
        assertNull("the stray fragment is dropped at the tool call", g.beforeTool())
        g.onText("점")?.let(shown::append)
        assertNull(g.beforeTool())
        g.onText("C’est fait.")?.let(shown::append)
        g.release()?.let(shown::append)
        assertEquals("Je lance la compilation.C’est fait.", shown.toString())
    }

    @Test fun shortRealWordsBeforeAToolAreKept() {
        assertFalse(AgyTextGuard.isStrayFragment("Ok.", ""))
        assertFalse(AgyTextGuard.isStrayFragment("Voilà :", ""))
        assertFalse("a Korean reply keeps its Korean", AgyTextGuard.isStrayFragment("확인", "빌드를 시작합니다"))
        assertFalse("long text is never a fragment", AgyTextGuard.isStrayFragment("Je vais maintenant lancer la commande", ""))
        assertTrue(AgyTextGuard.isStrayFragment("]\$!]ϵ", "Je lance"))
        assertTrue(AgyTextGuard.isStrayFragment("점", "Je lance la compilation"))
        val g = AgyTextGuard()
        assertNull(g.onText("Voilà :"))
        assertEquals("Voilà :", g.beforeTool())
    }

    private fun bash(): File? = listOf("/bin/bash", "/usr/bin/bash").map(::File).firstOrNull { it.canExecute() }

    /** Runs the real `outlaw-build` with a fake `gradle` that records its arguments and fails --offline when asked. */
    private fun outlawBuild(apk: Boolean, offlineFails: Boolean): Pair<Int, List<String>> {
        val bash = bash(); assumeTrue("bash on this host", bash != null)
        val project = File(tmp, "p${System.nanoTime()}").apply { File(this, "app/src").mkdirs(); File(this, "settings.gradle").writeText("") }
        if (apk) File(project, "app/build/outputs/apk/debug").apply { mkdirs(); File(this, "app-debug.apk").writeText("x") }
        val bin = File(tmp, "bin${System.nanoTime()}").apply { mkdirs() }
        val calls = File(bin, "calls")
        File(bin, "gradle").apply {
            writeText("#!/bin/bash\necho \"\$*\" >> '${calls.absolutePath}'\n" +
                "if [[ \" \$* \" == *\" --offline \"* ]] && [ \"${if (offlineFails) 1 else 0}\" = 1 ]; then echo 'No cached version of androidx.core:core:1.13 available for offline mode.'; exit 1; fi\necho 'BUILD SUCCESSFUL'\n")
            setExecutable(true)
        }
        val script = File(tmp, "outlaw-build").apply { writeText(OutlawBuildScript.SCRIPT) }
        val pb = ProcessBuilder(bash!!.absolutePath, script.absolutePath).directory(File(project, "app/src")).redirectErrorStream(true)
        pb.environment()["PATH"] = bin.absolutePath + ":" + System.getenv("PATH")
        val p = pb.start()
        p.inputStream.readBytes()
        assertTrue(p.waitFor(60, TimeUnit.SECONDS))
        return p.exitValue() to (if (calls.isFile) calls.readLines() else emptyList())
    }

    @Test fun outlawBuildIsOfflineFastWithAnApk_onlineOtherwise_andRetriesOnlineOnAMissingDependency() {
        val (rc1, fast) = outlawBuild(apk = true, offlineFails = false)
        assertEquals(0, rc1)
        assertEquals(1, fast.size)
        assertTrue(fast[0], " --offline " in " ${fast[0]} " && fast[0].endsWith("assembleDebug") && "--no-daemon" in fast[0] && "--max-workers=2" in fast[0])
        val (rc2, retry) = outlawBuild(apk = true, offlineFails = true)
        assertEquals(0, rc2)
        assertEquals("offline, then once online", 2, retry.size)
        assertTrue(" --offline " in " ${retry[0]} " && "--offline" !in retry[1])
        val (rc3, first) = outlawBuild(apk = false, offlineFails = true)
        assertEquals(0, rc3)
        assertEquals(1, first.size)
        assertFalse("a first build resolves online", "--offline" in first[0])
    }

    @Test fun outlawApkBuildIsInstalledWithItsAlias_onlyWhenTheBytesDiffer() {
        val rootfs = File(tmp, "rootfs")
        assertTrue(OutlawBuildScript.ensure(rootfs))
        val f = File(rootfs, "usr/local/bin/outlaw-apk-build")
        val alias = File(rootfs, "usr/local/bin/outlaw-build")
        assertEquals(OutlawBuildScript.SCRIPT, f.readText())
        assertTrue(f.canExecute() && alias.canExecute())
        assertTrue(alias.readText(), "exec /usr/local/bin/outlaw-apk-build \"\$@\"" in alias.readText())
        f.writeText("tampered")
        assertTrue(OutlawBuildScript.ensure(rootfs))
        assertEquals(OutlawBuildScript.SCRIPT, f.readText())
    }

    @Test fun theStrictDecoderDropsMalformedBytes_neverAReplacementCharacter() {
        val good = "Je lance la compilation".toByteArray(Charsets.UTF_8)
        val bytes = good + byteArrayOf(0xFF.toByte(), 0xC3.toByte(), 0x28) + " fin 점".toByteArray(Charsets.UTF_8)
        for (cut in 1 until bytes.size) {
            val d = Utf8ChunkDecoder()
            val out = d.decode(bytes.copyOfRange(0, cut), cut) + bytes.copyOfRange(cut, bytes.size).let { d.decode(it, it.size) }
            assertFalse("no U+FFFD (split at $cut): $out", '\uFFFD' in out)
            assertEquals("Je lance la compilation( fin 점", out)
            assertEquals(2L, d.droppedBytes)
        }
    }

    @Test fun theWorkspaceBlockIsAShortSnapshot() {
        val ws = File(tmp, "ws").apply { mkdirs() }
        File(ws, "settings.gradle").writeText(""); File(ws, "app/src/main").mkdirs(); File(ws, "app/src/main/AndroidManifest.xml").writeText("<manifest/>")
        File(ws, ".git").mkdirs(); File(ws, "README.md").writeText("x")
        assertEquals("Root: app/, README.md, settings.gradle · Type: Android (Gradle) · debug APK: no", agyWorkspaceSnapshot(ws))
        File(ws, "app/build/outputs/apk/debug").mkdirs(); File(ws, "app/build/outputs/apk/debug/app-debug.apk").writeText("x")
        assertTrue(agyWorkspaceSnapshot(ws)!!.endsWith("debug APK: yes"))
        assertEquals("Root: (empty) · Type: empty", agyWorkspaceSnapshot(File(tmp, "empty").apply { mkdirs() }))
        assertNull(agyWorkspaceSnapshot(File(tmp, "missing")))
        val block = antigravityWorkspacePrompt("demo", "Build", agyWorkspaceSnapshot(ws))
        val wsBlock = block.substringBefore("</pocketdev_workspace>")
        assertTrue(wsBlock, "Type: Android (Gradle)" in wsBlock && "`outlaw-apk-build`" in wsBlock)
        assertTrue("short: ${wsBlock.length} chars", wsBlock.length < 1_100)
        assertFalse("no tree after the first turn", "Files:" in wsBlock)
        assertTrue(block.endsWith("Build"))
        val tree = agyWorkspaceTree(ws)!!
        assertEquals("app/\n  src/\n    main/\nREADME.md\nsettings.gradle", tree)
        val first = antigravityWorkspacePrompt("demo", "Build", agyWorkspaceSnapshot(ws), tree)
        assertTrue(first, "Files:\napp/\n  src/" in first && "build/" !in first.substringAfter("Files:").substringBefore("Android:"))
    }
}
