package com.jarves.mh.outlaw.tool.mcp

import com.jarves.mh.outlaw.tool.ProcessLauncher
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.tools.McpServer
import com.jarves.mh.tools.McpTestResult
import com.jarves.mh.tools.ToolError
import com.jarves.mh.tools.ToolErrorKind
import com.jarves.mh.tools.impl.ExecDir
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Lane MX (RV gap: h3's [McpServers] was never constructed — the native « Outlaw » engine saw no MCP tool): one live
 * [McpServers] per project, kept across runs (an MCP server is a long-lived process), rebuilt when what is declared
 * changes. Every run hands its own [ProjectMcpConsent] (the run's broker, mode and id) for project-declared entries.
 * The tools are [McpTool]s: EXEC (stdio) / NETWORK (HTTP), never READ — they ask in « Demander », are refused in Plan.
 */
class NativeMcpPool(
    private val launcher: ProcessLauncher,
    private val guestHome: () -> File?,
    private val workDir: File,
    private val connectTimeoutMs: Long = 30_000,
    /** Lane MCP1: the remote presets « En ligne » the person switched on (OFF by default), joined to the declared list. */
    private val extraServers: () -> List<McpServer> = { emptyList() },
    /** MCPX-A7: resolves `vault:` header values at the transport edge (null = handles are sent as written). */
    private val vault: () -> com.jarves.mh.outlaw.vault.SecretVault? = { null },
    /** Milliseconds, for the dead-server backoff (a fake clock in tests). */
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private class Slot(
        val servers: McpServers,
        val consent: Array<ProjectMcpConsent?>,
        /** Project servers the person did not approve during the current pass (kept off the wait: the next run asks again). */
        val refused: MutableSet<String>,
        /** v22-mcp R4 (critic R3 S-2): the bridge's capped wait (5 s doubling to 5 min, forgotten after a minute up). */
        val backoff: ReconnectBackoff,
        var signature: String = "",
    ) {
        val lock = Mutex()
    }

    private val slots = ConcurrentHashMap<String, Slot>()

    /** Failures of the last [tools] call per project (a refused or broken server), for the run's log. */
    val lastFailures = ConcurrentHashMap<String, List<McpServers.Failed>>()

    private fun dirFor(slug: String) = File(workDir, slug.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.ifBlank { "project" })

    suspend fun tools(context: ToolContext, consent: ProjectMcpConsent): List<Tool> {
        // v22-mcp R4 (critic R3 N-6): atomic, so two first runs never build two McpServers (one would leak its processes).
        val slot = slots.computeIfAbsent(context.projectId) {
            val holder = arrayOfNulls<ProjectMcpConsent>(1)
            val refused = java.util.Collections.synchronizedSet(HashSet<String>())
            val servers = McpServers(launcher, dirFor(context.projectSlug).apply { mkdirs() }, connectTimeoutMs) { s ->
                (holder[0]?.allow(s) ?: false).also { ok -> if (!ok) refused += s.name }
            }.also { it.headerVault = vault }
            Slot(servers, holder, refused, ReconnectBackoff(clock))
        }
        return slot.lock.withLock {
            slot.consent[0] = consent
            slot.refused.clear()
            val declared = (runCatching { extraServers() }.getOrDefault(emptyList()) + slot.servers.declared(guestHome(), context.hostWorkspace)).distinctBy { it.name }
            val signature = declared.joinToString("|") { ProjectMcpConsent.key(context.hostWorkspace, it) }
            if (signature != slot.signature) {
                slot.servers.closeAll()
                slot.signature = signature
            }
            // v22-mcp R4 (critic R3 S-2): the bridge's dead-server pass. A server that died after it connected is dropped and
            // relaunched on the capped wait; one that cannot start is not retried (30 s connect) on every run. A project
            // server the person said no to is not a crash to wait out: it stays off the wait, so the next run asks again.
            val (live, failed) = slot.servers.connectWithBackoff(
                declared,
                ExecDir(context.hostWorkspace, context.guestWorkspace),
                slot.backoff,
                parked = { it.server.name !in slot.refused },
            )
            lastFailures[context.projectId] = failed
            // v22-mcp: a server that does not start shows « Erreur » on its row in Réglages › MCP.
            com.jarves.mh.mcp.McpStartFailures.record(failed.associate { it.server.name to it.reason }, live.map { it.server.name })
            slot.servers.tools()
        }
    }

    /**
     * « Tester » in the app: the same client, a throw-away connection (no consent asked — the person tapped it).
     * FINAL-c (real Galaxy S23, Android 13): « Tester » is tapped on the main thread and the HTTP path resolves the
     * host in [McpDestination.pin]; on a phone that is NetworkOnMainThreadException, surfaced as « cannot resolve … »
     * (JVM tests have no StrictMode, so they never saw it). The whole probe now runs on [Dispatchers.IO].
     */
    suspend fun probe(server: McpServer, projectRoot: File, guestRoot: String, clock: () -> Long = System::currentTimeMillis): McpTestResult =
        withContext(Dispatchers.IO) {
            val start = clock()
            val servers = McpServers(launcher, File(workDir, "probe").apply { mkdirs() }, connectTimeoutMs) { true }.also { it.headerVault = vault }
            try {
                val c = servers.connect(server, ExecDir(projectRoot, guestRoot))
                McpTestResult.Ok(c.tools.map { it.spec.name.substringAfterLast("__") }, clock() - start)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                val why = McpErrors.detail(e) // NET11-m (RV-NET11b NIT-1): the one blank-message rule
                // the raw reason also goes to the « Détails » fold of the test result (it was only visible after a reopen)
                McpTestResult.Failed(ToolError(ToolErrorKind.OTHER, why, detail = why))
            } finally {
                servers.closeAll()
            }
        }

    fun closeAll() {
        slots.values.forEach { runCatching { it.servers.closeAll() } }
        slots.clear()
    }
}
