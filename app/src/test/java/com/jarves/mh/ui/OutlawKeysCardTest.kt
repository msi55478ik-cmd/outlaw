package com.jarves.mh.ui

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.provider.KeyStatus
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.outlaw.provider.ProviderKey
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Lane H1b4 (RV-H1b2 MUST 1c): « Revérifier » on every key row that is not OK, and only there; a tap re-checks that key. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class OutlawKeysCardTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private fun key(provider: ProviderId, alias: String, status: KeyStatus) =
        ProviderKey(alias, provider, "Perso", "1234", provider.defaultBaseUrl, status)

    @Test fun recheckIsOfferedOnNonOkRowsAndChecksThatKey() {
        val rechecked = mutableListOf<String>()
        val removed = mutableListOf<String>()
        compose.setContent {
            ScreenshotFrame(false) {
                OutlawKeysCard(
                    OutlawKeyActions(
                        keys = listOf(key(ProviderId.GEMINI, "gemini:1", KeyStatus.INVALID), key(ProviderId.DEEPSEEK, "deepseek:1", KeyStatus.OK)),
                        onRecheck = { rechecked += it },
                        onRemove = { removed += it },
                    ),
                )
            }
        }
        val recheck = compose.onAllNodesWithText("Revérifier")
        recheck.assertCountEquals(1)
        recheck[0].performClick()
        compose.waitForIdle()
        assertEquals(listOf("gemini:1"), rechecked)
        assertEquals("« Retirer » stays on every row", 2, compose.onAllNodesWithText("Retirer").fetchSemanticsNodes().size)
        assertEquals(emptyList<String>(), removed)
    }
}
