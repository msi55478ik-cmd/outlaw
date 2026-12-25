package com.jarves.mh.ui.firstrun

import android.content.Context
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Round 2 (critic CRITIC_ONB_R1 S5): the battery « Fiabilité en arrière-plan » ask left startup with V3; it comes back
 * once, the first time a mission keeps running out of sight, never when Outlaw is already exempt.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class MissionBackgroundAskTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    @Test fun asksOnceOnlyWhenAMissionGoesOutOfSightAndOutlawIsNotExempt() {
        assertTrue(MissionBackgroundAskRule.shouldAsk(backgrounded = true, alreadyAsked = false, exempt = false))
        assertFalse(MissionBackgroundAskRule.shouldAsk(backgrounded = false, alreadyAsked = false, exempt = false))
        assertFalse(MissionBackgroundAskRule.shouldAsk(backgrounded = true, alreadyAsked = true, exempt = false))
        assertFalse(MissionBackgroundAskRule.shouldAsk(backgrounded = true, alreadyAsked = false, exempt = true))
    }

    @Test fun theAskIsRememberedAcrossAProcessDeath() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        assertFalse(FirstRunStore(ctx).backgroundAsked)
        FirstRunStore(ctx).backgroundAsked = true
        assertTrue(FirstRunStore(ctx).backgroundAsked)
    }

    @Test fun theSheetSaysWhyAndOffersSettingsOrLater() {
        var allowed = 0
        var later = 0
        compose.setContent { ScreenshotFrame(dark = true) { MissionBackgroundAskContent(onAllow = { allowed++ }, onLater = { later++ }) } }
        compose.onNodeWithText("Fiabilité en arrière-plan").assertExists()
        compose.onNodeWithText("Ouvrir les paramètres de batterie").assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithText("Je verrai plus tard").assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(1, allowed)
        assertEquals(1, later)
    }

    /** Critic R2-S1: after one « Plus tard », Réglages still carries the way back, with the live state, ≥ 48 dp. */
    @Test fun reglagesCarriesTheWayBackWithItsState() {
        assertEquals(com.jarves.mh.R.string.onb3_bg_on, backgroundReliabilityState(exempt = true))
        assertEquals(com.jarves.mh.R.string.onb3_bg_off, backgroundReliabilityState(exempt = false))
        compose.setContent { ScreenshotFrame(dark = true) { BackgroundReliabilityRow() } }
        compose.onNodeWithTag(BACKGROUND_RELIABILITY_ROW_TAG).assertHeightIsAtLeast(48.dp)
        // Design loop r5: the row's short name in the list.
        compose.onNodeWithText("Arrière-plan").assertExists()
        compose.onNodeWithText("Désactivée").assertExists()
        compose.onNodeWithTag(BACKGROUND_RELIABILITY_ROW_TAG).performClick()
    }
}
