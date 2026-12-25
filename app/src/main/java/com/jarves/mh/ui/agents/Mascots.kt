package com.jarves.mh.ui.agents

import kotlinx.coroutines.flow.first
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.motion.LocalReducedMotion
import com.jarves.mh.ui.theme.OutlawTheme
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/*
 * 2.0.0-beta2 (Guest 2026-10-25 08:10Z « Utilise ces mascotte », 08:13Z « … ils bougent leurs yeux et tout »), redrawn
 * in 0.1.4 like Grok Bot (Guest 2026-11-01 13:22 « Copie plutôt Grok Bot. Les mêmes. »): the six mascots drawn by Outlaw
 * itself on a Canvas (no bitmap, no shader), one flat shape in one colour each — Jules the blue blob, Mariner the red
 * house, Astra the green pill, Opal the orange flower, Stitch the blue dome and Whisk the dark-green hexagon —
 * with two cream oval eyes (FlatKit.kt).
 *
 * Motion is one frame loop per mascot ([MascotBrain.tick], pure and unit-tested): breathing squash and stretch, a slow
 * sway, one personality motion each, eyes that look around (saccades every 1.5 to 4 s), follow the finger and glance
 * at new content, blinks (sometimes double), and the moods working / done / needs-you / error. Every instance has its
 * own random offsets, so the six never move in sync. Reduced motion: still, apart from an occasional blink.
 * The loop uses the infinite-animation frame clock, so tests (which cancel infinite animations) see the rest pose.
 */

/** What a mascot is doing; it changes the eyes and the body motion. */
enum class MascotMood { IDLE, THINKING, WORKING, DONE, NEEDS_YOU, ERROR }

/** Clay colours of a mascot: the lit side, the body colour and the shaded side. */
@Stable
data class MascotPalette(val light: Color, val base: Color, val deep: Color)

fun AgentMascot.palette(): MascotPalette = flatColor(false).let { c -> MascotPalette(lerp(c, Color.White, 0.35f), c, lerp(c, Color.Black, 0.25f)) }

/**
 * 0.1.4 (Guest « copie Grok Bot »): each mascot's one flat colour, vivid like Grok's, in its agent's own hue (the bubble
 * colour stays the AA one, AgentColors.kt); a touch lighter on dark. Astra is a bright grass green and Whisk a deep
 * forest green, so the two greens read apart.
 */
fun AgentMascot.flatColor(dark: Boolean): Color = when (this) {
    AgentMascot.JULES -> if (dark) Color(0xFF3A9BFF) else Color(0xFF1F8BF3)
    AgentMascot.MARINER -> if (dark) Color(0xFFFF5149) else Color(0xFFEE3F3A)
    AgentMascot.ASTRA -> if (dark) Color(0xFF2BDB77) else Color(0xFF0FA14E)
    AgentMascot.OPAL -> if (dark) Color(0xFFFFB020) else Color(0xFFE58600)
    AgentMascot.STITCH -> if (dark) Color(0xFF5878FF) else Color(0xFF3D63F2)
    AgentMascot.WHISK -> if (dark) Color(0xFF179E56) else Color(0xFF0B6637)
}

/**
 * One frame of a mascot, every value relative to the mascot's size S: [lift] in S, angles in degrees, [eyeX]/[eyeY]
 * in -1..1 (where the eyes look), [eyeOpen] 0 (closed) .. 1, [squint] 0..1 (happy « ^ ^ » eyes), [sad] 0..1 (drooping
 * lids), [twinkle] 0..1 (Astra's points), [shadow] the contact shadow's width factor.
 */
@Stable
data class MascotPose(
    val sx: Float = 1f,
    val sy: Float = 1f,
    val rot: Float = 0f,
    val lift: Float = 0f,
    val shapeTurn: Float = 0f,
    val twinkle: Float = 0f,
    val eyeX: Float = 0f,
    val eyeY: Float = 0f,
    val eyeOpen: Float = 1f,
    val eyeScale: Float = 1f,
    val squint: Float = 0f,
    val sad: Float = 0f,
    val shadow: Float = 1f,
    /** 0.2.0: the mood whose eyes are drawn while one face morphs into the next (null: the mood's own). */
    val eyesMood: MascotMood? = null,
) {
    companion object {
        val REST = MascotPose()
    }
}

/**
 * Where the finger is, shared by the mascots of one screen ([MascotGazeHost]). Positions are in window pixels; the
 * counters let each mascot notice a new touch or a new glance on its own frame clock.
 */
@Stable
class MascotGaze {
    var pointer: Offset? by mutableStateOf(null)
        internal set
    var pressed: Boolean by mutableStateOf(false)
        internal set
    var downCount: Int by mutableIntStateOf(0)
        internal set
    var downAt: Offset = Offset.Zero
        internal set
    internal var glanceTarget: Offset = Offset.Zero
    var glanceCount: Int by mutableIntStateOf(0)
        private set

    /** Every mascot on the screen glances at [windowPoint] (new content arrived there), about one second. */
    fun glance(windowPoint: Offset) {
        glanceTarget = windowPoint
        glanceCount++
    }
}

