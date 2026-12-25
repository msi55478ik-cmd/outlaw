package com.jarves.mh.ui.design.ios

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.jarves.mh.ui.motion.LocalReducedMotion
import com.jarves.mh.ui.motion.OutlawSprings
import com.jarves.mh.ui.motion.motionSpec
import com.jarves.mh.ui.theme.OutlawTheme

/**
 * 2.0 (Guest 2026-10-25, « effets Apple »): the iOS context menu — a 250 dp rounded material card that springs open
 * from its anchor (scale .8 → 1, interruptible), rows with the label on the leading edge and the glyph on the trailing
 * edge, 0.5 dp hairlines, a red destructive row. A fade only under reduced motion. Same contract as DropdownMenu:
 * [expanded] shows it, a tap outside or back calls [onDismiss].
 */
@Composable
fun IosContextMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    offset: IntOffset = IntOffset(0, 0),
    content: @Composable ColumnScope.() -> Unit,
) {
    val reduced = LocalReducedMotion.current
    val visible = remember { MutableTransitionState(false) }
    visible.targetState = expanded
    if (!visible.currentState && !visible.targetState) return
    val c = OutlawTheme.colors
    val provider = remember(offset) { IosMenuPositionProvider(offset) }
    Popup(popupPositionProvider = provider, onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
        AnimatedVisibility(
            visibleState = visible,
            enter = if (reduced) fadeIn(OutlawSprings.crossfadeReduced()) else fadeIn(motionSpec(OutlawSprings.pop, false)) +
                scaleIn(motionSpec(OutlawSprings.pop, false), initialScale = 0.8f, transformOrigin = TransformOrigin(0.15f, 0f)),
            exit = if (reduced) fadeOut(OutlawSprings.crossfadeReduced()) else fadeOut(motionSpec(OutlawSprings.dismiss, false)) +
                scaleOut(motionSpec(OutlawSprings.dismiss, false), targetScale = 0.9f, transformOrigin = TransformOrigin(0.15f, 0f)),
        ) {
            Column(
                modifier
                    .padding(8.dp)
                    .widthIn(min = 220.dp, max = 260.dp)
                    .shadow(24.dp, ContinuousCornerShape(14.dp), ambientColor = Color.Black.copy(alpha = 0.25f), spotColor = Color.Black.copy(alpha = 0.25f))
                    .background(if (c.isDark) Color(0xF2252529) else Color(0xF7FAFAFA), ContinuousCornerShape(14.dp)),
                content = content,
            )
        }
    }
}

/** One row of [IosContextMenu]; [divider] draws the hairline under it. */
@Composable
fun IosContextMenuItem(
    text: String,
    icon: ImageVector?,
    onClick: () -> Unit,
    enabled: Boolean = true,
    destructive: Boolean = false,
    divider: Boolean = true,
) {
    val c = OutlawTheme.colors
    val tint = when {
        !enabled -> c.textTertiary
        destructive -> c.danger
        else -> c.textPrimary
    }
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text, style = IosType.body, color = tint, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (icon != null) {
                Spacer(Modifier.width(12.dp))
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(19.dp))
            }
        }
        if (divider) Box(Modifier.fillMaxWidth().height(0.5.dp).background(c.border))
    }
}

/**
 * Places the menu under its anchor when it fits, otherwise above it (a bubble near the composer), and keeps it inside the
 * window horizontally, leading-aligned with the anchor (trailing-aligned when the anchor sits on the trailing half).
 */
internal class IosMenuPositionProvider(private val offset: IntOffset) : androidx.compose.ui.window.PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: androidx.compose.ui.unit.IntRect,
        windowSize: androidx.compose.ui.unit.IntSize,
        layoutDirection: androidx.compose.ui.unit.LayoutDirection,
        popupContentSize: androidx.compose.ui.unit.IntSize,
    ): IntOffset = IosMenuPlacement.place(
        anchorLeft = anchorBounds.left, anchorTop = anchorBounds.top, anchorRight = anchorBounds.right, anchorBottom = anchorBounds.bottom,
        windowWidth = windowSize.width, windowHeight = windowSize.height,
        menuWidth = popupContentSize.width, menuHeight = popupContentSize.height,
    ).let { IntOffset(it.first + offset.x, it.second + offset.y) }
}

/** Pure placement maths for [IosContextMenu] (unit-tested). Returns the menu's top-left (x, y) in window pixels. */
object IosMenuPlacement {
    fun place(
        anchorLeft: Int, anchorTop: Int, anchorRight: Int, anchorBottom: Int,
        windowWidth: Int, windowHeight: Int, menuWidth: Int, menuHeight: Int,
    ): Pair<Int, Int> {
        val trailingHalf = (anchorLeft + anchorRight) / 2 > windowWidth / 2
        val rawX = if (trailingHalf) anchorRight - menuWidth else anchorLeft
        val x = rawX.coerceIn(0, (windowWidth - menuWidth).coerceAtLeast(0))
        val y = when {
            anchorBottom + menuHeight <= windowHeight -> anchorBottom
            anchorTop - menuHeight >= 0 -> anchorTop - menuHeight
            else -> (windowHeight - menuHeight).coerceAtLeast(0)
        }
        return x to y
    }
}
