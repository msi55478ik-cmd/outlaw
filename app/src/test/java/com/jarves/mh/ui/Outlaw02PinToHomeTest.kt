package com.jarves.mh.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Outlaw 0.2 item 4: the Aperçu offers « Sur l'écran d'accueil » for the running app. RED on fee097c7 + stub. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class Outlaw02PinToHomeTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun thePreviewPinsTheAppToTheHomeScreen() {
        var pinned = 0
        compose.setContent { ScreenshotFrame(false) { PreviewTab(ready = true, url = "http://127.0.0.1:8080/", onPinToHome = { pinned++ }) } }
        compose.onNodeWithContentDescription("Sur l’écran d’accueil").performClick()
        assertEquals(1, pinned)
    }
}
