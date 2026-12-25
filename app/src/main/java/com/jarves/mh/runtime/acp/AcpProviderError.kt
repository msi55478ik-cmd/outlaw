package com.jarves.mh.runtime.acp

import org.json.JSONObject

/**
 * beta-4 F3: what a provider's refusal means, read from the body an ACP agent forwards in its JSON-RPC error (Gemini CLI
 * passes Google's own JSON through as the message: `{"error":{"code":400,"status":"INVALID_ARGUMENT","details":[{"reason":
 * "API_KEY_INVALID"}]}}`). The bridge says it in the person's language; [message] is Google's sentence without the JSON.
 */
enum class AcpProviderError {
    KEY_REFUSED,
    QUOTA;

    companion object {
        /** Google's `{"error":…}`, or its array form `[{"error":…}]` (some streaming errors), else null. */
        private fun error(raw: String?): JSONObject? {
            val t = raw?.trim() ?: return null
            return runCatching {
                when {
                    t.startsWith("{") -> JSONObject(t).optJSONObject("error")
                    t.startsWith("[") -> org.json.JSONArray(t).optJSONObject(0)?.optJSONObject("error")
                    else -> null
                }
            }.getOrNull()
        }

        /**
         * [rpcCode] is the JSON-RPC error code the agent answered with: Gemini CLI 0.65.0 ends a spent quota, after its
         * own retries, with code 429 and a plain sentence (« Resource has been exhausted (e.g. check quota). »).
         *
         * Critic S2: a 403 is a refused key only when Google names the key (`API_KEY_*`); a 403 for an API switched off in
         * the key's project is not, and replacing the key would not help, so Google's own sentence stays.
         */
        fun classify(raw: String?, rpcCode: Int? = null): AcpProviderError? {
            val e = error(raw) ?: return when (rpcCode) {
                429 -> QUOTA
                401 -> KEY_REFUSED
                else -> null
            }
            val reasons = (0 until (e.optJSONArray("details")?.length() ?: 0)).mapNotNull { e.optJSONArray("details")?.optJSONObject(it)?.optString("reason") }
            val status = e.optString("status")
            return when {
                reasons.any { it.startsWith("API_KEY_") } || status == "UNAUTHENTICATED" || e.optInt("code") == 401 -> KEY_REFUSED
                status == "RESOURCE_EXHAUSTED" || e.optInt("code") == 429 -> QUOTA
                else -> null
            }
        }

        /** The provider's own sentence (« API key not valid. … »), or null when [raw] is not a provider body. */
        fun message(raw: String?): String? = error(raw)?.optString("message")?.takeIf { it.isNotBlank() }
    }
}
