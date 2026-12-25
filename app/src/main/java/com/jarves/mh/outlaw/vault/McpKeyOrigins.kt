package com.jarves.mh.outlaw.vault

import org.json.JSONObject
import java.io.File
import java.util.WeakHashMap

/**
 * MCPX-A7-c (RV-MCPX3 SHOULD-1): app-side record of which MCP server URL a request_secret key (`vault:mcp/<slot>`) is
 * bound to. The slot is name-derived and a guest can write a USER entry with any name, so the name alone is not a
 * binding: the first URL the key is resolved for after the person stored it in the vault card (storing resets the
 * record) is recorded, per vault, and any other URL is refused. The app vault's record lives in the app's private files
 * ([appFile], outside the Linux guest). Holds URLs only, never a value.
 */
object McpKeyOrigins {
    /** Set by [KeystoreSecretVault.forApp]: where the app vault's record persists. */
    @Volatile var appFile: File? = null
    private val maps = WeakHashMap<SecretVault, MutableMap<String, String>>()

    private fun m(v: SecretVault): MutableMap<String, String> = maps.getOrPut(v) {
        LinkedHashMap<String, String>().also { out ->
            fileOf(v)?.takeIf { it.isFile }?.let { f -> runCatching { JSONObject(f.readText()).let { o -> o.keys().forEach { k -> out[k] = o.getString(k) } } } }
        }
    }

    private fun fileOf(v: SecretVault): File? = if (v is KeystoreSecretVault) appFile else null

    private fun save(v: SecretVault) { val f = fileOf(v) ?: return; runCatching { f.writeText(JSONObject(m(v) as Map<*, *>).toString()) } }

    /** True when [url] is the URL recorded for [h] in [vault] (recording it when none is). */
    fun bindOrCheck(vault: SecretVault, h: SecretHandle, url: String): Boolean = synchronized(maps) {
        val rec = m(vault)[h.ref]
        if (rec == null) { m(vault)[h.ref] = url; save(vault); true } else rec == url
    }

    fun recorded(vault: SecretVault, h: SecretHandle): String? = synchronized(maps) { m(vault)[h.ref] }

    /** The person (re)stored the key: its next use records its server again. */
    fun forget(vault: SecretVault, h: SecretHandle) = synchronized(maps) { if (m(vault).remove(h.ref) != null) save(vault) }
}
