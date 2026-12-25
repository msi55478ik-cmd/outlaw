package com.jarves.mh.ui.tools

import com.jarves.mh.ui.design.ios.IosColors
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.jarves.mh.outlaw.engine.LocalEngineInstall as BlInstall
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.password
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import com.jarves.mh.ui.design.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material.icons.outlined.Info
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import com.jarves.mh.R
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.outlined.Check
import kotlinx.coroutines.launch
import com.jarves.mh.outlaw.tool.mcp.oauth.OAuthStore.Status as OAuthStatus
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.ui.draw.alpha
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.jarves.mh.ui.glass.GlassSurface
import com.jarves.mh.ui.glass.GlassKind
import com.jarves.mh.ui.glass.GlassSectionTitle
import com.jarves.mh.ui.motion.OutlawSprings
import com.jarves.mh.ui.motion.motionSpec
import com.jarves.mh.ui.motion.LocalReducedMotion
import com.jarves.mh.ui.design.SecondaryButton
import com.jarves.mh.ui.design.Radius
import com.jarves.mh.ui.theme.OutlawSizes
import com.jarves.mh.tools.McpField
import com.jarves.mh.tools.McpFieldProblem
import com.jarves.mh.tools.McpListState
import com.jarves.mh.tools.McpScope
import com.jarves.mh.tools.McpServer
import com.jarves.mh.tools.McpStatus
import com.jarves.mh.tools.McpTestResult
import com.jarves.mh.tools.McpTransport
import com.jarves.mh.tools.McpValidation
import com.jarves.mh.ui.design.PrimaryButton
import com.jarves.mh.ui.design.RowDivider
import com.jarves.mh.ui.design.RowGroup
import com.jarves.mh.ui.design.SectionLabel
import com.jarves.mh.ui.design.SegmentedChoice
import com.jarves.mh.ui.design.SkeletonRows
import com.jarves.mh.ui.design.Space
import com.jarves.mh.ui.theme.OutlawTheme
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.text.font.FontFamily
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.ios.InsetGroupedRow
import com.jarves.mh.ui.design.ios.InsetGroupedSection
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.design.ios.LargeTitleScaffold
import com.jarves.mh.ui.settings.SettingsGlassDialog
import com.jarves.mh.ui.design.ios.OutlawSwitch

/**
 * Settings › Outils › Serveurs MCP. Pure UI: [state] from [com.jarves.mh.tools.McpRepository.state],
 * [lastTests] holds the latest "Tester" answer per server id.
 */
@Composable
fun McpServersScreen(
    state: McpListState,
    onBack: () -> Unit,
    onAdd: () -> Unit,
    onOpen: (McpServer) -> Unit,
    onToggle: (McpServer, Boolean) -> Unit,
    onTest: (McpServer) -> Unit,
    onRetry: () -> Unit,
    lastTests: Map<String, McpTestResult> = emptyMap(),
    /** Lane S3b: non-null = the servers of this one project (editable, consent footer) instead of agy's global list. */
    projectName: String? = null,
    /** MCP1: non-null = the global list also shows « Intégrés » / « En ligne » above the person's servers (null = old rendering). */
    builtins: BuiltinMcpUi? = null,
    /** F2: one section alone (a Connecteurs › Applications locales page), titled by it; null = the whole list. */
    only: McpSection? = null,
) {
    val c = OutlawTheme.colors
    ToolsScaffold(header = {
        ToolsTopBar(only?.let { mcpSectionTitle(it) } ?: stringResource(R.string.d6_mcp_title), onBack, subtitle = projectName?.takeIf { it.isNotBlank() }, backLabel = stringResource(if (only != null || projectName != null) R.string.cb2_connectors_title else R.string.settings_title)) {
            if (state.servers.isNotEmpty() && only == null) {
                IconButton(onClick = onAdd) { Icon(OutlawIcons.Plus, stringResource(R.string.d6_mcp_add), tint = c.textSecondary) }
            }
        }
    }) {
        if (builtins != null) BuiltinAwareMcpList(state, builtins, lastTests, onAdd, onOpen, onToggle, onTest, onRetry, only) else if (only != null) SkeletonRows(count = 2) else when {
            state.loading && state.servers.isEmpty() -> SkeletonRows(count = 3)
            state.error != null && state.servers.isEmpty() -> Column(Modifier.padding(Space.screen)) {
                ToolErrorNote(state.error, title = stringResource(R.string.d6_mcp_load_failed)) {
                    TextButton(onClick = onRetry) { Text(stringResource(R.string.d6_retry), color = c.textPrimary, fontWeight = FontWeight.SemiBold) }
                }
            }
            state.servers.isEmpty() -> ToolsEmptyState(
                icon = Icons.Outlined.Hub,
                title = stringResource(R.string.d6_mcp_empty_title),
                body = stringResource(R.string.d6_mcp_empty_body),
            ) { PrimaryButton(stringResource(R.string.d6_mcp_add), onAdd, icon = OutlawIcons.Plus) }
            else -> LazyColumn(contentPadding = PaddingValues(bottom = Space.s6)) {
                // DSP-C2 §7: inset-grouped sections of compact rows; every row opens the server's page.
                val user = state.servers.filter { it.scope == McpScope.USER }
                val project = state.servers.filter { it.scope == McpScope.PROJECT }
                val groups = listOf(R.string.d6_mcp_section_user to user, R.string.d6_mcp_section_project to project).filter { it.second.isNotEmpty() }
                groups.forEach { (header, list) ->
                    item(key = "mcp-$header") {
                        InsetGroupedSection(header = stringResource(header)) {
                            list.forEachIndexed { i, s ->
                                McpServerRow(s, s.id in state.testing, lastTests[s.id], onOpen, onToggle, onTest)
                                if (i < list.lastIndex) IosHairline()
                            }
                        }
                    }
                }
            }
        }
    }
}

/** F2: the sections a Connecteurs › Applications locales page shows alone (built-in tools with web search, Blender, Godot). */
enum class McpSection { BUILTIN, BLENDER, GODOT }

@Composable
internal fun mcpSectionTitle(s: McpSection): String = when (s) {
    McpSection.BUILTIN -> stringResource(R.string.f2_local_builtin_title)
    McpSection.BLENDER -> "Blender"
    McpSection.GODOT -> "Godot"
}

/** The dot colour and the one status line of [server]. */
@Composable
private fun mcpStatus(server: McpServer): Pair<Color, String> {
    val c = OutlawTheme.colors
    return when {
        !server.enabled -> c.textTertiary to stringResource(R.string.d6_mcp_status_disabled)
        server.status == McpStatus.CONNECTED -> c.success to (
            server.toolCount?.let { pluralStringResource(R.plurals.d6_mcp_status_connected_tools, it, it) }
                ?: stringResource(R.string.d6_mcp_status_connected)
            )
        server.status == McpStatus.ERROR -> c.danger to stringResource(R.string.d6_mcp_status_error)
        else -> c.textTertiary to stringResource(R.string.d6_mcp_status_unknown)
    }
}

/**
 * DSP-C2 §7: one compact server row — name + transport tag, ONE status line (●), the iOS switch, a chevron to the
 * server's page. Tester / Modifier, the download hint and the error block moved to [McpServerPage].
 */
@Suppress("UNUSED_PARAMETER")
@Composable
private fun McpServerRow(
    server: McpServer,
    testing: Boolean,
    lastTest: McpTestResult?,
    onOpen: ((McpServer) -> Unit)?,
    onToggle: (McpServer, Boolean) -> Unit,
    onTest: (McpServer) -> Unit,
) {
    val c = OutlawTheme.colors
    val (dot, statusText) = mcpStatus(server)
    val line = when {
        testing -> stringResource(R.string.d6_mcp_testing)
        lastTest is McpTestResult.Ok -> stringResource(R.string.d6_mcp_test_ok, lastTest.toolNames.size, lastTest.millis)
        // v22-mcp: one word on the row (« Erreur »); the reason is on the server's page (tap the row).
        lastTest is McpTestResult.Failed -> stringResource(R.string.d6_mcp_status_error)
        else -> statusText
    }
    val alarm = server.enabled && (lastTest is McpTestResult.Failed || (lastTest == null && server.status == McpStatus.ERROR))
    val haptic = LocalHapticFeedback.current
    Row(
        Modifier.fillMaxWidth()
            .then(if (onOpen != null) Modifier.clickableRow { onOpen(server) } else Modifier)
            .heightIn(min = 44.dp)
            .padding(start = 16.dp, end = 12.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(server.name, style = IosType.body, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Spacer(Modifier.width(Space.s2))
                Text(
                    stringResource(if (server.transport == McpTransport.STDIO) R.string.d6_mcp_stdio_short else R.string.d6_mcp_http_short),
                    style = IosType.footnote,
                    color = c.textTertiary,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusDot(if (alarm) c.danger else dot)
                Spacer(Modifier.width(Space.s2))
                Text(line, style = IosType.footnote, color = if (alarm) c.danger else c.textSecondary, maxLines = if (com.jarves.mh.ui.design.isLargeText()) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis)
                if (alarm && !testing) {
                    // Outlaw 0.1.1 final, item 16: a small « Réessayer » pill beside « Erreur ».
                    Spacer(Modifier.width(Space.s2))
                    Text(
                        stringResource(R.string.chat_retry),
                        style = IosType.footnote.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold),
                        color = c.accent,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(role = Role.Button) { onTest(server) }
                            // A 48 dp target (the accessibility audit's floor), the words centred in it.
                            .heightIn(min = 48.dp)
                            .wrapContentHeight(Alignment.CenterVertically)
                            .padding(horizontal = Space.s2)
                            .testTag(MCP_RETRY_PILL_TAG),
                    )
                }
            }
        }
        Box(
            Modifier
                .padding(horizontal = Space.s2)
                .heightIn(min = 48.dp)
                .clip(CircleShape)
                .toggleable(value = server.enabled, role = Role.Switch) { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onToggle(server, it) }
                .semantics { contentDescription = server.name },
            contentAlignment = Alignment.Center,
        ) { OutlawSwitch(server.enabled, onCheckedChange = null, neutral = alarm) }
        // 2.2 fix 6 (iOS Réglages): the switch alone at the row's end; a tap on the row opens the page — no chevron too.
    }
}