val LocalMascotGaze = staticCompositionLocalOf<MascotGaze?> { null }

/**
 * Lets the mascots inside [content] see the finger: it reads touches on the way down (never consumes them, so every
 * button below works as before) and hands them to [LocalMascotGaze].
 */
@Composable
fun MascotGazeHost(modifier: Modifier = Modifier, gaze: MascotGaze = remember { MascotGaze() }, content: @Composable () -> Unit) {
    var origin by remember { mutableStateOf(Offset.Zero) }
    Box(
        modifier
            .onGloballyPositioned { origin = it.positionInWindow() }
            .pointerInput(gaze) {
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent(PointerEventPass.Initial)
                        val ch = e.changes.firstOrNull() ?: continue
                        val p = origin + ch.position
                        when (e.type) {
                            PointerEventType.Press -> { gaze.pointer = p; gaze.downAt = p; gaze.pressed = true; gaze.downCount++ }
                            PointerEventType.Move -> if (ch.pressed) gaze.pointer = p
                            PointerEventType.Release -> { gaze.pointer = p; gaze.pressed = false }
                            else -> Unit
                        }
                    }
                }
            },
    ) { CompositionLocalProvider(LocalMascotGaze provides gaze) { content() } }
}

/**
 * A mascot's little brain: pure apart from its seeded [Random], driven by the frame clock ([tick], milliseconds).
 * Unit-tested: the eyes stay inside -1..1, blinks come every 4 to 7 s, two brains with different seeds differ.
 */
class MascotBrain(val kind: AgentMascot, seed: Int) {
    private val rng = Random(seed)
    private val phase = FloatArray(4) { rng.nextFloat() * 2f * PI.toFloat() }
    private val breathMs = 3_100f + rng.nextFloat() * 900f
    private val swayMs = 5_400f + rng.nextFloat() * 1_200f
    private val quirkMs = 0.85f + rng.nextFloat() * 0.3f
    private var start = -1L
    private var last = 0L
    private var ex = 0f
    private var ey = 0f
    private var vx = 0f
    private var vy = 0f
    private var tx = 0f
    private var ty = 0f
    private var nextSaccade = 0L
    private var nextBlink = 0L
    private var blinkAt = -10_000L
    private var blinkKind = BlinkKind.SINGLE
    private var tapAt = -10_000L
    private var mood = MascotMood.IDLE
    private var prevMood = MascotMood.IDLE
    private var moodAt = 0L
    private var seenDown = -1
    private var seenGlance = -1
    private var glanceUntil = 0L
    private var gx = 0f
    private var gy = 0f
    private var followUntil = 0L

    /** How long until the next blink starts (at least one frame): reduced motion sleeps that long between blinks. */
    fun msUntilNextBlink(now: Long): Long = if (start < 0) MascotFrames.FRAME_MS else (nextBlink - now).coerceAtLeast(MascotFrames.FRAME_MS)

    /** Blink every 4 to 7 s (Guest's brief), at an offset of its own. */
    internal fun blinkGap(): Long = 4_000L + rng.nextLong(3_001L)

    private fun saccadeGap(): Long = 1_500L + rng.nextLong(2_501L)

    /** A touch landed on this mascot: squish and squint. */
    fun tap(now: Long) { tapAt = now }

