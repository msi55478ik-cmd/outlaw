package com.jarves.mh.outlaw.run

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import androidx.core.content.ContextCompat

/** What the governor allows now. */
data class PowerVerdict(
    val allowNewRuns: Boolean,
    val blocker: QueueBlocker?,
    /** Multiplies the context window the compaction aims at: < 1 compacts earlier (less work per step). */
    val compactionFactor: Double,
)

/**
 * « Mode Sobre » power side (MASTER_SPEC 9.3, scope 20): battery under [lowBatteryPercent] % off the charger → no new run;
 * a hot phone (thermal headroom ≥ [hotHeadroom]) → no new run; battery saver, a warm phone or low battery → compaction
 * earlier (PB2-9: the never-read best-of-2 knob is gone — the engine samples one answer). A run already going is never killed by the governor (the person stops it).
 */
class PowerGovernor(
    val lowBatteryPercent: Int = 20,
    val hotHeadroom: Float = 0.95f,
    val warmHeadroom: Float = 0.8f,
) {
    fun verdict(c: DeviceConditions): PowerVerdict {
        val low = !c.charging && c.batteryPercent in 0 until lowBatteryPercent
        val hot = c.thermalHeadroom >= hotHeadroom
        val sober = low || hot || c.powerSave || c.thermalHeadroom >= warmHeadroom
        return PowerVerdict(
            allowNewRuns = !low && !hot,
            blocker = when { hot -> QueueBlocker.THERMAL; low -> QueueBlocker.BATTERY_LOW; else -> null },
            compactionFactor = if (sober) SOBER_COMPACTION else 1.0,
        )
    }

    companion object {
        const val SOBER_COMPACTION = 0.6
    }
}

/**
 * Reads the phone into [Autonomy.update]: the default network (online, unmetered, downstream bandwidth), the battery
 * (level, charging, battery saver) and the thermal headroom (API 30+; the status listener of API 29+ triggers a read).
 */
class DeviceMonitor(context: Context, private val sink: (DeviceConditions) -> Unit = Autonomy::update) {
    private val app = context.applicationContext
    private val cm = app.getSystemService(ConnectivityManager::class.java)
    private val pm = app.getSystemService(PowerManager::class.java)
    @Volatile private var current = DeviceConditions()
    private var started = false

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { onBattery(intent) }
    }

    fun start() {
        if (started) return
        started = true
        val caps = runCatching { cm?.getNetworkCapabilities(cm.activeNetwork) }.getOrNull()
        current = withNetwork(current, caps)
        runCatching {
            cm?.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                    push(withNetwork(current, networkCapabilities))
                }

                override fun onLost(network: Network) { push(current.copy(online = false, unmetered = false, downKbps = null)) }
            })
        }
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED).apply { addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED) }
        val sticky = runCatching { ContextCompat.registerReceiver(app, batteryReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED) }.getOrNull()
        if (sticky != null) onBattery(sticky) else push(current)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { pm?.addThermalStatusListener { push(current) } }
        }
    }

    private fun onBattery(intent: Intent) {
        var c = current
        if (intent.action == Intent.ACTION_BATTERY_CHANGED) {
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
            val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
            c = c.copy(batteryPercent = if (level < 0) 100 else level * 100 / scale, charging = plugged != 0)
        }
        push(c)
    }

    // Outlaw 0.1.1 final, item 19 (AUDIT_PERF P1-7): the headroom is read at most once per 10 s (Android answers NaN to a
    // faster caller, which read as « cool »), a NaN keeps the last real value, and only a change that matters is published
    // (each publish wakes the queue's pump).
    private val thermal = ThermalSampler(read = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) pm?.getThermalHeadroom(THERMAL_FORECAST_S) else 0f
    })

    private fun push(c: DeviceConditions) {
        val next = c.copy(thermalHeadroom = thermal.headroom(), powerSave = pm?.isPowerSaveMode == true)
        val changed = significant(current) != significant(next)
        current = next
        if (changed || !published) { published = true; sink(next) }
    }
    @Volatile private var published = false

    companion object {
        private const val THERMAL_FORECAST_S = 10

        /** What the queue reads: a 5 % battery step, a 0.1 headroom step, the network and power flags. */
        fun significant(c: DeviceConditions): List<Any?> =
            listOf(c.online, c.unmetered, c.charging, c.batteryPercent / 5, (c.thermalHeadroom * 10).toInt(), c.powerSave, c.downKbps?.let { it / 1000 })

        fun withNetwork(c: DeviceConditions, caps: NetworkCapabilities?): DeviceConditions {
            if (caps == null) return c.copy(online = false, unmetered = false, downKbps = null)
            val online = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            val unmetered = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            val kbps = caps.linkDownstreamBandwidthKbps.takeIf { it > 0 }
            return c.copy(online = online, unmetered = online && unmetered, downKbps = kbps)
        }
    }
}

/** Outlaw 0.1.1 final, item 19 (P1-7): the thermal headroom, read at most once per [minGapMs]; a NaN keeps the last value. */
class ThermalSampler(
    private val minGapMs: Long = 10_000L,
    private val now: () -> Long = { android.os.SystemClock.elapsedRealtime() },
    private val read: () -> Float?,
) {
    private var lastAt: Long? = null
    private var last = 0f
    /** How many times the system was actually asked (tests). */
    var reads = 0
        private set

    @Synchronized
    fun headroom(): Float {
        val t = now()
        val at = lastAt
        if (at != null && t - at < minGapMs) return last
        lastAt = t
        reads++
        val v = runCatching(read).getOrNull()
        if (v != null && !v.isNaN()) last = v
        return last
    }
}
