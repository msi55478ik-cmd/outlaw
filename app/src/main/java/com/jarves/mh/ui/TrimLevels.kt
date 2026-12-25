package com.jarves.mh.ui

import android.os.Build

/**
 * The ComponentCallbacks2 trim levels Outlaw acts on, as literal values (the constants are deprecated from API 34).
 * FIX128 (RV-ARCHH SHOULD-4): which levels arrive depends on the API. Up to API 33 all of them can be delivered
 * (RUNNING_LOW/CRITICAL while in the foreground, UI_HIDDEN on leaving, BACKGROUND and above while cached). From
 * API 34 (Android 14) only UI_HIDDEN (20) and BACKGROUND (40) are delivered (RUNNING_LOW/CRITICAL never arrive), and
 * BACKGROUND follows a mere app switch as soon as Outlaw is cached. UXA S1: there, BACKGROUND shuts the warm agy only
 * once it has been idle for [BACKGROUND_IDLE_MILLIS] ([shutsIdleWarmAgy]), so a quick app switch keeps it warm.
 */
internal object TrimLevels {
    const val RUNNING_LOW = 10
    const val RUNNING_CRITICAL = 15
    const val UI_HIDDEN = 20
    const val BACKGROUND = 40

    /**
     * RV-127 SHOULD-A: the warm agy is shut on 10–15 and, up to API 33, on ≥ 40; never on UI_HIDDEN (an app switch).
     * FIX128 SHOULD-4: from API 34 BACKGROUND is only « the app went to the background », so it does not shut the warm
     * agy outright; UXA S1: it shuts it once idle for a minute ([shutsIdleWarmAgy]), and the 5-min idle timeout still applies.
     */
    fun shutsWarmAgy(level: Int, sdk: Int = Build.VERSION.SDK_INT): Boolean = when {
        level in RUNNING_LOW..RUNNING_CRITICAL -> true
        level >= BACKGROUND -> sdk < Build.VERSION_CODES.UPSIDE_DOWN_CAKE
        else -> false
    }

    /** UXA S1: how long the warm agy must have been idle before an Android 14+ BACKGROUND shuts it. */
    const val BACKGROUND_IDLE_MILLIS = 60_000L

    /** UXA S1 (RV-FIX128 SHOULD-1): from API 34, BACKGROUND (and above) shuts the warm agy if idle ≥ [BACKGROUND_IDLE_MILLIS]. */
    fun shutsIdleWarmAgy(level: Int, sdk: Int = Build.VERSION.SDK_INT): Boolean =
        level >= BACKGROUND && sdk >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
}
