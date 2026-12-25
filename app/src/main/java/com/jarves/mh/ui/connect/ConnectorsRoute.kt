package com.jarves.mh.ui.connect

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.jarves.mh.outlaw.connect.PluginGuide
import com.jarves.mh.outlaw.connect.ConnectorCheck
import com.jarves.mh.outlaw.connect.ConnectorEnv
import com.jarves.mh.outlaw.connect.ConnectorId
import com.jarves.mh.outlaw.connect.ConnectorStatus
import com.jarves.mh.outlaw.connect.MailAccount
import com.jarves.mh.outlaw.connect.MailPreset
import com.jarves.mh.outlaw.tool.builtin.RequestSecretTool
import com.jarves.mh.outlaw.vault.McpKeyOrigins
import com.jarves.mh.outlaw.vault.SecretHandle
import com.jarves.mh.outlaw.vault.VaultMask
import com.jarves.mh.tools.McpRepository
import com.jarves.mh.tools.McpScope
import com.jarves.mh.tools.McpServer
import com.jarves.mh.tools.McpTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The live « Connecteurs » flow: list → page, every vault / network call on [Dispatchers.IO], FLAG_SECURE while a page
 * with a secret field is on screen. MCP servers (« Ajouter un serveur MCP », Composio) are added to the SAME user MCP
 * list as Réglages › Serveurs MCP (no second MCP layer); their key is a `vault:mcp/<slot>` handle in the header, resolved
 * at the transport edge and bound to that server's URL ([com.jarves.mh.outlaw.tool.mcp.VaultBinding]).
 */
