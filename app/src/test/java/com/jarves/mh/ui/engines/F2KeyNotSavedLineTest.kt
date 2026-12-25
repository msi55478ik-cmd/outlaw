package com.jarves.mh.ui.engines

import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.model.AgentKind
import com.jarves.mh.ui.AcpAuthActions
import com.jarves.mh.ui.AcpAuthUiState
import com.jarves.mh.ui.OpenRouterKeyCheck
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * r5: when OpenRouter accepts a Hermes Agent / OpenClaw key but the phone cannot store it, the key card says so
 * (« Clé non enregistrée ») instead of clearing the field and showing nothing. A refusal keeps its own words.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class F2KeyNotSavedLineTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()

    private fun card(state: AcpAuthUiState) = compose.setContent {
        ScreenshotFrame(false) { AcpKeyCard(AgentKind.HERMES_AGENT, AcpAuthActions(state = state)) }
    }

    @Test fun anUnstorableKeySaysItWasNotSaved() {
        card(AcpAuthUiState(agent = AgentKind.HERMES_AGENT, failed = true))
        compose.onNodeWithTag(B2_KEY_ERROR_TAG).assertTextEquals("Clé non enregistrée")
    }

    @Test fun aRefusedKeyKeepsItsOwnWords() {
        card(AcpAuthUiState(agent = AgentKind.HERMES_AGENT, failed = true, keyCheck = OpenRouterKeyCheck.Result.REFUSED))
        compose.onNodeWithTag(B2_KEY_ERROR_TAG).assertTextEquals(
            androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
                .getString(com.jarves.mh.R.string.engine_state_key_refused),
        )
    }
}
