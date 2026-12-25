package com.jarves.mh.mcp

import java.util.concurrent.ConcurrentHashMap

/**
 * v22-mcp: servers that failed to START when an engine needed them (the native engine's pool, the bridge), by server
 * name, with the reason. Réglages › MCP reads it: the row shows « Erreur » and the reason is on the server's page.
 * A later successful start clears the name. Reasons are already scrubbed of secrets (McpErrors.detail) and capped.
 */
object McpStartFailures {
    private val failures = ConcurrentHashMap<String, String>()
    /** F2 (audit B #12): servers that did start and answer (connect + tools/list) in this process: a real probe. */
    private val reached: MutableSet<String> = ConcurrentHashMap.newKeySet()

    fun record(failed: Map<String, String>, started: Collection<String>) {
        started.forEach { failures.remove(it) }
        reached.addAll(started)
        reached.removeAll(failed.keys)
        // Scrubbed again here whatever the caller did: a known Coffre value or a key-shaped string never reaches the page.
        failed.forEach { (name, why) -> failures[name] = safe(why) }
    }

    fun reason(name: String): String? = failures[name]

    /** F2: true once [name] started and listed its tools for an engine in this process (cleared by a later failure). */
    fun reached(name: String): Boolean = name in reached

    internal fun safe(why: String): String =
        com.jarves.mh.outlaw.connect.KeyDetector.redact(com.jarves.mh.outlaw.vault.VaultMask.scrub(why)).take(300)

    fun clear() { failures.clear(); reached.clear() }

    /** F2 fix round (critic S3): [name]'s switch or key changed: what was observed no longer says anything about it. */
    fun forget(name: String) { failures.remove(name); reached.remove(name) }
}