@Composable
fun ConnectorsRoute(
    onBack: (() -> Unit)?,
    mcp: McpRepository?,
    /** The back link's word: the place back really goes to (« Discussion » from the drawer, « Réglages » inside Réglages). */
    backLabel: String? = null,
    /** OpenRouter « Utiliser pour les moteurs »: adds the key to the engines' own OpenRouter key list. */
    onUseForEngines: ((ConnectorId, String) -> Unit)? = null,
    initial: ConnectorId? = null,
    /**
     * F2 (beta 3: Connecteurs replaced the old MCP screen and a project's `.outlaw/mcp.json` could no longer be edited in
     * the app): the open project (its path and name) when Connecteurs was opened from its workspace menu. It adds one row
     * that opens that project's server list — the existing editor (list, add, edit, remove, with its consent footer).
     */
    project: Pair<String, String?>? = null,
) {
    val context = LocalContext.current
    val backends = com.jarves.mh.ui.tools.LocalToolsBackends.current
    val projectRepo = remember(backends, project?.first) { project?.first?.let { p -> backends.projectMcp?.invoke(p) } }
    val env = remember { ConnectorEnv.forApp(context) }
    val scope = rememberCoroutineScope()
    var open by rememberSaveable { mutableStateOf(initial?.name) }
    var refresh by remember { mutableIntStateOf(0) }
    var ui by remember { mutableStateOf(ConnectorsUi()) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<CheckMessage?>(null) }
    val mcpState = mcp?.state?.collectAsState()?.value

    var draftUrl by rememberSaveable { mutableStateOf<String?>(null) }
    val oauthChanges = com.jarves.mh.outlaw.tool.mcp.oauth.McpOAuthAndroid.changes.collectAsState().value
    LaunchedEffect(refresh, mcpState, oauthChanges, draftUrl) {
        ui = withContext(Dispatchers.IO) {
            val own = mcpState?.servers.orEmpty().filter { it.scope == McpScope.USER && it.appPreset == null }
            val statuses = ConnectorId.entries.associateWith { env.store.status(it) }
            ConnectorsUi(
                // 0.2.0 lot I2: the catalogue apps installed on the phone (declared packages only).
                suggested = com.jarves.mh.outlaw.connect.SuggestedConnectors.suggested(
                    installed = com.jarves.mh.outlaw.connect.SuggestedConnectors.installedOn(context),
                    connected = { id -> statuses[id]?.connected == true },
                ),
                statuses = statuses,
                mailAccounts = env.store.mailAccounts(),
                mcpServers = own.map { it.name to (it.status == com.jarves.mh.tools.McpStatus.CONNECTED) },
                custom = env.custom.store.all(),
                remotes = runCatching { remoteRows(context) }.getOrDefault(emptyList()),
                mcpErrors = own.filter { it.enabled && it.status == com.jarves.mh.tools.McpStatus.ERROR }.associate { it.name to (it.lastError ?: "") },
                draftMcpUrl = draftUrl,
                localApps = LocalApps.entries.map { e ->
                    val st = runCatching { e.installed(context) }.getOrDefault(false)
                    com.jarves.mh.outlaw.connect.ConnectCatalog.LocalApp(
                        e.id,
                        e.title.ifEmpty { context.getString(com.jarves.mh.R.string.f2_local_builtin_title) },
                        installed = st == true,
                        checking = st == null,
                    )
                },
            )
        }
    }

    // F2 fix round (critic S4): Godot / Blender start « checking » after each app start; settle them once here so the
    // rows do not offer « Installer » for an engine that is installed (then re-read the list).
    LaunchedEffect(Unit) {
        // R2 NIT-6: leaving the screen cancels the checks (a cancel is never swallowed, so the next PRoot check doesn't run).
        withContext(Dispatchers.IO) {
            LocalApps.entries.forEach { e ->
                try { e.refresh(context) } catch (c: kotlinx.coroutines.CancellationException) { throw c } catch (_: Exception) { }
            }
        }
        refresh++
    }

    fun run(block: suspend () -> CheckMessage?) {
        busy = true; message = null
        scope.launch {
            val m = runCatching { block() }.getOrElse { CheckMessage(false, VaultMask.scrub(it.message ?: it.javaClass.simpleName).take(200)) }
            message = m; busy = false; refresh++
        }
    }

    fun msg(r: ConnectorCheck): CheckMessage = when (r) {
        is ConnectorCheck.Ok -> CheckMessage(true, r.account)
        is ConnectorCheck.Failed -> CheckMessage(false, r.reason)
    }

    val actions = remember(env, mcp) {
        object : ConnectorActions {
            override fun connect(id: ConnectorId, secret: CharArray, extra: Map<String, String>) = run {
                withContext(Dispatchers.IO) {
                    env.client.saveSecret(id, secret)
                    if (extra.isNotEmpty()) env.store.setStatus(id, env.store.status(id).let { it.copy(extra = it.extra + extra) })
                    msg(env.client.check(id, extra["baseUrl"]))
                }
            }
            override fun test(id: ConnectorId) = run { withContext(Dispatchers.IO) { msg(env.client.check(id)) } }
            override fun disconnect(id: ConnectorId) = run { withContext(Dispatchers.IO) { env.client.disconnect(id) }; null }
            override fun saveMail(form: MailDraftForm, password: CharArray) = run {
                withContext(Dispatchers.IO) {
                    val id = env.store.newId()
                    val handle = env.vault.store(ConnectorId.NS, "mail.$id", form.address.trim(), password, form.preset.imapHost.ifBlank { form.imapHost.trim() })
                    val acc = MailAccount(
                        id = id, label = form.address.trim(), address = form.address.trim(), displayName = form.displayName.trim(), username = form.address.trim(),
                        imapHost = if (form.preset == MailPreset.CUSTOM) form.imapHost.trim() else form.preset.imapHost,
                        imapPort = if (form.preset == MailPreset.CUSTOM) form.imapPort.toIntOrNull() ?: 993 else form.preset.imapPort,
                        smtpHost = if (form.preset == MailPreset.CUSTOM) form.smtpHost.trim() else form.preset.smtpHost,
                        smtpPort = if (form.preset == MailPreset.CUSTOM) form.smtpPort.toIntOrNull() ?: 465 else form.preset.smtpPort,
                        smtpSecurity = form.smtpSecurity, passwordRef = handle.ref, provider = form.preset,
                    )
                    try {
                        val n = env.mail.test(acc)
                        env.store.saveMailAccount(acc)
                        CheckMessage(true, acc.address + " — " + n)
                    } catch (e: Exception) {
                        // Not kept: a mailbox that does not answer is not « connected ». The password leaves the vault too.
                        env.vault.remove(handle)
                        CheckMessage(false, VaultMask.scrub(e.message ?: e.javaClass.simpleName).take(200))
                    }
                }
            }
            override fun testMail(accountId: String) = run {
                withContext(Dispatchers.IO) {
                    val acc = env.store.mailAccount(accountId) ?: return@withContext CheckMessage(false, "")
                    val n = env.mail.test(acc)
                    CheckMessage(true, acc.address + " — " + n)
                }
            }
            override fun removeMail(accountId: String) = run {
                withContext(Dispatchers.IO) {
                    env.store.mailAccount(accountId)?.let { a -> SecretHandle.parse(a.passwordRef)?.let(env.vault::remove) }
                    env.store.removeMailAccount(accountId)
                }
                null
            }
            override fun addMcp(name: String, url: String, headerName: String, headerPrefix: String, key: CharArray?) = run {
                // F2 (audit B #14): no backend says why (Linux), not just « MCP »; the key is not filed for nothing.
                val repo = mcp ?: return@run CheckMessage(false, context.getString(com.jarves.mh.ui.tools.toolErrorRes(com.jarves.mh.tools.ToolErrorKind.RUNTIME_UNAVAILABLE))).also { key?.fill('\u0000') }
                addMcpFiled(repo, env.vault, name, url, headerName, headerPrefix, key) { res -> context.getString(res) }
            }
            override fun removeMcp(name: String) = run {
                val repo = mcp ?: return@run null
                removeMcpFiled(repo, env.vault, name)
                null
            }
            override fun useForEngines(id: ConnectorId) = run {
                // F2 (audit B #14): no key says so (it was an empty failure).
                val key = withContext(Dispatchers.IO) { env.client.secret(id) } ?: return@run CheckMessage(false, context.getString(com.jarves.mh.R.string.md_reason_no_api_key, id.brand))
                onUseForEngines?.invoke(id, key)
                CheckMessage(true, "")
            }
        }
    }

    val current = ConnectorId.of(open)
    val local = open?.removePrefix(LOCAL_PAGE)?.takeIf { open?.startsWith(LOCAL_PAGE) == true }?.let { id -> LocalApps.entries.firstOrNull { it.id == id } }
    val builtin = open?.removePrefix(PLUGIN_PAGE)?.takeIf { open?.startsWith(PLUGIN_PAGE) == true }?.let { PluginGuide.Builtin.of(it) }
    if (local != null) {
        local.page { open = null; refresh++ }
    } else if (builtin != null) {
        PluginBuiltinPage(builtin, onBack = { open = null })
    } else if (open == PROJECT_PAGE && projectRepo != null) {
        com.jarves.mh.ui.tools.McpRoute(projectRepo, onBack = { open = null }, projectName = project?.second.orEmpty())
    } else if (open == CUSTOM_PAGE) {
        com.jarves.mh.ui.approval.SecureWindow()
        CustomConnectorPage(
            ui.custom, busy, message,
            onSave = { f -> run { withContext(Dispatchers.IO) { saveCustom(env, f) } } },
            onTest = { x -> run { withContext(Dispatchers.IO) { msg(env.custom.check(x)) } } },
            onRemove = { x -> run { withContext(Dispatchers.IO) { env.custom.remove(x.slug) }; null } },
            onBack = { open = null; message = null; draftUrl = null },
            prefill = draftUrl.orEmpty(),
        )
    } else if (current == null) {
        ConnectorsScreen(
            ui,
            onOpen = { open = it.name; message = null },
            onBack = onBack,
            backLabel = backLabel ?: androidx.compose.ui.res.stringResource(com.jarves.mh.R.string.cb2_back_settings),
            onOpenCustom = { open = CUSTOM_PAGE; message = null },
            onRemoteConnect = { r -> scope.launch { withContext(Dispatchers.IO) { connectRemote(context, r.id) }; refresh++ } },
            onRemoteDisconnect = { r -> scope.launch { withContext(Dispatchers.IO) { disconnectRemote(context, r.id) }; refresh++ } },
            onLocalApp = { id -> open = LOCAL_PAGE + id; message = null },
            onOpenBuiltin = { key -> open = PLUGIN_PAGE + key; message = null },
            projectServers = if (projectRepo != null) project?.second.orEmpty() else null,
            onProjectServers = { open = PROJECT_PAGE; message = null },
            onCustomUrl = { url ->
                scope.launch {
                    // « Ajouter une URL » (the one add form): OAuth when the server offers it (discovery + registration);
                    // an MCP server that wants a key → the key page; anything else → an API connector by key. Prefilled.
                    when (withContext(Dispatchers.IO) { addUrl(context, url) }) {
                        AddedUrl.OAUTH -> Unit
                        AddedUrl.MCP_KEY -> { draftUrl = url; open = ConnectorId.MCP_SERVER.name; message = null }
                        AddedUrl.API_KEY -> { draftUrl = url; open = CUSTOM_PAGE; message = null }
                    }
                    refresh++
                }
            },
        )
    } else {
        com.jarves.mh.ui.approval.SecureWindow()
        ConnectorDetailScreen(current, ui.statuses[current] ?: ConnectorStatus(false), ui, actions, onBack = { open = null; message = null }, busy = busy, message = message)
    }
}

