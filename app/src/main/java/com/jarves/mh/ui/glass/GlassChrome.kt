package com.jarves.mh.ui.glass

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarves.mh.ui.motion.LocalReducedMotion
import com.jarves.mh.ui.motion.OutlawSprings
import com.jarves.mh.ui.motion.motionFadeIn
import com.jarves.mh.ui.motion.motionFadeOut
import com.jarves.mh.ui.motion.motionSpec
import com.jarves.mh.ui.theme.OutlawGlass
import com.jarves.mh.ui.theme.OutlawTheme

/** Top-bar backdrop (tokens R4): solid at rest, `background` 92 % while content scrolls under, 24 dp fade below, no hairline, no blur. */
object TopBarScrim {
    const val SCROLLED_ALPHA: Float = 0.92f
    val fadeHeight = OutlawGlass.scrollEdgeSolid
}

/**
 * The top bar's surface. [scrolledUnder] switches solid → 92 % with an alpha tween (fx spring);
 * the 24 dp fade under the bar is drawn only while scrolled under. Never blurred in any tier.
 */
@Composable
fun GlassTopBar(scrolledUnder: Boolean, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val c = OutlawTheme.colors
    val reduced = LocalReducedMotion.current
    val alpha by animateFloatAsState(
        targetValue = if (scrolledUnder) TopBarScrim.SCROLLED_ALPHA else 1f,
        animationSpec = motionSpec(OutlawSprings.fxFast, reduced),
        label = "topbar-alpha",
    )
    val fade by animateFloatAsState(
        targetValue = if (scrolledUnder) 1f else 0f,
        animationSpec = motionSpec(OutlawSprings.fxFast, reduced),
        label = "topbar-fade",
    )
    Column(modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().background(c.background.copy(alpha = alpha)), content = content)
        Spacer(
            Modifier
                .fillMaxWidth()
                .height(TopBarScrim.fadeHeight)
                .graphicsLayer { this.alpha = fade }
                .background(Brush.verticalGradient(listOf(c.background.copy(alpha = TopBarScrim.SCROLLED_ALPHA), c.background.copy(alpha = 0f)))),
        )
    }
}

/**
 * Floating pill (« ↓ Nouveau » / « Attend ta réponse »): solid + alpha/scale (materialize spring) in tiers B/C,
 * lens in A (one pill at most: [GlassKind.PILL_WAITING]). 48 dp touch target; the label never truncates
 * silently (one line, ellipsis only past the screen width).
 */
@Composable
fun GlassPill(
    kind: GlassKind,
    label: String,
    visible: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
) {
    require(kind == GlassKind.PILL_NEW || kind == GlassKind.PILL_WAITING) { "GlassPill is for the two floating pills" }
    val c = OutlawTheme.colors
    val reduced = LocalReducedMotion.current
    val token = OutlawSprings.materialize
    val textColor = if (kind == GlassKind.PILL_WAITING) c.accentText else c.textPrimary
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = motionFadeIn(token, reduced) + (if (reduced) androidx.compose.animation.EnterTransition.None else scaleIn(motionSpec(token, false), initialScale = 0.85f)),
        exit = motionFadeOut(token, reduced) + (if (reduced) androidx.compose.animation.ExitTransition.None else scaleOut(motionSpec(token, false), targetScale = 0.85f)),
    ) {
        Box(
            Modifier
                .minimumInteractiveComponentSize()
                .clickable(role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            GlassSurface(kind = kind, shape = RoundedCornerShape(50)) {
                Row(
                    Modifier.heightIn(min = 36.dp).padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (icon != null) Icon(icon, contentDescription = null, tint = textColor, modifier = Modifier.size(16.dp))
                    Text(label, style = OutlawTheme.type.labelLarge, color = textColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** A heading row for the content composables (TalkBack heading). */
@Composable
internal fun GlassSectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = OutlawTheme.type.titleSmall,
        color = OutlawTheme.colors.textPrimary,
        modifier = modifier.semantics { heading() }.padding(vertical = 8.dp),
    )
}
