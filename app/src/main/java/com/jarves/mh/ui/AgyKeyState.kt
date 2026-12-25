package com.jarves.mh.ui

/** FL6: where the Gemini key check stands on the Agent screen / onboarding. */
enum class AgyKeyVerify { IDLE, VERIFYING, OK, ERROR }

/**
 * FL6: agy's Gemini API-key mode as the screens see it. [active] means agy runs on the saved key
 * (Google sign-in stays the main path; the key is a fallback the person turns on themselves).
 */
data class AgyKeyUi(
    val active: Boolean = false,
    /** Last 4 characters of the saved key, or null when none is saved. Never more of the key. */
    val savedHint: String? = null,
    val verify: AgyKeyVerify = AgyKeyVerify.IDLE,
    /** The typed error in plain French (verify == ERROR). */
    val error: String? = null,
    /** agy's own words for the error, redacted, shown whole on demand. */
    val errorRaw: String? = null,
    /** The collapsed "Autre méthode : clé API Gemini" row is open (also opened by the eligibility card). */
    val expanded: Boolean = false,
)

/**
 * AGY-FIX: Google refused the account (403 VALIDATION_REQUIRED): the "Autre méthode : clé API Gemini" row
 * opens by itself so the way out is visible, not collapsed. Nothing changes once key mode is on.
 */
internal fun agyKeyAfterRefusal(ui: AgyKeyUi): AgyKeyUi = if (ui.active || ui.expanded) ui else ui.copy(expanded = true)

/** agy can run: signed in with Google, or in Gemini API-key mode. */
val AppUiState.agyReady: Boolean
    get() = antigravityAuth.status == com.jarves.mh.runtime.AntigravityAuthStatus.SIGNED_IN || agyKey.active

/** The chat's view of agy's auth: key mode counts as signed in (no Google banner, sending allowed). */
val AppUiState.agyAuthForChat: com.jarves.mh.runtime.AntigravityAuthState
    get() = if (agyKey.active && antigravityAuth.status != com.jarves.mh.runtime.AntigravityAuthStatus.SIGNED_IN) {
        antigravityAuth.copy(status = com.jarves.mh.runtime.AntigravityAuthStatus.SIGNED_IN, message = null)
    } else {
        antigravityAuth
    }

/**
 * FL6: the model agy is started with. On the Gemini key only Gemini models exist, so a Google-mode
 * choice (Claude, GPT-OSS) left over from before the switch falls back to agy's own default.
 */
internal fun agyLaunchModel(model: String, keyMode: Boolean): String =
    if (keyMode && model.isNotBlank() && !model.trim().lowercase().startsWith("gemini")) "" else model

/** FL6: what the Gemini key UI can ask the view model (stable lambdas, no-ops in previews/tests); shared by Moteurs, onboarding and the chat. */
@androidx.compose.runtime.Immutable
data class AgyKeyActions(
    val onExpand: (Boolean) -> Unit = {},
    val onVerify: (String) -> Unit = {},
    val onUseGoogle: () -> Unit = {},
    val onForget: () -> Unit = {},
)
