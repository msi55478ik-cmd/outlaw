package com.jarves.mh.runtime

import android.content.SharedPreferences

/**
 * RV-127 S1: what Outlaw remembers, per installed agy version, about agy's warm session (stdin kept open between
 * messages). Without it, a silent warm agy cost 30 s on every app start. One silence can be a slow network or a slow
 * first token, so a version is only remembered as « no warm session » after [STRIKES_TO_DISABLE] app runs each saw
 * one; a warm turn that works clears the count. A new agy version is tried warm again. Nothing but the version and a
 * count is stored (no prompt, no path, no key).
 */
internal interface AgyWarmVerdicts {
    fun isUnsupported(agyVersion: String): Boolean
    /** One app run saw agy stay silent with its stdin open. */
    fun strike(agyVersion: String)
    /** A warm turn worked with this version. */
    fun works(agyVersion: String)

    companion object {
        const val STRIKES_TO_DISABLE = 2
    }
}

/** [AgyWarmVerdicts] in the app's own SharedPreferences file [FILE] (private to Outlaw, kept across app starts). */
internal class PrefsAgyWarmVerdicts(private val prefs: SharedPreferences) : AgyWarmVerdicts {
    override fun isUnsupported(agyVersion: String): Boolean =
        prefs.getString(KEY_VERSION, null) == agyVersion && prefs.getInt(KEY_STRIKES, 0) >= AgyWarmVerdicts.STRIKES_TO_DISABLE

    override fun strike(agyVersion: String) {
        val strikes = if (prefs.getString(KEY_VERSION, null) == agyVersion) prefs.getInt(KEY_STRIKES, 0) + 1 else 1
        prefs.edit().putString(KEY_VERSION, agyVersion).putInt(KEY_STRIKES, strikes).apply()
    }

    override fun works(agyVersion: String) {
        if (prefs.contains(KEY_VERSION) || prefs.contains(KEY_STRIKES)) prefs.edit().remove(KEY_VERSION).remove(KEY_STRIKES).apply()
    }

    companion object {
        const val FILE = "agy_warm"
        // AGYCUT (1.4.1): new keys. Every strike recorded before 1.4.1 came from the "type"/"event" bug (no real agy
        // line counted as an answer), not from agy: those verdicts are dropped, never read.
        private const val KEY_VERSION = "silent_agy_version_v2"
        private const val KEY_STRIKES = "silent_strikes_v2"
    }
}
