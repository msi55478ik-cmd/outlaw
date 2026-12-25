package com.jarves.mh.ui.haptics

import android.view.HapticFeedbackConstants
import org.junit.Assert.assertEquals
import org.junit.Test

/** WORK_BREAKDOWN §3 M: Haptics façade ≥ 80 ms rate limit, silent while streaming (fake clock). */
class HapticsTest {
    private val clock = FakeClock()
    private val performer = FakeHapticPerformer()
    private val scheduler = FakeHapticScheduler()
    private val haptics = OutlawHaptics(performer, clockMs = { clock.nowMs }, scheduler = scheduler, sdk = 33)

    @Test fun rateLimitIsAtLeast80ms() {
        assertEquals(HapticOutcome.PLAYED, haptics.perform(HapticEvent.Tick))
        clock.advance(79)
        assertEquals(HapticOutcome.RATE_LIMITED, haptics.perform(HapticEvent.Tick))
        clock.advance(1)
        assertEquals(HapticOutcome.PLAYED, haptics.perform(HapticEvent.Tick))
        assertEquals(2, performer.played.size)
    }

    @Test fun aRateLimitedCallDoesNotRestartTheWindow() {
        haptics.perform(HapticEvent.Tick)
        clock.advance(50); haptics.perform(HapticEvent.Tick)
        clock.advance(30)
        assertEquals(HapticOutcome.PLAYED, haptics.perform(HapticEvent.Tick))
    }

    @Test fun silentWhileStreaming() {
        haptics.gate.streaming = true
        repeat(5) { clock.advance(200); assertEquals(HapticOutcome.STREAMING, haptics.perform(HapticEvent.Confirm)) }
        assertEquals(0, performer.played.size)
        haptics.gate.streaming = false
        assertEquals(HapticOutcome.PLAYED, haptics.perform(HapticEvent.Confirm))
    }

    @Test fun anExplicitTapPassesTheStreamingGateButNotScrollOrRateLimit() {
        haptics.gate.streaming = true
        assertEquals(HapticOutcome.PLAYED, haptics.perform(HapticEvent.Select, explicitTap = true))
        clock.advance(10)
        assertEquals(HapticOutcome.RATE_LIMITED, haptics.perform(HapticEvent.Select, explicitTap = true))
        haptics.gate.scrolling = true
        clock.advance(500)
        assertEquals(HapticOutcome.SCROLLING, haptics.perform(HapticEvent.Select, explicitTap = true))
    }

    @Test fun silentWhileScrolling() {
        haptics.gate.scrolling = true
        assertEquals(HapticOutcome.SCROLLING, haptics.perform(HapticEvent.Tick))
        assertEquals(0, performer.played.size)
    }

    @Test fun heavyIsConfirmThenSelect60msLaterInOneSlot() {
        assertEquals(HapticOutcome.PLAYED, haptics.perform(HapticEvent.Heavy))
        assertEquals(listOf(HapticFeedbackConstants.CONFIRM), performer.played)
        assertEquals(60L, scheduler.pending.single().first)
        scheduler.runAll()
        assertEquals(listOf(HapticFeedbackConstants.CONFIRM, HapticFeedbackConstants.CONTEXT_CLICK), performer.played)
    }

    @Test fun heavySecondPulseRechecksTheGate() {
        assertEquals(HapticOutcome.PLAYED, haptics.perform(HapticEvent.Heavy))
        haptics.gate.scrolling = true // a scroll starts within the 60 ms
        scheduler.runAll()
        assertEquals(listOf(HapticFeedbackConstants.CONFIRM), performer.played)
    }

    @Test fun refusedByThePlatformDoesNotConsumeTheSlot() {
        performer.accept = false
        assertEquals(HapticOutcome.REFUSED, haptics.perform(HapticEvent.Confirm))
        performer.accept = true
        assertEquals(HapticOutcome.PLAYED, haptics.perform(HapticEvent.Confirm))
    }

    @Test fun api33MapAndFallbacks() {
        assertEquals(HapticFeedbackConstants.CONFIRM, HapticMap.constantFor(HapticEvent.Confirm, 33))
        assertEquals(HapticFeedbackConstants.REJECT, HapticMap.constantFor(HapticEvent.Reject, 33))
        assertEquals(HapticFeedbackConstants.GESTURE_START, HapticMap.constantFor(HapticEvent.Threshold, 33))
        assertEquals(HapticFeedbackConstants.CLOCK_TICK, HapticMap.constantFor(HapticEvent.Tick, 33))
        assertEquals(HapticFeedbackConstants.CONTEXT_CLICK, HapticMap.constantFor(HapticEvent.Select, 33))
        assertEquals(HapticFeedbackConstants.KEYBOARD_TAP, HapticMap.constantFor(HapticEvent.KeyTap, 33))
        assertEquals(HapticFeedbackConstants.LONG_PRESS, HapticMap.constantFor(HapticEvent.LongPress, 33))
        // minSdk 28: no CONFIRM / REJECT / GESTURE_START before API 30
        assertEquals(HapticFeedbackConstants.VIRTUAL_KEY, HapticMap.constantFor(HapticEvent.Confirm, 28))
        assertEquals(HapticFeedbackConstants.LONG_PRESS, HapticMap.constantFor(HapticEvent.Reject, 28))
        assertEquals(HapticFeedbackConstants.CLOCK_TICK, HapticMap.constantFor(HapticEvent.Threshold, 29))
        // never an API-34 constant (the itel is API 33)
        val api34 = setOf(HapticFeedbackConstants.SEGMENT_TICK, HapticFeedbackConstants.SEGMENT_FREQUENT_TICK, HapticFeedbackConstants.TOGGLE_ON, HapticFeedbackConstants.TOGGLE_OFF)
        HapticEvent.entries.forEach { e -> assert(HapticMap.constantFor(e, 33) !in api34) { "$e uses an API-34 constant" } }
    }
}
