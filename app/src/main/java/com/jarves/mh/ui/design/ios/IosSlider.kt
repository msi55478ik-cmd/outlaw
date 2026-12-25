@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.jarves.mh.ui.design.ios

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Slider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.jarves.mh.ui.theme.OutlawTheme

/**
 * Outlaw 0.1.1 (Stitch review of the « Personnes » slider): the iOS slider — a thin 4 dp rounded track in the one action
 * colour up to the thumb, a round 26 dp white thumb with a soft shadow; no Material « pill » thumb and no gap around it.
 * OUTLAW 0.2.2 B2 (Guest's audit 3, A3-9: « curseur noir énorme, couleurs mélangées ocre / noir / bleu »): this Material 3
 * Slider in emerald is now the ONE slider of the app — the text size (Réglages › Apparence) and the call speed use it too,
 * so no default Material thumb (the oversized dark bar) or stray colour is left anywhere.
 */
@Composable
fun IosSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    enabled: Boolean = true,
) {
    val c = OutlawTheme.colors
    Slider(
        value = value,
        onValueChange = onValueChange,
        valueRange = valueRange,
        steps = steps,
        enabled = enabled,
        thumb = {
            Box(
                Modifier
                    .size(26.dp)
                    .shadow(3.dp, CircleShape, clip = false)
                    .clip(CircleShape)
                    .background(Color.White)
                    .border(0.5.dp, Color.Black.copy(alpha = 0.06f), CircleShape),
            )
        },
        track = { st ->
            val span = (st.valueRange.endInclusive - st.valueRange.start).takeIf { it > 0f } ?: 1f
            val frac = ((st.value - st.valueRange.start) / span).coerceIn(0f, 1f)
            Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(c.textTertiary.copy(alpha = 0.3f))) {
                Box(Modifier.fillMaxWidth(frac).height(4.dp).clip(CircleShape).background(c.accent).alpha(if (enabled) 1f else 0.4f))
            }
        },
        modifier = modifier,
    )
}
