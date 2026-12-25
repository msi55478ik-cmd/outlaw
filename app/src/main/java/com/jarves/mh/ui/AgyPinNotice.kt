package com.jarves.mh.ui

import androidx.annotation.StringRes
import com.jarves.mh.R

/**
 * OUTLAW 0.2.2 F. The cause of the stray « Antigravity CLI remis sur sa version fixée » toast: the app-start check
 * (MainViewModel.refreshAntigravityAtStartup) reinstalls the pinned Antigravity build in the background when another
 * version is found, and toasted when it was done — a turn started in the meantime (or the app came back while a turn ran)
 * saw a message nobody asked for, about a version nobody chose. Rule: a message about the pinned version is said only
 * after the person's own action (a « Vérifier » or « Mettre à jour » they tapped), in plain words (« Antigravity est
 * revenu à la version stable »); the start-up repair says nothing (it is logged in the diagnostics).
 */
object AgyPinNotice {
    @StringRes
    fun toast(restored: Boolean, userAction: Boolean): Int? = if (restored && userAction) R.string.hci_agy_auto_updated else null
}