/**
 * DSP-C2 §7: one server's page — what it runs, its state with the full last error, « Tester », « Modifier » (the edit
 * sheet) and « Supprimer le serveur » in red after a confirmation. [onEdit]/[onDelete] null = read-only (agy's list).
 */
/** FX111 DBL-1: « Modifier » ignores taps this long after « Tester » (a fast double-tap must not open the sheet). */
internal const val TEST_TAP_GUARD_MS = 300L
internal const val MCP_RESULT_SLOT_TAG = "mcp-result-slot"
/** Outlaw 0.1.1 final, item 16: the « Réessayer » pill of a server row in « Erreur » (Compose tests). */
internal const val MCP_RETRY_PILL_TAG = "o11f-mcp-retry"

@Composable
internal fun McpServerPage(
    server: McpServer,
    testing: Boolean,
    lastTest: McpTestResult?,
    onBack: () -> Unit,
    onTest: () -> Unit,
    onEdit: (() -> Unit)?,
    onDelete: (() -> Unit)?,
) {
    val c = OutlawTheme.colors
    var confirmDelete by remember { mutableStateOf(false) }
    if (confirmDelete && onDelete != null) {
        SettingsGlassDialog(
            title = stringResource(R.string.dspc_mcp_delete_title, server.name),
            body = stringResource(R.string.dspc_mcp_delete_body),
            confirm = stringResource(R.string.d6_delete),
            destructive = true,
            onConfirm = { confirmDelete = false; onDelete() },
            dismissLabel = stringResource(R.string.action_cancel),
            onDismiss = { confirmDelete = false },
        )
    }
    val (dot, statusText) = mcpStatus(server)
    val stdio = server.transport == McpTransport.STDIO
    // FX111 DBL-1: the caller clears the old result the moment « Tester » is tapped, before the test even reports
    // `testing`. If the result cell vanished then, « Modifier » slid up ~440 px under the finger and a fast second tap
    // opened the edit sheet. The result slot now keeps the previous answer (dimmed) for the whole test and only changes
    // size once the new answer is in; as a belt, « Modifier » ignores taps for [TEST_TAP_GUARD_MS] after « Tester ».
    var pending by remember(server.id) { mutableStateOf(false) }
    var sawTesting by remember(server.id) { mutableStateOf(false) }
    LaunchedEffect(testing, lastTest) {
        if (testing) sawTesting = true
        if (lastTest != null || (!testing && sawTesting)) { pending = false; sawTesting = false }
    }
    // FX111c (RV-FX111b MUST-1): `pending` only bridges the gap between the tap and the caller's first report. If an
    // answer equal to the previous one and the `testing` flip land in one frame, the effect keys do not change and
    // `pending` is never cleared, so it counts only while no answer is shown: any answer ends it.
    val busy = testing || (pending && lastTest == null)
    // The last real answer, remembered after each successful composition (never written during composition).
    val held = remember(server.id) { arrayOfNulls<McpTestResult>(1) }
    SideEffect { if (lastTest != null) held[0] = lastTest }
    val shownTest = if (busy && lastTest == null) held[0] else lastTest
    val stale = busy && lastTest == null && shownTest != null
    val staleCue = stringResource(R.string.d6_mcp_testing)
    val testTapAt = remember(server.id) { longArrayOf(Long.MIN_VALUE / 2) }
    val guardedTest: () -> Unit = { testTapAt[0] = android.os.SystemClock.uptimeMillis(); pending = true; onTest() }
    val guardedEdit: (() -> Unit)? = onEdit?.let { edit ->
        { if (android.os.SystemClock.uptimeMillis() - testTapAt[0] >= TEST_TAP_GUARD_MS) edit() }
    }
    LargeTitleScaffold(
        title = server.name,
        navigation = { com.jarves.mh.ui.engines.IosBackLink(stringResource(R.string.d6_mcp_title), onBack = onBack) }, // DRFIX8 (DR-DRFIX6 M2): the one back link
        grouped = true,
    ) {
        item(key = "connection") {
            InsetGroupedSection(
                header = stringResource(R.string.dspc_mcp_section_connection),
            ) {
                InsetGroupedRow(
                    title = stringResource(R.string.dspc_mcp_transport),
                    trailing = { Text(stringResource(if (stdio) R.string.d6_mcp_stdio_short else R.string.d6_mcp_http_short), style = IosType.body, color = c.textSecondary) },
                )
                McpMonoCell(
                    label = stringResource(if (stdio) R.string.dspc_mcp_command else R.string.dspc_mcp_url),
                    value = if (stdio) (listOf(server.command) + server.args).joinToString(" ") else server.url,
                )
            }
        }
        item(key = "state") {
            val error = server.lastError?.takeIf { server.status == McpStatus.ERROR && server.enabled && shownTest == null }
            InsetGroupedSection(header = stringResource(R.string.dspc_mcp_section_state)) {
                InsetGroupedRow(title = statusText, leading = { StatusDot(dot) }, divider = error != null || shownTest != null)
                Box(Modifier.alpha(if (stale) 0.45f else 1f).testTag(MCP_RESULT_SLOT_TAG).semantics { if (stale) stateDescription = staleCue }) { when (shownTest) {
                    is McpTestResult.Ok -> McpMonoCell(
                        label = stringResource(R.string.d6_mcp_test_ok, shownTest.toolNames.size, shownTest.millis),
                        value = shownTest.toolNames.joinToString(", "),
                        color = c.success,
                    )
                    is McpTestResult.Failed -> Column(Modifier.padding(horizontal = 16.dp, vertical = 11.dp)) {
                        ToolErrorNote(shownTest.error, title = stringResource(R.string.d6_mcp_test_failed), wrapDetail = true)
                    }
                    null -> if (error != null) McpMonoCell(label = stringResource(R.string.dspc_mcp_last_error), value = localizedMcpText(error), color = c.danger)
                } }
            }
        }
        item(key = "actions") {
            InsetGroupedSection {
                McpActionRow(
                    label = stringResource(if (busy) R.string.d6_mcp_testing else R.string.d6_mcp_test),
                    enabled = server.enabled && !busy,
                    divider = onEdit != null,
                    onClick = guardedTest,
                )
                // « Modifier » opens a sheet (no push): an action row, no chevron; 48 dp like every lot-C target.
                if (guardedEdit != null) McpActionRow(label = stringResource(R.string.d6_edit), divider = false, onClick = guardedEdit)
            }
        }
        if (onDelete != null) {
            item(key = "delete") {
                InsetGroupedSection {
                    McpActionRow(label = stringResource(R.string.dspc_mcp_delete), destructive = true, divider = false, onClick = { confirmDelete = true })
                }
            }
        }
    }
}

@Composable
private fun McpActionRow(label: String, divider: Boolean, onClick: () -> Unit, enabled: Boolean = true, destructive: Boolean = false) {
    val c = OutlawTheme.colors
    Column(Modifier.fillMaxWidth().then(if (enabled) Modifier.clickableRow(onClick) else Modifier)) {
        Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 11.dp), contentAlignment = Alignment.CenterStart) {
            Text(label, style = IosType.body, color = when { !enabled -> c.textTertiary; destructive -> c.danger; else -> c.textPrimary })
        }
        if (divider) IosHairline()
    }
}

@Composable
private fun McpMonoCell(label: String, value: String, color: Color? = null) {
    val c = OutlawTheme.colors
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = IosType.footnote, color = c.textSecondary)
        if (value.isNotBlank()) Text(value, style = IosType.body.copy(fontFamily = FontFamily.Monospace), color = color ?: c.textPrimary)
    }
}

internal fun Modifier.clickableRow(onClick: () -> Unit): Modifier =
    this.clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)

/** Text of a key/value map as one "KEY=value" (or "Name: value") per line, for the editor. */
internal fun Map<String, String>.toLines(separator: String): String = entries.joinToString("\n") { "${it.key}$separator${it.value}" }

/**
 * Add/edit form for one server (shown in a bottom sheet by [McpRoute]; rendered bare in screenshots).
 * Validation uses [McpValidation]; errors show after the first "Enregistrer".
 */
