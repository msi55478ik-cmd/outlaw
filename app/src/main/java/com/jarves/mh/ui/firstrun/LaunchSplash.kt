package com.jarves.mh.ui.firstrun

import com.jarves.mh.R
import com.jarves.mh.ui.StartupStage
import com.jarves.mh.ui.theme.AppThemeMode

/**
 * Onboarding V3, the launch (Guest 2026-10-26 11:27Z): ONE splash. The Android 12+ system splash stays on screen while
 * the app checks what is installed (stage CHECKING), up to [HOLD_MAX_MS]; then the app draws the same mark on the same
 * page colour ([FirstRunLaunch]) if it still has to wait, so there is no second, different splash and no flash.
 * On Android 13+ the system splash follows Outlaw's own theme setting from the next launch ([splashTheme]).
 */
object LaunchSplash {
    /** Longest the system splash is held; past it the app's identical launch view takes over (never a frozen splash). */
    const val HOLD_MAX_MS: Long = 1_500L

    fun keepSystemSplash(stage: StartupStage, elapsedMs: Long): Boolean = stage == StartupStage.CHECKING && elapsedMs < HOLD_MAX_MS

    /** The splash theme for Android 13+ `SplashScreen.setSplashScreenTheme`; 0 (Resources.ID_NULL) follows the system. */
    fun splashTheme(mode: AppThemeMode): Int = when (mode) {
        AppThemeMode.DARK -> R.style.Theme_Outlaw_SplashDark
        AppThemeMode.LIGHT -> R.style.Theme_Outlaw_SplashLight
        AppThemeMode.SYSTEM -> 0
    }
}
