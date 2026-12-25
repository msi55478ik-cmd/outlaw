package com.jarves.mh.ui.glass

import android.content.Context
import androidx.core.content.edit
import com.jarves.mh.ui.theme.OutlawGlass

/** In-memory [GlassPrefsStore] (previews, tests, the debug Banc verre before the integrator wires the real one). */
class InMemoryGlassPrefsStore(
    private var prefs: GlassPrefs = GlassPrefs(),
    private var probe: ProbeResult? = null,
) : GlassPrefsStore {
    override fun load(): GlassPrefs = prefs
    override fun save(prefs: GlassPrefs) { this.prefs = prefs }
    override fun loadProbe(): ProbeResult? = probe
    override fun saveProbe(result: ProbeResult) { probe = result }
}

/** SharedPreferences-backed store (file `outlaw_glass`), app-private. */
class SharedPrefsGlassPrefsStore(context: Context) : GlassPrefsStore {
    private val sp = context.applicationContext.getSharedPreferences("outlaw_glass", Context.MODE_PRIVATE)

    override fun load(): GlassPrefs = GlassPrefs(
        verre = enumOr(sp.getString(KEY_VERRE, null), OutlawGlass.Verre.EQUILIBRE),
        quality = enumOr(sp.getString(KEY_QUALITY, null), GlassQuality.AUTO),
    )

    override fun save(prefs: GlassPrefs) {
        sp.edit { putString(KEY_VERRE, prefs.verre.name).putString(KEY_QUALITY, prefs.quality.name) }
    }

    override fun loadProbe(): ProbeResult? =
        if (!sp.contains(KEY_PROBE_P90)) null else ProbeResult(sp.getFloat(KEY_PROBE_P90, 0f), sp.getFloat(KEY_PROBE_HZ, 60f))

    override fun saveProbe(result: ProbeResult) {
        sp.edit { putFloat(KEY_PROBE_P90, result.p90Ms).putFloat(KEY_PROBE_HZ, result.refreshHz) }
    }

    private inline fun <reified E : Enum<E>> enumOr(name: String?, fallback: E): E =
        enumValues<E>().firstOrNull { it.name == name } ?: fallback

    private companion object {
        const val KEY_VERRE = "verre"
        const val KEY_QUALITY = "quality"
        const val KEY_PROBE_P90 = "probe_p90_ms"
        const val KEY_PROBE_HZ = "probe_refresh_hz"
    }
}
