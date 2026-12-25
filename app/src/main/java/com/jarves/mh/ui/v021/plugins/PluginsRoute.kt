package com.jarves.mh.ui.v021.plugins

import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import com.jarves.mh.R
import com.jarves.mh.outlaw.tool.builtin.BuiltinMcpSettings
import com.jarves.mh.outlaw.tool.builtin.RemotePresets
import com.jarves.mh.outlaw.tool.mcp.oauth.McpOAuthAndroid
import com.jarves.mh.outlaw.tool.mcp.oauth.OAuthStore
import com.jarves.mh.ui.connect.connectRemote
import com.jarves.mh.ui.connect.disconnectRemote
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Every plugin's status, read from the app's MCP settings and OAuth store (call off the main thread). */
internal fun pluginStatuses(context: android.content.Context, plugins: List<Plugin>): Map<String, PluginStatus> {
    val s = BuiltinMcpSettings.forApp(context)
    val store = McpOAuthAndroid.flow(context).store
    val connecting = McpOAuthAndroid.connecting.value
    val errors = McpOAuthAndroid.lastError.value
    return plugins.associate { p ->
        val st = runCatching { store.status(p.preset) }.getOrDefault(OAuthStore.Status.DISCONNECTED)
        val preset = RemotePresets.all.firstOrNull { it.id == p.preset }
        p.id to pluginStatus(
            p.auth, s.remoteOn(p.preset), st == OAuthStore.Status.CONNECTED,
            st == OAuthStore.Status.NEEDS_REAUTH || errors[p.preset] != null, p.preset in connecting,
            preset != null && !s.secrets.get(RemotePresets.secretSlot(preset)).isNullOrBlank(),
        )
    }
}

/**
 * « Ajouter » — always the person's own tap (a row, the page or the in-thread card), never the agent: the plugin is
 * switched on for every engine and an OAuth plugin opens its sign-in in the browser (the same path as Connecteurs).
 * A plugin whose account is still signed in (« Désactivé ») is switched back on without a new sign-in.
 */
internal fun addPlugin(context: android.content.Context, p: Plugin, status: PluginStatus) {
    if (status == PluginStatus.DISABLED) BuiltinMcpSettings.forApp(context).setRemote(p.preset, true)
    else connectRemote(context, p.preset)
}

/** « Désactiver »: off for every engine, the account kept (Antigravity's toggle). */
internal fun disablePlugin(context: android.content.Context, p: Plugin) = BuiltinMcpSettings.forApp(context).setRemote(p.preset, false)

/** « Reconnecter »: a new sign-in for the same server. */
internal fun reconnectPlugin(context: android.content.Context, p: Plugin) {
    val preset = RemotePresets.all.firstOrNull { it.id == p.preset } ?: return
    BuiltinMcpSettings.forApp(context).setRemote(p.preset, true)
    if (preset.auth == RemotePresets.AuthKind.OAUTH) McpOAuthAndroid.connect(context, preset)
}

/**
 * What the in-thread cards (n°7, n°22) need from the app; provided once by the chat ([rememberV021PluginHost]).
 * Null outside a chat: the cards then draw without buttons (never a dead button).
 */
class V021PluginHost(
    val plugins: List<Plugin>,
    val status: (String) -> PluginStatus,
    /** The person tapped « Ajouter » on a card. */
    val add: (Plugin) -> Unit,
    /** Opens the plugin's page (the parent's navigation), or null when the chat cannot. */
    val open: ((Plugin) -> Unit)?,
    val automations: AutomationHost? = null,
)

val LocalV021PluginHost = staticCompositionLocalOf<V021PluginHost?> { null }

/**
 * Opens a new conversation with [prompt] ready in the composer, not sent (a plugin's example requests). Provided once by
 * the app; null = the examples are shown as plain text (never a dead button).
 */
val LocalV021NewConversation = staticCompositionLocalOf<((String) -> Unit)?> { null }

