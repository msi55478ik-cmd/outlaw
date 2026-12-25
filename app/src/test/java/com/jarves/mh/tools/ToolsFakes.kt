package com.jarves.mh.tools

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update

/** In-memory [McpRepository] for tests and previews. [testOutcome] decides what "Tester" returns. */
class FakeMcpRepository(
    initial: List<McpServer> = emptyList(),
    private val testOutcome: (McpServer) -> McpTestResult = { McpTestResult.Ok(listOf("read_file", "list_dir"), 420) },
) : McpRepository {
    private val _state = MutableStateFlow(McpListState(servers = initial))
    override val state: StateFlow<McpListState> = _state

    override suspend fun list(): ToolResult<List<McpServer>> = ToolResult.Ok(_state.value.servers)

    override suspend fun add(server: McpServer): ToolResult<McpServer> {
        val taken = _state.value.servers.map { it.name }.toSet()
        val problems = McpValidation.validate(server, taken)
        if (problems.isNotEmpty()) return ToolResult.Err(ToolError(ToolErrorKind.INVALID_INPUT, problems.keys.first().name))
        val saved = server.copy(id = server.name.trim(), name = server.name.trim())
        _state.update { it.copy(servers = it.servers + saved) }
        return ToolResult.Ok(saved)
    }

    override suspend fun update(server: McpServer): ToolResult<McpServer> {
        if (_state.value.servers.none { it.id == server.id }) return ToolResult.Err(ToolError(ToolErrorKind.INVALID_INPUT, "unknown id"))
        _state.update { s -> s.copy(servers = s.servers.map { if (it.id == server.id) server else it }) }
        return ToolResult.Ok(server)
    }

    override suspend fun remove(id: String): ToolResult<Unit> {
        _state.update { s -> s.copy(servers = s.servers.filterNot { it.id == id }) }
        return ToolResult.Ok(Unit)
    }

    override suspend fun setEnabled(id: String, enabled: Boolean): ToolResult<Unit> {
        _state.update { s -> s.copy(servers = s.servers.map { if (it.id == id) it.copy(enabled = enabled) else it }) }
        return ToolResult.Ok(Unit)
    }

    override suspend fun test(id: String): McpTestResult {
        val server = _state.value.servers.firstOrNull { it.id == id }
            ?: return McpTestResult.Failed(ToolError(ToolErrorKind.INVALID_INPUT, "unknown id"))
        val result = testOutcome(server)
        _state.update { s ->
            s.copy(
                servers = s.servers.map {
                    if (it.id != id) it
                    else when (result) {
                        is McpTestResult.Ok -> it.copy(status = McpStatus.CONNECTED, toolCount = result.toolNames.size, lastError = null)
                        is McpTestResult.Failed -> it.copy(status = McpStatus.ERROR, lastError = result.error.detail ?: result.error.message)
                    }
                },
            )
        }
        return result
    }
}

/** In-memory [HooksRepository]; [answers] records every approve/deny for assertions. */
class FakeHooksRepository(
    rules: List<HookRule> = emptyList(),
    pending: List<ApprovalRequest> = emptyList(),
    approvalMode: Boolean = false,
) : HooksRepository {
    private val _state = MutableStateFlow(HooksState(rules = rules, approvalMode = approvalMode))
    private val _pending = MutableStateFlow(pending)
    override val state: StateFlow<HooksState> = _state
    override val pendingApprovals: StateFlow<List<ApprovalRequest>> = _pending
    val answers = mutableListOf<Pair<String, ApprovalDecision>>()
    private val _late = MutableStateFlow<List<ApprovalRequest>>(emptyList())
    override val lateApprovals: StateFlow<List<ApprovalRequest>> = _late

    fun hold(request: ApprovalRequest) { _pending.update { it + request } }

    /** F5: the hook stopped waiting before the « Autoriser » tap, as ApprovalBroker records it (card out, late line in). */
    fun allowTooLate(id: String) {
        val req = _pending.value.firstOrNull { it.id == id } ?: return
        _pending.update { list -> list.filterNot { it.id == id } }
        _late.update { it + req }
    }

    override fun dismissLate(id: String) { _late.update { list -> list.filterNot { it.id == id } } }

    override suspend fun addRule(rule: HookRule): ToolResult<HookRule> {
        if (rule.command.isBlank()) return ToolResult.Err(ToolError(ToolErrorKind.INVALID_INPUT, "command"))
        _state.update { it.copy(rules = it.rules + rule) }
        return ToolResult.Ok(rule)
    }

    override suspend fun updateRule(rule: HookRule): ToolResult<HookRule> {
        _state.update { s -> s.copy(rules = s.rules.map { if (it.id == rule.id) rule else it }) }
        return ToolResult.Ok(rule)
    }

    override suspend fun removeRule(id: String): ToolResult<Unit> {
        _state.update { s -> s.copy(rules = s.rules.filterNot { it.id == id && !it.managed }) }
        return ToolResult.Ok(Unit)
    }

    override suspend fun setApprovalMode(enabled: Boolean): ToolResult<Unit> {
        _state.update { it.copy(approvalMode = enabled) }
        return ToolResult.Ok(Unit)
    }

    override suspend fun approve(id: String, remember: Boolean): ToolResult<Unit> {
        val req = _pending.value.firstOrNull { it.id == id } ?: return ToolResult.Err(ToolError(ToolErrorKind.INVALID_INPUT, "unknown id"))
        answers += id to if (remember) ApprovalDecision.ALWAYS_ALLOW else ApprovalDecision.ALLOW
        if (remember) _state.update { it.copy(alwaysAllowed = it.alwaysAllowed + req.commandOrPath) }
        _pending.update { list -> list.filterNot { it.id == id } }
        return ToolResult.Ok(Unit)
    }

    override suspend fun deny(id: String, reason: String?): ToolResult<Unit> {
        answers += id to ApprovalDecision.DENY
        _pending.update { list -> list.filterNot { it.id == id } }
        return ToolResult.Ok(Unit)
    }

    override suspend fun forget(alwaysAllowed: String): ToolResult<Unit> {
        _state.update { it.copy(alwaysAllowed = it.alwaysAllowed - alwaysAllowed) }
        return ToolResult.Ok(Unit)
    }
}

