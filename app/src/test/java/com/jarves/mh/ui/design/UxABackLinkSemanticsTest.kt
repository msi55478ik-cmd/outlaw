package com.jarves.mh.ui.design

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.ScreenshotFrame
import com.jarves.mh.ui.engines.BACK_LINK_TAG
import com.jarves.mh.ui.engines.IosBackLink
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * DRFIX10 (RV-DRFIX8 SHOULD 1/2): the REAL IosBackLink's semantics — the click is labelled « Retour », and a description
 * never hides the visible word (« Fichiers, Fermer le fichier »; Arabic uses « ، »).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h640dp-xhdpi")
class UxABackLinkSemanticsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun node(label: String, description: String?): androidx.compose.ui.semantics.SemanticsNode {
        compose.setContent { ScreenshotFrame(false) { IosBackLink(label, description = description, onBack = {}) } }
        return compose.onNodeWithTag(BACK_LINK_TAG, useUnmergedTree = false).fetchSemanticsNode()
    }

    @Test fun aPlainLinkSaysRetourOnClick() {
        val n = node("Réglages", null)
        assertEquals("Retour", n.config[SemanticsActions.OnClick].label)
    }

    @Test fun aDescriptionKeepsTheVisibleWordFirst() {
        val n = node("Fichiers", "Fermer le fichier")
        assertEquals(listOf("Fichiers, Fermer le fichier"), n.config[SemanticsProperties.ContentDescription])
        assertEquals("Retour", n.config[SemanticsActions.OnClick].label)
    }

    @Test fun aDescriptionThatAlreadyStartsWithTheLabelIsKept() {
        val n = node("Projets", "Projets du Poste")
        assertEquals(listOf("Projets du Poste"), n.config[SemanticsProperties.ContentDescription])
    }
}
