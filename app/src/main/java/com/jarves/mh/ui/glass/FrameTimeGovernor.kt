package com.jarves.mh.ui.glass

import com.jarves.mh.ui.theme.GlassTier
import com.jarves.mh.ui.theme.OutlawGlass

/**
 * The ONE downgrade rule (ADR 0005, DESIGN_DOC §7): while a glass surface is visible, frame times are cut into
 * consecutive [windowMs] windows; **p90 > [budgetMs] in [windows] consecutive windows → drop one tier for the
 * session**. Downgrade only, never upgrade within a session. A window with no glass-visible frame (or a
 * gap longer than a window) breaks the streak. A window with fewer than [MIN_FRAMES_PER_WINDOW] frames (an idle
 * screen: Compose only draws on change, so one slow first frame of a screen opening would dominate its p90)
 * counts as non-breaching and never fires, unless its frames add up to half the window or more (severe jank). Fed by FrameMetrics on device ([FrameTimeSource]), by a fake clock
 * in tests.
 */
class FrameTimeGovernor(
    val budgetMs: Float = OutlawGlass.FRAME_BUDGET_MS,
    val windowMs: Long = OutlawGlass.DOWNGRADE_WINDOW_MS.toLong(),
    val windows: Int = OutlawGlass.DOWNGRADE_WINDOWS,
) {
    private var windowStart: Long = -1
    private val samples = ArrayList<Float>(256)
    private var streak = 0

    /** Breaching windows in a row so far. */
    val consecutiveBreaches: Int get() = streak

    /** p90 of the last closed window (NaN before the first). */
    var lastWindowP90: Float = Float.NaN
        private set

    /**
     * One frame that ended at [timestampMs] and took [durationMs]. Frames while no glass is visible are ignored.
     * Returns true when this frame closed the window that completes the rule (the caller drops one tier).
     */
    fun onFrame(timestampMs: Long, durationMs: Float, glassVisible: Boolean): Boolean {
        if (!glassVisible) return false
        if (windowStart < 0) windowStart = timestampMs
        var fired = false
        if (timestampMs >= windowStart + windowMs) {
            val skipped = (timestampMs - windowStart) / windowMs - 1
            fired = closeWindow()
            if (skipped > 0) streak = 0 // a whole window went by without a glass frame
            windowStart += (skipped + 1) * windowMs
        }
        samples += durationMs
        return fired
    }

    private fun closeWindow(): Boolean {
        if (samples.isEmpty()) { streak = 0; return false }
        val p90 = percentile(samples, 90)
        lastWindowP90 = p90
        // Judged when dense enough, or when the frames themselves fill half the window (sustained severe jank:
        // 100+ ms frames give fewer than 30 per window and must still count).
        // INT1 (REVIEW_M3 nit 2): so one freeze >= windowMs/2 (GC/IO stall) alone makes a window judged; two in a row drop a tier, by design.
        val judged = samples.size >= MIN_FRAMES_PER_WINDOW || samples.sum() >= windowMs / 2f
        samples.clear()
        streak = if (judged && p90 > budgetMs) streak + 1 else 0
        if (streak >= windows) { streak = 0; return true }
        return false
    }

    fun reset() { windowStart = -1; samples.clear(); streak = 0; lastWindowP90 = Float.NaN }

    companion object {
        /** Below this many glass-visible frames a window is too sparse to judge (local rule, not a token). */
        const val MIN_FRAMES_PER_WINDOW = 30
    }
}

/** The session's tier floor: starts empty, only ever moves to a cheaper tier. */
class GlassSessionCap {
    var cap: GlassTier? = null
        private set
    val downgrades = mutableListOf<GlassTier>()

    /** Drops one tier below [current] (the tier on screen when the rule fired); returns the new floor. */
    fun downgradeFrom(current: GlassTier): GlassTier {
        val next = current.downgraded()
        val floor = cap
        if (floor == null || next.ordinal > floor.ordinal) { cap = next; downgrades += next }
        return cap ?: next
    }
}

/** Frame durations from the platform (FrameMetrics TOTAL_DURATION on device; fake in tests). */
fun interface FrameTimeSource {
    /** Starts delivering (timestampMs, durationMs); returns a stop handle. */
    fun start(onFrame: (timestampMs: Long, durationMs: Float) -> Unit): AutoCloseable
}
