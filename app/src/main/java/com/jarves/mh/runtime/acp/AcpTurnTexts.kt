package com.jarves.mh.runtime.acp

import com.jarves.mh.R

/**
 * beta-4 F3 (Gemini critic round): what an ACP turn that cannot run says, and what its failure text may never carry.
 * Pure, so the bridge's choices are tested on the JVM.
 */
object AcpTurnTexts {
    /** Critic M1: a key engine (Gemini CLI, Hermes, OpenClaw) with no saved key is not started at all. */
    fun keyMissing(profile: AcpEngineProfile, token: String?): Boolean = profile.signIn == AcpSignIn.PROVIDER_KEY && token.isNullOrBlank()

    /** The sentence for a provider refusal; each takes the engine's name as %1$s. */
    fun providerErrorRes(error: AcpProviderError): Int = when (error) {
        AcpProviderError.KEY_REFUSED -> R.string.f3_acp_key_refused
        AcpProviderError.QUOTA -> R.string.f3_acp_quota
    }

    /** A Google API key as Google issues it. */
    private val GOOGLE_KEY = Regex("""AIza[0-9A-Za-z_\-]{35}""")

    /**
     * Critic S1: failure text (an agent's stderr tail, an RPC message) goes into the chat and the notification; the saved
     * key and any Google-shaped key in it become « *** ». Secrets shorter than 8 characters are ignored, so a blank or
     * odd value never eats ordinary words.
     */
    fun scrub(text: String, secrets: Collection<String?>): String {
        var out = text
        secrets.filterNotNull().map { it.trim() }.filter { it.length >= 8 }.sortedByDescending { it.length }.forEach { out = out.replace(it, "***") }
        return GOOGLE_KEY.replace(out, "***")
    }
}
