package com.jarves.mh.ui.obsidian

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * Guest 2026-10-24 (review of the 6ddf61e2 shots): an answer showed « /root/.gemini/antigravity-cli/brain/7f3c/demo.mp4 »
 * in its text. The prose shows the file's short name; link targets and fenced code keep the full path.
 */
class ShortGuestPathsTest {
    @Test fun aBrainPathInProseShowsItsFileName() {
        val shown = ProotBridge.shortGuestPaths("La démo de 8 s est prête : /root/.gemini/antigravity-cli/brain/7f3c/demo.mp4")
        assertEquals("La démo de 8 s est prête : demo.mp4", shown)
        assertFalse(shown.contains("/root/"))
    }

    @Test fun aWorkspacePathShowsItsPathInsideTheProject() {
        assertEquals("Écrit dans out/accueil.png.", ProotBridge.shortGuestPaths("Écrit dans /workspace/outlaw-web/out/accueil.png."))
        assertEquals("`out/voix-off.m4a`", ProotBridge.shortGuestPaths("`/workspace/outlaw-web/out/voix-off.m4a`"))
    }

    @Test fun linkTargetsAndFencedCodeKeepTheFullPath() {
        val md = "![Accueil](/workspace/outlaw-web/out/accueil.png) et [voix](/workspace/outlaw-web/out/voix-off.m4a)"
        assertEquals(md, ProotBridge.shortGuestPaths(md))
        val code = "```bash\nffmpeg -i /tmp/in.mp4 /workspace/outlaw-web/out/demo.mp4\n```"
        assertEquals(code, ProotBridge.shortGuestPaths(code))
    }

    @Test fun textWithoutAGuestPathIsUntouched() {
        val t = "Rien à raccourcir ici : https://example.com/root/x et 3/4."
        assertEquals(t, ProotBridge.shortGuestPaths(t))
    }
}
