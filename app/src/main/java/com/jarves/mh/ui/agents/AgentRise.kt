package com.jarves.mh.ui.agents

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.jarves.mh.ui.motion.LocalReducedMotion

/**
 * 2.2 B1 animations (Guest 11:11Z): an agent's new bubble fades in while rising 8 dp (180 ms). Only a message that was not
 * on screen when the chat opened, once per id; in place under reduced motion. (The person's bubble keeps its SentSlide.)
 */
object AgentRise {
    fun modifier(id: String, seen: MutableSet<String>): Modifier = Modifier.composed {
        val reduced = LocalReducedMotion.current
        val fresh = remember(id) { seen.add(id) && !reduced }
        val rise = with(LocalDensity.current) { AgentMotion.riseDp(reduced).dp.toPx() }
        val p = remember(id) { Animatable(if (fresh) 0f else 1f) }
        if (fresh) LaunchedEffect(id) { p.animateTo(1f, com.jarves.mh.ui.motion.AgentSpecs.enter(AgentMotion.ENTER_MS)) }
        graphicsLayer { alpha = p.value; translationY = (1f - p.value) * rise }
    }
}
