package com.jarves.mh.ui

/**
 * IH26 (DEV121-N1): at app start, an EMPTY « Projet rapide » (no message from the person, no file of theirs) is still
 * cleaned up — but only once it is at least [EMPTY_GRACE_MILLIS] old. A quick project created a minute ago, then left
 * empty across a restart or an app update, stays where the person left it; the clutter of old empty ones still goes.
 * A timestamp in the future (clock moved back) counts as new: kept. See DECISIONS IH26-d.
 */
internal object QuickProjectCleanup {
    const val EMPTY_GRACE_MILLIS: Long = 24L * 60 * 60 * 1000

    /**
     * True when a quick project may be deleted silently: it is empty AND last touched at least 24 h ago.
     * C9: never when one of its chat files (or its chat index) could not be read ([damagedChatData]): « 0 messages »
     * then means « unreadable », not « empty », and what is left must stay on the phone.
     */
    fun shouldDelete(userMessages: Int, userFiles: Int, updatedAtMillis: Long, nowMillis: Long, damagedChatData: Boolean = false): Boolean {
        if (damagedChatData) return false
        if (userMessages > 0 || userFiles > 0) return false
        return nowMillis - updatedAtMillis >= EMPTY_GRACE_MILLIS
    }
}
