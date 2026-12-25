package com.jarves.mh.ui.theme

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import kotlin.math.roundToInt

/**
 * 2.0.0-beta2 (Guest 2026-10-25, Réglages › Apparence « Taille du texte »): Outlaw's own text size, on top of the
 * phone's font scale and the Atelier's typography scale. Five stops from 85 % to 130 %; 100 % until the person moves
 * the slider (screenshots and tests never load it, so they stay at 100 %).
 */
object AppTextSize {
    const val MIN = 0.85f
    const val MAX = 1.30f
    /** Intermediate stops of the slider (85 · 96 · 107 · 119 · 130 → snapped to the nearest 5 %). */
    const val STEPS = 3
    private const val PREFS = "outlaw_ui"
    private const val KEY = "text_scale"

    var scale by mutableFloatStateOf(1f)
        private set

    fun load(context: Context) {
        scale = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getFloat(KEY, 1f).coerceIn(MIN, MAX)
    }

    fun set(context: Context, value: Float) {
        val v = ((value.coerceIn(MIN, MAX) * 20f).roundToInt() / 20f)
        if (v == scale) return
        scale = v
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putFloat(KEY, v).apply()
    }
}
