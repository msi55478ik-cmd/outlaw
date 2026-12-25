package com.jarves.mh.ui

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.R
import com.jarves.mh.ui.motion.LocalReducedMotion
import com.jarves.mh.ui.theme.AppThemeMode
import com.jarves.mh.ui.theme.PocketTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * UxA DS-E E4, red-first on 3f049946 with the old API only: the real startup screen keeps ONE message (on 3f049946 it
 * changed every 3 s) and has no pulsing animation of its own (on 3f049946 the logo pulsed 0.96 to 1.04 whatever the
 * reduced-motion setting).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [33], qualifiers = "fr-w360dp-h806dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UxAStartupCalmRedTest {
    @get:Rule val compose = androidx.compose.ui.test.junit4.v2.createComposeRule()

    private fun show(reduced: Boolean) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            PocketTheme(themeMode = AppThemeMode.LIGHT) {
                CompositionLocalProvider(LocalReducedMotion provides reduced) { StartupLoadingScreen(state = AppUiState()) }
            }
        }
        compose.mainClock.advanceTimeBy(16)
    }

    @Test fun oneMessage() {
        show(reduced = false)
        val first = ApplicationProvider.getApplicationContext<Context>().getString(R.string.startup_msg_setting_up)
        compose.onAllNodesWithText(first).assertCountEquals(1)
        compose.mainClock.advanceTimeBy(4_000)
        compose.onAllNodesWithText(first).assertCountEquals(1)
        compose.mainClock.advanceTimeBy(3_000)
        compose.onAllNodesWithText(first).assertCountEquals(1)
    }

    /** Source guard over the real startup screen: no infinite (pulsing) animation of its own; the only motion left is
     *  the shared grey indicator, which is still under reduced motion. */
    @Test fun noPulsingLogo() {
        val src = java.io.File("src/main/java/com/jarves/mh/ui/StartupScreens.kt")
        assertTrue("run from the app module: ${src.absolutePath}", src.isFile)
        val hits = src.readLines().mapIndexedNotNull { i, l -> if ("rememberInfiniteTransition" in l || "AnimatedContent(" in l) "${i + 1}: ${l.trim()}" else null }
        assertEquals("pulsing logo / rotating message: $hits", emptyList<String>(), hits)
    }
}
