package com.jarves.mh.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.testTag
import com.jarves.mh.ui.motion.LocalReducedMotion
import com.jarves.mh.ui.theme.OutlawTheme

/**
 * DS-E E5 / #63: the app's ONE activity indicator — three grey (textTertiary) dots that fade slowly in turn, never
 * bounce and never take the accent; static under reduced motion. Used by « Réflexions » while it runs and at startup.
 */
@Composable
internal fun AnimatedThinkingDots(modifier: Modifier = Modifier) {
    val color = OutlawTheme.colors.textTertiary
    val reduced = LocalReducedMotion.current
    val phase: Float = if (reduced) {
        0f
    } else {
        val transition = rememberInfiniteTransition(label = "activity")
        val p by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            // keyframes (motion tokens rule, MotionGrepTest): one linear 1.6 s sweep, repeated.
            animationSpec = infiniteRepeatable(
                animation = keyframes {
                    durationMillis = 1_600
                    0f at 0
                    1f at 1_600
                },
                repeatMode = RepeatMode.Restart,
            ),
            label = "activity_fade",
        )
        p
    }
    Row(
        modifier = modifier.padding(horizontal = 4.dp).testTag(ACTIVITY_INDICATOR_TAG),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(3) { index ->
            Box(Modifier.size(4.dp).background(color.copy(alpha = activityDotAlpha(phase, index, reduced)), CircleShape))
        }
    }
}

/** DS-E E5: dot [index]'s alpha at [phase] (0..1 over 1.6 s): a slow 0.35..1 fade in turn; a still 0.7 under reduced motion. */
internal fun activityDotAlpha(phase: Float, index: Int, reduced: Boolean): Float =
    if (reduced) 0.7f else 0.35f + 0.65f * (1f - kotlin.math.abs(2f * ((phase + index / 3f) % 1f) - 1f))

/** Test tag of [AnimatedThinkingDots]. */
internal const val ACTIVITY_INDICATOR_TAG = "outlaw_activity_indicator"

@Composable
internal fun EmptyState(icon: ImageVector, title: String, error: String? = null) {
    // 2.2 copy cut (Material « empty state », Apple « content unavailable »): one short line (≤ 4 words, CopyRulesTest);
    // a second line only when something failed and says why.
    Box(Modifier.fillMaxSize().padding(28.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(12.dp))
            Text(title, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            if (error != null) Text(error, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
    }
}
