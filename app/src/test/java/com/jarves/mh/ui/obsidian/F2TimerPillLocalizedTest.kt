package com.jarves.mh.ui.obsidian

import android.content.Context
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.R
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Critic F2 R2 SHOULD-1: the header timer pill read « 12s » / « 1m 05s » in every language, beside a reasoning line
 * that reads « 12 s » (fr) or « ١٢ ث » (ar). The pill now uses the same localized duration.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class F2TimerPillLocalizedFrTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()

    @Test fun secondsAndMinutesReadInFrench() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        compose.setContent { ScreenshotFrame(false) { TimerCapsule(12) } }
        compose.onNodeWithText(ctx.getString(R.string.ws_duration_s, 12L)).assertExists()
        compose.onNodeWithText("12s").assertDoesNotExist()
    }

    @Test fun overAMinuteReadsTheLocalizedMinutes() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        compose.setContent { ScreenshotFrame(false) { TimerCapsule(65) } }
        compose.onNodeWithText(ctx.getString(R.string.ws_duration_ms, 1L, 5L)).assertExists()
        compose.onNodeWithText("1m 05s").assertDoesNotExist()
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "ar-w360dp-h806dp-xhdpi")
class F2TimerPillLocalizedArTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()

    @Test fun theArabicPillReadsLikeTheReasoningLine() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val expected = ctx.getString(R.string.ws_duration_s, 12L)
        assertNotEquals("the Arabic duration is not the Latin « 12s »", "12s", expected)
        compose.setContent { ScreenshotFrame(false) { TimerCapsule(12) } }
        compose.onNodeWithText(expected).assertExists()
        compose.onNodeWithText("12s").assertDoesNotExist()
    }
}