@Composable
fun McpServerForm(
    initial: McpServer?,
    takenNames: Set<String>,
    onSave: (McpServer) -> Unit,
    onCancel: () -> Unit,
    onDelete: (() -> Unit)? = null,
    initialShowErrors: Boolean = false,
) {
    val c = OutlawTheme.colors
    var transport by rememberSaveable { mutableStateOf(initial?.transport ?: McpTransport.STDIO) }
    var name by rememberSaveable { mutableStateOf(initial?.name ?: "") }
    var commandLine by rememberSaveable { mutableStateOf(initial?.let { (listOf(it.command) + it.args).filter(String::isNotEmpty).joinToString(" ") } ?: "") }
    var envText by rememberSaveable { mutableStateOf(initial?.env?.toLines("=") ?: "") }
    var url by rememberSaveable { mutableStateOf(initial?.url ?: "") }
    var headersText by rememberSaveable { mutableStateOf(initial?.headers?.toLines(": ") ?: "") }
    var showErrors by rememberSaveable { mutableStateOf(initialShowErrors) }
    var confirmDelete by remember { mutableStateOf(false) }

    val (command, args) = McpValidation.splitCommandLine(commandLine)
    val env = McpValidation.parsePairs(envText, '=')
    val headers = McpValidation.parsePairs(headersText, ':')
    val draft = McpServer(
        id = initial?.id ?: "",
        name = name.trim(),
        transport = transport,
        command = command,
        args = args,
        env = env.orEmpty(),
        url = url.trim(),
        headers = headers.orEmpty(),
        scope = initial?.scope ?: McpScope.USER,
        enabled = initial?.enabled ?: true,
    )
    val problems = McpValidation.validate(draft, takenNames - (initial?.name ?: "")).toMutableMap()
    if (transport == McpTransport.STDIO && env == null) problems[McpField.ENV] = McpFieldProblem.KEY_VALUE_FORMAT
    if (transport == McpTransport.HTTP && headers == null) problems[McpField.HEADERS] = McpFieldProblem.KEY_VALUE_FORMAT

    @Composable
    fun err(field: McpField): String? = if (!showErrors) null else problems[field]?.let {
        stringResource(
            when (it) {
                McpFieldProblem.REQUIRED -> R.string.d6_field_required
                McpFieldProblem.NAME_FORMAT -> R.string.d6_mcp_name_format
                McpFieldProblem.NAME_TAKEN -> R.string.d6_mcp_name_taken
                McpFieldProblem.URL_FORMAT -> R.string.d6_mcp_url_format
                McpFieldProblem.KEY_VALUE_FORMAT -> if (field == McpField.ENV) R.string.d6_mcp_env_format else R.string.d6_mcp_headers_format
            },
        )
    }

    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Space.screen).navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(Space.s3),
    ) {
        Text(
            if (initial == null || initial.id.isEmpty()) stringResource(R.string.d6_mcp_add) else stringResource(R.string.d6_mcp_edit_title, initial.name),
            style = MaterialTheme.typography.titleMedium,
            color = c.textPrimary,
            modifier = Modifier.padding(top = Space.s2).semantics { heading() },
        )
        SegmentedChoice(
            options = listOf(McpTransport.STDIO, McpTransport.HTTP),
            selected = transport,
            label = { stringResource(if (it == McpTransport.STDIO) R.string.d6_mcp_stdio else R.string.d6_mcp_http) },
            onSelect = { transport = it },
        )
        ToolsField(name, { name = it }, stringResource(R.string.d6_mcp_name), placeholder = "github", mono = true, error = err(McpField.NAME))
        if (transport == McpTransport.STDIO) {
            ToolsField(commandLine, { commandLine = it }, stringResource(R.string.d6_mcp_command), placeholder = "npx -y @modelcontextprotocol/server-github", mono = true, singleLine = false, error = err(McpField.COMMAND))
            ToolsField(envText, { envText = it }, stringResource(R.string.d6_mcp_env), placeholder = "GITHUB_TOKEN=…", mono = true, singleLine = false, minLines = 2, error = err(McpField.ENV), supporting = stringResource(R.string.d6_mcp_env_help))
        } else {
            ToolsField(url, { url = it }, stringResource(R.string.d6_mcp_url), placeholder = "https://exemple.com/mcp", mono = true, error = err(McpField.URL))
            ToolsField(headersText, { headersText = it }, stringResource(R.string.d6_mcp_headers), placeholder = "Authorization: Bearer …", mono = true, singleLine = false, minLines = 2, error = err(McpField.HEADERS), supporting = stringResource(R.string.d6_mcp_headers_help))
        }
        if (confirmDelete && onDelete != null) {
            Text(stringResource(R.string.d6_mcp_delete_confirm, initial?.name ?: ""), style = MaterialTheme.typography.bodyMedium, color = c.textPrimary)
            Row(horizontalArrangement = Arrangement.spacedBy(Space.s2)) {
                com.jarves.mh.ui.design.SecondaryButton(stringResource(R.string.d6_cancel), { confirmDelete = false }, Modifier.weight(1f))
                androidx.compose.material3.Button(
                    onClick = onDelete,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    shape = com.jarves.mh.ui.design.Radius.shapeS,
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = c.danger, contentColor = androidx.compose.ui.graphics.Color.White),
                ) { Text(stringResource(R.string.d6_delete), fontWeight = FontWeight.Bold) }
            }
        } else {
            FormActions(
                onCancel = onCancel,
                saveLabel = stringResource(R.string.d6_save),
                delete = if (onDelete != null) {
                    {
                        TextButton(onClick = { confirmDelete = true }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(stringResource(R.string.d6_delete), color = c.danger, fontWeight = FontWeight.SemiBold)
                        }
                    }
                } else null,
                onSave = {
                    showErrors = true
                    if (problems.isEmpty()) onSave(draft)
                },
            )
        }
        Spacer(Modifier.padding(bottom = Space.s4))
    }
}

// ---- MCP1 « MCP préinstallés » ----

/** What the global MCP list shows above the person's own servers: the in-process built-ins and the remote presets. */
data class BuiltinMcpUi(
    val builtins: List<Pair<String, Boolean>>,
    val remotes: List<RemoteMcpUi>,
    val search: com.jarves.mh.outlaw.tool.builtin.SearchProvider,
    val searchKeySet: Boolean,
    val githubReadOnly: Boolean,
    val onBuiltin: (String, Boolean) -> Unit = { _, _ -> },
    val onRemote: (String, Boolean) -> Unit = { _, _ -> },
    val onGithubReadOnly: (Boolean) -> Unit = {},
    /** provider + key: null = keep the saved key, "" = remove it. */
    val onSearch: (com.jarves.mh.outlaw.tool.builtin.SearchProvider, String?) -> Unit = { _, _ -> },
    /** preset id + key: "" = remove it. */
    val onRemoteKey: (String, String) -> Unit = { _, _ -> },
    /** MCPX-B: OAuth presets — open the browser to connect / wipe the tokens. */
    val onOAuthConnect: (String) -> Unit = {},
    val onOAuthDisconnect: (String) -> Unit = {},
    /** MCPX-B: the Blender (PC) entry; null = not shown. */
    val blender: BlenderUi? = null,
    val onBlender: (Boolean) -> Unit = {},
    val onBlenderSave: (String, Int) -> Unit = { _, _ -> },
    /** host, port, result callback (on the main thread). */
    val onBlenderTest: (String, Int, (McpTestResult) -> Unit) -> Unit = { _, _, _ -> },
    /** 2.2: « Blender dans Outlaw » (headless Blender in Outlaw's Linux, installed on demand); null = not shown. */
    val blenderEngine: com.jarves.mh.outlaw.engine.LocalEngineInstall? = null,
    val onBlenderEngineInstall: () -> Unit = {},
    val onBlenderEngineCancel: () -> Unit = {},
    /** S7: the blender_* tools are given to the agents only while this is on (on by default). */
    val blenderToolsOn: Boolean = true,
    val onBlenderTools: (Boolean) -> Unit = {},
    /** 2.2: « Blender sur ce téléphone » (127.0.0.1 + the pairing code, kept in the Coffre); null = not shown. */
    val blenderPhone: BlenderPhoneUi? = null,
    val onBlenderPhone: (Boolean) -> Unit = {},
    /** port + code (null = keep the saved code). */
    val onBlenderPhoneSave: (Int, String?) -> Unit = { _, _ -> },
    /** port, code (null = the saved one), result callback (on the main thread). */
    val onBlenderPhoneTest: (Int, String?, (com.jarves.mh.outlaw.tool.builtin.BlenderPhoneStatus) -> Unit) -> Unit = { _, _, _ -> },
    /** 2.2: « Godot dans Outlaw » (headless Godot in Outlaw's Linux, installed on demand); null = not shown. */
    val godotEngine: com.jarves.mh.outlaw.engine.LocalEngineInstall? = null,
    val onGodotInstall: () -> Unit = {},
    val onGodotCancel: () -> Unit = {},
    val onGodotStop: () -> Unit = {},
)

class RemoteMcpUi(
    val id: String,
    val url: String,
    val on: Boolean,
    val takesKey: Boolean,
    val keyRequired: Boolean,
    val keySet: Boolean,
    /** MCPX-B: set for an OAuth preset (Higgsfield): no key, « Se connecter » instead. */
    val oauth: McpOAuthUi? = null,
)

/** MCPX-B: an OAuth preset's connection as the list and its sheet show it (never a token). */
class McpOAuthUi(
    val status: com.jarves.mh.outlaw.tool.mcp.oauth.OAuthStore.Status,
    val email: String? = null,
    val connecting: Boolean = false,
    /** The last attempt's failure kind (OAuthException.Kind name, or NETWORK), or null. */
    val error: String? = null,
)

/** 2.2: « Blender sur ce téléphone » — OFF by default; [codeSet] only (the code itself never reaches the UI state). */
class BlenderPhoneUi(val on: Boolean, val codeSet: Boolean, val port: Int = com.jarves.mh.outlaw.tool.builtin.BlenderPhone.DEFAULT_PORT)

private const val BLPHONE_SHEET = "\u0000blender_phone"

/** MCPX-B: « Blender (PC) » (OFF by default; host/port, no secret). */
class BlenderUi(val on: Boolean, val host: String?, val port: Int = com.jarves.mh.outlaw.tool.builtin.BlenderLan.DEFAULT_PORT)

private const val MCP1_SEARCH_DIALOG = "\u0000search"
private const val MCPXB_BLENDER = "\u0000blender"
private const val MCPXB_OAUTH = "\u0000oauth:"

private fun builtinTitle(id: String): Int = when (id) {
    "filesystem" -> R.string.mcp1_fs
    "git" -> R.string.mcp1_git
    "fetch" -> R.string.mcp1_fetch
    "memory" -> R.string.mcp1_memory
    "sequential-thinking" -> R.string.mcp1_thinking
    "time" -> R.string.mcp1_time
    "sqlite" -> R.string.mcp1_sqlite
    else -> R.string.mcp1_search
}

/** UXV1: one glyph per built-in server (Material outlined set, already in the app). */
private fun builtinIcon(id: String): androidx.compose.ui.graphics.vector.ImageVector = when (id) {
    "filesystem" -> Icons.Outlined.Folder
    "git" -> Icons.Outlined.AccountTree
    "fetch" -> Icons.Outlined.CloudDownload
    "memory" -> Icons.Outlined.Psychology
    "sequential-thinking" -> Icons.Outlined.Lightbulb
    "time" -> Icons.Outlined.Schedule
    "sqlite" -> OutlawIcons.Server
    else -> Icons.Outlined.Search
}


private fun remoteTitle(id: String): String = when (id) { "github" -> "GitHub"; "context7" -> "Context7"; "deepwiki" -> "DeepWiki"; "higgsfield" -> "Higgsfield"; "reason" -> "Reason Network"; else -> id }


private fun providerName(p: com.jarves.mh.outlaw.tool.builtin.SearchProvider): String = when (p) {
    com.jarves.mh.outlaw.tool.builtin.SearchProvider.DUCKDUCKGO -> "DuckDuckGo"
    com.jarves.mh.outlaw.tool.builtin.SearchProvider.BRAVE -> "Brave"
    com.jarves.mh.outlaw.tool.builtin.SearchProvider.TAVILY -> "Tavily"
    com.jarves.mh.outlaw.tool.builtin.SearchProvider.EXA -> "Exa"
}

