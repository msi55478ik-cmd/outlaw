package com.jarves.mh.ui.glass

import androidx.compose.runtime.Immutable
import com.jarves.mh.ui.theme.GlassTier
import com.jarves.mh.ui.theme.OutlawGlass

/**
 * ADR 0005 (+ 0005a, 0005b) tier policy. Pure: [GlassPolicy.decide] is a function of the device facts,
 * the person's settings and this session's governor cap, so the decision table is unit-tested (GlassPolicyTest).
 *
 * Tiers ([GlassTier], lane T's tokens, cheapest last): A_LENS (Backdrop blur + lens + chromatic edge, API ≥ 33),
 * B_BLUR (Haze blur on the composer + top cluster; the itel's tier), C_LOOK (no backdrop read; rim/specular
 * vector look only), TEINTE_SOLID (« Verre : Teinté » / reduced transparency: opaque tint + 1 dp border).
 * ADR 0005's "C look" for Teinté is TEINTE_SOLID in the tokens (0005a: the vector look goes everywhere
 * except Teinté).
 */
enum class GlassQuality { AUTO, COMPLET, ALLEGE }

/** PowerManager thermal status (THERMAL_STATUS_NONE … SHUTDOWN), same order. */
enum class ThermalLevel { NONE, LIGHT, MODERATE, SEVERE, CRITICAL, EMERGENCY, SHUTDOWN;
    companion object {
        fun fromPlatform(status: Int): ThermalLevel = entries.getOrElse(status) { if (status < 0) NONE else SHUTDOWN }
    }
}

/** The 2 s warm-up probe's result: p90 frame time with glass on, at the display's refresh rate. */
@Immutable
data class ProbeResult(val p90Ms: Float, val refreshHz: Float = 60f)

/** Facts about the device right now. */
@Immutable
data class GlassEnvironment(
    val sdk: Int,
    val isLowRamDevice: Boolean = false,
    val totalRamMb: Int = 4096,
    val powerSave: Boolean = false,
    val thermal: ThermalLevel = ThermalLevel.NONE,
    val highContrastText: Boolean = false,
    val reducedMotion: Boolean = false,
    /** ADR 0005b: B0 landed Backdrop 1.0.6, so tier A is possible; false = the B0 fallback (no Backdrop). */
    val b0Landed: Boolean = GlassBuild.B0_LANDED,
    val refreshHz: Float = 60f,
    val probe: ProbeResult? = null,
    /** beta2 (Guest 2026-10-24): battery level + charger, from the sticky ACTION_BATTERY_CHANGED; null = unknown. */
    val battery: BatteryFacts? = null,
    /** 2.0.0-beta2 (Guest 10:30Z, full mode froze his phone): ActivityManager.memoryClass, the app's heap class in MB. */
    val memoryClassMb: Int = 512,
    /** The last foreground session ended without a clean stop (crash, freeze, OOM kill): see [GlassCrashFlag]. */
    val previousSessionCrashed: Boolean = false,
    /** beta2.1: a lens or blur failed on this phone with this build — « Complet indisponible sur cet appareil » ([GlassCompletFlag]). */
    val completUnavailable: Boolean = false,
)

/** The battery as « Auto » reads it: [percent] 0..100 and whether a charger is plugged in. */
@Immutable
data class BatteryFacts(val percent: Int, val charging: Boolean) {
    /** « Auto » = Complet on the charger or at ≥ [GlassPolicy.AUTO_BATTERY_MIN_PERCENT] %, Allégé under it. */
    val low: Boolean get() = !charging && percent < GlassPolicy.AUTO_BATTERY_MIN_PERCENT
}

/** The person's settings (Réglages → Apparence « Verre », Avancé « Qualité du verre »). */
@Immutable
data class GlassPrefs(
    val verre: OutlawGlass.Verre = OutlawGlass.Verre.EQUILIBRE,
    val quality: GlassQuality = GlassQuality.AUTO,
)

/** Why the tier is what it is (Journal, support bundle, Banc verre). */
enum class GlassReason {
    VERRE_TEINTE, HIGH_CONTRAST_TEXT, OLD_ANDROID, POWER_SAVE, THERMAL_SEVERE, THERMAL_WARNING,
    PROBE_PASSED, PROBE_MISSING, PROBE_FAILED, LOW_RAM, NO_LENS_API, B0_FALLBACK,
    FORCED_COMPLET, FORCED_ALLEGE, GOVERNOR_DOWNGRADE,
    /** beta2: « Auto » on battery under 50 % → Allégé. */
    BATTERY_LOW,
    /** beta2: « Auto » on the charger or at ≥ 50 % → Complet (lens + chromatic edge on API ≥ 33). */
    AUTO_BATTERY_OK,
    /** 2.0.0-beta2: the last session did not end cleanly — no shader, no blur this session (and « Allégé » is kept). */
    CRASH_FALLBACK,
    /** beta2.1: a real-time effect failed on this phone ([GlassCompletFlag]) — Complet is unavailable here, the look stays Allégé. */
    COMPLET_UNAVAILABLE,
}

