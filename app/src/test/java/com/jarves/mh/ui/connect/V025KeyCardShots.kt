package com.jarves.mh.ui.connect

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import com.jarves.mh.outlaw.vault.KeyCheck
import com.jarves.mh.outlaw.vault.SecretRequest
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 0.2.5 key card sheet (inspi/v025g/carte-cle.jpg): every state, light / dark / Arabic. Renders only (no golden). */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class V025KeyCardShots(private val variant: String, private val dark: Boolean) {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()
    private val r = SecretRequest("Nvidia", "Clé API", "Pour générer les images de ta boutique avec Nvidia.", SecretRequest.Kind.API_KEY, "user", "nvidia", host = "integrate.api.nvidia.com")

    private fun state(name: String, verdict: KeyCheck.Verdict, type: Boolean, press: Boolean) {
        compose.setContent {
            ScreenshotFrame(dark) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    ApiKeyCard(r, KeyCardActions(check = { _, _ -> verdict }, store = { _, v -> v.fill('\u0000'); true }, cancel = {}, replace = {}))
                }
            }
        }
        compose.waitForIdle()
        if (type) compose.onNode(hasTestTag(KEY_CARD_FIELD_TAG), useUnmergedTree = true).performTextInput("nvapi-1a2b3c4d5e6f7g8h9i0j")
        if (press) compose.onNode(hasTestTag(KEY_CARD_SAVE_TAG), useUnmergedTree = true).performClick()
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/v025_key_${variant}_$name.png", RoborazziOptions(taskType = RoborazziTaskType.Record))
    }

    @Test fun a_empty() = state("1_vide", KeyCheck.Verdict.OK, type = false, press = false)
    @Test fun b_typed() = state("2_saisie", KeyCheck.Verdict.OK, type = true, press = false)
    @Test fun c_refused() = state("3_refusee", KeyCheck.Verdict.REJECTED, type = true, press = true)
    @Test fun d_unreachable() = state("4_injoignable", KeyCheck.Verdict.UNREACHABLE, type = true, press = true)
    @Test fun e_saved() = state("5_enregistree", KeyCheck.Verdict.OK, type = true, press = true)
}

@RunWith(AndroidJUnit4::class) @Config(sdk = [35], qualifiers = "fr-w360dp-h400dp-xhdpi")
class V025KeyCardShotsLight : V025KeyCardShots("clair", false)

@RunWith(AndroidJUnit4::class) @Config(sdk = [35], qualifiers = "fr-w360dp-h400dp-night-xhdpi")
class V025KeyCardShotsDark : V025KeyCardShots("sombre", true)

@RunWith(AndroidJUnit4::class) @Config(sdk = [35], qualifiers = "ar-w360dp-h400dp-xhdpi")
class V025KeyCardShotsAr : V025KeyCardShots("arabe", false)