@Composable
private fun BuiltinAwareMcpList(
    state: McpListState,
    ui: BuiltinMcpUi,
    lastTests: Map<String, McpTestResult>,
    onAdd: () -> Unit,
    onOpen: (McpServer) -> Unit,
    onToggle: (McpServer, Boolean) -> Unit,
    onTest: (McpServer) -> Unit,
    onRetry: () -> Unit,
    only: McpSection? = null,
) {
    val c = OutlawTheme.colors
    val dialog = remember { mutableStateOf<String?>(null) }
    val searchMissing = ui.search.needsKey && !ui.searchKeySet
    val searchSub = providerName(ui.search) + com.jarves.mh.ui.design.joinSeparator() + stringResource(if (searchMissing) R.string.mcp1_search_key_missing else if (ui.search.needsKey) R.string.mcp1_key_set else R.string.mcp1_no_key)
    LazyColumn(contentPadding = PaddingValues(start = Space.screen, end = Space.screen, bottom = Space.s6)) {
        if (only == null || only == McpSection.BUILTIN) {
        item { Mcp1SectionTitle(stringResource(R.string.mcp1_section_builtin)) }
        item {
            Mcp1GlassGroup {
                ui.builtins.forEachIndexed { i, (id, on) ->
                    if (i > 0) RowDivider(inset = false)
                    // 2.2 copy cut: glyph, name, switch. The switch is the state; only the search row keeps a value (its provider and key).
                    if (id == com.jarves.mh.outlaw.tool.builtin.KeyedSearchTool.ID) {
                        Mcp1ToggleRow(stringResource(R.string.mcp1_search), searchSub, on, { ui.onBuiltin(id, it) }, warn = searchMissing, onClick = { dialog.value = MCP1_SEARCH_DIALOG }, leading = builtinIcon(id))
                    } else {
                        Mcp1ToggleRow(stringResource(builtinTitle(id)), null, on, { ui.onBuiltin(id, it) }, leading = builtinIcon(id))
                    }
                }
            }
        }
        }
        if (only == null || only == McpSection.BLENDER) {
        if (ui.blenderEngine != null || ui.blenderPhone != null) item { Mcp1SectionTitle(stringResource(R.string.blphone_section)) }
        ui.blenderEngine?.let { st ->
            item {
                Mcp1GlassGroup {
                    BlenderEngineCard(st, ui.onBlenderEngineInstall, ui.onBlenderEngineCancel)
                    if (st is BlInstall.Installed) {
                        RowDivider(inset = false)
                        // S7: one switch for the blender_* tools (on by default once installed)
                        Mcp1ToggleRow(stringResource(R.string.blengine_tools_switch), null, ui.blenderToolsOn, ui.onBlenderTools)
                    }
                }
            }
        }
        ui.blenderPhone?.let { bp ->
            item {
                Mcp1GlassGroup {
                    Mcp1ToggleRow(
                        stringResource(R.string.blphone_title),
                        if (!bp.codeSet) stringResource(R.string.blphone_not_set) else null,
                        bp.on,
                        { on -> if (on && !bp.codeSet) dialog.value = BLPHONE_SHEET; ui.onBlenderPhone(on) },
                        mono = "127.0.0.1:${bp.port}",
                        warn = bp.on && !bp.codeSet,
                        onClick = { dialog.value = BLPHONE_SHEET },
                    )
                }
            }
        }
        // F2 (audit C): Blender on a computer (LAN) sits with the other Blender targets on Connecteurs › Blender.
        if (only == McpSection.BLENDER) ui.blender?.let { b ->
            item { Mcp1GlassGroup { BlenderLanRow(b, ui) { dialog.value = MCPXB_BLENDER } } }
        }
        }
        if (only == null || only == McpSection.GODOT) ui.godotEngine?.let { st ->
            item { Mcp1SectionTitle("Godot") }
            item { Mcp1GlassGroup { GodotEngineCard(st, ui.onGodotInstall, ui.onGodotCancel, ui.onGodotStop) } }
        }
        if (only != null) return@LazyColumn
        item { Mcp1SectionTitle(stringResource(R.string.mcp1_section_online)) }
        item {
            Mcp1GlassGroup {
                ui.remotes.forEachIndexed { i, r ->
                    if (i > 0) RowDivider(inset = false)
                    val oauth = r.oauth
                    if (oauth != null) {
                        val connected = oauth.status == com.jarves.mh.outlaw.tool.mcp.oauth.OAuthStore.Status.CONNECTED
                        Mcp1ToggleRow(
                            remoteTitle(r.id), mcpxbOAuthStatus(oauth), r.on,
                            { on -> if (on && !connected) dialog.value = MCPXB_OAUTH + r.id; ui.onRemote(r.id, on) },
                            mono = r.url, warn = r.on && !connected,
                            onClick = { dialog.value = MCPXB_OAUTH + r.id },
                        )
                        return@forEachIndexed
                    }
                    val missing = r.keyRequired && !r.keySet
                    val keyNote = when {
                        missing -> stringResource(R.string.mcp1_key_missing)
                        r.takesKey && r.keySet -> stringResource(R.string.mcp1_key_set)
                        else -> null
                    }
                    Mcp1ToggleRow(
                        remoteTitle(r.id), keyNote, r.on,
                        { on -> if (on && missing) dialog.value = r.id; ui.onRemote(r.id, on) },
                        mono = r.url, warn = missing && r.on,
                        onClick = if (r.takesKey) ({ dialog.value = r.id }) else null,
                    )
                    if (r.id == "github" && r.on) {
                        RowDivider(inset = true)
                        Mcp1ToggleRow(stringResource(R.string.mcp1_github_readonly), null, ui.githubReadOnly, ui.onGithubReadOnly)
                    }
                }
                ui.blender?.let { b ->
                    if (ui.remotes.isNotEmpty()) RowDivider(inset = false)
                    BlenderLanRow(b, ui) { dialog.value = MCPXB_BLENDER }
                }
            }
        }
        item { Mcp1SectionTitle(stringResource(R.string.mcp1_section_mine)) }
        val err = state.error
        when {
            state.loading && state.servers.isEmpty() -> item { SkeletonRows(count = 2) }
            err != null && state.servers.isEmpty() -> item {
                ToolErrorNote(err, title = stringResource(R.string.d6_mcp_load_failed)) {
                    TextButton(onClick = onRetry) { Text(stringResource(R.string.d6_retry), color = c.textPrimary, fontWeight = FontWeight.SemiBold) }
                }
            }
            state.servers.isEmpty() -> item {
                Column(verticalArrangement = Arrangement.spacedBy(Space.s3)) {
                    Text(stringResource(R.string.d6_mcp_empty_body), style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
                    PrimaryButton(stringResource(R.string.d6_mcp_add), onAdd, icon = OutlawIcons.Plus)
                }
            }
            else -> {
                val user = state.servers.filter { it.scope == McpScope.USER }
                val project = state.servers.filter { it.scope == McpScope.PROJECT }
                if (user.isNotEmpty()) item {
                    Mcp1GlassGroup {
                        user.forEachIndexed { i, s ->
                            if (i > 0) RowDivider(inset = false)
                            McpServerRow(s, s.id in state.testing, lastTests[s.id], onOpen, onToggle, onTest)
                        }
                    }
                }
                if (project.isNotEmpty()) {
                    item { Mcp1SectionTitle(stringResource(R.string.d6_mcp_section_project)) }
                    item {
                        Mcp1GlassGroup {
                            project.forEachIndexed { i, s ->
                                if (i > 0) RowDivider(inset = false)
                                McpServerRow(s, s.id in state.testing, lastTests[s.id], null, onToggle, onTest)
                            }
                        }
                    }
                }
            }
        }
    }
    val open = dialog.value
    if (open == MCP1_SEARCH_DIALOG) {
        Mcp1KeyDialog(
            title = stringResource(R.string.mcp1_search), providers = true, initial = ui.search, keySet = ui.searchKeySet,
            onDismiss = { dialog.value = null },
            onSave = { p, key -> ui.onSearch(p, key); dialog.value = null },
            onRemove = if (ui.searchKeySet) ({ ui.onSearch(ui.search, ""); dialog.value = null }) else null,
        )
    } else if (open == BLPHONE_SHEET) {
        val bp = ui.blenderPhone
        if (bp == null) dialog.value = null else androidx.compose.ui.window.Dialog(
            onDismissRequest = { dialog.value = null },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            val view = androidx.compose.ui.platform.LocalView.current
            androidx.compose.runtime.SideEffect { (view.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window?.setDimAmount(0f) }
            BlenderPhoneSheetLayer(bp, onDismiss = { dialog.value = null }, onSave = { p, code -> ui.onBlenderPhoneSave(p, code); dialog.value = null }, onTest = ui.onBlenderPhoneTest)
        }
    } else if (open == MCPXB_BLENDER) {
        val b = ui.blender
        if (b == null) dialog.value = null else androidx.compose.ui.window.Dialog(
            onDismissRequest = { dialog.value = null },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            val view = androidx.compose.ui.platform.LocalView.current
            androidx.compose.runtime.SideEffect { (view.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window?.setDimAmount(0f) }
            BlenderLanSheetLayer(b, onDismiss = { dialog.value = null }, onSave = { h, p -> ui.onBlenderSave(h, p); dialog.value = null }, onTest = ui.onBlenderTest)
        }
    } else if (open != null && open.startsWith(MCPXB_OAUTH)) {
        val r = ui.remotes.firstOrNull { it.id == open.removePrefix(MCPXB_OAUTH) }
        val o = r?.oauth
        if (r == null || o == null) dialog.value = null else androidx.compose.ui.window.Dialog(
            onDismissRequest = { dialog.value = null },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            val view = androidx.compose.ui.platform.LocalView.current
            androidx.compose.runtime.SideEffect { (view.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window?.setDimAmount(0f) }
            McpOAuthSheetLayer(remoteTitle(r.id), r.url, o, onDismiss = { dialog.value = null },
                onConnect = { ui.onOAuthConnect(r.id) }, onDisconnect = { ui.onOAuthDisconnect(r.id); dialog.value = null })
        }
    } else if (open != null) {
        val r = ui.remotes.firstOrNull { it.id == open }
        if (r == null) dialog.value = null else Mcp1KeyDialog(
            title = stringResource(R.string.mcp1_key_title, remoteTitle(r.id)), providers = false, initial = ui.search, keySet = r.keySet,
            onDismiss = { dialog.value = null },
            onSave = { _, key -> if (key != null) ui.onRemoteKey(r.id, key); dialog.value = null },
            onRemove = if (r.keySet) ({ ui.onRemoteKey(r.id, ""); dialog.value = null }) else null,
        )
    }
}

/** Blender on a computer of the local network (its switch, its address; a tap opens its sheet). */
@Composable
private fun BlenderLanRow(b: BlenderUi, ui: BuiltinMcpUi, onOpen: () -> Unit) {
    val host = b.host
    Mcp1ToggleRow(
        stringResource(R.string.mcpxb_blender_title),
        if (host == null) stringResource(R.string.mcpxb_blender_not_set) else null,
        b.on,
        { on -> if (on && host == null) onOpen(); ui.onBlender(on) },
        mono = host?.let { com.jarves.mh.outlaw.tool.builtin.BlenderLan.url(it, b.port) },
        warn = b.on && host == null,
        onClick = onOpen,
    )
}

@Composable
private fun Mcp1Footnote(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = OutlawTheme.colors.textTertiary, modifier = Modifier.padding(start = Space.s4, end = Space.s4, top = Space.s2, bottom = Space.s1))
}

@Composable
private fun Mcp1SectionTitle(text: String) {
    GlassSectionTitle(text, Modifier.padding(start = Space.s4, end = Space.s4, top = Space.s5))
}

/** An inset grouped list (Réglages-style) on the Outlaw glass: CONTROL look (vector glass, no blur behind a list). */
@Composable
private fun Mcp1GlassGroup(content: @Composable ColumnScope.() -> Unit) {
    // DR-DSPOLISH SHOULD (MCP light): an opaque grouped card that stands out from the white page in light (the CONTROL
    // glass measured 250 on 255 = invisible grouping); same token as InsetGroupedSection on a non-grouped page (P20 S2).
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.l)).background(IosColors.groupedSheetBackground(OutlawTheme.colors)),
        content = content,
    )
}