/** In-memory [GitRepository]; [syncError] makes pull/push fail with that error after one progress step. */
class FakeGitRepository(
    status: GitStatus = GitStatus(branch = "main", upstream = "origin/main"),
    history: List<GitCommit> = emptyList(),
    var syncError: ToolError? = null,
    private val diffs: Map<String, String> = emptyMap(),
) : GitRepository {
    private val _state = MutableStateFlow(GitPanelState(status = status, history = history))
    override val state: StateFlow<GitPanelState> = _state
    private val current get() = requireNotNull(_state.value.status)

    override suspend fun status(): ToolResult<GitStatus> = ToolResult.Ok(current)

    override suspend fun diff(path: String, staged: Boolean): ToolResult<String> =
        ToolResult.Ok(diffs[path] ?: "--- a/$path\n+++ b/$path\n")

    private fun setFiles(files: List<GitFileChange>): GitStatus {
        val s = current.copy(files = files)
        _state.update { it.copy(status = s) }
        return s
    }

    override suspend fun stage(paths: List<String>): ToolResult<GitStatus> =
        ToolResult.Ok(setFiles(current.files.map { if (it.path in paths) it.copy(staged = true) else it }.distinct()))

    override suspend fun unstage(paths: List<String>): ToolResult<GitStatus> =
        ToolResult.Ok(setFiles(current.files.map { if (it.path in paths) it.copy(staged = false) else it }.distinct()))

    override suspend fun commit(message: String): ToolResult<GitCommit> {
        if (current.staged.isEmpty()) return ToolResult.Err(ToolError(ToolErrorKind.GIT_NOTHING_TO_COMMIT))
        val c = GitCommit(hash = "%040x".format(_state.value.history.size + 1), subject = message.lines().first(), author = "Moi", timeMillis = 0)
        _state.update { it.copy(history = listOf(c) + it.history, status = current.copy(files = current.unstaged, ahead = current.ahead + 1)) }
        return ToolResult.Ok(c)
    }

    override suspend fun log(limit: Int): ToolResult<List<GitCommit>> = ToolResult.Ok(_state.value.history.take(limit))
    override suspend fun branches(): ToolResult<List<GitBranch>> = ToolResult.Ok(listOf(GitBranch(current.branch ?: "HEAD", current = true)))

    override suspend fun checkout(branch: String): ToolResult<GitStatus> {
        if (current.files.isNotEmpty()) return ToolResult.Err(ToolError(ToolErrorKind.GIT_CONFLICT, "dirty"))
        val s = current.copy(branch = branch)
        _state.update { it.copy(status = s) }
        return ToolResult.Ok(s)
    }

    private fun sync(op: GitSyncOp): Flow<GitSyncEvent> = flow {
        val p = GitSyncEvent.Progress(op, "objects", 50)
        _state.update { it.copy(sync = p) }
        emit(p)
        val err = syncError ?: if (!current.hasRemote) ToolError(ToolErrorKind.GIT_NO_REMOTE) else null
        if (err != null) {
            _state.update { it.copy(sync = null, error = err) }
            emit(GitSyncEvent.Failed(op, err))
        } else {
            val s = if (op == GitSyncOp.PUSH) current.copy(ahead = 0) else current.copy(behind = 0)
            _state.update { it.copy(sync = null, status = s) }
            emit(GitSyncEvent.Done(op, s))
        }
    }

    override fun pull(): Flow<GitSyncEvent> = sync(GitSyncOp.PULL)
    override fun push(): Flow<GitSyncEvent> = sync(GitSyncOp.PUSH)
    override fun dismissError() { _state.update { it.copy(error = null) } }
}
