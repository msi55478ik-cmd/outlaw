package com.jarves.mh.ui.haptics

import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalView

/**
 * ADR 0006 haptics: one façade, semantic events only. Screens never call `View.performHapticFeedback`,
 * `LocalHapticFeedback` or `Vibrator` themselves; they call `LocalHaptics.current.perform(event)`.
 *
 * Rules (tested with a fake clock in HapticsTest):
 *  - ≥ [RATE_LIMIT_MS] between two haptics (≤ 1 per user action);
 *  - silent while the agent streams or a list scrolls ([HapticGate]); a tap the person makes during
 *    streaming (e.g. Stop) passes with `explicitTap = true`, the scroll gate and the rate limit still apply;
 *  - API-33 constants (GLASS_MOTION_APPLE §5) with fallbacks to minSdk 28;
 *  - `View.performHapticFeedback` respects the system « Vibration au toucher » setting.
 */
enum class HapticEvent {
    /** Approve, « Vérifié » stamp. */
    Confirm,
    /** Refuse, error wiggle. */
    Reject,
    /** A detent crossed (rubber-band, effort thumb, model swap, rail scrub). */
    Tick,
    /** Open a menu / picker, Stop. */
    Select,
    /** The approval card lifts (« the agent needs you »). */
    Threshold,
    LongPress,
    /** Confirm, then Select [HEAVY_SECOND_MS] later (one event, one rate-limit slot). */
    Heavy,
    /** Send. */
    KeyTap,
}

/** Performs a platform haptic constant; false when the platform refused it. */
fun interface HapticPerformer {
    fun perform(constant: Int): Boolean
}

/** Runs [block] after [delayMs] (Heavy's second pulse). */
fun interface HapticScheduler {
    fun schedule(delayMs: Long, block: () -> Unit)
}

/** Ambient-motion gate: screens flip these while the agent streams or a list scrolls. */
class HapticGate {
    @Volatile var streaming: Boolean = false
    @Volatile var scrolling: Boolean = false
}

/** Why a haptic did or did not play (tests, Journal). */
enum class HapticOutcome { PLAYED, RATE_LIMITED, STREAMING, SCROLLING, REFUSED }

interface Haptics {
    val gate: HapticGate
    fun perform(event: HapticEvent, explicitTap: Boolean = false): HapticOutcome
}

/** API-33 haptic map (GLASS_MOTION_APPLE §5) with fallbacks to API 28. */
object HapticMap {
    /** Every API-30 constant below is behind an explicit `sdk >= 30` check (lint cannot see through the parameter). */
    @android.annotation.SuppressLint("InlinedApi")
    fun constantFor(event: HapticEvent, sdk: Int): Int = when (event) {
        HapticEvent.Confirm, HapticEvent.Heavy ->
            if (sdk >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY
        HapticEvent.Reject -> if (sdk >= 30) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS
        HapticEvent.Tick -> HapticFeedbackConstants.CLOCK_TICK
        HapticEvent.Select -> HapticFeedbackConstants.CONTEXT_CLICK
        HapticEvent.Threshold -> if (sdk >= 30) HapticFeedbackConstants.GESTURE_START else HapticFeedbackConstants.CLOCK_TICK
        HapticEvent.LongPress -> HapticFeedbackConstants.LONG_PRESS
        HapticEvent.KeyTap -> HapticFeedbackConstants.KEYBOARD_TAP
    }
}

class OutlawHaptics(
    private val performer: HapticPerformer,
    private val clockMs: () -> Long = { SystemClock.uptimeMillis() },
    private val scheduler: HapticScheduler = HapticScheduler { delayMs, block -> Handler(Looper.getMainLooper()).postDelayed(block, delayMs) },
    private val sdk: Int = Build.VERSION.SDK_INT,
    override val gate: HapticGate = HapticGate(),
) : Haptics {
    private var lastPlayedAt: Long = Long.MIN_VALUE / 2

    override fun perform(event: HapticEvent, explicitTap: Boolean): HapticOutcome {
        if (gate.scrolling) return HapticOutcome.SCROLLING
        if (gate.streaming && !explicitTap) return HapticOutcome.STREAMING
        val now = clockMs()
        if (now - lastPlayedAt < RATE_LIMIT_MS) return HapticOutcome.RATE_LIMITED
        if (!performer.perform(HapticMap.constantFor(event, sdk))) return HapticOutcome.REFUSED
        lastPlayedAt = now
        if (event == HapticEvent.Heavy) {
            // The gate is re-checked: scrolling (or, for a non-tap Heavy, streaming) may have started within the 60 ms.
            scheduler.schedule(HEAVY_SECOND_MS) {
                if (!gate.scrolling && (explicitTap || !gate.streaming)) performer.perform(HapticMap.constantFor(HapticEvent.Select, sdk))
            }
        }
        return HapticOutcome.PLAYED
    }

    companion object {
        const val RATE_LIMIT_MS: Long = 80
        const val HEAVY_SECOND_MS: Long = 60
    }
}

/** No haptics (previews, screenshot tests). */
object NoHaptics : Haptics {
    override val gate: HapticGate = HapticGate()
    override fun perform(event: HapticEvent, explicitTap: Boolean): HapticOutcome = HapticOutcome.REFUSED
}

val LocalHaptics = staticCompositionLocalOf<Haptics> { NoHaptics }

/** The real façade on [View.performHapticFeedback] of the current view (respects « Vibration au toucher »). */
@Composable
fun rememberViewHaptics(gate: HapticGate = remember { HapticGate() }): Haptics {
    val view: View = LocalView.current
    return remember(view, gate) { OutlawHaptics(performer = { view.performHapticFeedback(it) }, gate = gate) }
}
