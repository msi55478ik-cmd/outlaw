package com.jarves.mh.outlaw.tool.mcp

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.mcp.AgentToolSet
import com.jarves.mh.outlaw.tool.ApprovalPort
import com.jarves.mh.outlaw.tool.ApprovalVerdict
import com.jarves.mh.outlaw.tool.ProcessLauncher
import com.jarves.mh.outlaw.tool.RefusalReason
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolGate
import com.jarves.mh.tools.McpServer
import com.jarves.mh.tools.impl.ExecDir
import java.io.Closeable
import java.io.File
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * v22-mcp: the app side of the bridge, one per process. [endpoint] registers a project's engine session (a random 256-bit
 * token per project AND engine session — [BridgeTokens] — kept for the process's life so a warm engine keeps working) and
 * returns the `outlaw` entry its engine config gets. The token is the only thing written into an engine's config; it opens
 * this project's tools and nothing else, and every non-read call still asks the person ([ToolGate] over the same broker as
 * the native engine). [forget] revokes a project's tokens.
 */
class OutlawBridgeHub(
    /** The project's bridged tools (connectors, safe built-ins, bridged servers), read at every tools/list and call. */
    private val tools: suspend (ToolContext) -> List<Tool>,
    /** The same set's names, cheap (nothing connected): the signature that restarts a warm engine when the set changes. */
    private val toolNames: (ToolContext) -> List<String>,
    private val port: suspend () -> ApprovalPort?,
    private val mode: (String) -> ProjectApprovalMode,
    random: SecureRandom = SecureRandom(),
) : Closeable {
    private val tokens = BridgeTokens(random)
    /** The latest bridge context per project (paths), shared by the project's engine sessions. */
    private val contexts = ConcurrentHashMap<String, ToolContext>()
    @Volatile private var server: OutlawBridgeServer? = null

    // Lives as long as the hub, across many messages: a refusal is not remembered here (the engine hears it in the result).
    private val gate = ToolGate(ApprovalPort { ask ->
        port()?.ask(ask) ?: ApprovalVerdict.Refused(RefusalReason.ERROR, "the approval broker is not running")
    }, latchRefusals = false)

    @Synchronized private fun server(): OutlawBridgeServer = server ?: OutlawBridgeServer(::session).also { server = it }

    /**
     * The `outlaw` entry for [context]'s project as engine [session] sees it ([BridgeTokens.CLAUDE], [BridgeTokens.AGY],
     * [BridgeTokens.acp]), or null when the bridge cannot start (the engine then runs without it).
     */
    fun endpoint(context: ToolContext, session: String): McpServer? = runCatching {
        contexts[context.projectId] = context
        val token = tokens.tokenFor(context.projectId, session)
        AgentToolSet.bridgeServer(server().url, token, AgentToolSet.signature(runCatching { toolNames(context) }.getOrDefault(emptyList())))
    }.getOrNull()

    /** The token's project session; null for an unknown or revoked token (the server answers 401). */
    fun session(token: String): BridgeSession? {
        val key = tokens.find(token) ?: return null
        val c = contexts[key.projectId] ?: return null
        return BridgeSession(c, { mode(c.projectId) }, gate, { tools(c) })
    }

    /** The project is gone: every engine session token of it stops working at once. */
    fun forget(projectId: String) {
        tokens.forget(projectId)
        contexts.remove(projectId)
    }

    override fun close() {
        server?.close()
        server = null
        tokens.clear()
        contexts.clear()
    }

    companion object {
        /** Set by the app wiring; the runtime bridges (Claude, agy, ACP) read it when they render an engine's config. */
        @Volatile var current: OutlawBridgeHub? = null

        /** The bridge context of a CLI turn (the same project paths the engine runs in). */
        fun contextFor(projectId: String, slug: String, hostWorkspace: File, guestWorkspace: String = "/workspace/$slug") =
            ToolContext("bridge-$slug", projectId, slug, hostWorkspace, guestWorkspace)
    }
}

/**
 * v22-mcp: the servers the bridge carries for CLI engines (the « En ligne » presets switched on and the person's servers
 * whose header holds a Coffre handle), one live [McpServers] per project, reconnected when the list changes. A project
 * entry is never started here ([McpServers] refuses a PROJECT server without consent; AgentToolSet.split drops them).
 */
class BridgedServers(
    private val launcher: ProcessLauncher,
    private val workDir: File,
    private val vault: () -> com.jarves.mh.outlaw.vault.SecretVault?,
    private val connectTimeoutMs: Long = 30_000,
    /** Milliseconds, for the dead-server backoff (a fake clock in tests). */
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private inner class Slot(val servers: McpServers, var signature: String = "") {
        val lock = Mutex()
        /** v22-mcp R2 (critic 1-S2): a server that failed is not retried on every call; capped exponential wait. */
        val backoff = ReconnectBackoff(clock)
    }
    private val slots = ConcurrentHashMap<String, Slot>()

    /** Last failures per project (a server that did not start), for diagnostics. */
    val lastFailures = ConcurrentHashMap<String, List<McpServers.Failed>>()

    suspend fun tools(context: ToolContext, servers: List<McpServer>): List<Tool> {
        if (servers.isEmpty()) { slots.remove(context.projectId)?.servers?.closeAll(); return emptyList() }
        // v22-mcp R4 (critic R3 N-6): atomic, so two first calls never build two McpServers (one would leak its processes).
        val slot = slots.computeIfAbsent(context.projectId) {
            Slot(McpServers(launcher, File(workDir, context.projectSlug.filter { it.isLetterOrDigit() || it == '-' }.ifBlank { "project" }).apply { mkdirs() }, connectTimeoutMs) { false }
                .also { it.headerVault = vault })
        }
        return slot.lock.withLock {
            val sig = servers.joinToString("|", transform = McpServers::launchKey)
            if (sig != slot.signature) { slot.servers.closeAll(); slot.signature = sig }
            // v22-mcp R3 (critic R2 S-4) / R4: a server that died after it started is a failure like one that never started:
            // relaunched on the same capped wait, not never (and not on every call). One pass, shared with NativeMcpPool.
            val (live, failed) = slot.servers.connectWithBackoff(servers, ExecDir(context.hostWorkspace, context.guestWorkspace), slot.backoff)
            lastFailures[context.projectId] = failed
            com.jarves.mh.mcp.McpStartFailures.record(failed.associate { it.server.name to it.reason }, live.map { it.server.name })
            slot.servers.tools()
        }
    }

    fun closeAll() { slots.values.forEach { runCatching { it.servers.closeAll() } }; slots.clear() }
}