@Composable
private fun Mcp1ToggleRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    mono: String? = null,
    warn: Boolean = false,
    onClick: (() -> Unit)? = null,
    /** UXV1: a built-in server's glyph (decorative: the title says what it is). */
    leading: androidx.compose.ui.graphics.vector.ImageVector? = null,
) {
    val c = OutlawTheme.colors
    val haptic = LocalHapticFeedback.current
    val toggle: (Boolean) -> Unit = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onCheckedChange(it) }
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = 56.dp)
            // The whole row is the switch (iOS Réglages); a row with its own sheet opens it and keeps the switch apart.
            .then(if (onClick != null) Modifier.clickableRow { onClick() } else Modifier.toggleable(value = checked, role = Role.Switch, onValueChange = toggle))
            .padding(start = Space.s4, end = Space.s3, top = Space.s3, bottom = Space.s3),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            Box(
                Modifier.size(30.dp).clip(RoundedCornerShape(7.dp)).background(if (checked) c.accent else c.textTertiary),
                contentAlignment = Alignment.Center,
            ) { Icon(leading, contentDescription = null, tint = androidx.compose.ui.graphics.Color.White, modifier = Modifier.size(18.dp)) }
            Spacer(Modifier.width(Space.s3))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            // MCP1d (DR-MCP1 SHOULD 4): Réglages row titles are Regular body weight.
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Normal, color = c.textPrimary)
            if (mono != null) ScrollingMonoLine(mono)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = if (warn) c.danger else c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        // 2.2 fix 6: one control per row — the switch; a row with a sheet opens it on tap (no ⓘ beside the switch).
        Spacer(Modifier.width(Space.s3))
        Box(
            Modifier
                .heightIn(min = 48.dp)
                .then(
                    if (onClick != null) Modifier.clip(CircleShape).toggleable(value = checked, role = Role.Switch, onValueChange = toggle).semantics { contentDescription = title }
                    else Modifier,
                ),
            contentAlignment = Alignment.Center,
        ) { OutlawSwitch(checked, onCheckedChange = null) }
    }
}

/** One choice of a single-choice list: the iOS checkmark (fades on the select spring), the row is the target. */
@Composable
private fun Mcp1ChoiceRow(label: String, note: String?, selected: Boolean, onSelect: () -> Unit) {
    val c = OutlawTheme.colors
    val reduced = LocalReducedMotion.current
    val a by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (selected) 1f else 0f, animationSpec = motionSpec(OutlawSprings.select, reduced), label = "mcp1-check",
    )
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .padding(horizontal = Space.s4, vertical = Space.s2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, color = c.textPrimary, modifier = Modifier.weight(1f))
        if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, color = c.textTertiary, modifier = Modifier.padding(end = Space.s2))
        Icon(Icons.Outlined.Check, contentDescription = null, tint = c.textPrimary, modifier = Modifier.size(20.dp).alpha(a))
    }
}

/**
 * MCP1d (DR-MCP1 MUST 3): the key / engine sheet is an iOS form sheet. It lives in its own window (the list is a
 * LazyColumn) whose platform dim is off, so the scrim and the slide are ours ([Mcp1KeySheetLayer]).
 */
@Composable
private fun Mcp1KeyDialog(
    title: String,
    providers: Boolean,
    initial: com.jarves.mh.outlaw.tool.builtin.SearchProvider,
    keySet: Boolean,
    onDismiss: () -> Unit,
    onSave: (com.jarves.mh.outlaw.tool.builtin.SearchProvider, String?) -> Unit,
    onRemove: (() -> Unit)?,
) {
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val view = androidx.compose.ui.platform.LocalView.current
        androidx.compose.runtime.SideEffect { (view.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window?.setDimAmount(0f) }
        Mcp1KeySheetLayer(title, providers, initial, keySet, onDismiss, onSave, onRemove)
    }
}

/**
 * The sheet itself, drawn in-composition (the goldens render it over the list): it slides up from the bottom on the
 * `sheet` spring (a fade under reduced motion) and leaves on `dismiss`; 28dp top corners, a 36x5dp grabber, a dimmed
 * scrim that closes on tap, drag-down on the grabber/nav bar to close; an iOS nav bar « Annuler » · title ·
 * « Enregistrer » (accent, semibold, disabled until something changed); the engine and the key in their own inset
 * groups with a footnote; « Supprimer la clé » as a one-row inset group in red; imePadding keeps the field above the
 * keyboard (API 33). [animate] = false shows it settled (goldens).
 */
