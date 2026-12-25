package com.jarves.mh.outlaw.agent

import android.content.Context
import com.jarves.mh.outlaw.provider.Preset
import com.jarves.mh.outlaw.provider.Presets
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * F8 (beta 4): the person's « Éco / Normal / Max » for the native Outlaw engine (set in the model picker, kept across
 * restarts), and what each level last really took — the key alias and model of the run that resolved it — so the
 * picker shows the truth, never a guess. A model whose key is gone is not shown ([modelFor]).
 */
class OutlawTierState {
    /** Where the level is kept. */
    interface Prefs {
        fun read(): String?
        fun write(id: String)
    }

    /** What one level last took: the key alias and the model id. */
    data class Taken(val alias: String, val model: String)

    private val _tier = MutableStateFlow(Presets.NORMAL)
    val tier: StateFlow<Preset> = _tier.asStateFlow()

    private val _taken = MutableStateFlow<Map<String, Taken>>(emptyMap())
    /** Level id → what it last took (the picker collects it). */
    val taken: StateFlow<Map<String, Taken>> = _taken.asStateFlow()

    fun load(prefs: Prefs) {
        _tier.value = Presets.byId(runCatching { prefs.read() }.getOrNull())
    }

    fun set(prefs: Prefs, preset: Preset) {
        _tier.value = preset
        runCatching { prefs.write(preset.id) }
    }

    /** The run under [preset] resolved [key]. */
    fun record(preset: Preset, key: ResolvedKey) {
        _taken.update { it + (preset.id to Taken(key.config.keyAlias, key.config.model)) }
    }

    /** The model [preset] last took, while its key is still one of [aliases]; null otherwise. */
    fun modelFor(preset: Preset, aliases: Set<String>, taken: Map<String, Taken> = _taken.value): String? =
        taken[preset.id]?.takeIf { it.alias in aliases }?.model

    /** SharedPreferences, app-private; only the level's id is written. */
    class SharedPrefs(context: Context) : Prefs {
        private val sp = context.applicationContext.getSharedPreferences("outlaw_tier", Context.MODE_PRIVATE)
        override fun read(): String? = sp.getString(KEY, null)
        override fun write(id: String) { sp.edit().putString(KEY, id).apply() }
        private companion object { const val KEY = "tier" }
    }

    companion object {
        /** The app's one instance (the picker and the engine wiring share it). */
        val app: OutlawTierState = OutlawTierState()
    }
}