@Immutable
data class GlassDecision(
    val tier: GlassTier,
    val reason: GlassReason,
    /** « Complet » on a phone under 6 GB: Avancé shows « Peut ralentir ce téléphone. ». */
    val completWarning: Boolean = false,
)

object GlassBuild {
    /** ADR 0005b: Backdrop 1.0.6 + Haze 1.7.2 are on the 0.5 base. */
    const val B0_LANDED: Boolean = true
}

object GlassPolicy {
    const val MIN_SDK_BLUR: Int = 31
    const val MIN_SDK_LENS: Int = 33
    /** Tier A needs probe p90 ≤ 12 ms at 60 Hz [U until device checkpoint 1]; scaled to the refresh rate. */
    const val PROBE_A_P90_MS_60HZ: Float = 12f
    const val COMPLET_WARNING_RAM_MB: Int = 6144
    /** beta2 « Auto » (Guest 2026-10-24): Complet on the charger or at ≥ 50 % battery, Allégé under 50 %. */
    const val AUTO_BATTERY_MIN_PERCENT: Int = 50
    /** 2.0.0-beta2 (Guest 10:30Z): under this heap class (MB) the phone gets the static look, even on « Complet ». */
    const val LOW_MEMORY_CLASS_MB: Int = 256

    /** 16.6 ms at 60 Hz, scaled for 90/120 Hz. */
    fun frameBudgetMs(refreshHz: Float): Float = OutlawGlass.FRAME_BUDGET_MS * 60f / refreshHz.coerceAtLeast(30f)

    /**
     * DS-LEAD root cause B (2026-10-17): the governor is fed FrameMetrics TOTAL_DURATION, which runs from the vsync to
     * the GPU's completion. On a pipelined (triple-buffered) renderer a frame that is shown on time routinely measures
     * 1–2 vsyncs, so « p90 > 16.6 ms » flattened healthy phones (A→B→C in ~12 s, sticky for the session). A frame is
     * jank only past [JANK_MULTIPLIER] frame budgets — JankStats' own default heuristic — scaled to the refresh rate.
     */
    const val JANK_MULTIPLIER: Float = 2f

    fun jankBudgetMs(refreshHz: Float): Float = frameBudgetMs(refreshHz) * JANK_MULTIPLIER

    fun probeThresholdMs(refreshHz: Float): Float = PROBE_A_P90_MS_60HZ * 60f / refreshHz.coerceAtLeast(30f)

    /**
     * The decision table. [sessionCap] is the governor's floor for this session (null = no downgrade yet):
     * the result is never richer than it. Reduced motion is deliberately not an input.
     */
    fun decide(env: GlassEnvironment, prefs: GlassPrefs, sessionCap: GlassTier? = null): GlassDecision {
        val warn = prefs.quality == GlassQuality.COMPLET && env.totalRamMb < COMPLET_WARNING_RAM_MB
        val base = baseDecision(env, prefs)
        // DS-LEAD: « Complet » is the person's explicit override (the « Effets de verre » row): the session's governor
        // cap does not apply to it. Power saver, thermal, Teinté and high-contrast text still win (baseDecision).
        val cap = if (prefs.quality == GlassQuality.COMPLET) null else sessionCap
        val capped = if (cap != null && cap.ordinal > base.tier.ordinal) {
            GlassDecision(cap, GlassReason.GOVERNOR_DOWNGRADE)
        } else base
        return capped.copy(completWarning = warn)
    }