@Composable
internal fun Mcp1KeySheetLayer(
    title: String,
    providers: Boolean,
    initial: com.jarves.mh.outlaw.tool.builtin.SearchProvider,
    keySet: Boolean,
    onDismiss: () -> Unit,
    onSave: (com.jarves.mh.outlaw.tool.builtin.SearchProvider, String?) -> Unit,
    onRemove: (() -> Unit)?,
    animate: Boolean = true,
    /** The presenting screen when the sheet is hosted inline (goldens): laid out only above the sheet's top and clipped,
     *  so the rows the sheet covers are not drawn under it and are not visible nodes (HM1c pattern). */
    behind: (@Composable () -> Unit)? = null,
) {
    val c = OutlawTheme.colors
    val sheetTop = remember { androidx.compose.runtime.mutableStateOf<Int?>(null) }
    val reduced = LocalReducedMotion.current
    val provider = remember { mutableStateOf(initial) }
    val key = remember { mutableStateOf("") }
    val showKey = !providers || provider.value.needsKey
    val changed = provider.value != initial || key.value.isNotBlank()
    val shown = remember { androidx.compose.animation.core.MutableTransitionState(!animate).apply { targetState = true } }
    val after = remember { mutableStateOf<(() -> Unit)?>(null) }
    val close: (() -> Unit) -> Unit = { then -> if (after.value == null) { after.value = then; shown.targetState = false } }
    androidx.compose.runtime.LaunchedEffect(shown.isIdle, shown.currentState) {
        if (shown.isIdle && !shown.currentState) after.value?.invoke()
    }
    val drag = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    val dragState = androidx.compose.foundation.gestures.rememberDraggableState { d -> drag.floatValue = (drag.floatValue + d).coerceAtLeast(0f) }
    val dismissPx = with(androidx.compose.ui.platform.LocalDensity.current) { 96.dp.toPx() }
    Box(Modifier.fillMaxSize()) {
        if (behind != null) {
            val top = sheetTop.value
            val density = androidx.compose.ui.platform.LocalDensity.current
            Box(
                (if (top == null) Modifier.fillMaxSize() else Modifier.fillMaxWidth().height(with(density) { top.toDp() }))
                    .clipToBounds(),
            ) { behind() }
        }
        androidx.compose.animation.AnimatedVisibility(
            visibleState = shown,
            enter = androidx.compose.animation.fadeIn(motionSpec(OutlawSprings.fxFast, reduced)),
            exit = androidx.compose.animation.fadeOut(motionSpec(OutlawSprings.fxFast, reduced)),
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = MCP1_SCRIM_ALPHA))
                    .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) { close(onDismiss) }
                    // Tap-outside for touch only; TalkBack closes with « Annuler » or back (no unlabeled control).
                    .clearAndSetSemantics { },
            )
        }
        androidx.compose.animation.AnimatedVisibility(
            visibleState = shown,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = if (reduced) androidx.compose.animation.fadeIn(motionSpec(OutlawSprings.fxFast, true))
            else androidx.compose.animation.slideInVertically(motionSpec(OutlawSprings.sheet, false, IntOffset.VisibilityThreshold)) { it },
            exit = if (reduced) androidx.compose.animation.fadeOut(motionSpec(OutlawSprings.fxFast, true))
            else androidx.compose.animation.slideOutVertically(motionSpec(OutlawSprings.dismiss, false, IntOffset.VisibilityThreshold)) { it },
        ) {
            GlassSurface(
                kind = GlassKind.SHEET,
                modifier = Modifier
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .offset { IntOffset(0, drag.floatValue.roundToInt()) }
                    .onGloballyPositioned { sheetTop.value = it.positionInRoot().y.roundToInt() }
                    // Opaque underlay: iOS form sheets are opaque, and on Android 13 the SHEET glass is not blurred, so
                    // without it the rows behind ghost through the key field (DR/legibility, real on the phone).
                    .background(MaterialTheme.colorScheme.background, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)),
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                backdrop = null,
                busyBackdrop = false,
            ) {
                Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
                    Column(
                        Modifier.fillMaxWidth().draggable(
                            state = dragState,
                            orientation = androidx.compose.foundation.gestures.Orientation.Vertical,
                            onDragStopped = { v -> if (drag.floatValue > dismissPx || v > 1800f) close(onDismiss) else drag.floatValue = 0f },
                        ),
                    ) {
                        Box(Modifier.fillMaxWidth().padding(top = 6.dp), contentAlignment = Alignment.Center) {
                            Box(Modifier.size(width = 36.dp, height = 5.dp).background(c.borderStrong, CircleShape))
                        }
                        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = Space.s2), verticalAlignment = Alignment.CenterVertically) {
                            Mcp1NavAction(stringResource(R.string.mcp1_cancel), enabled = true, strong = false) { close(onDismiss) }
                            Text(
                                title,
                                style = MaterialTheme.typography.titleMedium,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = c.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                modifier = Modifier.weight(1f).semantics { heading() },
                            )
                            Mcp1NavAction(stringResource(R.string.mcp1_save), enabled = changed, strong = true) {
                                close { onSave(provider.value, key.value.trim().takeIf { showKey && it.isNotEmpty() }) }
                            }
                        }
                    }
                    Column(
                        Modifier.verticalScroll(rememberScrollState()).padding(start = Space.s4, end = Space.s4, top = Space.s2, bottom = Space.s5),
                        verticalArrangement = Arrangement.spacedBy(Space.s1),
                    ) {
                        if (providers) {
                            Mcp1SheetHeader(stringResource(R.string.mcp1_search_title))
                            Mcp1GlassGroup {
                                com.jarves.mh.outlaw.tool.builtin.SearchProvider.entries.forEachIndexed { i, p ->
                                    if (i > 0) RowDivider(inset = false)
                                    Mcp1ChoiceRow(providerName(p), if (p.needsKey) null else stringResource(R.string.mcp1_no_key), provider.value == p) { provider.value = p }
                                }
                            }
                        }
                        if (showKey) {
                            if (providers) Spacer(Modifier.height(Space.s4))
                            Mcp1GlassGroup {
                                Mcp1KeyField(
                                    value = key.value,
                                    onValueChange = { key.value = it },
                                    placeholder = stringResource(if (keySet) R.string.mcp1_key_set else R.string.mcp1_key_hint),
                                )
                            }
                        }
                        if (onRemove != null) {
                            Spacer(Modifier.height(Space.s4))
                            Mcp1GlassGroup {
                                Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickableRow { close(onRemove) }, contentAlignment = Alignment.Center) {
                                    Text(stringResource(R.string.mcp1_remove), style = MaterialTheme.typography.bodyLarge, color = c.danger)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private const val MCP1_SCRIM_ALPHA = 0.4f

/** A grouped-list header inside the sheet: footnote size, secondary colour, close to its group (iOS). */
@Composable
private fun Mcp1SheetHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = OutlawTheme.colors.textSecondary,
        modifier = Modifier.padding(start = Space.s4, end = Space.s4, top = Space.s3, bottom = 6.dp).semantics { heading() },
    )
}

/** An iOS nav-bar text action: accent, Regular (leading) or SemiBold (trailing, the confirm), tertiary when disabled. */
@Composable
private fun Mcp1NavAction(text: String, enabled: Boolean, strong: Boolean, onClick: () -> Unit) {
    val c = OutlawTheme.colors
    Box(
        Modifier
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = Space.s3),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodyLarge,
            fontSize = 17.sp,
            fontWeight = if (strong) FontWeight.SemiBold else FontWeight.Normal,
            color = if (enabled) c.textPrimary else c.textTertiary,
            maxLines = 1,
        )
    }
}

/** The key as an inset-group row (no field-in-a-field): mono, hidden, the placeholder in tertiary. */
@Composable
private fun Mcp1KeyField(value: String, onValueChange: (String) -> Unit, placeholder: String) {
    val c = OutlawTheme.colors
    // A4 (2.1): FLAG_SECURE while this key field is on screen (ref-counted; screenshots and Recents never keep it).
    com.jarves.mh.ui.approval.SecureWindow()
    androidx.compose.foundation.text.BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = c.textPrimary, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        visualTransformation = PasswordVisualTransformation(),
        cursorBrush = androidx.compose.ui.graphics.SolidColor(c.accent),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(horizontal = Space.s4, vertical = Space.s3)
            .semantics { contentDescription = placeholder },
        decorationBox = { inner ->
            Box(contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) Text(placeholder, style = MaterialTheme.typography.bodyLarge, color = c.textTertiary, maxLines = 1)
                inner()
            }
        },
    )
}


// ---- MCPX-B: OAuth (Higgsfield) and Blender (PC) sheets -------------------------------------------------------

@Composable
private fun mcpxbOAuthStatus(o: McpOAuthUi): String {
    return when {
        o.connecting -> stringResource(R.string.mcpxb_oauth_connecting)
        o.status == OAuthStatus.CONNECTED -> o.email?.let { stringResource(R.string.mcpxb_oauth_connected_as, it) } ?: stringResource(R.string.mcpxb_oauth_connected)
        o.status == OAuthStatus.NEEDS_REAUTH -> stringResource(R.string.mcpxb_oauth_reauth)
        o.status == OAuthStatus.UNAVAILABLE || o.error == "REDIRECT_REFUSED" -> stringResource(R.string.mcpxb_oauth_unavailable)
        else -> stringResource(R.string.mcpxb_oauth_disconnected)
    }
}

/**
 * MCPX-B: the sheet chrome shared by the OAuth and Blender sheets — the same iOS form sheet as [Mcp1KeySheetLayer]
 * (grabber, nav bar « leading · title · trailing », scrim, slide on the sheet spring; settled when [animate] is false).
 */
@Composable
private fun McpxbSheetLayer(
    title: String,
    leading: String,
    trailing: String?,
    trailingEnabled: Boolean,
    onTrailing: () -> Unit,
    onDismiss: () -> Unit,
    animate: Boolean,
    behind: (@Composable () -> Unit)?,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = OutlawTheme.colors
    val sheetTop = remember { androidx.compose.runtime.mutableStateOf<Int?>(null) }
    val reduced = LocalReducedMotion.current
    val shown = remember { androidx.compose.animation.core.MutableTransitionState(!animate).apply { targetState = true } }
    val after = remember { mutableStateOf<(() -> Unit)?>(null) }
    val close: (() -> Unit) -> Unit = { then -> if (after.value == null) { after.value = then; shown.targetState = false } }
    androidx.compose.runtime.LaunchedEffect(shown.isIdle, shown.currentState) {
        if (shown.isIdle && !shown.currentState) after.value?.invoke()
    }
    Box(Modifier.fillMaxSize()) {
        if (behind != null) {
            val top = sheetTop.value
            val density = androidx.compose.ui.platform.LocalDensity.current
            Box((if (top == null) Modifier.fillMaxSize() else Modifier.fillMaxWidth().height(with(density) { top.toDp() })).clipToBounds()) { behind() }
        }
        androidx.compose.animation.AnimatedVisibility(
            visibleState = shown,
            enter = androidx.compose.animation.fadeIn(motionSpec(OutlawSprings.fxFast, reduced)),
            exit = androidx.compose.animation.fadeOut(motionSpec(OutlawSprings.fxFast, reduced)),
        ) {
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = MCP1_SCRIM_ALPHA))
                    .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) { close(onDismiss) }
                    .clearAndSetSemantics { },
            )
        }
        androidx.compose.animation.AnimatedVisibility(
            visibleState = shown,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = if (reduced) androidx.compose.animation.fadeIn(motionSpec(OutlawSprings.fxFast, true))
            else androidx.compose.animation.slideInVertically(motionSpec(OutlawSprings.sheet, false, IntOffset.VisibilityThreshold)) { it },
            exit = if (reduced) androidx.compose.animation.fadeOut(motionSpec(OutlawSprings.fxFast, true))
            else androidx.compose.animation.slideOutVertically(motionSpec(OutlawSprings.dismiss, false, IntOffset.VisibilityThreshold)) { it },
        ) {
            GlassSurface(
                kind = GlassKind.SHEET,
                modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth()
                    .onGloballyPositioned { sheetTop.value = it.positionInRoot().y.roundToInt() }
                    .background(MaterialTheme.colorScheme.background, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)),
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                backdrop = null,
                busyBackdrop = false,
            ) {
                Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
                    Box(Modifier.fillMaxWidth().padding(top = 6.dp), contentAlignment = Alignment.Center) {
                        Box(Modifier.size(width = 36.dp, height = 5.dp).background(c.borderStrong, CircleShape))
                    }
                    // Large fonts (>= 1.3): the actions keep the bar and the title gets its own line below, whole (never cut).
                    val big = androidx.compose.ui.platform.LocalDensity.current.fontScale >= 1.3f
                    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = Space.s2), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.widthIn(min = 88.dp), contentAlignment = Alignment.CenterStart) {
                            Mcp1NavAction(leading, enabled = true, strong = false) { close(onDismiss) }
                        }
                        if (big) {
                            Spacer(Modifier.weight(1f))
                        } else {
                            Text(
                                title, style = MaterialTheme.typography.titleMedium, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                                color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                modifier = Modifier.weight(1f).semantics { heading() },
                            )
                        }
                        Box(Modifier.widthIn(min = 88.dp), contentAlignment = Alignment.CenterEnd) {
                            if (trailing != null) Mcp1NavAction(trailing, enabled = trailingEnabled, strong = true) { close(onTrailing) }
                        }
                    }
                    if (big) {
                        Text(
                            title, style = MaterialTheme.typography.titleMedium, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                            color = c.textPrimary, modifier = Modifier.fillMaxWidth().padding(horizontal = Space.s4, vertical = Space.s1).semantics { heading() },
                        )
                    }
                    Column(
                        Modifier.verticalScroll(rememberScrollState()).padding(start = Space.s4, end = Space.s4, top = Space.s2, bottom = Space.s5),
                        verticalArrangement = Arrangement.spacedBy(Space.s1),
                        content = content,
                    )
                }
            }
        }
    }
}

