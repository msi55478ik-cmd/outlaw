package com.jarves.mh.outlaw.tool.builtin

import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.tools.ApprovalKind
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.outlaw.vault.SecretRequest
import com.jarves.mh.outlaw.vault.SecretRequestResult
import com.jarves.mh.outlaw.vault.SecretRequester
import org.json.JSONObject

/**
 * MCPX-A6 (plan §3.1): `request_secret` puts the in-chat vault card in front of the person. The card stores the typed
 * value in the vault itself; this tool only ever sees a handle (`vault:<ns>/<slot>`) or a status, so the value never
 * reaches the model, the journal, a reply file or a ToolOutcome. READ access like `ask_user`: the person's own typing
 * IS the answer, nothing runs or is approved on their behalf.
 */
class RequestSecretTool(private val requester: SecretRequester) : Tool {
    override val spec = ToolSpec(
        NAME,
        "Ask the person for an API key or token through Outlaw's secure vault card. You never see the value: you get a " +
            "handle like vault:mcp/higgsfield to put where the key goes (an MCP server's HTTP header; only the server it was requested for receives it); Outlaw substitutes " +
            "it at the network edge. Never ask the person to paste a key in the chat. Never send the person to Settings to add " +
            "a key: this card is the way, it shows in the chat and checks the key. If the person closes the card, do not ask " +
            "for the key another way.",
        """{"type":"object","properties":{"service":{"type":"string","description":"Who the key is for, e.g. Higgsfield"},""" +
            """"label":{"type":"string","description":"Name of the field, e.g. API key"},""" +
            """"purpose":{"type":"string","description":"One sentence the person reads: why the key is needed"},""" +
            """"kind":{"type":"string","enum":["api_key","oauth"]},"mcp_server":{"type":"string"},""" +
            """"host":{"type":"string","description":"The service's API host the key is for, e.g. integrate.api.nvidia.com (shown on the card)"}},""" +
            """"required":["service","purpose"]}""",
        ToolAccess.READ,
    )

    override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview =
        ApprovalPreview(ApprovalKind.OTHER, "request_secret", call.argumentsJson.take(200), canAlwaysAllow = false)

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val a = runCatching { JSONObject(call.argumentsJson.ifBlank { "{}" }) }.getOrNull()
            ?: return error("arguments are not a JSON object; example: {\"service\":\"Higgsfield\",\"purpose\":\"generate images\"}")
        val service = a.optString("service").trim().take(80)
        if (service.isEmpty()) return error("missing \"service\"; example: {\"service\":\"Higgsfield\",\"purpose\":\"generate images\"}")
        val mcp = a.optString("mcp_server").trim().takeIf { it.isNotEmpty() }
        val kind = if (a.optString("kind").equals("oauth", ignoreCase = true)) SecretRequest.Kind.OAUTH else SecretRequest.Kind.API_KEY
        val req = SecretRequest(
            service = service,
            label = a.optString("label").trim().take(80),
            purpose = a.optString("purpose").trim().take(300),
            kind = kind,
            namespace = if (mcp != null) "mcp" else "user",
            slot = slotFor(mcp ?: service),
            mcpServer = mcp,
            host = hostOf(a.optString("host")),
            projectId = context.projectId,
            projectName = context.projectSlug,
        )
        return when (val r = requester.request(req)) {
            // 0.2.5: the model gets the handle and whether the key was checked — never a character of it, not even the
            // last four; the chat line is « Clé X enregistrée ••••1a2b ».
            is SecretRequestResult.Stored -> ToolOutcome(
                JSONObject().put("status", "stored").put("handle", r.handle.ref).put("verified", r.verified)
                    .put("use", "Put ${r.handle.ref} where the key goes; Outlaw resolves it at the network edge.").toString().replace("\\/", "/"),
                "Clé $service enregistrée " + com.jarves.mh.outlaw.vault.KeyCardFlow.mask(r.last4),
            )
            is SecretRequestResult.OAuthConnected -> ToolOutcome(
                JSONObject().put("status", "connected").put("handle", r.handle.ref).toString().replace("\\/", "/"),
                "Connecté à $service",
            )
            SecretRequestResult.Expired -> ToolOutcome(
                JSONObject().put("status", "expired")
                    .put("note", "Nobody answered the key card. You may send it once more; never ask for the key in the chat or send the person to Settings.")
                    .toString().replace("\\/", "/"),
                "Clé de $service : demande expirée",
            )
            SecretRequestResult.Cancelled -> ToolOutcome(
                JSONObject().put("status", "cancelled").put("note", "The person cancelled; do not ask for the key in the chat.").toString().replace("\\/", "/"),
                "Clé de $service : annulé",
            )
        }
    }

    private fun error(message: String) = ToolOutcome("$NAME: $message", "$NAME : arguments invalides", isError = true)

    companion object {
        const val NAME = "request_secret"

        /** 0.2.0: the host shown on the card — a bare host name (letters, digits, dots, dashes), else nothing. */
        fun hostOf(raw: String?): String? = raw?.trim()?.removePrefix("https://")?.removePrefix("http://")?.substringBefore('/')
            ?.lowercase()?.takeIf { it.length in 3..120 && Regex("""[a-z0-9]([a-z0-9-]*[a-z0-9])?(\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+""").matches(it) }

        /** A slot the handle grammar accepts: lowercase letters/digits, '-' inside, ends on a letter or digit. */
        fun slotFor(name: String): String =
            name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40).trim('-').ifEmpty { "key" }
    }
}
