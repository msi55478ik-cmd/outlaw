package com.jarves.mh.ui.glass

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy

/** Tier A: Backdrop lens on a 44 dp glass circle (API 33+; lower APIs draw the plain backdrop). Device-only. */
@Composable
internal fun BackdropLensSmoke(backdrop: LayerBackdrop, modifier: Modifier = Modifier) {
    Box(
        modifier
            .padding(16.dp)
            .size(44.dp)
            .testTag("glass-smoke-backdrop")
            .drawBackdrop(
                backdrop = backdrop,
                shape = { RoundedCornerShape(22.dp) },
                effects = {
                    vibrancy()
                    blur(8.dp.toPx())
                    lens(refractionHeight = 12.dp.toPx(), refractionAmount = 16.dp.toPx())
                },
            ),
    )
}