    /**
     * The pose at [now]. [center] is the mascot's centre in window pixels and [sizePx] its size (both only used to aim
     * the eyes at the finger or at a glance); [reduced] keeps the body still and only blinks.
     */
    fun tick(now: Long, wantedMood: MascotMood, reduced: Boolean, gaze: MascotGaze? = null, center: Offset? = null, sizePx: Float = 1f, blinkWhenReduced: Boolean = true): MascotPose {
        if (start < 0) {
            start = now; last = now
            nextBlink = now + 600L + rng.nextLong(3_000L)
            nextSaccade = now + 400L + rng.nextLong(1_500L)
            moodAt = now - 10_000L
            // A mascot first shown in a mood wears its face at once (no morph from « au repos »).
            mood = wantedMood
            prevMood = wantedMood
        }
        if (wantedMood != mood) { prevMood = mood; mood = wantedMood; moodAt = now }
        val dt = ((now - last).coerceIn(0L, 48L)) / 1000f
        last = now
        val t = (now - start).toFloat()

        // 0.2.0 blinks of three kinds: mostly single, sometimes double, now and then a slow sleepy one.
        if (now >= nextBlink) { blinkAt = now; blinkKind = blinkKindFor(rng.nextFloat()); nextBlink = now + blinkGap() }
        val b = blinkAmountOf((now - blinkAt).toFloat(), blinkKind)

        // Touches and glances from the screen.
        if (gaze != null && center != null) {
            if (gaze.downCount != seenDown) {
                if (seenDown >= 0) {
                    val d = gaze.downAt - center
                    if (abs(d.x) < sizePx * 0.6f && abs(d.y) < sizePx * 0.6f) tap(now)
                }
                seenDown = gaze.downCount
            }
            if (gaze.glanceCount != seenGlance) {
                if (seenGlance >= 0) { aim(gaze.glanceTarget - center, sizePx).let { gx = it.x; gy = it.y }; glanceUntil = now + 1_000L }
                seenGlance = gaze.glanceCount
            }
            val p = gaze.pointer
            if (p != null && gaze.pressed) followUntil = now + 700L
            if (p != null && now < followUntil) aim(p - center, sizePx).let { tx = it.x; ty = it.y }
        }
        val following = now < followUntil
        val glancing = now < glanceUntil
        if (reduced) {
            // Still, but every mood keeps its own face (design critic B1 R1 S4): eyes up and aside while it thinks, down on
            // the work while it works, wide while it waits, a squint when done, sad on an error.
            val (rx, ry) = stillEyes(mood)
            return MascotPose(
                eyeX = rx, eyeY = ry, eyeOpen = if (blinkWhenReduced) 1f - b else 1f, eyeScale = if (mood == MascotMood.NEEDS_YOU) 1.12f else 1f,
                squint = if (mood == MascotMood.DONE) 1f else 0f, sad = if (mood == MascotMood.ERROR) 1f else 0f,
            )
        }

        // Where the eyes want to be.
        when {
            following -> Unit
            glancing -> { tx = gx; ty = gy }
            mood == MascotMood.THINKING -> { tx = 0.55f + 0.12f * sin(t / 1_400f); ty = -0.6f }
            mood == MascotMood.WORKING -> { tx = 0.25f * sin(t / 900f); ty = 0.55f }
            mood == MascotMood.NEEDS_YOU -> { tx = 0f; ty = -0.05f }
            mood == MascotMood.ERROR -> { tx = 0f; ty = 0.7f }
            now >= nextSaccade -> {
                if (rng.nextFloat() < 0.3f) { tx = 0f; ty = 0f } else {
                    val a = rng.nextFloat() * 2f * PI.toFloat()
                    val r = 0.45f + rng.nextFloat() * 0.5f
                    tx = cos(a) * r; ty = sin(a) * r * 0.75f
                }
                nextSaccade = now + saccadeGap()
            }
        }
        // A quick, slightly bouncy eye spring (saccades are fast).
        val k = 520f; val c = 2f * 0.62f * sqrt(k)
        var left = dt
        while (left > 0f) {
            val h = min(left, 0.008f)
            vx += (k * (tx - ex) - c * vx) * h; vy += (k * (ty - ey) - c * vy) * h
            ex += vx * h; ey += vy * h
            left -= h
        }
        ex = ex.coerceIn(-1f, 1f); ey = ey.coerceIn(-1f, 1f)

        val tau = 2f * PI.toFloat()
        val breath = sin(tau * t / breathMs + phase[0])
        var sx = 1f + 0.022f * breath
        var sy = 1f - 0.026f * breath
        // 0.1.4 (Dot's idle loop): a 6 s float of about 1.6 % of the size and a sway of ± 0.045 rad.
        var rot = SWAY_DEG * sin(tau * t / swayMs + phase[1])
        var lift = FLOAT_SHARE * (0.5f + 0.5f * sin(tau * t / FLOAT_PERIOD_MS + phase[3]))
        var turn = 0f
        var twinkle = 0f
        val q = phase[2]
        when (kind) {
            // 0.1.4 (Grok): the cloud only floats and sways; its eyes lean aside at rest (faceSpot).
            AgentMascot.JULES -> Unit
            AgentMascot.MARINER -> rot += 4.5f * sin(tau * t / (2_300f * quirkMs) + q)
            AgentMascot.ASTRA -> twinkle = 0.5f + 0.5f * sin(tau * t / (1_700f * quirkMs) + q)
            AgentMascot.OPAL -> rot += 5.5f * sin(tau * t / (2_900f * quirkMs) + q)
            AgentMascot.STITCH -> {
                val period = 3_300f * quirkMs
                val hp = (((t + q * 500f) % period) / 460f)
                if (hp < 1f) { lift += 0.075f * sin(PI.toFloat() * hp); sy *= 1f + 0.05f * sin(PI.toFloat() * hp); sx *= 1f - 0.03f * sin(PI.toFloat() * hp) }
                else if (hp < 1.5f) { val s = sin(PI.toFloat() * (hp - 1f) * 2f); sy *= 1f - 0.06f * s; sx *= 1f + 0.05f * s }
            }
            AgentMascot.WHISK -> lift += 0.03f * (0.5f + 0.5f * sin(tau * t / (2_400f * quirkMs) + q))
        }
        var eyeOpen = 1f - b
        var eyeScale = 1f
        var squint = 0f
        var sad = 0f
        val sinceMood = (now - moodAt).toFloat()
        // 0.2.0 morph: on a change of mood the old eyes narrow, the new ones open in their place (~260 ms), so one face
        // flows into the next instead of jumping.
        val morph = morphAmount(sinceMood)
        val oldEyes = sinceMood < MORPH_HALF_MS && prevMood != mood
        val face = if (oldEyes) prevMood else mood
        eyeOpen *= 1f - morph
        when (mood) {
            MascotMood.IDLE -> Unit
            // Thinking: a slow head tilt, eyes up and aside, no bob.
            MascotMood.THINKING -> rot += 5f
            // Working: a light bob with open, friendly eyes looking down at the work (narrowed eyes read as anger).
            MascotMood.WORKING -> lift += 0.045f * abs(sin(tau * t / 640f))
            MascotMood.DONE -> {
                // 0.2.0: a squash-and-stretch hop — crouch, stretch up, land squashed, settle.
                if (!oldEyes) squint = 1f
                val (hl, hx, hy) = hopShape(sinceMood)
                lift += hl; sx *= hx; sy *= hy
            }
            MascotMood.NEEDS_YOU -> {
                // 0.1.4 (Grok): wide eyes on you and a slow pulse.
                if (!oldEyes) eyeScale = 1.12f
                val pulse = 0.025f * sin(tau * t / 1_600f)
                sx *= 1f + pulse; sy *= 1f + pulse
            }
            MascotMood.ERROR -> { if (!oldEyes) sad = 1f; sy *= 0.95f; sx *= 1.035f; rot *= 0.4f; lift = 0f }
        }
        // Leaving a face keeps its eyes until the morph's middle (« ^^ » or wide eyes do not snap away).
        if (oldEyes) when (prevMood) {
            MascotMood.DONE -> squint = 1f
            MascotMood.NEEDS_YOU -> eyeScale = 1.12f
            MascotMood.ERROR -> sad = 1f
            else -> Unit
        }
        // Tap: a squish that springs back, and a happy squint.
        val ta = (now - tapAt).toFloat()
        if (ta in 0f..1_100f) {
            val s = 0.13f * exp(-ta / 190f) * cos(tau * ta / 320f)
            sx *= 1f + s; sy *= 1f - s
            // 0.2.0: and a little bounce once the squish lets go.
            if (ta in 120f..520f) lift += 0.06f * sin(PI.toFloat() * (ta - 120f) / 400f)
            squint = max(squint, if (ta < 650f) 1f else 1f - (ta - 650f) / 450f)
        }
        return MascotPose(
            sx = sx, sy = sy, rot = rot, lift = lift, shapeTurn = turn, twinkle = twinkle,
            eyeX = ex, eyeY = ey, eyeOpen = eyeOpen.coerceIn(0f, 1f), eyeScale = eyeScale, squint = squint.coerceIn(0f, 1f), sad = sad,
            shadow = (1f - lift * 3.2f).coerceIn(0.55f, 1f),
            eyesMood = if (oldEyes) face else null,
        )
    }

