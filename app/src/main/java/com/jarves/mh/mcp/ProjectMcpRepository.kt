package com.jarves.mh.mcp

import com.jarves.mh.outlaw.tool.mcp.McpServers
import com.jarves.mh.outlaw.tool.mcp.ProjectMcpConsent
import com.jarves.mh.tools.McpListState
import com.jarves.mh.tools.McpRepository
import com.jarves.mh.tools.McpScope
import com.jarves.mh.tools.McpServer
import com.jarves.mh.tools.McpTestResult
import com.jarves.mh.tools.McpValidation
import com.jarves.mh.tools.ToolError
import com.jarves.mh.tools.ToolErrorKind
import com.jarves.mh.tools.ToolResult
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Lane MX: the MCP servers of ONE project (`<project>/.outlaw/mcp.json`, agy's JSON shape), added from the app.
 * Saving an entry is the person's explicit yes for that exact command ([ProjectMcpConsent.recordPersonAdded]); any
 * later change of command/args/env asks again on the native engine and is not handed to Claude/ACP until approved.
 * [probe] = the same MCP client the native engine uses, so « Tester » shows what the engines will see.
 */
class ProjectMcpRepository(
    private val projectRoot: File,
    private val consentStore: File,
    private val probe: suspend (McpServer) -> McpTestResult,
) : McpRepository {
    // 0.2.4 backlog 3: « loading » until the first read is done — an EMPTY first state showed the empty-state button,
    // which the skeleton then replaced mid-tap once a slow IO hop started the read (S3SheetsFlowTest's real cause).
    private val _state = MutableStateFlow(McpListState(loading = true))
    override val state: StateFlow<McpListState> = _state.asStateFlow()
    private val mutex = Mutex()
    // NET11-h (RV-NET11 SHOULD-2): written after an IO hop and read from IO and Main, so a concurrent map.
    private val lastTests = java.util.concurrent.ConcurrentHashMap<String, McpTestResult>()

    private val file: File get() = File(projectRoot, McpServers.PROJECT_FILE)

    private fun read(): List<McpServer> =
        McpConfig.servers(McpConfig.read(file.takeIf { it.isFile }?.readText())).map { s ->
            val t = lastTests[s.name]
            s.copy(
                scope = McpScope.PROJECT,
                status = when (t) { is McpTestResult.Ok -> com.jarves.mh.tools.McpStatus.CONNECTED; is McpTestResult.Failed -> com.jarves.mh.tools.McpStatus.ERROR; null -> s.status },
                toolCount = (t as? McpTestResult.Ok)?.toolNames?.size ?: s.toolCount,
                lastError = (t as? McpTestResult.Failed)?.error?.message ?: s.lastError,
            )
        }

    private fun <T> err(e: ToolError): ToolResult<T> {
        _state.update { it.copy(loading = false, error = e) }
        return ToolResult.Err(e)
    }

    override suspend fun list(): ToolResult<List<McpServer>> = withContext(Dispatchers.IO) {
        _state.update { it.copy(loading = true) }
        runCatching { read() }.fold(
            onSuccess = { list -> _state.update { it.copy(loading = false, servers = list, error = null) }; ToolResult.Ok(list) },
            onFailure = { e -> err(ToolError(ToolErrorKind.OTHER, com.jarves.mh.outlaw.tool.mcp.McpErrors.detail(e))) },
        )
    }

    private suspend fun edit(block: (JSONObject) -> Unit): ToolResult<Unit> = withContext(Dispatchers.IO) {
        mutex.withLock {
            val result: ToolResult<Unit> = runCatching {
                val f = file
                val root = McpConfig.read(f.takeIf { it.isFile }?.readText())
                block(root)
                f.parentFile?.mkdirs()
                val tmp = File(f.parentFile, ".mcp.json.tmp")
                tmp.writeText(McpConfig.write(root))
                if (!tmp.renameTo(f)) { f.writeText(tmp.readText()); tmp.delete() }
                ToolResult.Ok(Unit)
            }.getOrElse { ToolResult.Err(ToolError(ToolErrorKind.OTHER, com.jarves.mh.outlaw.tool.mcp.McpErrors.detail(it))) }
            val list = runCatching { read() }.getOrDefault(_state.value.servers)
            _state.update { it.copy(loading = false, servers = list, error = (result as? ToolResult.Err)?.error) }
            result
        }
    }

    private fun validate(server: McpServer, takenBy: String?): ToolError? {
        val taken = runCatching { read() }.getOrDefault(_state.value.servers).map { it.name }.filter { it != takenBy }.toSet()
        val problems = McpValidation.validate(server, taken)
        return if (problems.isEmpty()) null else ToolError(ToolErrorKind.INVALID_INPUT, problems.entries.joinToString { "${it.key}:${it.value}" })
    }

    override suspend fun add(server: McpServer): ToolResult<McpServer> {
        val s = server.copy(name = server.name.trim(), id = server.name.trim(), scope = McpScope.PROJECT)
        validate(s, null)?.let { return err(it) }
        // The person's yes is recorded BEFORE the entry appears in the file, so an engine reading the file never
        // sees an app-added server as unconsented (a failed write leaves only an unused yes for that exact command).
        withContext(Dispatchers.IO) { ProjectMcpConsent.recordPersonAdded(consentStore, projectRoot, s) }
        val r = edit { McpConfig.put(it, s) }
        if (r is ToolResult.Err) return r
        return _state.value.servers.firstOrNull { it.name == s.name }?.let { ToolResult.Ok(it) }
            ?: err(ToolError(ToolErrorKind.OTHER, s.name))
    }

    override suspend fun update(server: McpServer): ToolResult<McpServer> {
        val oldName = server.id.ifBlank { server.name }
        val s = server.copy(name = server.name.trim(), id = server.name.trim())
        validate(s, oldName)?.let { return err(it) }
        if (oldName != s.name) {
            val removed = remove(oldName)
            if (removed is ToolResult.Err) return removed
        }
        lastTests.remove(s.name)
        return add(s)
    }

    override suspend fun remove(id: String): ToolResult<Unit> {
        lastTests.remove(id)
        return edit { McpConfig.remove(it, id) }
    }

    override suspend fun setEnabled(id: String, enabled: Boolean): ToolResult<Unit> = edit { McpConfig.setEnabled(it, id, enabled) }

    override suspend fun test(id: String): McpTestResult {
        val server = _state.value.servers.firstOrNull { it.id == id } ?: run { list(); _state.value.servers.firstOrNull { it.id == id } }
            ?: return McpTestResult.Failed(ToolError(ToolErrorKind.INVALID_INPUT, id))
        // NET11-i (RV-NET11 SHOULD-3 / RV-FINALC SHOULD-2): one test per server at a time. A second « Tester » while the
        // first runs starts no second probe; the first test owns `testing` and clears it (NET11-f), its result wins.
        var already = false
        _state.update { st -> already = id in st.testing; if (already) st else st.copy(testing = st.testing + id) }
        if (already) return McpTestResult.Failed(ToolError(ToolErrorKind.OTHER, McpTestResult.ALREADY_RUNNING, detail = McpTestResult.ALREADY_RUNNING))
        // NET11-f (RV-FINALC MUST-1): leaving the MCP screen mid-test cancels this call (rethrow below, or withContext's
        // prompt cancellation); `testing` must still drop the id, or « Tester » stays « Test en cours… » until the app dies.
        var cleared = false
        try {
            val result = runCatching { probe(server) }.getOrElse {
                if (it is kotlinx.coroutines.CancellationException) throw it
                com.jarves.mh.outlaw.tool.mcp.McpErrors.detail(it).let { why -> McpTestResult.Failed(ToolError(ToolErrorKind.OTHER, why, detail = why)) }
            }
            lastTests[server.name] = result
            val list = withContext(Dispatchers.IO) { runCatching { read() }.getOrDefault(_state.value.servers) }
            _state.update { st -> st.copy(testing = st.testing - id, servers = list) }
            cleared = true
            return result
        } finally {
            if (!cleared) _state.update { st -> st.copy(testing = st.testing - id) }
        }
    }
}
