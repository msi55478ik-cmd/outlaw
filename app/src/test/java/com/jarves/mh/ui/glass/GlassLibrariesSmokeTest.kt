package com.jarves.mh.ui.glass

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * B0 (0.5): Haze composes on the JVM (Robolectric API 35). Backdrop is Java 21 bytecode and the test JVM is
 * JDK 17, so its smoke ([BackdropLensSmoke]) is compile-only here; real blur/lens output is device-only.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class GlassLibrariesSmokeTest {
    @get:Rule val compose = androidx.compose.ui.test.junit4.v2.createComposeRule()

    @Test fun hazeComposes() {
        compose.setContent { HazeSmoke() }
        compose.onNodeWithTag("glass-smoke-haze").assertIsDisplayed()
    }
}
