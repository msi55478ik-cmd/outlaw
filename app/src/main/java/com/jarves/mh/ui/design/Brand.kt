package com.jarves.mh.ui.design

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.theme.OutlawType

/**
 * The Outlaw mark. 2.0.0-beta2 (Guest 2026-10-25 « change le logo partout »): the A mark everywhere — the open ring
 * (in [color], the theme's text colour by default) and its emerald satellite dot, the same geometry as the launcher icon
 * (res/drawable/ic_launcher_foreground) and the home's mark ([com.jarves.mh.ui.obsidian.OutlawLogoGeometry]). The old
 * « Invite » slash-and-cursor glyph is gone from the app.
 */
@Composable
fun OutlawLogo(
    modifier: Modifier = Modifier,
    size: Dp = 28.dp,
    color: Color = OutlawTheme.colors.textPrimary,
    contentDescription: String? = null,
) {
    val dark = OutlawTheme.colors.isDark
    val a11y = if (contentDescription != null) Modifier.semantics { this.contentDescription = contentDescription } else Modifier.clearAndSetSemantics { }
    Canvas(modifier.size(size).then(a11y)) {
        val g = com.jarves.mh.ui.obsidian.OutlawLogoGeometry
        val k = this.size.minDimension / g.BOX
        val c = Offset(g.CX * k, g.CY * k)
        val r = g.RADIUS * k
        drawArc(
            color, g.START_DEG, g.SWEEP_DEG, false,
            topLeft = Offset(c.x - r, c.y - r), size = androidx.compose.ui.geometry.Size(2 * r, 2 * r),
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = g.STROKE * k, cap = androidx.compose.ui.graphics.StrokeCap.Round),
        )
        drawCircle(g.dot(dark), radius = g.DOT_R * k, center = Offset(g.DOT_X * k, g.DOT_Y * k))
    }
}

/** Mark + « Outlaw » in Inter 600, tight (tokens: no Black caps; premium comes from restraint). */
@Composable
fun OutlawLockup(modifier: Modifier = Modifier, markSize: Dp = 24.dp) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlawLogo(size = markSize)
        Text("Outlaw", style = OutlawType.titleLarge, color = OutlawTheme.colors.textPrimary)
    }
}