/**
 * F2 (audit B #14, P1): « Ajouter une URL » for an MCP server. The failure said only the server's name, and a server whose
 * first test failed stayed added, in error. Now: [repo].add's own error (its sentence and detail), and a first test
 * that fails takes the server back out and [dropKey]s the key filed for it, with the test's reason. Nothing half-added.
 */
/**
 * F2 fix round (critic M1, R2 MUST-1): true when a listed server already has that name, or a name that files its key
 * under the same Coffre slot ([RequestSecretTool.slotFor]: « Mon_serveur » and « mon-serveur », two long names that
 * share their first 40 characters). The slot is what binds a key to its server, so such an add is refused.
 */
internal fun mcpNameTaken(repo: McpRepository, name: String): Boolean {
    val n = name.trim()
    val slot = RequestSecretTool.slotFor(n)
    return repo.state.value.servers.any { s ->
        s.name.equals(n, ignoreCase = true) || RequestSecretTool.slotFor(s.name) == slot || RequestSecretTool.slotFor(s.id) == slot
    }
}

/**
 * « Ajouter une URL » for an MCP server, from the name to the first test: a taken name (or slot) is refused before the
 * Coffre is touched; the key is filed under the server's slot, sent as [headerName] = [headerPrefix] + its handle; a
 * failed add or first test takes back the server and the key this call filed. A slot already filed is refused.
 */