    /** Where the eyes rest per mood under reduced motion (no movement, still six different faces). */
    internal fun stillEyes(mood: MascotMood): Pair<Float, Float> = when (mood) {
        MascotMood.THINKING -> 0.55f to -0.6f
        MascotMood.WORKING -> 0f to 0.55f
        MascotMood.ERROR -> 0f to 0.7f
        else -> 0f to 0f
    }

    private fun aim(d: Offset, sizePx: Float): Offset {
        val n = max(1f, hypot(d.x, d.y))
        val reach = (n / (sizePx * 1.2f)).coerceIn(0f, 1f)
        return Offset(d.x / n * reach, d.y / n * reach * 0.8f)
    }

    /** 0.2.0: the three blinks. */
    enum class BlinkKind { SINGLE, DOUBLE, SLOW }

    companion object {
        /** 0.2.0 morph between two faces: the old eyes close over [MORPH_HALF_MS], the new open over the same. */
        const val MORPH_HALF_MS = 130f
        /** 0.2.0 done hop: crouch, flight, landing and settle, in all [HOP_MS]. */
        const val HOP_MS = 900f

        /** 65 % single, 22 % double, 13 % slow, from one uniform draw [r] in 0..1. */
        fun blinkKindFor(r: Float): BlinkKind = when {
            r < 0.65f -> BlinkKind.SINGLE
            r < 0.87f -> BlinkKind.DOUBLE
            else -> BlinkKind.SLOW
        }

        /** 0 = open, 1 = closed for a blink of [kind]: a slow blink shuts in 160 ms, stays shut 120 ms, opens in 260 ms. */
        fun blinkAmountOf(sinceMs: Float, kind: BlinkKind): Float = when (kind) {
            BlinkKind.SINGLE -> blinkAmount(sinceMs, false)
            BlinkKind.DOUBLE -> blinkAmount(sinceMs, true)
            BlinkKind.SLOW -> when {
                sinceMs < 0f -> 0f
                sinceMs < 160f -> sinceMs / 160f
                sinceMs < 280f -> 1f
                sinceMs < 540f -> 1f - (sinceMs - 280f) / 260f
                else -> 0f
            }
        }

        /** How shut the eyes are during a morph (0 open .. 0.85), a tent over 2 × [MORPH_HALF_MS]. */
        fun morphAmount(sinceMoodMs: Float): Float = when {
            sinceMoodMs < 0f || sinceMoodMs >= 2f * MORPH_HALF_MS -> 0f
            sinceMoodMs < MORPH_HALF_MS -> 0.85f * sinceMoodMs / MORPH_HALF_MS
            else -> 0.85f * (1f - (sinceMoodMs - MORPH_HALF_MS) / MORPH_HALF_MS)
        }

        /**
         * The done hop at [ms]: (lift in S, sx, sy). 0–120 ms crouch (squash 0.88 / 1.08), 120–520 ms flight up to 0.16 S
         * stretched (1.1 / 0.94 at take-off, round at the top), 520–660 ms landing squash, then a settle to rest by [HOP_MS].
         */
        fun hopShape(ms: Float): Triple<Float, Float, Float> {
            val pi = PI.toFloat()
            return when {
                ms < 0f || ms >= HOP_MS -> Triple(0f, 1f, 1f)
                ms < 120f -> { val k = sin(pi / 2f * ms / 120f); Triple(0f, 1f + 0.08f * k, 1f - 0.12f * k) }
                ms < 520f -> {
                    val f = (ms - 120f) / 400f
                    val st = cos(pi * f) // +1 take-off, 0 top, -1 coming down
                    val k = abs(st)
                    Triple(0.16f * sin(pi * f), 1f - 0.06f * k, 1f + 0.10f * k)
                }
                ms < 660f -> { val k = sin(pi * (ms - 520f) / 140f); Triple(0f, 1f + 0.07f * k, 1f - 0.10f * k) }
                else -> { val f = (ms - 660f) / (HOP_MS - 660f); val k = 0.03f * sin(pi * f) * (1f - f); Triple(0f, 1f - k, 1f + k) }
            }
        }

        /** Dot's idle loop: the float's period, its height as a share of the size, and the sway (0.045 rad). */
        const val FLOAT_PERIOD_MS = 6_000f
        const val FLOAT_SHARE = 0.016f
        const val SWAY_DEG = 2.578f

        /** 0 = open, 1 = closed: shut in 70 ms, open in 110 ms; a double blink repeats it 230 ms later. */
        fun blinkAmount(sinceMs: Float, double: Boolean): Float {
            fun one(x: Float) = when {
                x < 0f -> 0f
                x < 70f -> x / 70f
                x < 180f -> 1f - (x - 70f) / 110f
                else -> 0f
            }
            return if (double) max(one(sinceMs), one(sinceMs - 230f)) else one(sinceMs)
        }
    }
}

