package com.jarves.mh.ui.glass

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.provider.Settings
import android.view.FrameMetrics
import android.view.Window
import com.jarves.mh.ui.motion.ReducedMotionPolicy
import com.jarves.mh.ui.motion.systemAnimatorScale

/** Device facts for [GlassPolicy] (read on demand; cheap). */
class AndroidGlassEnvironmentSource(
    context: Context,
    private val inAppReducedMotion: () -> Boolean = { false },
    private val refreshHz: () -> Float = { 60f },
) : GlassEnvironmentSource {
    private val app = context.applicationContext
    private val pm = app.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val am = app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager

    override fun read(): GlassEnvironment {
        val mem = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        return GlassEnvironment(
            sdk = Build.VERSION.SDK_INT,
            isLowRamDevice = am.isLowRamDevice,
            totalRamMb = (mem.totalMem / (1024 * 1024)).toInt(),
            powerSave = pm.isPowerSaveMode,
            thermal = if (Build.VERSION.SDK_INT >= 29) ThermalLevel.fromPlatform(pm.currentThermalStatus) else ThermalLevel.NONE,
            highContrastText = highContrastText(app),
            reducedMotion = ReducedMotionPolicy.resolve(inAppReducedMotion(), systemAnimatorScale(app)),
            refreshHz = refreshHz(),
            battery = battery(app),
            // A heap class under 64 MB is not a phone's answer (Robolectric / some emulators report 16): unknown = no floor.
            memoryClassMb = runCatching { am.memoryClass }.getOrNull()?.takeIf { it >= 64 } ?: 512,
            previousSessionCrashed = GlassCrashFlag.onProcessStart(app.filesDir),
            completUnavailable = GlassCompletFlag.isMarked(app.filesDir, com.jarves.mh.BuildConfig.VERSION_CODE),
        )
    }

    internal companion object {
        /**
         * beta2 « Auto »: level and charger from the sticky ACTION_BATTERY_CHANGED (no receiver registered: a null
         * receiver only reads the last broadcast), BatteryManager as the fallback. Null when neither answers.
         */
        fun battery(context: Context): BatteryFacts? = runCatching {
            val sticky = androidx.core.content.ContextCompat.registerReceiver(
                context, null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED),
                androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            if (sticky != null) batteryFromIntent(sticky) else null
        }.getOrNull() ?: runCatching {
            val bm = context.getSystemService(Context.BATTERY_SERVICE) as android.os.BatteryManager
            val pct = bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
            if (pct in 0..100) BatteryFacts(pct, bm.isCharging) else null
        }.getOrNull()

        /** Pure (unit-tested): EXTRA_LEVEL/EXTRA_SCALE → percent, EXTRA_PLUGGED != 0 or status CHARGING/FULL → charging. */
        fun batteryFromIntent(i: android.content.Intent): BatteryFacts? {
            val level = i.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1)
            val scale = i.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, -1)
            if (level < 0 || scale <= 0) return null
            val status = i.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1)
            val plugged = i.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0)
            val charging = plugged != 0 || status == android.os.BatteryManager.BATTERY_STATUS_CHARGING ||
                status == android.os.BatteryManager.BATTERY_STATUS_FULL
            return BatteryFacts((level * 100f / scale).roundToIntCompat().coerceIn(0, 100), charging)
        }

        private fun Float.roundToIntCompat(): Int = kotlin.math.round(this).toInt()

        /** Android's « Texte à contraste élevé » (Settings.Secure, hidden key `high_text_contrast_enabled`). */
        fun highContrastText(context: Context): Boolean =
            runCatching { Settings.Secure.getInt(context.contentResolver, "high_text_contrast_enabled", 0) == 1 }.getOrDefault(false)
    }
}

/**
 * Real frame durations (FrameMetrics.TOTAL_DURATION, API 24+) for the governor and the Banc verre: the same source
 * JankStats reads, without the extra dependency. Delivered on a background thread.
 */
class FrameMetricsFrameTimeSource(private val window: Window) : FrameTimeSource {
    override fun start(onFrame: (timestampMs: Long, durationMs: Float) -> Unit): AutoCloseable {
        val thread = HandlerThread("outlaw-frame-metrics").apply { start() }
        val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
            val total = metrics.getMetric(FrameMetrics.TOTAL_DURATION)
            val ts = metrics.getMetric(FrameMetrics.VSYNC_TIMESTAMP)
            onFrame(ts / 1_000_000, total / 1_000_000f)
        }
        window.addOnFrameMetricsAvailableListener(listener, Handler(thread.looper))
        return AutoCloseable {
            runCatching { window.removeOnFrameMetricsAvailableListener(listener) }
            thread.quitSafely()
        }
    }
}

/**
 * Re-decides the tier when battery saver, the battery level / charger (beta2 « Auto ») or the thermal status changes.
 * Returns a handle that unregisters both listeners.
 */
fun registerGlassRefresh(context: Context, controller: GlassController): AutoCloseable {
    val app = context.applicationContext
    val pm = app.getSystemService(Context.POWER_SERVICE) as PowerManager
    val receiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: Context?, i: android.content.Intent?) = controller.refresh()
    }
    // beta2: the battery level and the charger feed « Auto » too (Complet ≥ 50 % or charging, Allégé under 50 %).
    // ACTION_BATTERY_CHANGED fires on every percent; refresh() only publishes when the decision changes.
    val filter = android.content.IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED).apply {
        addAction(android.content.Intent.ACTION_BATTERY_CHANGED)
        addAction(android.content.Intent.ACTION_POWER_CONNECTED)
        addAction(android.content.Intent.ACTION_POWER_DISCONNECTED)
    }
    androidx.core.content.ContextCompat.registerReceiver(
        app, receiver, filter,
        androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED,
    )
    // RV-DSLEAD d S2: a half-failed setup closes what it already opened (no leaked receiver), then rethrows.
    val thermal: Any? = try {
        if (Build.VERSION.SDK_INT >= 29) {
            PowerManager.OnThermalStatusChangedListener { controller.refresh() }.also { pm.addThermalStatusListener(app.mainExecutor, it) }
        } else null
    } catch (e: Throwable) {
        runCatching { app.unregisterReceiver(receiver) }
        throw e
    }
    return AutoCloseable {
        runCatching { app.unregisterReceiver(receiver) }
        if (Build.VERSION.SDK_INT >= 29 && thermal != null) pm.removeThermalStatusListener(thermal as PowerManager.OnThermalStatusChangedListener)
    }
}