    private fun baseDecision(env: GlassEnvironment, prefs: GlassPrefs): GlassDecision {
        if (prefs.verre == OutlawGlass.Verre.TEINTE) return GlassDecision(GlassTier.TEINTE_SOLID, GlassReason.VERRE_TEINTE)
        if (env.highContrastText) return GlassDecision(GlassTier.TEINTE_SOLID, GlassReason.HIGH_CONTRAST_TEXT)
        if (env.sdk < MIN_SDK_BLUR) return GlassDecision(GlassTier.C_LOOK, GlassReason.OLD_ANDROID)
        // 2.0.0-beta2 (Guest 10:30Z « le mode complet fait planter mon téléphone »): a session that did not end cleanly, a
        // low-RAM phone or a small heap class get the static look — no RuntimeShader lens, no RenderEffect blur — even on
        // « Complet ». These are safety floors, not preferences.
        if (env.previousSessionCrashed) return GlassDecision(GlassTier.C_LOOK, GlassReason.CRASH_FALLBACK)
        // beta2.1 (Guest 15:33Z): an effect that failed once on this phone with this build is not tried again — neither
        // « Complet » nor « Auto » (which would pick it too); « Allégé » is what it already is.
        if (env.completUnavailable && prefs.quality != GlassQuality.ALLEGE) return GlassDecision(GlassTier.C_LOOK, GlassReason.COMPLET_UNAVAILABLE)
        if (env.isLowRamDevice || env.memoryClassMb < LOW_MEMORY_CLASS_MB) return GlassDecision(GlassTier.C_LOOK, GlassReason.LOW_RAM)
        if (env.powerSave) return GlassDecision(GlassTier.C_LOOK, GlassReason.POWER_SAVE)
        if (env.thermal >= ThermalLevel.SEVERE) return GlassDecision(GlassTier.C_LOOK, GlassReason.THERMAL_SEVERE)
        when (prefs.quality) {
            // beta2: Allégé = no real-time blur or shader at all — the static translucent look + soft glass shadow.
            GlassQuality.ALLEGE -> return GlassDecision(GlassTier.C_LOOK, GlassReason.FORCED_ALLEGE)
            GlassQuality.COMPLET -> return when {
                !env.b0Landed -> GlassDecision(GlassTier.B_BLUR, GlassReason.B0_FALLBACK)
                env.sdk < MIN_SDK_LENS -> GlassDecision(GlassTier.B_BLUR, GlassReason.NO_LENS_API)
                else -> GlassDecision(GlassTier.A_LENS, GlassReason.FORCED_COMPLET)
            }
            GlassQuality.AUTO -> Unit
        }
        // beta2 « Auto »: the battery decides first — under 50 % and not charging = Allégé (zero GPU effect).
        if (env.battery?.low == true) return GlassDecision(GlassTier.C_LOOK, GlassReason.BATTERY_LOW)
        if (env.thermal >= ThermalLevel.MODERATE) return GlassDecision(GlassTier.B_BLUR, GlassReason.THERMAL_WARNING)
        if (!env.b0Landed) return GlassDecision(GlassTier.B_BLUR, GlassReason.B0_FALLBACK)
        // beta2 (Guest 2026-10-24): « Auto » under API 33 (no RuntimeShader lens) is Allégé — the static look, no blur.
        // An explicit « Complet » there still gets the RenderEffect blur (B) above.
        if (env.sdk < MIN_SDK_LENS) return GlassDecision(GlassTier.C_LOOK, GlassReason.NO_LENS_API)
        val probe = env.probe
        return when {
            // A probe that ran and measured jank is evidence: blur without the lens.
            probe != null && probe.p90Ms > probeThresholdMs(probe.refreshHz) -> GlassDecision(GlassTier.B_BLUR, GlassReason.PROBE_FAILED)
            probe != null -> GlassDecision(GlassTier.A_LENS, GlassReason.PROBE_PASSED)
            // beta2: no probe needed any more — on the charger / ≥ 50 % « Auto » is Complet; the governor still caps it.
            else -> GlassDecision(GlassTier.A_LENS, GlassReason.AUTO_BATTERY_OK)
        }
    }
}

/** One tier cheaper (A → B → C_LOOK → Teinté); Teinté stays Teinté. */
fun GlassTier.downgraded(): GlassTier = GlassTier.entries.getOrElse(ordinal + 1) { this }

/** The 2 s warm-up probe (ADR 0005): once, after onboarding, app idle, on the charger, never during the Linux install or a mission. */
@Immutable
data class ProbeConditions(
    val onboardingDone: Boolean,
    val appIdle: Boolean,
    val charging: Boolean,
    val linuxInstalling: Boolean,
    val missionRunning: Boolean,
    val alreadyRan: Boolean,
    val sdk: Int,
    val b0Landed: Boolean = GlassBuild.B0_LANDED,
)

object GlassProbe {
    const val DURATION_MS: Long = 2_000

    /** Only a phone that could get tier A is probed. */
    fun mayRun(c: ProbeConditions): Boolean =
        c.onboardingDone && c.appIdle && c.charging && !c.linuxInstalling && !c.missionRunning && !c.alreadyRan &&
            c.sdk >= GlassPolicy.MIN_SDK_LENS && c.b0Landed
}

/** Tier A lens freeze (ADR 0005): frozen during a fling faster than 1500 dp/s, restored 150 ms after it settles. */
object LensFreeze {
    const val FLING_DP_PER_S: Float = 1500f
    const val RESTORE_AFTER_MS: Long = 150

    fun frozen(flingVelocityDpPerS: Float, msSinceSettle: Long?): Boolean =
        kotlin.math.abs(flingVelocityDpPerS) > FLING_DP_PER_S || (msSinceSettle != null && msSinceSettle < RESTORE_AFTER_MS)
}