/**
 * A mascot, [size] from 24 dp (lists) to 96 dp (detail, creator). [mood] drives the eyes and the body; [animate] false
 * draws the rest pose (galleries of many). Touch and glances come from the nearest [MascotGazeHost].
 */
@Composable
fun Mascot(
    kind: AgentMascot,
    size: Dp,
    modifier: Modifier = Modifier,
    mood: MascotMood = MascotMood.IDLE,
    animate: Boolean = true,
    seed: Int? = null,
    contentDescription: String? = null,
    outfit: com.jarves.mh.outlaw.agents.AgentOutfit = com.jarves.mh.outlaw.agents.AgentOutfit(),
    /** False for an agent's avatar: under reduced motion it never blinks, like the flat avatar ([com.jarves.mh.ui.agents.AgentMotion.blinks]). */
    blinkWhenReduced: Boolean = true,
    /**
     * 0.2.0 ST7 (Stitch): Rétro-ingénierie's soft graphite diamond, drawn by this same live mascot — it floats, leans and
     * blinks like the others ([kind] only lends its motion). Null: [kind]'s own shape and colour.
     */
    retroColor: Color? = null,
) {
    val reduced = LocalReducedMotion.current
    val dark = OutlawTheme.colors.isDark
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    val gaze = LocalMascotGaze.current
    val brain = remember(kind, seed) { MascotBrain(kind, seed ?: Random.nextInt()) }
    var pose by remember { mutableStateOf(MascotPose.REST) }
    val center = remember { arrayOfNulls<Offset>(1) }
    val sizePx = remember { FloatArray(1) }
    val currentMood = rememberUpdated(mood)
    // 0.2.0: no frame clock while the mascot is off the screen (scrolled out, clipped away, under another page).
    val onScreen = remember { mutableStateOf(true) }
    LaunchedEffect(brain, reduced, animate, blinkWhenReduced) {
        if (!animate) { pose = MascotPose.REST; return@LaunchedEffect }
        if (reduced && !blinkWhenReduced) {
            // Reduced motion and no blink: one still pose per mood, and no frame clock at all in between.
            androidx.compose.runtime.snapshotFlow { currentMood.value }.collect { m ->
                val now = withFrameMillis { it }
                pose = brain.tick(now, m, reduced = true, blinkWhenReduced = false)
            }
            return@LaunchedEffect
        }
        // 0.1.4 (Dot): about 30 poses a second, whatever the screen's refresh rate.
        var drawnAt = -1L
        var frameAt = 0L
        while (true) {
            if (!onScreen.value) androidx.compose.runtime.snapshotFlow { onScreen.value }.first { it }
            androidx.compose.animation.core.withInfiniteAnimationFrameMillis { now ->
                frameAt = now
                if (MascotFrames.due(drawnAt, now)) {
                    drawnAt = now
                    pose = brain.tick(now, currentMood.value, reduced, gaze, center[0], sizePx[0], blinkWhenReduced)
                }
            }
            // Reduced motion: nothing moves between blinks, so no frame clock at all until the next one is due (0.2.0,
            // 0.1.4 leftover: the clock used to tick every frame in between). A plain delay is not a frame request, so a
            // Compose test still goes idle.
            if (reduced && pose.eyeOpen >= 1f) kotlinx.coroutines.delay(brain.msUntilNextBlink(frameAt))
        }
    }
    val moodLabel = androidx.compose.ui.res.stringResource(moodLabelRes(mood))
    val a11y = if (contentDescription != null) {
        Modifier.semantics { this.contentDescription = contentDescription; stateDescription = moodLabel }
    } else Modifier.clearAndSetSemantics { }
    // Review 0.1.4 R1: the flat outline is built once per size and theme (drawWithCache); a frame only reads the pose.
    Spacer(
        modifier
            .size(size)
            .onGloballyPositioned { c ->
                val visible = !c.boundsInWindow().isEmpty
                if (visible != onScreen.value) onScreen.value = visible
                if (gaze != null) { val p = c.positionInWindow(); center[0] = Offset(p.x + c.size.width / 2f, p.y + c.size.height / 2f); sizePx[0] = c.size.width.toFloat() }
            }
            .testTag(MASCOT_TAG)
            .then(a11y)
            .drawWithCache {
                val cache = mascotCache(kind, this.size.width, this.size.height, density, dark, rtl, retroColor)
                onDrawBehind { drawMascotWith(cache, pose, outfit, mood) }
            },
    )
}