/** A centred one-row action inside an inset group (accent, or red for a destructive one). */
@Composable
private fun McpxbActionRow(label: String, enabled: Boolean = true, destructive: Boolean = false, onClick: () -> Unit) {
    val c = OutlawTheme.colors
    Box(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, color = when { !enabled -> c.textTertiary; destructive -> c.danger; else -> c.textPrimary })
    }
}

/** A label/value row (value secondary, end-aligned). */
@Composable
private fun McpxbValueRow(label: String, value: String, valueColor: Color? = null) {
    val c = OutlawTheme.colors
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = Space.s4, vertical = Space.s2), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyLarge, color = c.textPrimary)
        Spacer(Modifier.width(Space.s3))
        Text(value, style = MaterialTheme.typography.bodyLarge, color = valueColor ?: c.textSecondary, textAlign = androidx.compose.ui.text.style.TextAlign.End, modifier = Modifier.weight(1f))
    }
}

/**
 * MCPX-B: « Higgsfield » — no key: « Se connecter » opens the Higgsfield authorization window in the browser; back in
 * the app the account shows « Connecté · <email> » and « Se déconnecter » wipes the tokens. [animate] false = settled.
 */
@Composable
internal fun McpOAuthSheetLayer(
    title: String,
    url: String,
    ui: McpOAuthUi,
    onDismiss: () -> Unit,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    animate: Boolean = true,
    behind: (@Composable () -> Unit)? = null,
) {
    val c = OutlawTheme.colors
    val connected = ui.status == OAuthStatus.CONNECTED
    McpxbSheetLayer(title, stringResource(R.string.mcpxb_oauth_close), null, false, {}, onDismiss, animate, behind) {
        Mcp1GlassGroup {
            McpxbValueRow(stringResource(R.string.mcpxb_oauth_account), mcpxbOAuthStatus(ui), if (ui.status == OAuthStatus.NEEDS_REAUTH || ui.status == OAuthStatus.UNAVAILABLE) c.danger else null)
            RowDivider(inset = true)
            McpMonoCell(stringResource(R.string.mcpxb_oauth_server), url)
        }
        Spacer(Modifier.height(Space.s4))
        Mcp1GlassGroup {
            when {
                connected -> McpxbActionRow(stringResource(R.string.mcpxb_oauth_disconnect), destructive = true, onClick = onDisconnect)
                ui.status == OAuthStatus.UNAVAILABLE -> McpxbActionRow(stringResource(R.string.mcpxb_oauth_retry), enabled = !ui.connecting, onClick = onConnect)
                else -> McpxbActionRow(
                    stringResource(if (ui.connecting) R.string.mcpxb_oauth_connecting else if (ui.status == OAuthStatus.NEEDS_REAUTH) R.string.mcpxb_oauth_reconnect else R.string.mcpxb_oauth_connect),
                    enabled = !ui.connecting, onClick = onConnect,
                )
            }
        }
        val err = ui.error
        if (ui.status == OAuthStatus.UNAVAILABLE || err == "REDIRECT_REFUSED") Mcp1Footnote(stringResource(R.string.mcpxb_oauth_unavailable_note))
        else if (err != null && !connected) Mcp1Footnote(stringResource(R.string.mcpxb_oauth_failed))
        Mcp1Footnote(stringResource(R.string.mcpxb_oauth_ask, title))
    }
}

/** A text field as an inset-group row with its label (host / port). */
@Composable
private fun McpxbFieldRow(label: String, value: String, onValueChange: (String) -> Unit, placeholder: String, number: Boolean) {
    val c = OutlawTheme.colors
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = Space.s4, vertical = Space.s3), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyLarge, color = c.textPrimary, modifier = Modifier.widthIn(min = 64.dp))
        Spacer(Modifier.width(Space.s3))
        androidx.compose.foundation.text.BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = c.textPrimary, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
            keyboardOptions = KeyboardOptions(keyboardType = if (number) KeyboardType.Number else KeyboardType.Uri),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(c.accent),
            modifier = Modifier.weight(1f).semantics { contentDescription = label },
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) Text(placeholder, style = MaterialTheme.typography.bodyLarge, color = c.textTertiary, maxLines = 1)
                    inner()
                }
            },
        )
    }
}

/** One « Comment connecter Blender » step: number, text and, when given, the command with a copy button. */
@Composable
private fun McpxbStepRow(n: Int, text: String, command: String?) {
    val c = OutlawTheme.colors
    val clipboard = androidx.compose.ui.platform.LocalClipboard.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    Column(Modifier.fillMaxWidth().padding(start = Space.s4, end = Space.s2, top = Space.s3, bottom = Space.s3), verticalArrangement = Arrangement.spacedBy(Space.s2)) {
        Row(verticalAlignment = Alignment.Top) {
            Text("$n.", style = MaterialTheme.typography.bodyLarge, color = c.textSecondary, modifier = Modifier.widthIn(min = 24.dp))
            Text(text, style = MaterialTheme.typography.bodyLarge, color = c.textPrimary, modifier = Modifier.weight(1f).padding(end = Space.s2))
        }
        if (command != null) {
            val copy = stringResource(R.string.mcpxb_copy)
            Row(Modifier.padding(start = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    command, style = MaterialTheme.typography.bodySmall, color = c.textPrimary,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, modifier = Modifier.weight(1f),
                )
                Box(
                    Modifier.size(48.dp).clip(CircleShape)
                        .clickable(role = Role.Button) { scope.launch { clipboard.setClipEntry(androidx.compose.ui.platform.ClipEntry(android.content.ClipData.newPlainText("Outlaw", command))) } }
                        .semantics { contentDescription = copy },
                    contentAlignment = Alignment.Center,
                ) { Icon(com.jarves.mh.ui.design.OutlawIcons.Copy, contentDescription = null, tint = c.textPrimary, modifier = Modifier.size(20.dp)) }
            }
        }
    }
}

/**
 * MCPX-B (plan §1.3): « Blender (PC) » — host + port of the PC's mcp-proxy, « Tester la connexion », the four
 * setup steps with copy buttons (A6: loopback bridge + Tailscale only) and the SAFE_MODE warning. [testResult] pre-fills the test line (goldens).
 */
@Composable
internal fun BlenderLanSheetLayer(
    ui: BlenderUi,
    onDismiss: () -> Unit,
    onSave: (String, Int) -> Unit,
    onTest: (String, Int, (McpTestResult) -> Unit) -> Unit,
    animate: Boolean = true,
    behind: (@Composable () -> Unit)? = null,
    testResult: McpTestResult? = null,
) {
    val c = OutlawTheme.colors
    val B = com.jarves.mh.outlaw.tool.builtin.BlenderLan
    val host = remember { mutableStateOf(ui.host.orEmpty()) }
    val port = remember { mutableStateOf(ui.port.toString()) }
    val testing = remember { mutableStateOf(false) }
    val result = remember { mutableStateOf(testResult) }
    val portInt = port.value.trim().toIntOrNull()
    val valid = B.validHost(host.value) && portInt != null && B.validPort(portInt)
    val changed = host.value.trim() != ui.host.orEmpty() || portInt != ui.port
    McpxbSheetLayer(
        stringResource(R.string.mcpxb_blender_title), stringResource(R.string.mcp1_cancel), stringResource(R.string.mcp1_save),
        valid && changed, { onSave(host.value.trim(), portInt ?: B.DEFAULT_PORT) }, onDismiss, animate, behind,
    ) {
        Mcp1SheetHeader(stringResource(R.string.mcpxb_blender_section_address))
        Mcp1GlassGroup {
            McpxbFieldRow(stringResource(R.string.mcpxb_blender_host), host.value, { host.value = it; result.value = null }, "192.168.1.20", number = false)
            RowDivider(inset = true)
            McpxbFieldRow(stringResource(R.string.mcpxb_blender_port), port.value, { v -> port.value = v.filter(Char::isDigit).take(5); result.value = null }, B.DEFAULT_PORT.toString(), number = true)
        }
        Mcp1Footnote(stringResource(R.string.mcpxb_blender_address_footnote))
        Spacer(Modifier.height(Space.s3))
        Mcp1GlassGroup {
            McpxbActionRow(stringResource(if (testing.value) R.string.mcpxb_blender_testing else R.string.mcpxb_blender_test), enabled = valid && !testing.value) {
                testing.value = true
                onTest(host.value.trim(), portInt ?: B.DEFAULT_PORT) { r -> testing.value = false; result.value = r }
            }
        }
        when (val r = result.value) {
            is McpTestResult.Ok -> Text(
                stringResource(R.string.mcpxb_blender_test_ok, r.toolNames.size), style = MaterialTheme.typography.bodySmall, color = c.success,
                modifier = Modifier.padding(horizontal = Space.s4, vertical = Space.s1),
            )
            null -> {}
            else -> Text(
                stringResource(R.string.mcpxb_blender_test_failed), style = MaterialTheme.typography.bodySmall, color = c.danger,
                modifier = Modifier.padding(horizontal = Space.s4, vertical = Space.s1),
            )
        }
        Mcp1SheetHeader(stringResource(R.string.mcpxb_blender_section_howto))
        Mcp1GlassGroup {
            McpxbStepRow(1, stringResource(R.string.mcpxb_blender_step1), B.ADDON_SETUP)
            RowDivider(inset = true)
            McpxbStepRow(2, stringResource(R.string.mcpxb_blender_step2), B.PROXY_COMMAND)
            RowDivider(inset = true)
            // A6 (2.1): the bridge is reached through Tailscale only, never opened to the Wi-Fi.
            McpxbStepRow(3, stringResource(R.string.mcpxb_blender_step_tailscale), B.TAILSCALE_COMMAND)
            RowDivider(inset = true)
            McpxbStepRow(4, stringResource(R.string.mcpxb_blender_step3), null)
        }
        Spacer(Modifier.height(Space.s3))
        Mcp1GlassGroup {
            Row(Modifier.fillMaxWidth().padding(horizontal = Space.s4, vertical = Space.s3), verticalAlignment = Alignment.Top) {
                Icon(Icons.Outlined.Warning, contentDescription = null, tint = c.danger, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(Space.s3))
                Text(stringResource(R.string.mcpxb_blender_safe_mode), style = MaterialTheme.typography.bodyMedium, color = c.textPrimary, modifier = Modifier.weight(1f))
            }
        }
    }
}

