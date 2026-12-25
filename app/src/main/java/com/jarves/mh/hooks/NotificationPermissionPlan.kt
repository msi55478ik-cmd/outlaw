package com.jarves.mh.hooks

/**
 * ADR 0007 §5 — how the approvals notification permission is obtained, per flavor, decided without Android.
 * - Play (targetSdk ≥ 33) on Android ≥ 13: a runtime POST_NOTIFICATIONS request from the Poste one-time card.
 * - Sideload (targetSdk 28, the itel) on Android ≥ 13: the app cannot request it; the system prompts when the first
 *   channel is created, so the channel is created at the first mission start; if denied, the card opens the app's
 *   notification settings.
 * - Android ≤ 12: granted at install; only a disabled channel/app needs the settings card.
 */
object NotificationPermissionPlan {
    enum class Action {
        /** Nothing to show. */
        NONE,

        /** Play flavor: Poste card « Active les notifications… » → runtime request. */
        REQUEST_RUNTIME,

        /** Sideload flavor: create the channel now (first mission start); the system shows its own prompt. */
        CREATE_CHANNEL_FOR_SYSTEM_PROMPT,

        /** Denied or disabled: Poste card → the app's notification settings. */
        OPEN_SETTINGS,
    }

    /**
     * @param sdkInt the device's Android API level.
     * @param targetSdk the app's targetSdk (28 sideload, 36 Play).
     * @param granted POST_NOTIFICATIONS granted (always true below API 33) and notifications enabled.
     * @param channelCreated the approvals channel exists already (the system prompt, if any, has been shown).
     * @param askedBefore the runtime request was already shown once (Play) — a second refusal goes to settings.
     * @param missionStarting a mission is starting now (the moment the sideload channel is useful).
     */
    fun next(sdkInt: Int, targetSdk: Int, granted: Boolean, channelCreated: Boolean, askedBefore: Boolean, missionStarting: Boolean): Action = when {
        granted -> if (!channelCreated && missionStarting) Action.CREATE_CHANNEL_FOR_SYSTEM_PROMPT else Action.NONE
        sdkInt < 33 -> Action.OPEN_SETTINGS
        targetSdk >= 33 -> if (askedBefore) Action.OPEN_SETTINGS else Action.REQUEST_RUNTIME
        !channelCreated -> if (missionStarting) Action.CREATE_CHANNEL_FOR_SYSTEM_PROMPT else Action.NONE
        else -> Action.OPEN_SETTINGS
    }
}
