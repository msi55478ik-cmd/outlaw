package com.jarves.mh.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.v021.V021Fences
import com.jarves.mh.ui.v021.V021ViewerFences
import com.jarves.mh.ui.v021.viewer.ChartType
import com.jarves.mh.ui.v021.viewer.LocalResultViewer
import com.jarves.mh.ui.v021.viewer.OutlawCharts
import com.jarves.mh.ui.v021.viewer.ResultViewerState
import com.jarves.mh.ui.v021.viewer.V021V_CHART_CARD_TAG
import com.jarves.mh.ui.v021.viewer.ViewerContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.Locale

/** OUTLAW 0.2.1 n°24: ```outlaw-chart``` blocks drawn natively; anything that does not parse stays a code box. */
@RunWith(AndroidJUnit4::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V021VChartTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private val week = """{"type":"bar","title":"Ventes de la semaine","labels":["Lun","Mar","Mer"],"values":[12,18.5,9],"unit":"€"}"""

    @Test fun aValidBlockParses() {
        val s = OutlawCharts.parse(week)!!
        assertEquals(ChartType.BAR, s.type)
        assertEquals("Ventes de la semaine", s.title)
        assertEquals(listOf("Lun", "Mar", "Mer"), s.labels)
        assertEquals(listOf(12.0, 18.5, 9.0), s.values)
        assertEquals("€", s.unit)
        assertEquals(ChartType.LINE, OutlawCharts.parse("""{"type":"line","labels":["a","b"],"values":[1,-2]}""")!!.type)
        assertEquals(ChartType.PIE, OutlawCharts.parse("""{"type":"pie","labels":["a","b"],"values":[3,1]}""")!!.type)
        assertEquals("", OutlawCharts.parse("""{"type":"pie","title":null,"labels":["a"],"values":[3]}""")!!.title)
    }

    @Test fun anythingWrongStaysACodeBox() {
        for (bad in listOf(
            "pas du json",
            """{"type":"radar","labels":["a"],"values":[1]}""",
            """{"type":"bar","labels":["a","b"],"values":[1]}""",
            """{"type":"bar","labels":[],"values":[]}""",
            """{"type":"bar","labels":["a"],"values":["12"]}""",
            """{"type":"pie","labels":["a","b"],"values":[3,-1]}""",
            """{"type":"pie","labels":["a","b"],"values":[0,0]}""",
            """{"type":"bar","labels":${(1..25).map { "\"$it\"" }},"values":${(1..25).toList()}}""",
            """{"type":"pie","labels":${(1..9).map { "\"$it\"" }},"values":${(1..9).toList()}}""",
        )) {
            assertNull(bad, OutlawCharts.parse(bad))
            assertTrue(bad, !V021ViewerFences.handles(OutlawCharts.LANG, bad))
        }
        assertTrue(V021ViewerFences.handles("outlaw-chart", week))
        assertTrue(V021Fences.handles(" Outlaw-Chart ", week))
        assertTrue(!V021ViewerFences.handles("json", week))
    }

    @Test fun valuesReadAsPeopleWriteThem() {
        assertEquals("18,5\u00A0€", OutlawCharts.format(18.5, "€", Locale.FRANCE))
        assertEquals("1,235", OutlawCharts.format(1234.6, "", Locale.US))
        assertEquals("2.25", OutlawCharts.format(2.25, "", Locale.US))
        assertEquals("Lun 12\u00A0€, Mar 18,5\u00A0€, Mer 9\u00A0€", OutlawCharts.valuesSentence(OutlawCharts.parse(week)!!, Locale.FRANCE))
        assertEquals(listOf(75, 25), OutlawCharts.percents(listOf(3.0, 1.0)))
    }

    @Test fun theAgentsInstructionIsThreeLinesAboutTheBlock() {
        val lines = OutlawCharts.AGENT_PROMPT.lines()
        assertEquals(3, lines.size)
        assertTrue(lines[0].contains("outlaw-chart"))
        assertTrue(lines.none { it.isBlank() })
    }

    @Test fun theCardReadsItsValuesAndOpensFullScreen() {
        val viewer = ResultViewerState()
        compose.setContent {
            ScreenshotFrame(false) {
                androidx.compose.runtime.CompositionLocalProvider(LocalResultViewer provides viewer) {
                    V021Fences.Render("outlaw-chart", week, "m1#0")
                }
            }
        }
        compose.onNodeWithContentDescription("Graphique en barres\u202F: Ventes de la semaine. Lun 12\u00A0€, Mar 18,5\u00A0€, Mer 9\u00A0€", substring = false).assertIsDisplayed()
        compose.onNodeWithTag(V021V_CHART_CARD_TAG).performClick()
        val open = viewer.current
        assertNotNull(open)
        assertEquals("Ventes de la semaine", (open as ViewerContent.Chart).spec.title)
    }
}
