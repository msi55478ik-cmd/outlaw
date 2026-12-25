package com.jarves.mh.hooks

import com.jarves.mh.tools.ApprovalRequest
import com.jarves.mh.tools.HookEvent
import com.jarves.mh.tools.HookRule
import com.jarves.mh.tools.HooksRepository
import com.jarves.mh.tools.HooksState
import com.jarves.mh.tools.ToolError
import com.jarves.mh.tools.ToolErrorKind
import com.jarves.mh.tools.ToolResult
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * [HooksRepository] for one project over agy's hooks.json files: the project's `.agents/hooks.json`
 * (scope "p", where new rules and the managed approval hook go) and the first existing global file
 * agy looks up (`~/.gemini/antigravity-cli/hooks.json`, `~/.gemini/hooks.json`,
 * `~/.gemini/config/hooks.json`; scope "u0".."u2"). Approval mode = the managed "outlaw-approval"
 * PreToolUse hook running [ApprovalProtocol.SCRIPT]; requests flow through the shared [broker].
 */
class AgyHooksRepository(
    private val slug: String,
    private val projectDir: File,
    /** Host path of the Linux HOME (`/root`), or null when Linux is not installed. */
    private val linuxHome: () -> File?,
    private val broker: ApprovalBroker,
    scope: CoroutineScope,
    /** How git inside Linux runs the clean filter (tests run it on the host). */
    private val gitCleanCommand: String = GitHookShield.GUEST_CLEAN_COMMAND,
    /** 0.4.1 m12: the app-private folder holding the approval choice (outside Linux); null = Linux only (old tests). */
    private val appModeDir: File? = null,
    /** A2: the project's 0.5 mode (ProjectSettingsRepository.approvalMode), the ONLY approvals source; null = 0.4 record (old tests). */
    private val mode: (() -> ProjectApprovalMode)? = null,
    /** A2: stores an explicit pick in the 0.5 store (ProjectSettingsRepository.setApprovalMode). */
    private val setMode: ((ProjectApprovalMode) -> Unit)? = null,
) : HooksRepository {
    private val mutex = Mutex()
    private val _state = MutableStateFlow(HooksState(loading = true))
    override val state: StateFlow<HooksState> = _state.asStateFlow()

    override val pendingApprovals: StateFlow<List<ApprovalRequest>> = broker.pending
        .map { all -> all.filter { it.slug == slug }.map { it.request } }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    override val lateApprovals: StateFlow<List<ApprovalRequest>> = broker.late
        .map { all -> all.filter { it.slug == slug }.map { it.request } }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    override fun dismissLate(id: String) = broker.dismissLate(id)

    init { scope.launch { refresh() } }

    private fun projectFile() = File(projectDir, ".agents/hooks.json")

    private fun userFile(index: Int): File? = linuxHome()?.let { File(it, USER_FILES[index]) }

    private fun fileFor(scope: String): File? = when {
        scope == "p" -> projectFile()
        scope.startsWith("u") -> scope.drop(1).toIntOrNull()?.takeIf { it in USER_FILES.indices }?.let(::userFile)
        else -> null
    }

    private fun load(file: File): JSONObject = HooksJson.read(file.takeIf { it.isFile }?.readText())

    private fun save(file: File, root: JSONObject) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, ".${file.name}.tmp")
        tmp.writeText(HooksJson.write(root))
        if (!tmp.renameTo(file)) { file.writeText(tmp.readText()); tmp.delete() }
        if (file == projectFile()) shieldFromGit(root)
    }

    /** 0.4 L8: the managed hook never reaches the person's commits ([GitHookShield]). */
    private fun shieldFromGit(root: JSONObject) {
        val managed = root.has(ApprovalProtocol.HOOK_NAME)
        val own = root.keys().asSequence().any { it != ApprovalProtocol.HOOK_NAME }
        if (managed) linuxHome()?.let { home ->
            val clean = File(home, GitHookShield.HOME_CLEAN_SCRIPT)
            if (!clean.isFile || clean.readText() != GitHookShield.CLEAN_SCRIPT) {
                clean.parentFile?.mkdirs()
                clean.writeText(GitHookShield.CLEAN_SCRIPT)
                clean.setExecutable(true, false)
            }
        }
        runCatching { GitHookShield.sync(projectFile(), managed, own, gitCleanCommand) }
    }

    /** Re-reads both files and the allow list. */
    suspend fun refresh(): ToolResult<HooksState> = withContext(Dispatchers.IO) {
        mutex.withLock { reload() }
    }

    private fun reload(): ToolResult<HooksState> = runCatching {
        val project = load(projectFile())
        if (project.has(ApprovalProtocol.HOOK_NAME)) shieldFromGit(project)
        val userIndex = USER_FILES.indices.firstOrNull { userFile(it)?.isFile == true }
        val user = userIndex?.let { i -> HooksJson.rules(load(userFile(i)!!), "u$i") }.orEmpty()
        val projectRules = HooksJson.rules(project, "p")
        val managed = projectRules.firstOrNull { it.managed && it.event == HookEvent.PRE_TOOL_USE }
        // B4.4 C: only the grants still running are listed, each with its days left.
        val now = System.currentTimeMillis()
        val grants = ApprovalProtocol.live(broker.allowed(slug), now)
        val next = HooksState(
            loading = false,
            rules = projectRules + user,
            approvalMode = if (mode != null) currentMode().approvalHook else linuxHome().let { home ->
                if (home == null && appModeDir == null) managed?.enabled == true
                else ApprovalGuard.isWanted(home, projectDir, slug, appModeDir)
            },
            alwaysAllowed = grants.map { it.display },
            // Code review NIT 13: two grants with one display (another tool) never overstate: the sooner end shows.
            alwaysAllowedDaysLeft = grants.groupBy { it.display }.mapValues { (_, g) -> g.minOf { it.daysLeft(now) } },
            projectKey = slug,
        )
        _state.value = next
        ToolResult.Ok(next)
    }.getOrElse { e ->
        val err = ToolError(ToolErrorKind.OTHER, e.message.orEmpty())
        _state.update { it.copy(loading = false, error = err) }
        ToolResult.Err(err)
    }

    private suspend fun <T> edit(block: () -> ToolResult<T>): ToolResult<T> = withContext(Dispatchers.IO) {
        mutex.withLock {
            // Minor 9: hooks the person writes here stay trusted, unless the project's own were never trusted.
            val home = linuxHome()
            val wasTrusted = home != null && ProjectTrust.check(home, projectDir, "", slug) == null
            val result = runCatching(block).getOrElse { ToolResult.Err(ToolError(ToolErrorKind.OTHER, it.message.orEmpty())) }
            if (wasTrusted && result is ToolResult.Ok) runCatching { ProjectTrust.trustCurrent(home, projectDir, slug) }
            reload()
            result
        }
    }

    override suspend fun addRule(rule: HookRule): ToolResult<HookRule> = edit {
        if (rule.command.isBlank()) return@edit invalid("command")
        val root = load(projectFile())
        val added = HooksJson.addAsHook(root, "p", HooksJson.newHookName(root.keys().asSequence().toSet()), rule.copy(managed = false))
        save(projectFile(), root)
        ToolResult.Ok(added)
    }

    override suspend fun updateRule(rule: HookRule): ToolResult<HookRule> = edit {
        val ref = HooksJson.parseRef(rule.id) ?: return@edit invalid("id")
        if (ref.hook == ApprovalProtocol.HOOK_NAME) return@edit invalid("managed")
        if (rule.command.isBlank()) return@edit invalid("command")
        val file = fileFor(ref.scope) ?: return@edit unavailable()
        val root = load(file)
        val alone = HooksJson.handlerCount(root, ref.hook) == 1
        if (!HooksJson.remove(root, ref)) return@edit ToolResult.Err(ToolError(ToolErrorKind.OTHER, "rule changed on disk"))
        val name = if (alone) ref.hook else HooksJson.newHookName(root.keys().asSequence().toSet())
        val updated = HooksJson.addAsHook(root, ref.scope, name, rule.copy(managed = false))
        save(file, root)
        ToolResult.Ok(updated)
    }

    override suspend fun removeRule(id: String): ToolResult<Unit> = edit {
        val ref = HooksJson.parseRef(id) ?: return@edit invalid("id")
        if (ref.hook == ApprovalProtocol.HOOK_NAME) return@edit invalid("managed")
        val file = fileFor(ref.scope) ?: return@edit unavailable()
        val root = load(file)
        HooksJson.remove(root, ref)
        save(file, root)
        ToolResult.Ok(Unit)
    }

    override suspend fun setApprovalMode(enabled: Boolean): ToolResult<Unit> {
        if (mode == null) return setLegacyApprovalMode(enabled)
        if (linuxHome() == null) return unavailable()
        return withContext(Dispatchers.IO) {
            // RV-S4 MUST-1 (defence in depth): with the 0.5 store wired this switch never stores Auto and never rewrites
            // Plan. Auto comes only from the confirm card / mode chip; an "on" pick only narrows a non-asking mode to Demander.
            val asking = currentMode().approvalHook
            if (enabled && !asking) setMode?.invoke(ApprovalDefaults.NEW_PROJECT_MODE)
            val installed = reapplyQuietly()
            when {
                !enabled && asking -> invalid("auto-needs-confirm")
                // RV-S4 d: an "on" pick whose hook could not be installed is reported, never a silent success.
                enabled && !installed -> ToolResult.Err(ToolError(ToolErrorKind.OTHER, "approval hook install failed"))
                else -> ToolResult.Ok(Unit)
            }
        }
    }

    /** RV-S4 MUST-1: the hooks screen's « Réessayer » re-reads the files and re-applies the stored mode; it never writes a mode. */
    override suspend fun retry(): ToolResult<Unit> {
        if (mode != null) reapplyQuietly()
        val r = refresh()
        return if (r is ToolResult.Ok<*>) ToolResult.Ok(Unit) else ToolResult.Err(ToolError(ToolErrorKind.OTHER, "hooks unreadable"))
    }

    /** Re-applies the stored mode; an unreadable hooks file leaves the error on the screen, it never escapes as a crash. */
    private suspend fun reapplyQuietly(): Boolean =
        try {
            ensureGuard()
            true
        } catch (e: Exception) {
            if (e is kotlin.coroutines.cancellation.CancellationException) throw e
            false
        }

    private suspend fun setLegacyApprovalMode(enabled: Boolean): ToolResult<Unit> = edit {
        val home = linuxHome() ?: return@edit unavailable()
        // R4-M4: the choice is kept app-side; hooks.json and the script are only its installation.
        ApprovalGuard.setWanted(home, slug, enabled, appModeDir)
        if (enabled) {
            ApprovalGuard.install(home, projectDir, slug, ::save)
        } else {
            val root = load(projectFile())
            root.remove(ApprovalProtocol.HOOK_NAME)
            save(projectFile(), root)
            // Minor 2: switching asking off never approves what is waiting; it is refused.
            broker.pending.value.filter { it.slug == slug }.forEach { broker.answer(it.request.id, false, DENY_REASON_MODE_OFF) }
        }
        ToolResult.Ok(Unit)
    }

    /**
     * R4-M4: called before each agy launch in this project. Puts a missing or stale guard back; [ApprovalGuard.Status.Failed]
     * means the turn must not start.
     */
    suspend fun ensureGuard(): ApprovalGuard.Status = withContext(Dispatchers.IO) {
        mutex.withLock {
            val m = mode
            val status = if (m == null) ApprovalGuard.ensure(linuxHome(), projectDir, slug, appModeDir, ::save)
            else ApprovalGuard.ensure(linuxHome(), projectDir, slug, currentMode(), appModeDir, ::save)
            // A2: a mode that does not ask (an explicit Auto) never leaves a request waiting: it is refused, not run.
            if (m != null && status is ApprovalGuard.Status.Off) refusePending()
            if (status is ApprovalGuard.Status.Repaired || m != null) reload()
            status
        }
    }

    /**
     * A2: the project's 0.5 mode changed (Réglages › Projets et approbations, the mode chip, the project sheet): the
     * mirror and the hook installation follow it now, not at the next launch. Never approves what is waiting.
     */
    suspend fun applyMode(): ApprovalGuard.Status = ensureGuard()

    /** A2: the 0.5 mode; an unreadable store asks (fail closed), never Auto. */
    private fun currentMode(): ProjectApprovalMode =
        runCatching { mode?.invoke() }.getOrNull() ?: ApprovalDefaults.NEW_PROJECT_MODE

    private fun refusePending() {
        broker.pending.value.filter { it.slug == slug }.forEach { broker.answer(it.request.id, false, DENY_REASON_MODE_OFF) }
    }

    override suspend fun approve(id: String, remember: Boolean): ToolResult<Unit> = edit {
        broker.answer(id, allow = true, remember = remember)
        ToolResult.Ok(Unit)
    }

    override suspend fun deny(id: String, reason: String?): ToolResult<Unit> = edit {
        broker.answer(id, allow = false, reason = reason ?: DENY_REASON)
        ToolResult.Ok(Unit)
    }

    override suspend fun forget(alwaysAllowed: String): ToolResult<Unit> = edit {
        broker.forget(slug, alwaysAllowed)
        ToolResult.Ok(Unit)
    }

    private fun invalid(what: String) = ToolResult.Err(ToolError(ToolErrorKind.INVALID_INPUT, what))
    private fun unavailable() = ToolResult.Err(ToolError(ToolErrorKind.RUNTIME_UNAVAILABLE))

    companion object {
        val USER_FILES = listOf(".gemini/antigravity-cli/hooks.json", ".gemini/hooks.json", ".gemini/config/hooks.json")
        /** What agy (the model) reads when the person refuses: plain, so it stops and asks. */
        const val DENY_REASON_MODE_OFF = "Approval mode was switched off in the Outlaw app while this waited; it was not run. Ask the user again."
        const val DENY_REASON = "The user refused this action in the Outlaw app. Do not retry it; ask the user what to do instead."
    }
}