/** Nearest-rank percentile (p in 0..100) of [samples]; NaN when empty. */
fun percentile(samples: List<Float>, p: Int): Float {
    if (samples.isEmpty()) return Float.NaN
    val sorted = samples.sorted()
    val rank = kotlin.math.ceil(p / 100.0 * sorted.size).toInt().coerceIn(1, sorted.size)
    return sorted[rank - 1]
}

/**
 * 2.0.0-beta2 (Guest 10:33Z « se ferme dès que je l'active »): the « rich glass survived » flag. Written to disk the moment
 * a real-time effect tier (A lens shader / B RenderEffect blur) is applied, deleted after [STABLE_MS] of running frames
 * (or when the tier leaves it in an orderly way). A flag still on disk at the next process start means the process died
 * while the effect was coming up — a shader the GPU rejected, a RenderEffect crash, an OOM — and the glass falls back to
 * the static look ([GlassReason.CRASH_FALLBACK]); the controller keeps « Allégé » and says so once.
 */
object GlassCrashFlag {
    const val FILE_NAME: String = "glass_enable.flag"
    /** Stable frames needed after enabling before the flag is cleared. */
    const val STABLE_MS: Long = 5_000

    /** Tiers that run a real-time GPU effect (the ones that can take the process down while coming up). */
    fun guards(tier: GlassTier): Boolean = tier == GlassTier.A_LENS || tier == GlassTier.B_BLUR
    @Volatile var previousSessionCrashed: Boolean = false
        private set
    @Volatile private var read: Boolean = false

    /** Once per process, before the first decision: reads what the last session left. */
    @Synchronized
    fun onProcessStart(dir: java.io.File): Boolean {
        if (!read) { previousSessionCrashed = runCatching { java.io.File(dir, FILE_NAME).exists() }.getOrDefault(false); read = true }
        return previousSessionCrashed
    }

    fun arm(dir: java.io.File) { runCatching { java.io.File(dir, FILE_NAME).writeText("1") } }
    fun clear(dir: java.io.File) { runCatching { java.io.File(dir, FILE_NAME).delete() } }

    /** Tests only. */
    @Synchronized
    internal fun resetForTest() { read = false; previousSessionCrashed = false }
}

/**
 * beta2.1 (Guest 15:33Z « effet de verre en complet … paramètres et agent ça crash »): « Complet unavailable on this
 * device ». Written when a lens failed in this process ([GlassLens.report]) or when the process died on a crash whose stack
 * runs through the glass code ([isGlassCrash], from the app's uncaught-exception handler) — unlike [GlassCrashFlag] it is not
 * limited to the first seconds after the tier comes up. Keyed by the build: a new version tries Complet again once.
 */
object GlassCompletFlag {
    const val FILE_NAME: String = "glass_complet_unavailable"

    fun mark(dir: java.io.File, versionCode: Int, cause: Throwable) {
        runCatching { java.io.File(dir, FILE_NAME).writeText("$versionCode\n${cause.javaClass.name}\n") }
    }

    fun isMarked(dir: java.io.File, versionCode: Int): Boolean = runCatching {
        val f = java.io.File(dir, FILE_NAME)
        f.isFile && f.readLines().firstOrNull()?.trim()?.toIntOrNull() == versionCode
    }.getOrDefault(false)

    private val GLASS_FRAMES = listOf(
        "com.kyant.backdrop.", "dev.chrisbanes.haze.", "android.graphics.RuntimeShader", "android.graphics.RenderEffect",
        // R8 may inline Backdrop into our glass classes; a missing Backdrop class tops out in TierALensKt.
        "com.jarves.mh.ui.glass.",
    )
    private val RUNTIME_FRAMES = listOf("java.", "javax.", "kotlin.", "jdk.", "sun.", "dalvik.", "libcore.")

    /**
     * Pure: [t] (or one of its causes) was THROWN by the glass code — its innermost frame outside the language runtime is a
     * glass frame. Not « has a glass frame somewhere »: Haze and Backdrop sources wrap the whole screen's draw, so an
     * ordinary content crash has their frames below it and must not mark Complet unavailable. Classes and frames only.
     */
    fun isGlassCrash(t: Throwable): Boolean {
        var e: Throwable? = t
        var depth = 0
        while (e != null && depth < 8) {
            val thrower = e.stackTrace.firstOrNull { f -> RUNTIME_FRAMES.none { f.className.startsWith(it) } }
            if (thrower != null && GLASS_FRAMES.any { thrower.className.startsWith(it) }) return true
            e = e.cause?.takeIf { it !== e }
            depth++
        }
        return false
    }
}
