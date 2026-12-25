package com.jarves.mh.ui.design.ios


import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * Tab-bar and navigation glyphs from Lucide (ISC licence, with Feather's MIT notice; both credited in THIRD_PARTY_NOTICES, guarded by UxALucideNoticesRedTest): same 24-unit grid,
 * round caps/joins, 1.8 stroke — the open line style that stands in for SF Symbols (never shipped).
 */
object IosIcons {
    private fun lucide(name: String, vararg paths: String, mirror: Boolean = false): ImageVector {
        // DRFIX8 (RV-DRFIX6 M1): a directional glyph (back chevron) flips in right-to-left layouts.
        val b = ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f, autoMirror = mirror)
        for (p in paths) {
            b.addPath(
                pathData = addPathNodes(p),
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
        return b.build()
    }

    val House: ImageVector by lazy {
        lucide(
            "house",
            "M15 21v-8a1 1 0 0 0-1-1h-4a1 1 0 0 0-1 1v8",
            "M3 10a2 2 0 0 1 .709-1.528l7-5.999a2 2 0 0 1 2.582 0l7 5.999A2 2 0 0 1 21 10v9a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z",
        )
    }
    val MessageSquare: ImageVector by lazy { lucide("message-square", "M21 15a2 2 0 0 1-2 2H7l-4 4V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2z") }
    val Package: ImageVector by lazy {
        lucide(
            "package",
            "m7.5 4.27 9 5.15",
            "M21 8a2 2 0 0 0-1-1.73l-7-4a2 2 0 0 0-2 0l-7 4A2 2 0 0 0 3 8v8a2 2 0 0 0 1 1.73l7 4a2 2 0 0 0 2 0l7-4A2 2 0 0 0 21 16Z",
            "m3.3 7 8.7 5 8.7-5",
            "M12 22V12",
        )
    }
    val Sliders: ImageVector by lazy {
        lucide("sliders-horizontal", "M21 4h-7", "M10 4H3", "M21 12h-9", "M8 12H3", "M21 20h-5", "M12 20H3", "M14 2v4", "M8 10v4", "M16 18v4")
    }
    val ChevronLeft: ImageVector by lazy { lucide("chevron-left", "m15 18-6-6 6-6", mirror = true) }
}