/** A plugin's page over the chat (from the agent's card), full screen; back closes it. */
@Composable
fun PluginSheet(pluginId: String, onDismiss: () -> Unit) {
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        androidx.compose.material3.Surface(
            modifier = androidx.compose.ui.Modifier.fillMaxSize(),
            color = com.jarves.mh.ui.theme.OutlawTheme.colors.background,
        ) {
            PluginsRoute(onBack = onDismiss, backLabel = stringResource(R.string.tab_chat), initialPlugin = pluginId)
        }
    }
}

/** The chat's host: statuses refreshed after each add and while a sign-in runs. */
@Composable
fun rememberV021PluginHost(onOpenPlugin: ((String) -> Unit)?, automations: AutomationHost?): V021PluginHost {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val plugins = remember { PluginCatalog.load(context) }
    var refresh by remember { mutableIntStateOf(0) }
    val connecting by McpOAuthAndroid.connecting.collectAsState()
    var statuses by remember { mutableStateOf<Map<String, PluginStatus>>(emptyMap()) }
    LaunchedEffect(refresh, connecting) { statuses = withContext(Dispatchers.IO) { runCatching { pluginStatuses(context, plugins) }.getOrDefault(emptyMap()) } }
    return remember(statuses, plugins, onOpenPlugin, automations) {
        V021PluginHost(
            plugins,
            status = { id -> statuses[id] ?: PluginStatus.AVAILABLE },
            add = { p -> scope.launch { withContext(Dispatchers.IO) { addPlugin(context, p, statuses[p.id] ?: PluginStatus.AVAILABLE) }; refresh++ } },
            open = onOpenPlugin?.let { o -> { p: Plugin -> o(p.id) } },
            automations = automations,
        )
    }
}

/**
 * The « Plugins » destination (drawer row, like Connecteurs): the catalogue, then a plugin's page. [onNewConversation]
 * opens a new conversation with an example request ready in the composer, not sent.
 */
@Composable
fun PluginsRoute(
    onBack: (() -> Unit)?,
    backLabel: String,
    onNewConversation: ((String) -> Unit)? = LocalV021NewConversation.current,
    initialPlugin: String? = null,
) {
    val context = LocalContext.current
    val uri = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    val plugins = remember { PluginCatalog.load(context) }
    var open by rememberSaveable { mutableStateOf(initialPlugin) }
    var refresh by remember { mutableIntStateOf(0) }
    val connecting by McpOAuthAndroid.connecting.collectAsState()
    var statuses by remember { mutableStateOf<Map<String, PluginStatus>>(emptyMap()) }
    LaunchedEffect(refresh, connecting) { statuses = withContext(Dispatchers.IO) { runCatching { pluginStatuses(context, plugins) }.getOrDefault(emptyMap()) } }
    val status = { id: String -> statuses[id] ?: PluginStatus.AVAILABLE }
    fun io(block: () -> Unit) { scope.launch { withContext(Dispatchers.IO) { runCatching(block) }; refresh++ } }
    val current = open?.let { PluginCatalog.byId(plugins, it) }
    if (current == null) {
        PluginsScreen(
            plugins, status,
            onOpen = { open = it.id },
            onAdd = { p -> io { addPlugin(context, p, status(p.id)) } },
            onBack = onBack, backLabel = backLabel,
        )
    } else {
        PluginPage(
            current, status(current.id),
            onAdd = { io { addPlugin(context, current, status(current.id)) } },
            onEnable = { io { addPlugin(context, current, PluginStatus.DISABLED) } },
            onDisable = { io { disablePlugin(context, current) } },
            onRemove = { io { disconnectRemote(context, current.preset) } },
            onReconnect = { io { reconnectPlugin(context, current) } },
            onPrompt = onNewConversation?.let { go -> { text: String -> onBack?.invoke(); go(text) } },
            onSite = { runCatching { uri.openUri(current.site) } },
            onBack = { if (initialPlugin != null && open == initialPlugin && onBack != null) onBack() else open = null },
            backLabel = if (initialPlugin != null && onBack != null) backLabel else stringResource(R.string.v021p_title),
        )
    }
}
