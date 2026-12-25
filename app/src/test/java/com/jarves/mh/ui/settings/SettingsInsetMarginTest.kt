package com.jarves.mh.ui.settings

import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.toArgb
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * DR-DSPOLISH MUST-1: the Réglages grouped cards are inset by the layout margin (16 dp), never drawn edge to edge.
 * Measured on the committed goldens (xhdpi: 1 dp = 2 px): on every card row in the body of the page, the pixel at
 * x = 8 dp must be the page background, not the card colour.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class SettingsInsetMarginTest {
    private fun check(name: String, page: Int) {
        val img = requireNotNull(BitmapFactory.decodeFile(File("src/test/screenshots/$name.png").path)) { "no golden $name" }
        val x8dp = 16
        var cardRows = 0
        val edgeRows = mutableListOf<Int>()
        for (y in (img.height * 25 / 100) until (img.height * 90 / 100)) {
            val centre = img.getPixel(img.width / 2, y) or 0xFF000000.toInt()
            if (centre == page) continue
            val atMargin = img.getPixel(x8dp, y) or 0xFF000000.toInt()
            val rightMargin = img.getPixel(img.width - 1 - x8dp, y) or 0xFF000000.toInt()
            // A card row: the same flat card colour a quarter in from both sides as in the middle.
            val q = img.getPixel(img.width / 4, y) or 0xFF000000.toInt()
            if (q != centre) continue
            cardRows++
            if (atMargin == centre || rightMargin == centre) edgeRows += y
        }
        assertTrue("$name: no card rows found ($cardRows)", cardRows >= 40)
        assertEquals("$name: cards reach the screen edge on rows ${edgeRows.take(5)}", 0, edgeRows.size)
    }

    /** The grouped page colour of the theme (IosColors), so the check follows the palette. */
    private fun page(dark: Boolean): Int = com.jarves.mh.ui.design.ios.IosColors.groupedBackground(dark).toArgb()

    @Test fun settingsRootLight() = check("fr_light_screen_settings", page(false))
    @Test fun settingsRootDark() = check("fr_dark_screen_settings", page(true))
    @Test fun s4HomeLight() = check("fr_light_s4_home", page(false))
    @Test fun s4HomeDark() = check("fr_dark_s4_home", page(true))
}