/**
 * 2.2 « Blender sur ce téléphone »: the port (127.0.0.1 is fixed, never typed), the 6-digit pairing code shown in
 * Blender's panel « Outlaw » (masked, saved to the Coffre, never echoed back), « Tester » with its four honest states,
 * the three setup steps and the Android background note. [status] pre-fills the test line (goldens).
 */
@Composable
internal fun BlenderPhoneSheetLayer(
    ui: BlenderPhoneUi,
    onDismiss: () -> Unit,
    onSave: (Int, String?) -> Unit,
    onTest: (Int, String?, (com.jarves.mh.outlaw.tool.builtin.BlenderPhoneStatus) -> Unit) -> Unit,
    animate: Boolean = true,
    behind: (@Composable () -> Unit)? = null,
    status: com.jarves.mh.outlaw.tool.builtin.BlenderPhoneStatus? = null,
    initialCode: String = "",
) {
    val c = OutlawTheme.colors
    val B = com.jarves.mh.outlaw.tool.builtin.BlenderPhone
    val port = remember { mutableStateOf(ui.port.toString()) }
    val code = remember { mutableStateOf(initialCode) }
    val testing = remember { mutableStateOf(false) }
    val result = remember { mutableStateOf(status) }
    val portInt = port.value.trim().toIntOrNull()
    val portOk = portInt != null && B.validPort(portInt)
    val typed = code.value.takeIf(B::validCode)
    val codeOk = typed != null || (code.value.isEmpty() && ui.codeSet)
    val changed = portInt != ui.port || typed != null
    McpxbSheetLayer(
        stringResource(R.string.blphone_title), stringResource(R.string.mcp1_cancel), stringResource(R.string.mcp1_save),
        portOk && codeOk && changed, { onSave(portInt ?: B.DEFAULT_PORT, typed) }, onDismiss, animate, behind,
    ) {
        Mcp1SheetHeader(stringResource(R.string.blphone_section_link))
        Mcp1GlassGroup {
            McpxbValueRow(stringResource(R.string.blphone_address), "127.0.0.1")
            RowDivider(inset = true)
            McpxbFieldRow(stringResource(R.string.mcpxb_blender_port), port.value, { v -> port.value = v.filter(Char::isDigit).take(5); result.value = null }, B.DEFAULT_PORT.toString(), number = true)
            RowDivider(inset = true)
            BlenderPhoneCodeRow(code.value, { v -> code.value = B.cleanCode(v); result.value = null }, if (ui.codeSet) "••• •••" else "123 456")
        }
        Spacer(Modifier.height(Space.s3))
        Mcp1GlassGroup {
            McpxbActionRow(stringResource(if (testing.value) R.string.mcpxb_blender_testing else R.string.blphone_test), enabled = portOk && codeOk && !testing.value) {
                testing.value = true
                onTest(portInt ?: B.DEFAULT_PORT, typed) { r -> testing.value = false; result.value = r }
            }
        }
        result.value?.let { r ->
            val ok = r is com.jarves.mh.outlaw.tool.builtin.BlenderPhoneStatus.Connected
            Text(
                blenderPhoneStatusText(r), style = MaterialTheme.typography.bodySmall, color = if (ok) c.success else c.danger,
                modifier = Modifier.padding(horizontal = Space.s4, vertical = Space.s1).semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite },
            )
        }
        Mcp1SheetHeader(stringResource(R.string.blphone_section_howto))
        Mcp1GlassGroup {
            McpxbStepRow(1, stringResource(R.string.blphone_step1), null)
            RowDivider(inset = true)
            McpxbStepRow(2, stringResource(R.string.blphone_step2), null)
            RowDivider(inset = true)
            McpxbStepRow(3, stringResource(R.string.blphone_step3), null)
        }
    }
}

@Composable
internal fun blenderPhoneStatusText(s: com.jarves.mh.outlaw.tool.builtin.BlenderPhoneStatus): String = when (s) {
    is com.jarves.mh.outlaw.tool.builtin.BlenderPhoneStatus.Connected -> stringResource(R.string.blphone_state_connected, s.blender)
    com.jarves.mh.outlaw.tool.builtin.BlenderPhoneStatus.NotFound -> stringResource(R.string.blphone_state_not_found)
    com.jarves.mh.outlaw.tool.builtin.BlenderPhoneStatus.BadCode -> stringResource(R.string.blphone_state_bad_code)
    com.jarves.mh.outlaw.tool.builtin.BlenderPhoneStatus.Paused -> stringResource(R.string.blphone_state_paused)
    com.jarves.mh.outlaw.tool.builtin.BlenderPhoneStatus.NoCode -> stringResource(R.string.blphone_state_no_code)
    com.jarves.mh.outlaw.tool.builtin.BlenderPhoneStatus.OldAddon -> stringResource(R.string.blphone_state_old_addon)
    is com.jarves.mh.outlaw.tool.builtin.BlenderPhoneStatus.Error -> stringResource(R.string.blphone_state_error)
}

/** The pairing code field: digits only, masked like a PIN, numeric keypad, no autofill or suggestions. */
@Composable
private fun BlenderPhoneCodeRow(value: String, onValueChange: (String) -> Unit, placeholder: String) {
    val c = OutlawTheme.colors
    val label = stringResource(R.string.blphone_code)
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = Space.s4, vertical = Space.s3), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyLarge, color = c.textPrimary, modifier = Modifier.widthIn(min = 64.dp))
        Spacer(Modifier.width(Space.s3))
        androidx.compose.foundation.text.BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = c.textPrimary, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, autoCorrectEnabled = false),
            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(c.accent),
            modifier = Modifier.weight(1f).semantics { contentDescription = label; password() },
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) Text(placeholder, style = MaterialTheme.typography.bodyLarge, color = c.textTertiary, maxLines = 1)
                    inner()
                }
            },
        )
    }
}

/**
 * 2.2 « Blender dans Outlaw »: the install card — what it costs (download, space on the phone, free space), a real
 * progress bar from apt, Annuler, a clear error with Réessayer, then « prêt pour tes agents ». One primary action, 48 dp.
 */
@Composable
internal fun BlenderEngineCard(
    state: com.jarves.mh.outlaw.engine.LocalEngineInstall,
    onInstall: () -> Unit,
    onCancel: () -> Unit,
) {
    val c = OutlawTheme.colors
    Column(Modifier.fillMaxWidth().padding(horizontal = Space.s4, vertical = Space.s3), verticalArrangement = Arrangement.spacedBy(Space.s2)) {
        Text(stringResource(R.string.blengine_title), style = MaterialTheme.typography.bodyLarge, color = c.textPrimary)
        val (line, danger) = when (state) {
            BlInstall.NoLinux -> stringResource(R.string.blengine_no_linux) to false
            BlInstall.Checking -> stringResource(R.string.blengine_checking) to false
            is BlInstall.NotInstalled -> stringResource(R.string.blengine_size, state.downloadMb, state.installedMb) +
                (if (state.freeMb >= 0) com.jarves.mh.ui.design.joinSeparator() + stringResource(R.string.blengine_free, mbText(state.freeMb)) else "") to false
            is BlInstall.NoSpace -> stringResource(R.string.blengine_no_space, mbText(state.needMb), mbText(state.freeMb)) to true
            is BlInstall.Installing -> when (state.step) {
                BlInstall.Installing.Step.PREPARE -> stringResource(R.string.blengine_preparing)
                BlInstall.Installing.Step.DOWNLOAD -> stringResource(R.string.blengine_downloading, ((state.progress ?: 0f) * 100).toInt())
                BlInstall.Installing.Step.INSTALL -> stringResource(R.string.blengine_installing, ((state.progress ?: 0f) * 100).toInt())
            } to false
            is BlInstall.Installed -> stringResource(R.string.installed) to false
            is BlInstall.Failed -> stringResource(R.string.blengine_failed, state.detail.ifBlank { "?" }) to true
        }
        Text(
            line, style = MaterialTheme.typography.bodySmall, color = if (danger) c.danger else c.textSecondary,
            modifier = Modifier.semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite },
        )
        if (state is BlInstall.Installing) {
            val p = state.progress
            if (p == null) androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth(), color = c.accent, trackColor = c.textTertiary.copy(alpha = 0.25f))
            // beta-3 merge (UxAOneProgressBarTest): the app's one determinate bar.
            else com.jarves.mh.ui.design.OutlawProgressBar(p, fill = c.accent, modifier = Modifier.fillMaxWidth())
        }
        val action: Pair<Int, () -> Unit>? = when (state) {
            is BlInstall.NotInstalled -> R.string.blengine_install to onInstall
            is BlInstall.NoSpace, is BlInstall.Failed -> R.string.blengine_retry to onInstall
            // S3: no « Annuler » once dpkg unpacks (a kill there would leave apt broken for every agent)
            is BlInstall.Installing -> if (state.step == BlInstall.Installing.Step.INSTALL) null else R.string.mcp1_cancel to onCancel
            else -> null
        }
        if (action != null) {
            val label = stringResource(action.first)
            Box(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(Radius.m))
                    .clickableRow { action.second() }.semantics { role = Role.Button },
                contentAlignment = Alignment.CenterStart,
            ) { Text(label, style = MaterialTheme.typography.bodyLarge, color = if (state is BlInstall.Installing) c.textSecondary else c.accent) }
        }
    }
}

/** « 850 Mo » / « 1,2 Go » in the phone's locale. */
@Composable
private fun mbText(mb: Long): String = if (mb >= 1_000) stringResource(R.string.blengine_gb, String.format(java.util.Locale.getDefault(), "%.1f", mb / 1000.0))
else stringResource(R.string.blengine_mb, mb)