internal suspend fun addMcpFiled(
    repo: McpRepository,
    vault: com.jarves.mh.outlaw.vault.SecretVault,
    name: String,
    url: String,
    headerName: String,
    headerPrefix: String,
    key: CharArray?,
    text: (Int) -> String,
): CheckMessage {
    val serverName = name.trim().ifBlank { "mcp" }
    if (mcpNameTaken(repo, serverName)) return CheckMessage(false, text(com.jarves.mh.R.string.d6_mcp_name_taken)).also { key?.fill('\u0000') }
    val headers = LinkedHashMap<String, String>()
    var filed: SecretHandle? = null
    if (key != null && headerName.isNotBlank()) {
        val slot = RequestSecretTool.slotFor(serverName)
        // R3 (critic R2 MUST-1, second half): a slot already filed that no listed server owns (a key request_secret filed
        // for an MCP server, a server of the other engine's list) is refused too: its key is never overwritten nor unbound.
        val h = withContext(Dispatchers.IO) {
            if (vault.exists(SecretHandle.of("mcp", slot))) return@withContext null
            val handle = vault.store("mcp", slot, serverName, key, runCatching { java.net.URI(url.trim()).host }.getOrNull().orEmpty())
            McpKeyOrigins.forget(vault, handle)
            handle
        } ?: return CheckMessage(false, text(com.jarves.mh.R.string.d6_mcp_name_taken)).also { key.fill('\u0000') }
        filed = h
        headers[headerName.trim()] = headerPrefix + h.ref
    }
    val server = McpServer(id = serverName, name = serverName, transport = McpTransport.HTTP, url = url.trim(), headers = headers, scope = McpScope.USER)
    return addMcpChecked(repo, server, text) { filed?.let { h -> withContext(Dispatchers.IO) { runCatching { vault.remove(h) } } } }
}

/**
 * Critic R3 SHOULD-1: removing an MCP server drops only the `vault:mcp/…` keys its own headers carry and its own slot
 * binds, and only when no other listed server uses them. A same-slot key it doesn't use (request_secret's, the other
 * engine's twin) stays.
 */
internal suspend fun removeMcpFiled(repo: McpRepository, vault: com.jarves.mh.outlaw.vault.SecretVault, name: String) {
    val servers = repo.state.value.servers
    val s = servers.firstOrNull { it.name == name } ?: return
    val usedByOthers = servers.filter { it.id != s.id }.flatMap { com.jarves.mh.outlaw.tool.mcp.VaultBinding.handlesIn(it) }.toSet()
    val ownSlots = listOf(s.name, s.id).filter { it.isNotBlank() }.map { RequestSecretTool.slotFor(it) }.toSet()
    val drop = com.jarves.mh.outlaw.tool.mcp.VaultBinding.handlesIn(s).filter { h -> h.namespace == "mcp" && h.slot in ownSlots && h !in usedByOthers }
    repo.remove(s.id)
    withContext(Dispatchers.IO) { drop.forEach { h -> runCatching { vault.remove(h) } } }
}

