package com.jarves.mh.runtime

import android.os.Bundle

/**
 * 0.2.0 AC1: the ongoing notification while an agent works — « Jules travaille… », the step below, « Arrêter » — asked as
 * a Live Update on Android 16 (promoted ongoing: lock screen and status chip). Below Android 16, or when the system does
 * not promote it, it stays the normal ongoing notification with the same words and the same Stop.
 */
object LiveWorkNotice {
    /** Notification.EXTRA_REQUEST_PROMOTED_ONGOING (API 36), as its string so older SDKs read the same bytes. */
    const val EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"
    /** Notification.EXTRA_SHORT_CRITICAL_TEXT (API 36): the status-bar chip's few characters. */
    const val EXTRA_SHORT_CRITICAL_TEXT = "android.shortCriticalText"
    const val PROMOTED_SDK = 36

    /** « Jules travaille… » when the turn is an agent's, else the app's own title. */
    fun title(agent: String?, working: String, fallback: String): String =
        agent?.trim()?.takeIf { it.isNotEmpty() }?.let { runCatching { String.format(working, it) }.getOrNull() } ?: fallback

    /** The chip: « 3/5 » from « Étape 3 sur 5 · 1 min » style counters (digits only, never words). */
    fun chip(step: Int?, total: Int?): String? = when {
        step == null || step <= 0 -> null
        total != null && total >= step -> "$step/$total"
        else -> step.toString()
    }

    /** The Live Update request (Android 16+ only); null below, so older phones get the normal ongoing notification. */
    fun extras(sdk: Int, chip: String?): Bundle? {
        if (sdk < PROMOTED_SDK) return null
        return Bundle().apply {
            putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, true)
            chip?.let { putString(EXTRA_SHORT_CRITICAL_TEXT, it) }
        }
    }

    /**
     * 0.2.3 (OpenMausBot's live work in the notch, AGENT_SCREENS_023 #23): a determinate bar « step of total » when the
     * turn counts its steps, an indeterminate one while it works without a count; (max, progress, indeterminate).
     */
    fun progress(step: Int?, total: Int?): Triple<Int, Int, Boolean> = when {
        step != null && total != null && total > 0 && step in 0..total -> Triple(total, step, false)
        else -> Triple(0, 0, true)
    }
}
