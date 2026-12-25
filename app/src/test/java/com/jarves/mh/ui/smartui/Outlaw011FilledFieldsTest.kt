package com.jarves.mh.ui.smartui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Outlaw 0.1.1 (Stitch review of the agent's form, fr_light_b44_ui_ask): the « Nom » field is the app's borderless filled
 * field (like « Créer un agent »), not a Material outline; the « Personnes » slider is the iOS one (thin track, round white
 * thumb); the switch is the app's one switch (emerald when on). RED on fee097c7.
 */
class Outlaw011FilledFieldsTest {
    private fun src(rel: String) = listOf(File("src/main/java/com/jarves/mh/$rel"), File("app/src/main/java/com/jarves/mh/$rel")).first { it.exists() }.readText()

    @Test fun theFormUsesTheFilledFieldAndTheIosSlider() {
        val form = src("ui/smartui/SmartUiView.kt")
        assertFalse("no outlined field", form.contains("OutlinedTextField("))
        assertTrue(form.contains("com.jarves.mh.ui.design.OutlawTextField("))
        assertFalse("no Material slider look", form.contains("SliderDefaults.colors("))
        assertTrue(form.contains("com.jarves.mh.ui.design.ios.IosSlider("))
        assertTrue(form.contains("OutlawSwitch("))
        val slider = src("ui/design/ios/IosSlider.kt")
        assertTrue(slider.contains("background(Color.White)") && slider.contains("height(4.dp)") && slider.contains("c.accent"))
    }
}
