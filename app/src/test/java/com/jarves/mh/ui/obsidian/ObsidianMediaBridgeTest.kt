package com.jarves.mh.ui.obsidian

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** OBSIDIAN media bridge (AUDIT v3 §2.3): guest path rules, PRoot bind mounts, project-relative media, formats. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ObsidianMediaBridgeTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun guestPathsAreCleanedAndBounded() {
        assertEquals("/workspace/outlaw-web/out/a.png", ProotBridge.guestPathOf("/workspace/outlaw-web/out/a.png"))
        assertEquals("/workspace/a.png", ProotBridge.guestPathOf("file:///workspace/a.png"))
        assertEquals("/root/.gemini/antigravity-cli/brain/7f3c/img.webp", ProotBridge.guestPathOf("sandbox:/root/.gemini/antigravity-cli/brain/7f3c/img.webp"))
        assertEquals("/workspace/mon image.png", ProotBridge.guestPathOf("/workspace/mon%20image.png"))
        assertEquals("/pocket-bridge/shot.png", ProotBridge.guestPathOf("/pocket-bridge/shot.png"))
        assertNull("no arbitrary host path", ProotBridge.guestPathOf("/etc/passwd"))
        assertNull("no escape", ProotBridge.guestPathOf("/workspace/../data/data/x.png"))
        assertNull("relative is not a guest path", ProotBridge.guestPathOf("out/a.png"))
        assertNull(ProotBridge.guestPathOf("https://example.com/a.png"))
    }

    @Test fun mediaKinds() {
        mapOf(
            "a.png" to ProotBridge.Media.IMAGE, "a.JPG" to ProotBridge.Media.IMAGE, "a.webp" to ProotBridge.Media.IMAGE,
            "a.svg" to ProotBridge.Media.SVG, "a.mp4" to ProotBridge.Media.VIDEO, "a.webm" to ProotBridge.Media.VIDEO,
            "a.m4a" to ProotBridge.Media.AUDIO, "a.ogg" to ProotBridge.Media.AUDIO, "a.html" to ProotBridge.Media.HTML,
            "flow.mmd" to ProotBridge.Media.MERMAID, "flow.mermaid" to ProotBridge.Media.MERMAID,
        ).forEach { (p, k) -> assertEquals(p, k, ProotBridge.isMedia(p)) }
        assertNull(ProotBridge.isMedia("SPEC.md"))
        assertNull(ProotBridge.isMedia("app-debug.apk"))
    }

    @Test fun mediaPathsInAnAnswer() {
        val text = """
            Voici l'accueil : ![Accueil](/workspace/outlaw-web/out/accueil.png)
            La démo : /root/.gemini/antigravity-cli/brain/7f3c/demo.mp4.
            Voix off : [voix](/workspace/outlaw-web/out/voix.m4a), schéma [flux](docs/flux.mmd).
            Ignorés : https://x.dev/a.png, [hors](../secret.png), /etc/shadow.png, `SPEC.md`.
        """.trimIndent()
        assertEquals(
            listOf(
                "/workspace/outlaw-web/out/accueil.png",
                "/workspace/outlaw-web/out/voix.m4a",
                "/root/.gemini/antigravity-cli/brain/7f3c/demo.mp4",
                "docs/flux.mmd",
            ),
            ProotBridge.mediaPathsIn(text),
        )
    }

    @Test fun projectBindMountWinsOverTheRootfs() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val project = tmp.newFolder("workspaces", "p1")
        val img = File(project, "out/accueil.png").apply { parentFile?.mkdirs(); writeBytes(byteArrayOf(1)) }
        val mounts = ProotBridge.projectMount(File(tmp.root, ""), "p1", "outlaw-web", "")
        assertEquals(mapOf("/workspace/outlaw-web" to File(tmp.root, "workspaces/p1")), mounts)
        assertEquals(img.canonicalFile, ProotBridge.hostFile(ctx, "/workspace/outlaw-web/out/accueil.png", mounts))
        // Another project's folder is not this mount: it falls back to the rootfs (where it does not exist).
        assertFalse(ProotBridge.hostFile(ctx, "/workspace/autre/out/accueil.png", mounts)!!.exists())
        // The brain directory lives in the rootfs.
        val brain = File(ProotBridge.rootfs(ctx), "root/.gemini/antigravity-cli/brain/7f3c/demo.mp4").apply { parentFile?.mkdirs(); writeBytes(byteArrayOf(2)) }
        assertEquals(brain.canonicalPath, ProotBridge.hostFile(ctx, "/root/.gemini/antigravity-cli/brain/7f3c/demo.mp4", mounts)!!.canonicalPath)
        // The pocket bridge is bound from filesDir/runtime-bridge.
        val shot = File(ctx.filesDir, "runtime-bridge/shot.png").apply { parentFile?.mkdirs(); writeBytes(byteArrayOf(3)) }
        assertEquals(shot.canonicalFile, ProotBridge.hostFile(ctx, "/pocket-bridge/shot.png"))
        assertNull(ProotBridge.hostFile(ctx, "/etc/hosts", mounts))
    }

    @Test fun projectRootSubfolderAndMountContainment() {
        val mounts = ProotBridge.projectMount(tmp.root, "p2", "boutique", "/app/")
        assertEquals(File(tmp.root, "workspaces/p2/app"), mounts["/workspace/boutique"])
        assertTrue(ProotBridge.projectMount(tmp.root, null, "boutique", "").isEmpty())
        assertTrue(ProotBridge.projectMount(tmp.root, "p2", null, "").isEmpty())
        val host = tmp.newFolder("h")
        assertEquals(File(host, "a/b.png").canonicalFile, ProotBridge.mountedFile("/workspace/x/a/b.png", mapOf("/workspace/x" to host)))
        assertNull("prefix is not a mount", ProotBridge.mountedFile("/workspace/xy/b.png", mapOf("/workspace/x" to host)))
    }

    @Test fun relativeMediaStaysInsideTheProject() {
        val root = tmp.newFolder("proj")
        val f = File(root, "out/demo.mp4").apply { parentFile?.mkdirs(); writeBytes(byteArrayOf(1)) }
        File(tmp.root, "secret.png").writeBytes(byteArrayOf(1))
        assertEquals(f.canonicalFile, ProotBridge.resolveRelative(root, "out/demo.mp4"))
        assertNull(ProotBridge.resolveRelative(root, "../secret.png"))
        assertNull(ProotBridge.resolveRelative(root, "/workspace/out/demo.mp4"))
        assertNull(ProotBridge.resolveRelative(root, "out/missing.mp4"))
        assertNull(ProotBridge.resolveRelative(null, "out/demo.mp4"))
        assertTrue(ProotBridge.isChatMedia("/workspace/p/a.png"))
        assertTrue(ProotBridge.isChatMedia("captures/a.png"))
        assertFalse(ProotBridge.isChatMedia("https://x.dev/a.png"))
        assertFalse(ProotBridge.isChatMedia("../a.png"))
        assertFalse(ProotBridge.isChatMedia("/etc/a.png"))
    }

    @Test fun formats() {
        assertEquals("0:00", MediaFormat.duration(0))
        assertEquals("0:08", MediaFormat.duration(8_000))
        assertEquals("1:24", MediaFormat.duration(84_400))
        assertEquals("1:02:03", MediaFormat.duration(3_723_000))
        assertEquals(1_000_000L, MediaFormat.posterTimeUs(8_000))
        assertEquals(500_000L, MediaFormat.posterTimeUs(1_500))
        assertEquals(0L, MediaFormat.posterTimeUs(0))
        val bars = MediaFormat.bars("voix.m4a", 36)
        assertEquals(36, bars.size)
        assertTrue(bars.all { it in 0.25f..1f })
        assertEquals("stable for one file", bars, MediaFormat.bars("voix.m4a", 36))
        assertEquals(312, MediaFormat.heightFromTitle("h312"))
        assertNull(MediaFormat.heightFromTitle("err"))
        assertNull(MediaFormat.heightFromTitle(null))
    }

    @Test fun pagesEscapeTheirInput() {
        val svg = MediaFormat.svgPage("plan \"v2\".svg")
        assertTrue(svg.contains("src=\"plan%20%22v2%22.svg\""))
        assertFalse("no script in the svg page", svg.contains("<script"))
        val mmd = MediaFormat.mermaidPage("graph TD\n A[<b>x</b>] --> B</pre><script>alert(1)</script>", dark = true)
        assertFalse("diagram text cannot close the block", mmd.contains("</pre><script>alert"))
        assertTrue(mmd.contains("&lt;/pre&gt;&lt;script&gt;"))
        assertTrue(mmd.contains("securityLevel:'strict'"))
        assertTrue(mmd.contains("src=\"mermaid.min.js\""))
    }

    @Test fun mermaidIsBundled() {
        val js = listOf(File("src/main/assets/mermaid/mermaid.min.js"), File("app/src/main/assets/mermaid/mermaid.min.js")).first { it.isFile }
        assertTrue(js.length() > 1_000_000)
        val notices = listOf(File("src/main/assets/licenses/THIRD_PARTY_NOTICES.txt"), File("app/src/main/assets/licenses/THIRD_PARTY_NOTICES.txt")).first { it.isFile }
        assertTrue(notices.readText().contains("Mermaid 11.4.1"))
    }
}
