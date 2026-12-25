package com.jarves.mh.ui.security

import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.model.AgentKind
import com.jarves.mh.ui.OutlawKeyActions
import com.jarves.mh.ui.OutlawKeysCard
import com.jarves.mh.ui.connect.SecureKeyField
import com.jarves.mh.ui.engines.AcpKeyCard
import com.jarves.mh.ui.AcpAuthActions
import com.jarves.mh.ui.theme.PocketTheme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * A4 (2.1 security audit): every key-entry field keeps FLAG_SECURE on the window while it is on screen (screenshots and
 * the Recents thumbnail never keep a key), through the Coffre's reference-counted SecureWindow(); it is cleared again
 * once the last secure field leaves.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class A4KeyFieldSecureWindowTest {
    @Suppress("DEPRECATION") // same rule as the other Robolectric tests (Sec12VaultRouteTest)
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun secure() = rule.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0

    @Test fun theSharedSecureKeyField_setsAndClearsTheFlag() {
        var shown by mutableStateOf(true)
        rule.setContent { PocketTheme { if (shown) SecureKeyField(value = "", onValueChange = {}, label = "Clé") } }
        rule.waitForIdle()
        assertTrue("FLAG_SECURE while the key field is on screen", secure())
        shown = false
        rule.waitForIdle()
        assertFalse("FLAG_SECURE cleared once the field is gone", secure())
    }

    @Test fun outlawKeysCard_isSecure() {
        rule.setContent { PocketTheme { OutlawKeysCard(OutlawKeyActions()) } }
        rule.waitForIdle()
        assertTrue(secure())
    }

    @Test fun acpKeyCard_isSecureWhileItAsksForAKey() {
        rule.setContent { PocketTheme { AcpKeyCard(AgentKind.entries.first(), AcpAuthActions()) } }
        rule.waitForIdle()
        assertTrue(secure())
    }
}
