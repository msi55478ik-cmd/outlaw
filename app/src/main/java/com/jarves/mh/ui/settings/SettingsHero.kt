package com.jarves.mh.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.ios.ContinuousCornerShape
import com.jarves.mh.ui.design.ios.IosColors
import com.jarves.mh.ui.design.ios.IosMetrics
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.theme.OutlawTheme

/**
 * The real app icon: logo A (white ring + emerald dot) on the launcher's #0A0A0C plate, iOS squircle — the same picture
 * as on the home screen, at any size (Réglages identity card, À propos).
 */
@Composable
fun OutlawAppIcon(size: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier, shape: androidx.compose.ui.graphics.Shape = ContinuousCornerShape(size * 0.2237f)) {
    Box(
        modifier
            .size(size)
            .clip(shape)
            .background(Brush.verticalGradient(listOf(Color(0xFF17171B), Color(0xFF0A0A0C))))
            .border(0.5.dp, Color.White.copy(alpha = 0.10f), shape),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.foundation.Canvas(Modifier.size(size * 0.64f)) {
            val g = com.jarves.mh.ui.obsidian.OutlawLogoGeometry
            val k = this.size.minDimension / g.BOX
            val r = g.RADIUS * k
            drawArc(
                Color.White, g.START_DEG, g.SWEEP_DEG, false,
                topLeft = androidx.compose.ui.geometry.Offset(g.CX * k - r, g.CY * k - r), size = androidx.compose.ui.geometry.Size(2 * r, 2 * r),
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = g.STROKE * k, cap = androidx.compose.ui.graphics.StrokeCap.Round),
            )
            drawCircle(com.jarves.mh.ui.theme.Spatial.accent(true), radius = g.DOT_R * k, center = androidx.compose.ui.geometry.Offset(g.DOT_X * k, g.DOT_Y * k))
        }
    }
}
