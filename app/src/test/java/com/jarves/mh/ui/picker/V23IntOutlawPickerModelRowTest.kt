package com.jarves.mh.ui.picker

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.assertCountEquals
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.model.ProviderProfile
import com.jarves.mh.outlaw.provider.KeyStatus
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.outlaw.provider.ProviderKey
import com.jarves.mh.ui.engines.EngineId
import com.jarves.mh.ui.theme.PocketTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * v23-int (root decision 3a, F4 × F8): for the Outlaw engine F8's « Niveau » (Éco / Normal / Max, each with the model it
 * really takes) is the only model control — F4's « Modèle » row under it showed the same model a second time. Every other
 * engine keeps its « Modèle » row.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V23IntOutlawPickerModelRowTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun show(active: EngineId, inputs: PickerInputs) {
        val state = buildPickerState(inputs.copy(rows = allPickerRows(active)))
        compose.setContent { PocketTheme { ModelPickerContent(state, PickerActions()) { } } }
    }

    @Test fun outlawHasNiveauAndNoModelRow() {
        val key = ProviderKey("d", ProviderId.DEEPSEEK, "", "1234", "", KeyStatus.OK)
        show(EngineId.OUTLAW, PickerInputs(emptyList(), AgentKind.OUTLAW, outlawKeys = listOf(key)))
        compose.onNodeWithTag("picker_tier_normal").assertExists()
        compose.onAllNodesWithTag("picker_outlaw_model").assertCountEquals(0)
        compose.onAllNodesWithTag("picker_model_row").assertCountEquals(0)
    }

    @Test fun otherEnginesKeepTheirModelRow() {
        show(EngineId.CLAUDE_CODE, PickerInputs(emptyList(), AgentKind.CLAUDE_CODE, provider = ProviderProfile(ProviderKind.ANTHROPIC)))
        compose.onNodeWithTag("picker_model_row").assertExists()
        compose.onAllNodesWithTag("picker_tier_normal").assertCountEquals(0)
    }
}
