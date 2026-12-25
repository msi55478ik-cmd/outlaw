package com.jarves.mh.ui.haptics

/** A controllable clock (ms). */
class FakeClock(var nowMs: Long = 1_000) {
    fun advance(ms: Long) { nowMs += ms }
}

/** Records platform constants instead of vibrating. */
class FakeHapticPerformer(var accept: Boolean = true) : HapticPerformer {
    val played = mutableListOf<Int>()
    override fun perform(constant: Int): Boolean { if (accept) played += constant; return accept }
}

/** Runs scheduled pulses only when [runAll] is called (deterministic). */
class FakeHapticScheduler : HapticScheduler {
    val pending = mutableListOf<Pair<Long, () -> Unit>>()
    override fun schedule(delayMs: Long, block: () -> Unit) { pending += delayMs to block }
    fun runAll() { val p = pending.toList(); pending.clear(); p.forEach { it.second() } }
}

/** For screens' tests: records the semantic events a screen asked for. */
class RecordingHaptics : Haptics {
    override val gate: HapticGate = HapticGate()
    val events = mutableListOf<HapticEvent>()
    override fun perform(event: HapticEvent, explicitTap: Boolean): HapticOutcome { events += event; return HapticOutcome.PLAYED }
}
