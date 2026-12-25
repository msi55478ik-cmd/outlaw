package com.jarves.mh.ui.glass

import android.content.Context
import android.hardware.display.DisplayManager
import android.view.Display
import android.view.Window
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import com.jarves.mh.ui.theme.GlassTier

/**
 * DS-LEAD root cause A (2026-10-17, « le verre est plat sur Android 13 »): up to outlaw-1.0 @598fbf4 nothing in the
 * shipped app created a [GlassController] or provided [LocalGlass]; ui/glass/ was reachable only from the Banc verre
 * and the glass settings preview, and no screen drew a [GlassSurface]. Every phone, Android 13 included, therefore saw
 * flat Material surfaces. [OutlawGlassRoot] is the one place the app turns the system on (MainActivity).
 *
 * One controller per process ([GlassRuntime]) so the session's governor cap survives an activity recreate
 * (language change). The root provides the decision only; each screen scaffold owns its backdrop (glassSource on its
 * scrolling content, glass bars as siblings), so no surface ever blurs an empty backdrop.
 */
object GlassRuntime {
    @Volatile private var instance: GlassController? = null

    fun controller(context: Context): GlassController {
        instance?.let { return it }
        return synchronized(this) {
            instance ?: run {
                val app = context.applicationContext
                val hz = displayRefreshHz(app)
                GlassController(AndroidGlassEnvironmentSource(app, refreshHz = { hz }), SharedPrefsGlassPrefsStore(app))
                    .also { instance = it }
            }
        }
    }

    /** The process controller if the app root already created it (null in tests and previews). */
    fun currentOrNull(): GlassController? = instance

    fun displayRefreshHz(context: Context): Float =
        runCatching { context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)?.refreshRate }
            .getOrNull()?.takeIf { it >= 30f } ?: 60f
}

/** The app's glass controller (null in previews/tests that provide a fixed [GlassUiState]). */
val LocalGlassController = staticCompositionLocalOf<GlassController?> { null }

@Composable
fun OutlawGlassRoot(window: Window?, content: @Composable () -> Unit) {
    // Outlaw 0.1.1 (Guest's Stitch review, 2026-10-31): no glass blur anywhere. Every bar, pill and sheet is an opaque
    // surface, so nothing ever shows through (or under) it; no lens, no real-time blur, no frame governor running.
    // Only « Texte à contraste élevé » changes the look (the plain tinted surface).
    val context = LocalContext.current
    val env = remember { runCatching { AndroidGlassEnvironmentSource(context).read() }.getOrNull() }
    CompositionLocalProvider(LocalGlass provides GlassFallback.state(env), content = content)
}

/** « Effets de verre » status, as the settings row and the support bundle say it. */
enum class GlassEffects { ACTIFS, REDUITS }

object GlassStatus {
    /** Real blur (A lens or B blur) = active; the look-only and Teinté tiers = reduced. */
    fun effects(tier: GlassTier): GlassEffects =
        if (tier == GlassTier.A_LENS || tier == GlassTier.B_BLUR) GlassEffects.ACTIFS else GlassEffects.REDUITS

    /** Why glass is reduced, grouped for people (null = nothing to explain). */
    fun reasonGroup(reason: GlassReason): GlassReasonGroup? = when (reason) {
        GlassReason.POWER_SAVE -> GlassReasonGroup.POWER_SAVE
        GlassReason.THERMAL_SEVERE, GlassReason.THERMAL_WARNING -> GlassReasonGroup.THERMAL
        GlassReason.HIGH_CONTRAST_TEXT -> GlassReasonGroup.CONTRAST
        GlassReason.VERRE_TEINTE -> GlassReasonGroup.TEINTE
        GlassReason.OLD_ANDROID -> GlassReasonGroup.OLD_ANDROID
        GlassReason.GOVERNOR_DOWNGRADE, GlassReason.CRASH_FALLBACK -> GlassReasonGroup.JANK
        GlassReason.FORCED_ALLEGE -> GlassReasonGroup.SETTING
        GlassReason.BATTERY_LOW -> GlassReasonGroup.BATTERY
        GlassReason.COMPLET_UNAVAILABLE -> GlassReasonGroup.UNAVAILABLE
        GlassReason.PROBE_PASSED, GlassReason.PROBE_MISSING, GlassReason.PROBE_FAILED, GlassReason.LOW_RAM,
        GlassReason.NO_LENS_API, GlassReason.B0_FALLBACK, GlassReason.FORCED_COMPLET, GlassReason.AUTO_BATTERY_OK -> null
    }
}

enum class GlassReasonGroup { POWER_SAVE, THERMAL, CONTRAST, TEINTE, OLD_ANDROID, JANK, SETTING, BATTERY, UNAVAILABLE }

/** RV-DSLEAD d S1: the glass state used when the controller could not be created. Pure (tested in GlassFallbackTest). */
internal object GlassFallback {
    /** 0.1.1: always an opaque surface — the look without blur, or the plain tint for high-contrast text. */
    fun state(env: GlassEnvironment?): GlassUiState = when {
        env?.highContrastText == true -> GlassUiState(tier = GlassTier.TEINTE_SOLID, reason = GlassReason.HIGH_CONTRAST_TEXT)
        else -> GlassUiState(tier = GlassTier.C_LOOK, reason = GlassReason.FORCED_ALLEGE)
    }
}
