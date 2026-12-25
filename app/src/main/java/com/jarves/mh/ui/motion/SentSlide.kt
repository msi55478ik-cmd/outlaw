package com.jarves.mh.ui.motion

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

/** beta2: the sent user bubble slides up from the composer (96 dp below) into its place, once, on the morph spring. */
object SentSlide {
    val FROM = 96.dp

    /** True once per message id: the first time a message not shown at the screen's opening appears. */
    fun isNew(id: String, seen: MutableSet<String>): Boolean = seen.add(id)

    /** Where the bubble starts: [fromPx] below its place when fresh (and motion is on), else in place. */
    fun startOffset(fresh: Boolean, fromPx: Float): Float = if (fresh) fromPx else 0f

    fun modifier(id: String, seen: MutableSet<String>): Modifier = Modifier.composed {
        val reduced = LocalReducedMotion.current
        val fresh = remember(id) { isNew(id, seen) && !reduced }
        val from = with(LocalDensity.current) { FROM.toPx() }
        val offset = remember(id) { Animatable(startOffset(fresh, from)) }
        val alpha = remember(id) { Animatable(if (fresh) 0f else 1f) }
        if (fresh) {
            LaunchedEffect(id) { offset.animateTo(0f, com.jarves.mh.ui.obsidian.ObsidianMotion.morph()) }
            LaunchedEffect(id + "a") { alpha.animateTo(1f, com.jarves.mh.ui.obsidian.ObsidianMotion.springNoBounce()) }
        }
        graphicsLayer { translationY = offset.value; this.alpha = alpha.value }
    }
}
