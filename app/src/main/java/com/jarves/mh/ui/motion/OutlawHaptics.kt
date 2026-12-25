package com.jarves.mh.ui.motion

import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType

/**
 * beta2 haptics (Guest 2026-10-24), through Compose's [HapticFeedback] (View.performHapticFeedback underneath, so the
 * system « vibration au toucher » setting decides): a light tick per streaming step, on diff open and on an « @ » pick;
 * a confirm on send, on « Autoriser », on « Défaire » and when a build reaches 100 %.
 */
object OutlawHaptics {
    val TICK: HapticFeedbackType = HapticFeedbackType.TextHandleMove
    val CONFIRM: HapticFeedbackType = HapticFeedbackType.LongPress

    fun tick(h: HapticFeedback) = runCatching { h.performHapticFeedback(TICK) }.let { }
    fun confirm(h: HapticFeedback) = runCatching { h.performHapticFeedback(CONFIRM) }.let { }

    /** The build card confirms once when a build it saw running reaches 100 % (READY) and did not fail. */
    fun buildReachedFull(sawRunning: Boolean, ready: Boolean, failed: Boolean): Boolean = sawRunning && ready && !failed
}

/** 2.0: the per-stream-step tick — only while a turn runs, only when the step count grows (a restored list is silent). */
object StreamStepHaptics {
    fun shouldTick(running: Boolean, before: Int, now: Int): Boolean = running && now > before
}
