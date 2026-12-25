package com.jarves.mh.ui.v021

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.jarves.mh.ui.v021.viewer.ChartCard
import com.jarves.mh.ui.v021.viewer.LocalResultViewer
import com.jarves.mh.ui.v021.viewer.OutlawCharts
import com.jarves.mh.ui.v021.viewer.ViewerContent

/**
 * OUTLAW 0.2.1 — the viewer lane (V)'s in-thread blocks (see [V021Fences]). Owned by that lane only.
 * n°24: ```outlaw-chart``` with a JSON that parses is drawn as a chart; anything else stays a code box.
 */
object V021ViewerFences : FenceRenderer {
    override fun handles(language: String, code: String): Boolean =
        language == OutlawCharts.LANG && OutlawCharts.parse(code) != null

    @Composable
    override fun Render(language: String, code: String, scope: String?) {
        val spec = remember(code) { OutlawCharts.parse(code) } ?: return
        val viewer = LocalResultViewer.current
        ChartCard(spec, onOpen = viewer?.let { v -> { v.open(ViewerContent.Chart(spec)) } })
    }
}
