package com.jarves.mh.ui

import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.theme.AppThemeMode
import com.jarves.mh.ui.theme.PocketTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * UXA A4 (UX_CHAT #7) on the real Réglages › Apparence « Taille du texte » block: an « Aperçu » label sits above the
 * sample bubble, and the sample is the neutral French sentence (no fake « Payer avec Wave » request).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [33], qualifiers = "fr-w360dp-h806dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UxATextSizePreviewTest {
    @get:Rule val compose = androidx.compose.ui.test.junit4.v2.createComposeRule()

    /**
     * beta-4 F3 (r2): the copy cut made the sample itself « Aperçu du texte », so the small « Aperçu » label above it
     * (UXA A4: say the bubble is a sample) now said it twice. The sample names itself; « Aperçu » appears once, and the
     * sample still sits under the « Taille du texte » line.
     */
    @Test fun thePreviewSaysAperçuOnceAndSitsUnderItsTitle() {
        compose.setContent { PocketTheme(themeMode = AppThemeMode.LIGHT) { TextSizePreview() } }
        compose.waitForIdle()
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val sampleText = ctx.getString(com.jarves.mh.R.string.d6_st_text_sample)
        val sample = compose.onNodeWithText(sampleText).fetchSemanticsNode().boundsInRoot
        val title = compose.onNodeWithText(ctx.getString(com.jarves.mh.R.string.d6_st_text_size)).fetchSemanticsNode().boundsInRoot
        assertTrue("title bottom ${title.bottom} must be above sample top ${sample.top}", title.bottom <= sample.top)
        val apercu = compose.onAllNodes(androidx.compose.ui.test.hasText("Aperçu", substring = true), useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue("« Aperçu » once, found ${apercu.size}", apercu.size == 1)
    }
}