internal suspend fun addMcpChecked(
    repo: McpRepository,
    server: McpServer,
    text: (Int) -> String,
    dropKey: suspend () -> Unit,
): CheckMessage {
    fun reason(e: com.jarves.mh.tools.ToolError): String {
        val detail = VaultMask.scrub(e.message).trim().take(200)
        val sentence = text(com.jarves.mh.ui.tools.toolErrorRes(e.kind))
        return if (detail.isEmpty() || detail == sentence) sentence else "$sentence — $detail"
    }
    val added = when (val r = repo.add(server)) {
        is com.jarves.mh.tools.ToolResult.Ok -> r.value
        is com.jarves.mh.tools.ToolResult.Err -> { dropKey(); return CheckMessage(false, reason(r.error)) }
    }
    return when (val t = repo.test(added.id)) {
        is com.jarves.mh.tools.McpTestResult.Ok -> CheckMessage(true, t.toolNames.size.toString())
        is com.jarves.mh.tools.McpTestResult.Failed -> {
            repo.remove(added.id)
            dropKey()
            CheckMessage(false, reason(t.error))
        }
    }
}

private const val CUSTOM_PAGE = "custom"
private const val LOCAL_PAGE = "local:"
private const val PLUGIN_PAGE = "plugin:"
private const val PROJECT_PAGE = "project-mcp"

internal enum class AddedUrl { OAUTH, MCP_KEY, API_KEY }

/**
 * Where an address typed in « Ajouter une URL » goes: OAuth (signed in now), an MCP server asking for a key, or a plain
 * HTTPS API (the custom connector page). The probe sends no secret.
 */
internal fun addUrl(context: android.content.Context, url: String): AddedUrl {
    if (connectCustomUrl(context, url)) return AddedUrl.OAUTH
    return routeForProbe(runCatching { com.jarves.mh.mcp.McpProbe.probeHttp(url, emptyMap(), timeoutMs = 8_000) }.getOrNull())
}

/** Pure: a server that answered MCP (or asked to sign in) is an MCP server; anything else is an API. */
internal fun routeForProbe(r: com.jarves.mh.tools.McpTestResult?): AddedUrl = when {
    r is com.jarves.mh.tools.McpTestResult.Ok -> AddedUrl.MCP_KEY
    r is com.jarves.mh.tools.McpTestResult.Failed && r.error.kind == com.jarves.mh.tools.ToolErrorKind.AUTH_REQUIRED -> AddedUrl.MCP_KEY
    else -> AddedUrl.API_KEY
}

/**
 * v22-mcp: every remote MCP server the app knows (OAuth catalog, keyless presets, GitHub's key preset, the person's
 * OAuth servers added by URL) with its state for the Connecteurs list. Read off the main thread.
 */
internal fun remoteRows(context: android.content.Context): List<com.jarves.mh.outlaw.connect.ConnectCatalog.Remote> {
    val s = com.jarves.mh.outlaw.tool.builtin.BuiltinMcpSettings.forApp(context)
    val flow = com.jarves.mh.outlaw.tool.mcp.oauth.McpOAuthAndroid.flow(context)
    val connecting = com.jarves.mh.outlaw.tool.mcp.oauth.McpOAuthAndroid.connecting.value
    val errors = com.jarves.mh.outlaw.tool.mcp.oauth.McpOAuthAndroid.lastError.value
    val custom = s.customRemotes().map { it.id }.toSet()
    return com.jarves.mh.outlaw.tool.builtin.RemotePresets.all.map { p -> remoteRow(p, s, flow.store.status(p.id), p.id in connecting, errors[p.id], p.id in custom) }
}

