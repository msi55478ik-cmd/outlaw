package com.jarves.mh.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.design.OutlawIcons
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** OUTLAW 0.2.2 B2 item 11 (Gemini / Claude): « + » = three large tiles (Appareil photo, Photos, Fichiers), then a list. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V022B2PlusSheetTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    @Test fun threeTilesThenTheList() {
        val hits = mutableListOf<String>()
        compose.setContent {
            ScreenshotFrame(false) {
                ComposerPlusSheetContent({ hits += "camera" }, { hits += "photos" }, { hits += "files" }, listOf(PlusRow("Vidéo", OutlawIcons.Camera, "row-video") { hits += "video" }))
            }
        }
        compose.onNodeWithText("Appareil photo").assertIsDisplayed()
        compose.onNodeWithText("Photos").assertIsDisplayed()
        compose.onNodeWithText("Fichiers").assertIsDisplayed()
        compose.onNodeWithTag(PLUS_TILE_PHOTOS_TAG).performClick()
        compose.onNodeWithTag(PLUS_TILE_CAMERA_TAG).performClick()
        compose.onNodeWithTag(PLUS_TILE_FILES_TAG).performClick()
        compose.onNodeWithTag("row-video").performClick()
        assertEquals(listOf("photos", "camera", "files", "video"), hits)
    }
}
