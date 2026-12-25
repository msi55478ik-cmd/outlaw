package com.jarves.mh.ui.voice

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.ScreenshotFrame
import com.jarves.mh.ui.motion.LocalReducedMotion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** OUTLAW 0.2.0 lot R: the call screen, typing during it, hanging up never stops the work, settings, the pill. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class VoiceCall020Test {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    @Test fun callScreenUnderReducedMotionTypesAndHangsUp() {
        val typed = mutableListOf<String>()
        var hung = 0
        compose.setContent {
            ScreenshotFrame(true) {
                CompositionLocalProvider(LocalReducedMotion provides true) {
                    VoiceCallScreen(null, CallUi(listening = true, speaking = false, level = 1f, elapsedMs = 187_000), onHangUp = { hung++ }, onType = { typed += it })
                }
            }
        }
        compose.onNodeWithTag(CALL_TIMER_TAG).assertExists()
        compose.onNodeWithText("3:07").assertExists()
        compose.onNodeWithTag(CALL_TYPE_TAG).performTextInput("Et pour jeudi ?")
        compose.onNodeWithText("Et pour jeudi ?").assertExists()
        compose.onNodeWithTag(CALL_HANGUP_TAG).performClick()
        assertEquals(1, hung)
    }

    @Test fun hangingUpNeverStopsTheWork() {
        val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
        val src = File(main, "java/com/jarves/mh/ui/voice/VoiceCall020.kt").readText()
        val hang = src.substringAfter("fun hangUp(): Long {").substringBefore("\n    }\n")
        assertFalse(hang.contains("stop(") && hang.contains("onStop"))
        assertFalse(src.contains("actions.stop") || src.contains("stopTask"))
        val chat = File(main, "java/com/jarves/mh/ui/ChatScreen.kt").readText()
        val host = chat.substringAfter("com.jarves.mh.ui.voice.VoiceCallHost(").substringBefore("\n                )")
        assertTrue(host.contains("onSend = actions.send"))
        assertFalse(host.contains("stop"))
    }

    @Test fun settingsKeepSpeedBetweenHalfAndOneAndAHalf() {
        assertEquals(0.5f, CallSettings.clampSpeed(0.1f))
        assertEquals(1.5f, CallSettings.clampSpeed(3f))
        assertEquals(1.25f, CallSettings.clampSpeed(1.2f))
        val prefs = CallPrefs(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        prefs.write(CallSettings(voice = "fr-fr-x-abc", speed = 0.75f, autoLanguage = false))
        assertEquals(CallSettings("fr-fr-x-abc", 0.75f, false), prefs.read())
    }

    @Test fun settingsNeverShowThePhonesVoiceIds() {
        compose.setContent { ScreenshotFrame(false) { CallSettingsSection(CallSettings(), listOf("fr-fr-x-vlf-local", "fr-FR-language"), onChange = {}) } }
        compose.onNodeWithText("fr-fr-x-vlf-local").assertDoesNotExist()
        compose.onNodeWithText("Voix 1").assertExists()
        compose.onNodeWithText("Voix 2").assertExists()
    }

    @Test fun afterTheCallAPillOpensTheTranscript() {
        val log = CallLog(File.createTempFile("calls", ".json").apply { delete() })
        log.add(CallRecord(0, 185_000, "m1", listOf(true to "Réserve jeudi", false to "C’est noté.")))
        val r = log.after("m1").single()
        assertEquals(3, r.minutes)
        compose.setContent { ScreenshotFrame(false) { CallPill(r, "Jules") } }
        compose.onNodeWithText("Appel · 3 min").performClick()
        compose.onNodeWithText("Jules\u202f: C’est noté.").assertExists()
    }
}