/** A mascot frozen at [pose] (review sheets, the preview video's frames). */
@Composable
fun StaticMascot(kind: AgentMascot, pose: MascotPose, size: Dp, modifier: Modifier = Modifier, mood: MascotMood = MascotMood.IDLE) {
    val dark = OutlawTheme.colors.isDark
    Canvas(modifier.size(size).clearAndSetSemantics { }) { drawMascot(kind, pose, dark, mood = mood) }
}

@Composable
private fun <T> rememberUpdated(value: T): androidx.compose.runtime.State<T> =
    androidx.compose.runtime.rememberUpdatedState(value)

const val MASCOT_TAG = "v2b2-mascot"

/** The six side by side with their names: the « Mascottes » review sheet and the creator's picker use the same art. */
@Composable
fun MascotsSheet(size: Dp = 96.dp, modifier: Modifier = Modifier, animate: Boolean = false) {
    val c = OutlawTheme.colors
    Column(modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        AgentMascot.entries.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                row.forEach { m ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(size + 8.dp)) {
                        Mascot(m, size, animate = animate, seed = m.ordinal)
                        Spacer(Modifier.height(6.dp))
                        Text(m.displayName, style = IosType.headline, color = c.textPrimary, textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------------------------------------------------------
// Drawing
// ------------------------------------------------------------------------------------------------------------------


/** The body outline of [kind] (its Grok shape) in a square of side [s] centred on ([cx], [cy]). [turnDeg]/[twinkle] are unused since 0.1.4 (flat, drawn once per size). */
@Suppress("UNUSED_PARAMETER")
fun mascotBodyPath(kind: AgentMascot, s: Float, cx: Float, cy: Float, turnDeg: Float = 0f, twinkle: Float = 0f): Path {
    fun p(x: Float, y: Float) = Offset(cx + x * s, cy + y * s)
    return when (kind.silhouette()) {
        // Grok's soft blob: one smooth lopsided bean, no corner and no lobe (root: the cloud belongs to the face editor).
        MascotSilhouette.BLOB -> Path().apply {
            for (i in 0..BLOB_SAMPLES) {
                val t = i / BLOB_SAMPLES.toFloat() * 2f * PI.toFloat()
                val r = s * 0.355f * (1f + 0.09f * cos(2f * (t - 0.5f)) + 0.05f * cos(3f * t + 1f))
                val x = cx + r * cos(t); val y = cy + r * sin(t)
                if (i == 0) moveTo(x, y) else lineTo(x, y)
            }
            close()
        }
        // A little house standing straight (Grok's red house; gauntlet R1: askew read as a bug in list rows).
        MascotSilhouette.HOUSE -> roundedCornersPath(listOf(p(-0.365f, -0.10f), p(0f, -0.385f), p(0.365f, -0.10f), p(0.365f, 0.335f), p(-0.365f, 0.335f)), s * 0.11f)
        // A true pill, round ends (gauntlet R2), sized to the family's area.
        MascotSilhouette.STADIUM -> Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(Rect(cx - s * 0.41f, cy - s * 0.28f, cx + s * 0.41f, cy + s * 0.28f), androidx.compose.ui.geometry.CornerRadius(s * 0.28f))) }
        // Six round petals around a round heart (Grok's orange flower).
        MascotSilhouette.FLOWER -> circlesPath(
            listOf(Triple(cx, cy, s * 0.235f)) + List(6) { i ->
                val a = -PI.toFloat() / 2f + i * PI.toFloat() / 3f
                Triple(cx + cos(a) * s * 0.245f, cy + sin(a) * s * 0.245f, s * 0.152f)
            },
        )
        // A dome: a round top on a flat base with soft corners (a shape the face editor does not offer).
        MascotSilhouette.DOME -> Path().apply {
            val r = s * 0.33f; val top = cy - s * 0.03f; val bottom = cy + s * 0.31f; val k = s * 0.09f
            moveTo(cx - r, top)
            arcTo(Rect(cx - r, top - r, cx + r, top + r), 180f, 180f, false)
            lineTo(cx + r, bottom - k)
            quadraticTo(cx + r, bottom, cx + r - k, bottom)
            lineTo(cx - r + k, bottom)
            quadraticTo(cx - r, bottom, cx - r, bottom - k)
            close()
        }
        MascotSilhouette.HEXAGON -> roundedCornersPath(List(6) { i -> val a = -PI.toFloat() / 2f + i * PI.toFloat() / 3f; p(cos(a) * 0.41f, sin(a) * 0.41f) }, s * 0.127f)
    }
}

private const val BLOB_SAMPLES = 120

/**
 * The body's real box (half-width, top, bottom as shares of the side): a path's bounds include its curve control points,
 * which would lift a hat off a rounded corner.
 */
internal fun mascotBox(kind: AgentMascot, s: Float, cx: Float, cy: Float): Rect {
    val (half, top, bottom) = mascotShares(kind)
    return Rect(cx - s * half, cy - s * top, cx + s * half, cy + s * bottom)
}

/** Half-width, head top and body bottom of each silhouette, as shares of the side (also where an outfit's hat sits). */
internal fun mascotShares(kind: AgentMascot): Triple<Float, Float, Float> = when (kind.silhouette()) {
    MascotSilhouette.BLOB -> Triple(0.38f, 0.338f, 0.353f)
    MascotSilhouette.HOUSE -> Triple(0.365f, 0.351f, 0.335f)
    MascotSilhouette.STADIUM -> Triple(0.41f, 0.28f, 0.28f)
    MascotSilhouette.FLOWER -> Triple(0.36f, 0.397f, 0.397f)
    MascotSilhouette.DOME -> Triple(0.33f, 0.36f, 0.31f)
    MascotSilhouette.HEXAGON -> Triple(0.355f, 0.378f, 0.378f)
}

/**
 * Where the eyes sit (offset from the body centre, shares of the side) and how big they are on that shape. Grok centres
 * the face on the house, the pill, the square and the hexagon and moves it clearly on the cloud (gauntlet R3: small
 * offsets read as a centring bug); the eyes are wider on the house and the square and taller, set higher, on the pill.
 */
internal data class FaceSpot(val x: Float, val y: Float, val eyeW: Float = 1f, val eyeH: Float = 1f, val gapK: Float = 1f)

// Gauntlet R4 (measured on Grok's own): big eyes set close on the house, the pill and the dome; small eyes set wide
// and low on the hexagon; the blob looks a little aside.
internal fun faceSpot(kind: AgentMascot): FaceSpot = when (kind) {
    AgentMascot.JULES -> FaceSpot(-0.06f, 0.04f)
    AgentMascot.MARINER -> FaceSpot(0f, 0.07f, eyeW = 1.2f, eyeH = 1.35f, gapK = 0.88f)
    AgentMascot.ASTRA -> FaceSpot(0f, -0.02f, eyeW = 1.1f, eyeH = 1.35f, gapK = 0.85f)
    AgentMascot.OPAL -> FaceSpot(0f, 0f)
    AgentMascot.STITCH -> FaceSpot(0f, 0.06f, eyeW = 1.15f, eyeH = 1.2f, gapK = 0.88f)
    AgentMascot.WHISK -> FaceSpot(0f, 0.07f, eyeW = 0.9f, eyeH = 0.9f, gapK = 1.15f)
}




/**
 * What a mascot needs that depends only on its kind, its size and the theme (review 0.1.4 R1: nothing of it is rebuilt
 * per frame): its flat figure — outline, colour, where the eyes sit. The animated [Mascot] keeps one in drawWithCache.
 */
class MascotCache internal constructor(val kind: AgentMascot, val figure: FlatFigure, internal val bottom: Float, internal val rtl: Boolean, internal val retro: Boolean = false)

/**
 * 0.2.0 ST7: the cache of Rétro-ingénierie's diamond (the same figure [drawClayFigure] draws still: [retroDiamondPath],
 * its eyes at [RETRO_FACE], the hue's flat base) for the live [Mascot]; [kind] only lends the motion.
 */
fun retroMascotCache(kind: AgentMascot, base: Color, width: Float, height: Float, dark: Boolean, rtl: Boolean = false): MascotCache {
    val s = min(width, height)
    val ox = (width - s) / 2f
    val oy = (height - s) / 2f
    val cx = ox + s / 2f
    val cy = oy + s * 0.48f
    val outline = retroDiamondPath(s, cx, cy)
    val color = if (dark) lerp(base, Color.White, 0.08f) else base
    val figure = FlatFigure(outline, color, s, cx, cy, Offset(cx + RETRO_FACE.x * s, cy + RETRO_FACE.y * s), RETRO_FACE.eyeW, RETRO_FACE.eyeH, RETRO_FACE.gapK)
    return MascotCache(kind, figure, outline.getBounds().bottom, rtl, retro = true)
}

fun mascotCache(kind: AgentMascot, width: Float, height: Float, density: Float, dark: Boolean, rtl: Boolean = false, retroColor: Color? = null): MascotCache {
    // 0.2.0 ST7: Rétro-ingénierie's diamond, built once per size like any mascot ([retroMascotCache]).
    if (retroColor != null) return retroMascotCache(kind, retroColor, width, height, dark, rtl)
    val s = min(width, height)
    val ox = (width - s) / 2f
    val oy = (height - s) / 2f
    val cx = ox + s / 2f
    val cy = oy + s * 0.48f
    val spot = faceSpot(kind)
    val figure = FlatFigure(mascotBodyPath(kind, s, cx, cy), kind.flatColor(dark), s, cx, cy, Offset(cx + spot.x * s * (if (s / density <= 44f) 0.5f else 1f), cy + spot.y * s), spot.eyeW, spot.eyeH, spot.gapK)
    return MascotCache(kind, figure, mascotBox(kind, s, cx, cy).bottom, rtl)
}

/**
 * Draws [kind] in this scope's square at [pose] (0.1.4, Grok Bot): one flat shape in its colour and two cream pill
 * eyes; [mood] shows in the eyes (pills, looking aside, « ^^ », wide, half shut) and the pose in the motion. The outfit
 * the person chose is drawn over it.
 */
@Suppress("UNUSED_PARAMETER")
fun DrawScope.drawMascot(
    kind: AgentMascot,
    pose: MascotPose,
    dark: Boolean,
    outfit: com.jarves.mh.outlaw.agents.AgentOutfit = com.jarves.mh.outlaw.agents.AgentOutfit(),
    mood: MascotMood = MascotMood.IDLE,
    glow: Float = 1f,
    rtl: Boolean = false,
) = drawMascotWith(mascotCache(kind, size.width, size.height, density, dark, rtl), pose, outfit, mood)

/** [drawMascot] from a [MascotCache] built for this scope's size. */
fun DrawScope.drawMascotWith(
    cache: MascotCache,
    pose: MascotPose,
    outfit: com.jarves.mh.outlaw.agents.AgentOutfit = com.jarves.mh.outlaw.agents.AgentOutfit(),
    mood: MascotMood = MascotMood.IDLE,
) {
    // 2.2: a hat or an antenna rises above the head, so the dressed figure is drawn smaller about its feet.
    val k = outfitScale(outfit)
    if (k != 1f) {
        scale(k, k, pivot = Offset(cache.figure.cx, cache.bottom)) { drawMascotPosed(cache, pose, outfit, mood) }
    } else drawMascotPosed(cache, pose, outfit, mood)
}

private fun DrawScope.drawMascotPosed(cache: MascotCache, pose: MascotPose, outfit: com.jarves.mh.outlaw.agents.AgentOutfit, mood: MascotMood) {
    val fig = cache.figure
    val eyes = when {
        pose.squint > 0.5f -> MascotEyes.ARCHES
        pose.sad > 0f -> MascotEyes.HALF
        // 0.2.0: during a morph the leaving face's eyes, until its middle.
        else -> (pose.eyesMood ?: mood).eyes()
    }
    // The lean mirrors with the gaze in Arabic (review 0.1.4).
    val rot = if (cache.rtl) -pose.rot else pose.rot
    translate(top = -pose.lift * fig.s) {
        rotate(rot, pivot = Offset(fig.cx, cache.bottom)) {
            scale(pose.sx, pose.sy, pivot = Offset(fig.cx, cache.bottom)) {
                drawFlatFigure(fig, eyes, pose, cache.rtl)
                if (FlatKit.drawsOutfit(outfit)) {
                    if (cache.retro) drawOutfit(outfit, null, com.jarves.mh.outlaw.agents.AgentShape.CIRCLE, fig.s, fig.cx, fig.cy)
                    else drawOutfit(outfit, cache.kind, null, fig.s, fig.cx, fig.cy)
                }
            }
        }
    }
}

/** What TalkBack says a mascot is doing (« au travail », « t’attend »…), in the person's language. */
fun moodLabelRes(mood: MascotMood): Int = when (mood) {
    MascotMood.IDLE -> com.jarves.mh.R.string.o14m_mood_idle
    MascotMood.THINKING -> com.jarves.mh.R.string.o14m_mood_thinking
    MascotMood.WORKING -> com.jarves.mh.R.string.o14m_mood_working
    MascotMood.DONE -> com.jarves.mh.R.string.o14m_mood_done
    MascotMood.NEEDS_YOU -> com.jarves.mh.R.string.o14m_mood_needs_you
    MascotMood.ERROR -> com.jarves.mh.R.string.o14m_mood_error
}

/** For callers that blend two palettes (the creator's fallback swatch). */
internal fun MascotPalette.mid(): Color = lerp(light, deep, 0.5f)
