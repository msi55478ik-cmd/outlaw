package com.jarves.mh.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** F7 critic R3 N-R2-4 / N-R3-2 / N-R3-3: an outlaw-vecu fence the agent never closed is hidden only while the reply streams. */
@RunWith(AndroidJUnit4::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class F7VecuUnclosedFenceTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private val unclosed = "Corrigé.\n```outlaw-vecu\n{\"probleme\":\"tri inversé\"}\nLa suite de la réponse"
    private val closed = "Corrigé.\n```outlaw-vecu\n{\"probleme\":\"tri inversé\"}\n```\nLa suite de la réponse"

    private fun shown(text: String) = compose.onAllNodesWithText(text, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun render(markdown: String, stillStreaming: Boolean) {
        compose.setContent { ScreenshotFrame(false) { MarkdownText(markdown = markdown, stillStreaming = stillStreaming) } }
        compose.waitForIdle()
    }

    @Test fun anUnclosedVecuFenceIsHiddenWhileTheReplyStreams() {
        render(unclosed, stillStreaming = true)
        assertTrue(shown("Corrigé."))
        assertFalse("raw JSON while streaming", shown("probleme"))
        assertFalse(shown("La suite de la réponse"))
    }

    @Test fun anUnclosedVecuFenceShowsTheRestOnceTheReplyIsFinished() {
        render(unclosed, stillStreaming = false)
        assertTrue(shown("Corrigé."))
        assertTrue("text after a fence the agent never closed is lost", shown("La suite de la réponse"))
    }

    @Test fun aClosedVecuFenceStaysHiddenOnceTheReplyIsFinished() {
        render(closed, stillStreaming = false)
        assertFalse(shown("probleme"))
        assertTrue(shown("La suite de la réponse"))
    }
}
