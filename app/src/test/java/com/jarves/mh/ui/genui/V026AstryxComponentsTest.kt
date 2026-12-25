package com.jarves.mh.ui.genui

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import com.jarves.mh.outlaw.genui.OpenUiCatalog
import com.jarves.mh.outlaw.genui.OpenUiDashboard
import com.jarves.mh.ui.theme.PocketTheme
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 0.2.6 item 2: every catalogue example draws; Astryx's states (tag cells, status glyph, long filters, focus ring). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class V026AstryxComponentsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun everyCatalogueExampleDraws() {
        val all = OpenUiCatalog.ENTRIES.map { OpenUiCatalog.program(it.example) }
        val i = androidx.compose.runtime.mutableStateOf(0)
        compose.setContent { PocketTheme { OpenUiCard(all[i.value], streaming = false) } }
        for (k in all.indices) {
            i.value = k
            compose.waitForIdle()
            compose.onNodeWithTag(OPENUI_CARD_TAG, useUnmergedTree = true).assertExists("${OpenUiCatalog.ENTRIES[k].name} did not draw")
            compose.onNodeWithTag(A2UI_ERROR_TAG, useUnmergedTree = true).assertDoesNotExist()
        }
    }

    @Test fun aTagInATableCellIsATag() {
        val program = "root = Card([Table([Col(\"Jour\", [\"Lun\"]), Col(\"État\", [Tag(\"Payé\", null, \"sm\", \"success\")])])])"
        compose.setContent { PocketTheme { OpenUiCard(program, streaming = false) } }
        compose.onNodeWithTag(A2UI_TAG_TAG, useUnmergedTree = true).assertExists()
    }

    @Test fun aCalloutCarriesItsStatusGlyph() {
        compose.setContent { PocketTheme { A2uiCallout(JSONObject().put("variant", "warning").put("title", "Stock bas").put("description", "Deux articles")) } }
        compose.onNodeWithTag(A2UI_CALLOUT_GLYPH_TAG + "warning", useUnmergedTree = true).assertExists()
    }

    @Test fun aLongFilterIsAFieldWithAMenu() {
        val options = JSONArray((1..7).map { JSONObject().put("value", "m$it").put("label", "Mois $it") })
        var picked: String? = null
        compose.setContent { PocketTheme { A2uiSelect(JSONObject().put("label", "Mois").put("options", options), "m1", true) { picked = it } } }
        compose.onNodeWithTag(A2UI_SELECT_FIELD_TAG, useUnmergedTree = true).performClick()
        compose.waitForIdle()
        compose.onNode(hasTestTag(A2UI_SELECT_TAG + "m5"), useUnmergedTree = true).performClick()
        compose.waitForIdle()
        assertEquals("m5", picked)
    }

    @Test fun axisTicksAreRoundNumbers() {
        assertEquals(10.0, niceStep(22.0 / 3), 0.0)
        assertEquals(10.0, niceStep(30.0 / 3), 0.0)
        assertEquals(2.5, niceStep(2.2), 0.0)
        assertEquals(500.0, niceStep(420.0), 0.0)
        assertEquals(1.0, niceStep(0.0), 0.0)
    }

    @Test fun aFilterPillTakesTheFocusRing() {
        val options = JSONArray(listOf(JSONObject().put("value", "a").put("label", "A"), JSONObject().put("value", "b").put("label", "B")))
        compose.setContent { PocketTheme { A2uiSelect(JSONObject().put("options", options), "a", true) {} } }
        val pill = compose.onNodeWithTag(A2UI_SELECT_TAG + "b", useUnmergedTree = true)
        pill.performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitForIdle()
        pill.assertIsFocused()
    }
}
