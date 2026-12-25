package com.jarves.mh.ui.theme

import android.content.Context

/**
 * 0.2.5 item 6 (Guest Nov 6: Hermes palettes A « Indigo » / B « Violet » optional in Réglages): the person may swap the
 * accent; C « Bleu NASA » stays the default. Saved in outlaw_ui/spatial_accent; read once at start.
 */
object AccentPick {
    private const val PREFS = "outlaw_ui"
    private const val KEY = "spatial_accent"

    fun of(key: String?): SpatialAccent = SpatialAccents.ALL.firstOrNull { it.key == key } ?: SpatialAccents.C

    fun load(context: Context) {
        Spatial.current = of(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null))
    }

    fun set(context: Context, accent: SpatialAccent) {
        Spatial.current = accent
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, accent.key).apply()
    }
}
