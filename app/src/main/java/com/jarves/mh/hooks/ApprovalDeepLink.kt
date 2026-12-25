package com.jarves.mh.hooks

import java.net.URI

/**
 * ADR 0007 §9 — `outlaw://mission/{project}/{mission}?focus=approval|receipt` only navigates and focuses.
 * The ids are validated against MissionIndex (lane N passes [known]); nothing in a link or an intent extra can
 * answer a request. Lane N's router consumes [Target]; this parser has no answer path by construction.
 */
object ApprovalDeepLink {
    enum class Focus { APPROVAL, RECEIPT }

    data class Target(val projectId: String, val missionId: String, val focus: Focus?)

    const val SCHEME = "outlaw"
    const val HOST = "mission"
    private val SEGMENT = Regex("[A-Za-z0-9._-]{1,120}")

    fun build(projectId: String, missionId: String, focus: Focus?): String =
        "$SCHEME://$HOST/$projectId/$missionId" + (focus?.let { "?focus=" + it.name.lowercase() } ?: "")

    /** Null for anything that is not exactly a known mission link. Unknown query keys are ignored, never acted on. */
    fun parse(link: String?, known: (projectId: String, missionId: String) -> Boolean): Target? {
        val uri = runCatching { URI(link ?: return null) }.getOrNull() ?: return null
        if (uri.scheme != SCHEME || uri.host != HOST || uri.userInfo != null || uri.port != -1) return null
        val parts = (uri.rawPath ?: return null).trim('/').split('/')
        if (parts.size != 2) return null
        val (p, m) = parts
        if (!SEGMENT.matches(p) || !SEGMENT.matches(m) || p.startsWith(".") || m.startsWith(".")) return null
        if (!known(p, m)) return null
        val focus = (uri.rawQuery ?: "").split('&').mapNotNull { kv ->
            val k = kv.substringBefore('=')
            if (k == "focus") kv.substringAfter('=', "") else null
        }.firstOrNull()?.let { f -> Focus.entries.firstOrNull { it.name.equals(f, ignoreCase = true) } }
        return Target(p, m, focus)
    }
}
