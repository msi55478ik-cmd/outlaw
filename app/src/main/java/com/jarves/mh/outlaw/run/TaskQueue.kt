package com.jarves.mh.outlaw.run

import com.jarves.mh.outlaw.core.RunEnd
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.CopyOnWriteArrayList

/** What the phone looks like right now (H6b, R2): network, battery, heat. Production: [DeviceMonitor]; tests set it. */
data class DeviceConditions(
    val online: Boolean = true,
    val unmetered: Boolean = true,
    val charging: Boolean = false,
    val batteryPercent: Int = 100,
    /** PowerManager.getThermalHeadroom: 0 = cool, 1.0 = the phone throttles (NaN / unknown = 0). */
    val thermalHeadroom: Float = 0f,
    val powerSave: Boolean = false,
    /** NetworkCapabilities.linkDownstreamBandwidthKbps of the default network, null = unknown. */
    val downKbps: Int? = null,
)

/** Why a queued run is not started yet (each one is a line on the run's « En file » detail). */
enum class QueueBlocker { PREVIOUS, NETWORK, UNMETERED, CHARGING, BATTERY_LOW, THERMAL }

/** The queue's answer for one queued run. */
sealed interface Admission {
    data object Start : Admission
    data class Wait(val blockers: Set<QueueBlocker>) : Admission
    /** AFTER_PREVIOUS_PASSED and the previous task did not pass: the run is cancelled, never started. */
    data object PreviousFailed : Admission
}

/**
 * The task queue's conditions (NATIVE_HARNESS §11, scope 5 and 20, MASTER_SPEC 9.2): AFTER_PREVIOUS, AFTER_PREVIOUS_PASSED,
 * NETWORK, UNMETERED and CHARGING, and the [PowerGovernor] (battery < 20 % or a hot phone: no new run). There is no
 * « Mode Sobre » any more (Guest 10-27 « enlève »): nothing adds a condition the run did not ask for. The host asks [admit] for every queued submitted run before it starts one; a queued run starts in the
 * project's mode at that time, stricter-of with its spec (the factory's prepare), never upgraded to Auto.
 */
class TaskQueue(
    private val conditions: () -> DeviceConditions,
    private val governor: PowerGovernor = PowerGovernor(),
) {

    /** [all]: the host's submitted runs in submit order (the previous task is the one before, same project). */
    fun admit(status: RunStatus, all: List<RunStatus>): Admission {
        val c = conditions()
        val wanted = status.spec.conditions
        val blockers = linkedSetOf<QueueBlocker>()
        if (RunCondition.AFTER_PREVIOUS in wanted || RunCondition.AFTER_PREVIOUS_PASSED in wanted) {
            val prev = previousOf(status, all)
            if (prev != null) {
                if (!prev.state.terminal) blockers += QueueBlocker.PREVIOUS
                else if (RunCondition.AFTER_PREVIOUS_PASSED in wanted && !passed(prev)) return Admission.PreviousFailed
            }
        }
        val needsNet = RunCondition.NETWORK in wanted || RunCondition.UNMETERED in wanted
        if (needsNet && !c.online) blockers += QueueBlocker.NETWORK
        else if (RunCondition.UNMETERED in wanted && !c.unmetered) blockers += QueueBlocker.UNMETERED
        if (RunCondition.CHARGING in wanted && !c.charging) blockers += QueueBlocker.CHARGING
        governor.verdict(c).blocker?.let { blockers += it }
        return if (blockers.isEmpty()) Admission.Start else Admission.Wait(blockers)
    }

    companion object {
        fun passed(s: RunStatus): Boolean = s.state == RunState.DONE && s.end != RunEnd.UNVERIFIED

        fun previousOf(status: RunStatus, all: List<RunStatus>): RunStatus? {
            val idx = all.indexOfFirst { it.spec.runId == status.spec.runId }
            if (idx <= 0) return null
            return all.subList(0, idx).lastOrNull { it.spec.projectId == status.spec.projectId && it.spec.parentRunId == null }
        }
    }
}

/**
 * The process's autonomy layer (H6b): the phone's conditions, the network weather, the power governor
 * and the queue the host consults, plus the env snapshots, schedules and offline queue the Application installs.
 */
object Autonomy {
    private val _conditions = MutableStateFlow(DeviceConditions())
    val conditions: StateFlow<DeviceConditions> = _conditions.asStateFlow()
    val weather = NetworkWeather()
    val governor = PowerGovernor()
    /** Guest 10-27 (« enlève » Réseau et données): no « Mode Sobre », not even automatic on 4G — nothing is silently on. */
    val queue = TaskQueue({ _conditions.value }, governor)

    @Volatile var env: EnvSnapshot? = null
    @Volatile var schedules: Schedules? = null
    @Volatile var offline: OfflineQueue? = null
    /** The project's live mode (the engine wiring sets it); until then the strictest safe default, never Auto. */
    @Volatile var projectMode: (projectId: String) -> com.jarves.mh.hooks.ProjectApprovalMode = { com.jarves.mh.hooks.ProjectApprovalMode.DEMANDER }

    private val listeners = CopyOnWriteArrayList<(DeviceConditions) -> Unit>()

    fun addListener(l: (DeviceConditions) -> Unit) { listeners += l }

    fun update(c: DeviceConditions) {
        val old = _conditions.value
        _conditions.value = c
        weather.onNetwork(c.online, c.unmetered, c.downKbps)
        if (old != c) notifyListeners(c)
    }

    const val PREFS = "outlaw_autonomy"

    private fun notifyListeners(c: DeviceConditions) = listeners.forEach { runCatching { it(c) } }

    internal fun resetForTest() {
        listeners.clear()
        _conditions.value = DeviceConditions()
        weather.reset()
        env = null; schedules = null; offline = null
        projectMode = { com.jarves.mh.hooks.ProjectApprovalMode.DEMANDER }
    }
}