/** One preset's state (pure; [oauth] = its OAuth status, [error] = the last sign-in failure's kind). */
internal fun remoteRow(
    p: com.jarves.mh.outlaw.tool.builtin.RemotePresets.Preset,
    s: com.jarves.mh.outlaw.tool.builtin.BuiltinMcpSettings,
    oauth: com.jarves.mh.outlaw.tool.mcp.oauth.OAuthStore.Status,
    connecting: Boolean,
    error: String?,
    custom: Boolean,
): com.jarves.mh.outlaw.connect.ConnectCatalog.Remote {
    val st = com.jarves.mh.outlaw.connect.ConnectCatalog.RemoteState.OFF
    val on = s.remoteOn(p.id)
    val startFail = com.jarves.mh.mcp.McpStartFailures.reason(p.serverName)
    val (state, why) = when {
        !on -> st to null
        p.auth == com.jarves.mh.outlaw.tool.builtin.RemotePresets.AuthKind.OAUTH -> when {
            connecting -> com.jarves.mh.outlaw.connect.ConnectCatalog.RemoteState.CONNECTING to null
            oauth == com.jarves.mh.outlaw.tool.mcp.oauth.OAuthStore.Status.CONNECTED ->
                if (startFail != null) com.jarves.mh.outlaw.connect.ConnectCatalog.RemoteState.ERROR to startFail
                else com.jarves.mh.outlaw.connect.ConnectCatalog.RemoteState.CONNECTED to null
            oauth == com.jarves.mh.outlaw.tool.mcp.oauth.OAuthStore.Status.NEEDS_REAUTH || error != null ->
                com.jarves.mh.outlaw.connect.ConnectCatalog.RemoteState.ERROR to error
            else -> st to null
        }
        p.auth == com.jarves.mh.outlaw.tool.builtin.RemotePresets.AuthKind.KEY && p.keyRequired &&
            s.secrets.get(com.jarves.mh.outlaw.tool.builtin.RemotePresets.secretSlot(p)).isNullOrBlank() -> st to null
        startFail != null -> com.jarves.mh.outlaw.connect.ConnectCatalog.RemoteState.ERROR to startFail
        // F2 (audit B #12): « Connecté » only once the server really started and listed its tools for an engine;
        // switched on and not reached yet reads « Actif ».
        com.jarves.mh.mcp.McpStartFailures.reached(p.serverName) -> com.jarves.mh.outlaw.connect.ConnectCatalog.RemoteState.CONNECTED to null
        else -> com.jarves.mh.outlaw.connect.ConnectCatalog.RemoteState.ENABLED to null
    }
    return com.jarves.mh.outlaw.connect.ConnectCatalog.Remote(
        p.id, p.title, p.auth, state, why, custom,
        keyRequired = p.auth == com.jarves.mh.outlaw.tool.builtin.RemotePresets.AuthKind.KEY && p.keyRequired,
    )
}

/** « Connecter » on a remote row: switch it on; an OAuth server opens its sign-in in the browser. */
internal fun connectRemote(context: android.content.Context, id: String) {
    val p = com.jarves.mh.outlaw.tool.builtin.RemotePresets.all.firstOrNull { it.id == id } ?: return
    com.jarves.mh.outlaw.tool.builtin.BuiltinMcpSettings.forApp(context).setRemote(id, true)
    if (p.auth == com.jarves.mh.outlaw.tool.builtin.RemotePresets.AuthKind.OAUTH) com.jarves.mh.outlaw.tool.mcp.oauth.McpOAuthAndroid.connect(context, p)
}

/** « Déconnecter »: tokens wiped from the Coffre (and revoked where the server lets us), the server off for every engine. */
internal fun disconnectRemote(context: android.content.Context, id: String) {
    val s = com.jarves.mh.outlaw.tool.builtin.BuiltinMcpSettings.forApp(context)
    val p = com.jarves.mh.outlaw.tool.builtin.RemotePresets.all.firstOrNull { it.id == id }
    if (p?.auth == com.jarves.mh.outlaw.tool.builtin.RemotePresets.AuthKind.OAUTH) com.jarves.mh.outlaw.tool.mcp.oauth.McpOAuthAndroid.disconnect(context, id)
    s.setRemote(id, false)
    if (s.customRemotes().any { it.id == id }) {
        s.removeCustomRemote(id)
        com.jarves.mh.outlaw.tool.builtin.RemotePresets.custom = s.customRemotes()
    }
}

/**
 * An https URL typed in the search: when the server publishes OAuth metadata with client registration, it becomes one
 * of the person's OAuth servers and its sign-in opens (true); otherwise false (the pasted-key page takes over).
 */
internal fun connectCustomUrl(context: android.content.Context, url: String): Boolean {
    val d = runCatching { com.jarves.mh.outlaw.tool.mcp.oauth.McpOAuth.discover(url, com.jarves.mh.outlaw.tool.mcp.oauth.UrlConnectionOAuthHttp) }.getOrNull()
        ?: return false
    if (d.server.registrationEndpoint == null) return false
    val p = com.jarves.mh.outlaw.tool.builtin.RemotePresets.customOAuth(url) ?: return false
    val s = com.jarves.mh.outlaw.tool.builtin.BuiltinMcpSettings.forApp(context)
    s.addCustomRemote(p)
    com.jarves.mh.outlaw.tool.builtin.RemotePresets.custom = s.customRemotes()
    connectRemote(context, p.id)
    return true
}
