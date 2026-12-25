package com.jarves.mh.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** Design loop round 9, second build (blind r8 + judges r8 / r8b). Fails on the d19 tree. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h806dp-xhdpi")
class V027DesignLoopR9bTest {
    private val main = File("src/main").let { if (it.exists()) it else File("app/src/main") }
    private fun src(p: String) = File(main, "java/com/jarves/mh/ui/$p").readText()

    /** Blind r8 (« flat grey status lines »): every quiet line leads with its state — live dot, ✓, pause. */
    @Test fun quietLinesLeadWithTheirState() {
        val s = src("v027/QuietWork.kt")
        assertTrue(s.contains("running -> Box(Modifier.size(8.dp).clip(androidx.compose.foundation.shape.CircleShape).background(c.accent))"))
        assertTrue(s.contains("if (stopped) OutlawIcons.Pause else OutlawIcons.CheckCircle"))
        assertTrue(src("ChatScreen.kt").contains("onToggle = { open = !open }, tag = V027_DONE_LINE_TAG, stopped = stopped,"))
        assertTrue(src("v021/turn/TurnWork.kt").contains("tag = com.jarves.mh.ui.V027_DONE_LINE_TAG, stopped = stopped,"))
    }

    /** Judge r8b: the viewer never counted the images an answer writes in Markdown. */
    @Test fun markdownImagesAreOneGallery() {
        assertTrue(src("MarkdownText.kt").contains("LocalMediaSource provides outer.copy(index = (first + block.images.indexOf(img)).coerceAtLeast(i), count = maxOf(total, large.size))"))
    }

    /** Judge r8b: the Arabic composer stood 60 dp, the French one 48. One pinned line box. */
    @Test fun theComposerLineIsPinned() {
        val s = src("ChatScreen.kt")
        assertTrue(s.contains("textStyle = composerLineStyle(MaterialTheme.typography.bodyLarge.forMessage())"))
        assertTrue(s.contains("style = composerLineStyle(MaterialTheme.typography.bodyLarge),"))
    }
}
