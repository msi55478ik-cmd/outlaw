package com.jarves.mh.ui.agents

import com.jarves.mh.outlaw.agents.FaceExpression
import kotlin.random.Random

/**
 * 2.2 B1 animations (Guest 2026-10-26 11:11Z « N’oublie pas les animations »; VIDEO_UX_NOTES §11 rule 9). Compose-only,
 * cheap on the itel, and every one is static (or instant) under reduced motion. The decisions are pure and unit-tested
 * here; the composables read them.
 */
object AgentMotion {
    /** What the agent is doing, as its face and mascot show it. */
    enum class State { IDLE, THINKING, WORKING, WAITING, DONE, ERROR }

    /** The header mascot's idle float while it works: 2 dp up and down over 2.4 s (rule 9). */
    const val FLOAT_DP = 2f
    const val FLOAT_PERIOD_MS = 2_400

    /** The status line under the mascot: crossfade + slight slide when its text changes. */
    const val STATUS_MS = 150

    /** A new bubble: fades in while rising 8 dp. */
    const val ENTER_MS = 180
    const val RISE_DP = 8f

    /** The little hop when a task finishes. */
    const val HOP_DP = 6f
    const val HOP_MS = 360

    /** A face's expression change crossfades this long; « fini » shows this long before going back to rest. */
    const val EXPRESSION_MS = 200
    const val DONE_HOLD_MS = 1_600L

    /** An action card collapses into its one frozen line in this long. */
    const val CARD_MS = 200

    /** The « T’attend » dot pulses once, this long. */
    const val PULSE_MS = 900

    fun floats(state: State, reduced: Boolean): Boolean = !reduced && (state == State.WORKING || state == State.THINKING)

    fun statusMs(reduced: Boolean): Int = if (reduced) 0 else STATUS_MS

    fun enterMs(reduced: Boolean): Int = if (reduced) 0 else ENTER_MS

    fun riseDp(reduced: Boolean): Float = if (reduced) 0f else RISE_DP

    fun expressionMs(reduced: Boolean): Int = if (reduced) 0 else EXPRESSION_MS

    fun cardMs(reduced: Boolean): Int = if (reduced) 0 else CARD_MS

    /** A hop only when work just ended well (working or thinking → done), never under reduced motion. */
    fun hops(previous: State?, now: State, reduced: Boolean): Boolean =
        !reduced && now == State.DONE && (previous == State.WORKING || previous == State.THINKING)

    /** The flat avatar blinks every 4 to 6 s (Guest), at an offset of its own; never under reduced motion. */
    fun blinkGapMs(random: Random): Long = 4_000L + random.nextLong(2_001L)

    fun blinks(reduced: Boolean): Boolean = !reduced

    /** 0 = open, 1 = closed: shut in 70 ms, open again in 110 ms (as the mascots blink). */
    fun blinkClosed(sinceMs: Long): Float = when {
        sinceMs < 0L -> 0f
        sinceMs < 70L -> sinceMs / 70f
        sinceMs < 180L -> 1f - (sinceMs - 70L) / 110f
        else -> 0f
    }

    /** The face each state wears; at rest the face the person chose. */
    fun expressionFor(state: State, base: FaceExpression): FaceExpression =
        if (state == State.IDLE) base else stateFaces(base).getValue(state)

    /**
     * Design critic B1 R1 S4: six states, six DIFFERENT faces for every agent, and a friendly one while it works (level
     * brows, never the V-brows that read as anger). Each state takes the first of its faces that is neither the agent's
     * own resting face nor one already taken, so an agent whose chosen face is « content » still shows « fini » as a wink.
     */
    fun stateFaces(base: FaceExpression): Map<State, FaceExpression> {
        val taken = mutableSetOf(base)
        return STATE_FACE_CHOICES.mapValues { (_, choices) -> choices.first { it !in taken }.also { taken += it } }
    }

    private val STATE_FACE_CHOICES: Map<State, List<FaceExpression>> = linkedMapOf(
        State.WORKING to listOf(FaceExpression.FOCUSED, FaceExpression.CALM, FaceExpression.SKEPTICAL),
        State.THINKING to listOf(FaceExpression.SKEPTICAL, FaceExpression.CALM, FaceExpression.SLEEPY),
        State.WAITING to listOf(FaceExpression.SURPRISED, FaceExpression.WINK, FaceExpression.CALM),
        State.DONE to listOf(FaceExpression.HAPPY, FaceExpression.WINK, FaceExpression.CALM),
        State.ERROR to listOf(FaceExpression.GRUMPY, FaceExpression.SLEEPY, FaceExpression.CALM),
    )

    /** The mascot's mood for each state (the mascots already animate their moods). */
    fun moodFor(state: State): MascotMood = when (state) {
        State.IDLE -> MascotMood.IDLE
        State.THINKING -> MascotMood.THINKING
        State.WORKING -> MascotMood.WORKING
        State.WAITING -> MascotMood.NEEDS_YOU
        State.DONE -> MascotMood.DONE
        State.ERROR -> MascotMood.ERROR
    }

    /** The state from what the chat knows: an error or a question beats « works », and « fini » is held a moment. */
    fun stateOf(running: Boolean, waiting: Boolean = false, failed: Boolean = false, justFinished: Boolean = false): State = when {
        failed -> State.ERROR
        waiting -> State.WAITING
        running -> State.WORKING
        justFinished -> State.DONE
        else -> State.IDLE
    }
}
