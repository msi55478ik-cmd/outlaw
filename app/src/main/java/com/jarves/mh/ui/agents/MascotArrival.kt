package com.jarves.mh.ui.agents

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import com.jarves.mh.ui.motion.LocalReducedMotion
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

/**
 * OUTLAW 0.2.0 (root steer « mascottes vivantes »): when the header switches to another agent, or a just-made agent shows
 * up on its page for the first time, its figure turns round once on itself and pops in, 0.9 → 1.025 → 1, in about 0.6 s.
 * About 30 frames a second ([MascotFrames]), read in the draw phase only (graphicsLayer: no recomposition per frame, no
 * allocation per frame), and nothing at all under reduced motion.
 */
object MascotArrival {
    const val ARRIVAL_MS = 600f
    private const val POP_PEAK_MS = 360f

    private val fresh = java.util.Collections.synchronizedSet(HashSet<String>())

    /** An agent was just created: its first appearance plays the arrival. */
    fun fresh(agentId: String) { fresh += agentId }

    /** True once for an agent marked [fresh] (then forgotten). */
    fun take(agentId: String): Boolean = fresh.remove(agentId)

    /** The turn at [ms], in degrees about the vertical axis: 0 → 360, fast then gently stopping (ease-out cubic). */
    fun spin(ms: Float): Float {
        if (ms <= 0f || ms >= ARRIVAL_MS) return 0f
        val f = ms / ARRIVAL_MS
        return 360f * (1f - (1f - f).pow(3))
    }

    /** The pop at [ms]: 0.9 → 1.025 (at 360 ms, eased) → 1 (at 600 ms). 1 outside the arrival. */
    fun scale(ms: Float): Float = when {
        ms < 0f || ms >= ARRIVAL_MS -> 1f
        ms < POP_PEAK_MS -> 0.9f + 0.125f * sin(PI.toFloat() / 2f * ms / POP_PEAK_MS)
        else -> 1.025f - 0.025f * (ms - POP_PEAK_MS) / (ARRIVAL_MS - POP_PEAK_MS)
    }
}

/**
 * Plays the arrival when [key] changes after the first composition (an agent swap), or on the first composition when
 * [playOnStart] (a new agent).
 */
fun Modifier.arrivalPop(key: Any?, playOnStart: Boolean = false): Modifier = composed {
    val reduced = LocalReducedMotion.current
    val ms = remember { mutableFloatStateOf(-1f) }
    val last = remember { arrayOf(key) }
    val first = remember { booleanArrayOf(true) }
    LaunchedEffect(key) {
        val play = if (first[0]) { first[0] = false; playOnStart } else last[0] != key
        last[0] = key
        if (!play || reduced) { ms.floatValue = -1f; return@LaunchedEffect }
        var start = -1L
        var drawnAt = -1L
        var running = true
        while (running) {
            withFrameMillis { now ->
                if (start < 0L) start = now
                val t = (now - start).toFloat()
                if (t >= MascotArrival.ARRIVAL_MS) running = false
                else if (MascotFrames.due(drawnAt, now)) { drawnAt = now; ms.floatValue = t }
            }
        }
        ms.floatValue = -1f
    }
    graphicsLayer {
        val t = ms.floatValue
        if (t >= 0f) {
            rotationY = MascotArrival.spin(t)
            val k = MascotArrival.scale(t)
            scaleX = k; scaleY = k
            cameraDistance = 12f * density
        }
    }
}
