package com.jarves.mh.ui.glass

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState

/**
 * B0 (0.5) smoke only: proves the two glass libraries of ADR 0005 resolve, compile and compose on
 * this base. Haze = tier B backdrop blur, Backdrop = tier A lens. Not used by any screen; lane M
 * replaces this with `GlassSurface(kind)` and the frame-time governor.
 *
 * Backdrop ships Java 21 bytecode (class file 65) while the JVM unit tests run on JDK 17, so JVM
 * tests may only execute the Haze path ([HazeSmoke]); Backdrop (tier A) is device-only (ADR 0005b).
 */
@Composable
internal fun GlassLibrariesSmoke(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit = {}) {
    val backdrop = rememberLayerBackdrop()
    Box(modifier.fillMaxSize()) {
        HazeSmoke(Modifier.layerBackdrop(backdrop), content)
        BackdropLensSmoke(backdrop, Modifier.align(Alignment.TopEnd))
    }
}

/** Tier B: Haze blur + Graphite tint (Verre Équilibré, base tintAlpha 0.55) over [content]. */
@Composable
internal fun HazeSmoke(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit = {}) {
    val haze = rememberHazeState()
    Box(modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .hazeSource(haze)
                .background(Color(0xFF1C1D1F)),
            content = content,
        )
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(16.dp)
                .size(width = 328.dp, height = 96.dp)
                .testTag("glass-smoke-haze")
                .hazeEffect(
                    state = haze,
                    style = HazeStyle(
                        backgroundColor = Color(0xFF1C1D1F),
                        tint = HazeTint(Color(0xFF2A2B2E).copy(alpha = 0.55f)),
                        blurRadius = 24.dp,
                        noiseFactor = 0f,
                    ),
                ),
        )
    }
}
