package com.jarves.mh.outlaw.tool.mcp

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.tool.ApprovalAsk
import com.jarves.mh.outlaw.tool.ApprovalPort
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.ApprovalVerdict
import com.jarves.mh.tools.ApprovalKind
import com.jarves.mh.tools.McpServer
import com.jarves.mh.tools.McpTransport
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/**
 * RV-H3 MUST 3 — the person's explicit yes before a project-declared MCP server (`.outlaw/mcp.json`, shipped with the
 * repo) is launched for the first time.
 *
 * - Plan: never launched, never asked.
 * - Otherwise the approval broker shows a card with the EXACT command line (or URL) and no « Toujours » button
 *   (canAlwaysAllow = false; the port also refuses an ALWAYS_LIST answer for it). Only a person's tap (card or
 *   unlocked notification) counts; deny, timeout, error, stop = not launched.
 * - A yes is remembered per project + a hash of everything that launches the server (transport, command, args, env,
 *   url, headers) in [store], an app-private file the guest cannot write; any change to the entry asks again.
 */
class ProjectMcpConsent(
    private val store: File,
    private val port: ApprovalPort,
    private val projectRoot: File,
    private val projectSlug: String,
    private val runId: () -> String,
    private val mode: () -> ProjectApprovalMode,
    private val timeoutMs: Long = 5 * 60_000L,
) {
    suspend fun allow(server: McpServer): Boolean {
        if (mode() == ProjectApprovalMode.PLAN) return false
        val key = key(projectRoot, server)
        if (remembered(key)) return true
        val line = commandLine(server)
        val call = ToolCall(
            "mcp-consent-${key.take(12)}",
            TOOL_NAME,
            JSONObject().put("server", server.name).put("command", line).toString(),
        )
        val preview = ApprovalPreview(
            kind = if (server.transport == McpTransport.HTTP) ApprovalKind.NETWORK else ApprovalKind.COMMAND,
            summary = "Démarrer le serveur MCP « ${server.name} » déclaré par le projet ($PROJECT_FILE)",
            commandOrPath = line,
            canAlwaysAllow = false,
        )
        // RV-H3b SHOULD 6: an error or a failed port is "no", but the RUN's own cancellation propagates (ensureActive),
        // and this call's own timeout still becomes null through withTimeoutOrNull.
        val verdict = withTimeoutOrNull(timeoutMs) {
            try {
                port.ask(ApprovalAsk(runId(), projectSlug, call, preview))
            } catch (e: CancellationException) {
                currentCoroutineContext().ensureActive()
                null
            } catch (e: Exception) {
                null
            }
        }
        // A person's tap (card or unlocked notification); the « Toujours » list never consents to a project server.
        val personSaidYes = verdict is ApprovalVerdict.Allowed && verdict.source.byPerson
        if (personSaidYes) remember(key)
        return personSaidYes
    }

    @Synchronized private fun remembered(key: String): Boolean =
        runCatching { store.isFile && store.readLines().any { it.trim() == key } }.getOrDefault(false)

    @Synchronized private fun remember(key: String) {
        runCatching {
            store.parentFile?.mkdirs()
            store.appendText(key + "\n")
        }
    }

    companion object {
        const val TOOL_NAME = "mcp_project_server"
        const val PROJECT_FILE = McpServers.PROJECT_FILE

        /**
         * MX: whether the person already said yes to this exact entry of [projectRoot] — a tap on the card, or the entry
         * typed and saved by the person in the app ([recordPersonAdded]). An entry shipped in a repo and never approved is
         * not: Claude Code and the ACP engines are only ever handed remembered project servers.
         */
        fun rememberedIn(store: File, projectRoot: File, server: McpServer): Boolean {
            val k = key(projectRoot, server)
            return runCatching { store.isFile && store.readLines().any { it.trim() == k } }.getOrDefault(false)
        }

        /** MX: the person typed this exact entry in the app and saved it — their explicit yes, like a tap on the card. */
        @Synchronized fun recordPersonAdded(store: File, projectRoot: File, server: McpServer) {
            if (rememberedIn(store, projectRoot, server)) return
            runCatching {
                store.parentFile?.mkdirs()
                store.appendText(key(projectRoot, server) + "\n")
            }
        }

        /** What the card shows: the exact command line for stdio, the URL for HTTP. */
        fun commandLine(server: McpServer): String =
            if (server.transport == McpTransport.HTTP) server.url
            else (listOf(server.command) + server.args).joinToString(" ") { a -> if (a.isEmpty() || a.any { it.isWhitespace() || it == '\'' || it == '"' }) "'" + a.replace("'", "'\\''") + "'" else a }

        /** Project (canonical path) + every field that changes what runs or where it connects. */
        fun key(projectRoot: File, server: McpServer): String {
            val o = JSONObject()
                .put("project", runCatching { projectRoot.canonicalPath }.getOrDefault(projectRoot.absolutePath))
                .put("name", server.name)
                .put("transport", server.transport.name)
                .put("command", server.command)
                .put("args", JSONArray(server.args))
                .put("env", JSONObject(server.env.toSortedMap()))
                .put("url", server.url)
                .put("headers", JSONObject(server.headers.toSortedMap()))
            val d = MessageDigest.getInstance("SHA-256").digest(o.toString().toByteArray())
            return d.joinToString("") { "%02x".format(it) }
        }
    }
}
