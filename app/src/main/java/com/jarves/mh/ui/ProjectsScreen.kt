package com.jarves.mh.ui

import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.ios.NavBarIconButton
import com.jarves.mh.ui.design.ios.LargeTitleScaffold
import com.jarves.mh.ui.design.ios.InsetGroupedSection
import com.jarves.mh.ui.design.ios.InsetGroupedRow
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.design.ios.IosMetrics
import com.jarves.mh.ui.design.ios.IosColors
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import android.Manifest
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.Launch
import androidx.compose.material.icons.automirrored.outlined.NoteAdd
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.BatterySaver
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Chat
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ClearAll
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.HealthAndSafety
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.InstallMobile
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Launch
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.NoteAdd
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Preview
import androidx.compose.material.icons.outlined.Redo
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Undo
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import com.jarves.mh.ui.design.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import com.jarves.mh.ui.design.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.jarves.mh.BuildConfig
import com.jarves.mh.R
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChangeItem
import com.jarves.mh.model.ChatAttachment
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.DEEPSEEK_HARNESS_PROVIDERS
import com.jarves.mh.model.DSH_PROTOCOL_PROVIDERS
import com.jarves.mh.model.DevStack
import com.jarves.mh.model.DiffLine
import com.jarves.mh.model.DiffLineType
import com.jarves.mh.model.Project
import com.jarves.mh.ui.projects.ProjectDraft
import com.jarves.mh.ui.projects.ProjectDrafts
import com.jarves.mh.ui.projects.ProjectSheetHost
import com.jarves.mh.ui.projects.ProjectSource
import com.jarves.mh.model.ProjectChat
import com.jarves.mh.model.ProjectKind
import com.jarves.mh.model.ProjectType
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.model.ProviderProfile
import com.jarves.mh.model.ToolRequest
import com.jarves.mh.model.WorkspaceEntry
import com.jarves.mh.model.inferredDshApiForUrl
import com.jarves.mh.model.providersForAgent
import com.jarves.mh.network.ConnectionValidation
import com.jarves.mh.network.DiscoveredModel
import com.jarves.mh.network.GitHubRepository
import com.jarves.mh.network.ModelDiscoveryResult
import com.jarves.mh.runtime.AndroidAction
import com.jarves.mh.runtime.AndroidBuildIssue
import com.jarves.mh.runtime.AndroidBuildStage
import com.jarves.mh.runtime.AndroidHealthCheck
import com.jarves.mh.runtime.AndroidHealthFix
import com.jarves.mh.runtime.AndroidHealthStatus
import com.jarves.mh.runtime.AndroidLogLevel
import com.jarves.mh.runtime.AndroidLogLine
import com.jarves.mh.runtime.AntigravityAuthStatus
import com.jarves.mh.runtime.RuntimeExecutionService
import com.jarves.mh.runtime.RuntimeSetupService
import com.jarves.mh.runtime.supportsArm64Runtime
import com.jarves.mh.ui.design.DisplayTextStyle
import com.jarves.mh.ui.design.ListRow
import com.jarves.mh.ui.design.OutlawLockup
import com.jarves.mh.ui.design.OutlawLogo
import com.jarves.mh.ui.design.PrimaryButton
import com.jarves.mh.ui.design.Radius
import com.jarves.mh.ui.design.RowDivider
import com.jarves.mh.ui.design.RowGroup
import com.jarves.mh.ui.design.SecondaryButton
import com.jarves.mh.ui.design.SectionLabel
import com.jarves.mh.ui.design.SegmentedChoice
import com.jarves.mh.ui.design.Space
import com.jarves.mh.ui.design.TypeScale
import com.jarves.mh.ui.theme.AppLanguage
import com.jarves.mh.ui.theme.AppThemeMode
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.theme.PocketBlue
import com.jarves.mh.ui.theme.PocketGreen
import com.jarves.mh.ui.theme.PocketOrange
import java.io.ByteArrayInputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/* Home: projects list, quick start and import. Extracted from PocketDevApp.kt (M14) and redone with the
 * Outlaw component kit (M5): lockup header, display hero, one primary + one secondary button, flat rows. */

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProjectsScreen(
    state: AppUiState,
    listState: LazyListState = rememberSaveable(saver = LazyListState.Saver) { LazyListState() },
    onOpen: (Project) -> Unit = {},
    /** S2b (RV-S2 MUST 2): « Nouveau projet » / dossier / zip / git all go through the Outlaw project sheet. */
    onCreateFromDraft: (ProjectDraft) -> Unit = {},
    onCreateQuickProject: () -> Unit = {},
    onStartGitHubLogin: () -> Unit = {},
    onGenerateNewGitHubCode: () -> Unit = {},
    onRefreshGitHub: () -> Unit = {},
    onDisconnectGitHub: () -> Unit = {},
    onCloneGitHub: (GitHubRepository) -> Unit = {},
    onRenameProject: (String, String) -> Unit = { _, _ -> },
    onDeleteProject: (String) -> Unit = {},
    onSettings: () -> Unit = {},
    onPing: () -> Unit = {},
    onToggleTheme: () -> Unit = {},
    onInstallUpdate: () -> Unit = {},
) {
    var showUpdateDialog by rememberSaveable { mutableStateOf(false) }
    var showGitHubDialog by rememberSaveable { mutableStateOf(false) }
    var repositorySearch by rememberSaveable { mutableStateOf("") }
    // S2b: the open project sheet's draft (JSON so it survives rotation / process death), null when closed.
    var sheetJson by rememberSaveable { mutableStateOf<String?>(null) }
    // Ids known when « Créer le projet » was tapped: the sheet closes once a new project shows up (UI only — the
    // approval mode itself is bound to the created project by the view model, never by this).
    var sheetKnownIds by rememberSaveable { mutableStateOf<List<String>?>(null) }
    fun openSheet(source: ProjectSource) {
        sheetKnownIds = null
        sheetJson = ProjectDrafts.toJson(ProjectDraft(source = source))
    }
    val projects = projectsTabList(state.projects) // UX-B S2: free chats live in Récent
    val context = LocalContext.current
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        onInstallUpdate()
    }
    LaunchedEffect(state.appUpdate?.versionCode) {
        if (state.appUpdate != null) showUpdateDialog = true
    }
    val sheetBusy = state.projectImporting || state.gitCloneRunning
    LaunchedEffect(projects.map { it.id }, sheetKnownIds) {
        val known = sheetKnownIds ?: return@LaunchedEffect
        if (projects.any { it.id !in known }) {
            sheetJson = null
            sheetKnownIds = null
        }
    }
    val sheetDraft = sheetJson?.let { ProjectDrafts.fromJson(it) }
    if (sheetDraft != null) {
        BackHandler(enabled = !sheetBusy) { sheetJson = null; sheetKnownIds = null }
        ProjectSheetHost(
            draft = sheetDraft,
            usedSlugs = state.projects.mapTo(mutableSetOf()) { it.slug },
            busy = sheetBusy,
            message = state.projectImportMessage ?: state.gitCloneMessage,
            onChange = { sheetJson = ProjectDrafts.toJson(it) },
            onCreate = { draft ->
                sheetKnownIds = projects.map { it.id }
                onCreateFromDraft(draft)
            },
            onDismiss = { sheetJson = null; sheetKnownIds = null },
            inFirstRun = false,
            installedAgents = state.installedAgentVersions.keys,
        )
        return
    }
    val c = OutlawTheme.colors
    var showAddSheet by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    // 0.2.0 CO: accents and case ignored, the human name searched too (« boulangerie » finds « site-boulangerie »).
    val shown = if (query.isBlank()) projects else projects.filter { com.jarves.mh.ui.search.SearchWords.matches(com.jarves.mh.ui.search.SearchWords.humanProjectName(it.name), query).isNotEmpty() }
    if (showAddSheet) {
        ProjectsAddSheet(
            state = state,
            onDismiss = { showAddSheet = false },
            onQuick = { showAddSheet = false; onCreateQuickProject() },
            onSource = { source -> showAddSheet = false; openSheet(source) },
            onGitHub = {
                showAddSheet = false
                showGitHubDialog = true
                if (state.githubAuthStatus == GitHubAuthStatus.CONNECTED && state.githubRepositories.isEmpty()) onRefreshGitHub()
            },
        )
    }
    // DSP-A2 (LAYOUT_PLAN §2): large title « Projets », ONE nav-bar « + » (sheet: Projet rapide / Nouveau / Importer),
    // search under the title, one inset-grouped list. The two pills, the import accordion and « TES PROJETS » are gone.
    LargeTitleScaffold(
        title = stringResource(R.string.n_projects_title),
        listState = listState,
        grouped = true,
        actions = {
            NavBarIconButton(onClick = { showAddSheet = true }) {
                Icon(OutlawIcons.Plus, contentDescription = stringResource(R.string.dspa_projects_add), tint = c.textSecondary)
            }
        },
    ) {
        run {
            if (projects.isNotEmpty()) {
                item(key = "projects-search") { ProjectsSearchField(query = query, onQuery = { query = it }) }
            }
            if (state.projectImporting || state.gitCloneRunning) {
                item(key = "projects-busy") {
                    InsetGroupedSection {
                        InsetGroupedRow(
                            title = stringResource(if (state.gitCloneRunning) R.string.projects_cloning else R.string.projects_importing),
                            trailing = { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = c.textSecondary) },
                            divider = false,
                        )
                    }
                }
            }
            (state.projectImportMessage ?: state.gitCloneMessage)?.let { message ->
                item(key = "projects-import-message") {
                    Text(message, style = IosType.footnote, color = c.textSecondary, modifier = Modifier.padding(horizontal = 36.dp, vertical = 4.dp))
                }
            }
            state.appUpdate?.let { update ->
                item {
                    InsetGroupedSection {
                        ListRow(
                            title = stringResource(R.string.f3_update_available),
                            value = stringResource(R.string.ws_update_ready),
                            leading = { Icon(OutlawIcons.Download, null, Modifier.size(20.dp), tint = c.textPrimary) },
                            onClick = { showUpdateDialog = true },
                            trailing = {
                                Text(stringResource(R.string.ws_update), color = c.textPrimary, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
                            },
                        )
                    }
                }
            }
            if (projects.isEmpty()) {
                item(key = "projects-empty") {
                    ProjectsEmptyState(onNew = { openSheet(ProjectSource.NEW) }, onQuick = onCreateQuickProject)
                }
            } else if (shown.isEmpty()) {
                item(key = "projects-no-match") {
                    Text(
                        stringResource(R.string.dspa_projects_no_match),
                        style = IosType.body,
                        color = c.textSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp, horizontal = 24.dp),
                    )
                }
            } else {
                item(key = "projects-list") {
                    InsetGroupedSection {
                        shown.forEachIndexed { index, project ->
                            androidx.compose.runtime.key(project.id) {
                                ProjectRow(
                                    project = project,
                                    taskRunning = state.isRunning && state.activeProject?.id == project.id,
                                    terminalRunning = state.projectTerminalRunning && state.activeProject?.id == project.id,
                                    buildRunning = state.androidBuildRunning && state.activeProject?.id == project.id,
                                    onOpen = { onOpen(project) },
                                    onRename = { onRenameProject(project.id, it) },
                                    onDelete = { onDeleteProject(project.id) },
                                    divider = index < shown.lastIndex,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    if (showGitHubDialog) {
        @Suppress("DEPRECATION") // B0: LocalClipboard (suspend) migration is lane T/M work, not a mechanical bump
        val clipboard = LocalClipboardManager.current
        val filteredRepositories = state.githubRepositories.filter { repository ->
            repositorySearch.isBlank() || repository.fullName.contains(repositorySearch, ignoreCase = true)
        }
        AlertDialog(
            onDismissRequest = { if (!state.gitCloneRunning) showGitHubDialog = false },
            icon = { Icon(Icons.Outlined.Code, null, tint = PocketOrange) },
            title = { Text(state.githubLogin?.let { stringResource(R.string.projects_github_account, it) } ?: stringResource(R.string.projects_connect_github)) },
            text = {
                when (state.githubAuthStatus) {
                    GitHubAuthStatus.DISCONNECTED, GitHubAuthStatus.ERROR -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        state.githubMessage?.let {
                            Text(
                                it,
                                color = if (state.githubAuthStatus == GitHubAuthStatus.ERROR) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = TypeScale.labelMedium,
                            )
                        }
                        Button(onClick = onStartGitHubLogin, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.ws_github_signin)) }
                    }
                    GitHubAuthStatus.STARTING -> Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                        CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.5.dp)
                        Spacer(Modifier.height(12.dp))
                        Text(state.githubMessage ?: stringResource(R.string.ws_github_starting))
                    }
                    GitHubAuthStatus.AWAITING_USER -> Column(verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(stringResource(R.string.ws_github_enter_code), fontSize = TypeScale.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Surface(
                            modifier = Modifier.fillMaxWidth().clickable { state.githubUserCode?.let { clipboard.setText(AnnotatedString(it)) } },
                            shape = Radius.shapeM,
                            color = MaterialTheme.colorScheme.primaryContainer,
                        ) {
                            Text(
                                state.githubUserCode.orEmpty(),
                                modifier = Modifier.padding(16.dp),
                                textAlign = TextAlign.Center,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                fontSize = TypeScale.titleLarge,
                                letterSpacing = 2.sp,
                            )
                        }
                        Text(stringResource(R.string.ws_github_tap_code), fontSize = TypeScale.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        OutlinedButton(
                            onClick = onGenerateNewGitHubCode,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(OutlawIcons.RefreshCw, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.ws_github_new_code))
                        }
                    }
                    GitHubAuthStatus.CONNECTED -> Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(state.githubMessage ?: stringResource(R.string.ws_github_select_repo), modifier = Modifier.weight(1f), fontSize = TypeScale.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            IconButton(onClick = onRefreshGitHub, enabled = !state.githubRepositoriesLoading) {
                                Icon(OutlawIcons.RefreshCw, stringResource(R.string.ws_github_refresh_repos))
                            }
                        }
                        OutlinedTextField(
                            value = repositorySearch,
                            onValueChange = { repositorySearch = it },
                            placeholder = { Text(stringResource(R.string.ws_github_search_repos)) },
                            leadingIcon = { Icon(Icons.Outlined.Search, null) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        // UXV1: skeleton rows instead of a bare progress line while the repositories load.
                        if (state.githubRepositoriesLoading && filteredRepositories.isEmpty()) com.jarves.mh.ui.design.SkeletonRows(count = 4)
                        else if (state.githubRepositoriesLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
                        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 350.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(filteredRepositories, key = { it.fullName }) { repository ->
                                Surface(
                                    modifier = Modifier.fillMaxWidth().clickable(enabled = !state.gitCloneRunning) {
                                        showGitHubDialog = false
                                        onCloneGitHub(repository)
                                    },
                                    shape = Radius.shapeM,
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                ) {
                                    Row(Modifier.padding(11.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Icon(if (repository.private) Icons.Outlined.Key else Icons.Outlined.Code, null, modifier = Modifier.size(17.dp), tint = PocketOrange)
                                        Spacer(Modifier.width(9.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(repository.fullName, fontSize = TypeScale.caption, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text("${if (repository.private) stringResource(R.string.ws_repo_private) else stringResource(R.string.ws_repo_public)}${com.jarves.mh.ui.design.joinSeparator()}${repository.defaultBranch}", fontSize = TypeScale.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                if (state.githubAuthStatus == GitHubAuthStatus.CONNECTED) {
                    TextButton(onClick = { showGitHubDialog = false }) { Text(stringResource(R.string.action_close)) }
                }
            },
            dismissButton = {
                if (state.githubAuthStatus == GitHubAuthStatus.CONNECTED) {
                    TextButton(onClick = { onDisconnectGitHub(); showGitHubDialog = false }) { Text(stringResource(R.string.ws_disconnect)) }
                } else if (state.githubAuthStatus != GitHubAuthStatus.STARTING) {
                    TextButton(onClick = { showGitHubDialog = false }) { Text(stringResource(R.string.action_cancel)) }
                }
            },
        )
    }
    val update = state.appUpdate
    if (showUpdateDialog && update != null) {
        val canInstall = Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()
        val downloading = state.appUpdateStatus == AppUpdateStatus.DOWNLOADING
        val installing = state.appUpdateStatus == AppUpdateStatus.INSTALLING
        val total = state.appUpdateTotalBytes
        val downloaded = state.appUpdateDownloadedBytes
        val progress = if (total > 0) (downloaded.toFloat() / total).coerceIn(0f, 1f) else 0f
        AlertDialog(
            onDismissRequest = { if (!installing) showUpdateDialog = false },
            icon = { Icon(OutlawIcons.Download, null, tint = PocketOrange, modifier = Modifier.size(34.dp)) },
            title = { Text(stringResource(R.string.f3_update_available), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (update.sizeBytes > 0) Text(stringResource(R.string.ws_update_download_size, formatFileSize(update.sizeBytes)), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = TypeScale.labelMedium)
                    if (!canInstall) {
                        Surface(shape = Radius.shapeM, color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f)) {
                            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.Top) {
                                Icon(Icons.Outlined.Warning, null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.ws_update_allow_unknown_apps), fontSize = TypeScale.labelMedium)
                            }
                        }
                    }
                    if (downloading) {
                        if (total > 0) com.jarves.mh.ui.design.OutlawProgressBar(progress, fill = com.jarves.mh.ui.theme.OutlawTheme.colors.accent) // DRFIX6 N2
                        else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(
                            if (total > 0) stringResource(R.string.ws_update_downloading_progress, formatFileSize(downloaded), formatFileSize(total), (progress * 100).toInt()) else stringResource(R.string.ws_update_downloading, formatFileSize(downloaded)),
                            fontSize = TypeScale.caption,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (installing) Text(stringResource(R.string.ws_update_verified_installing), color = PocketGreen, fontSize = TypeScale.labelMedium)
                    state.appUpdateError?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = TypeScale.labelMedium) }
                }
            },
            confirmButton = {
                Button(
                    enabled = !downloading && !installing,
                    onClick = {
                        if (!canInstall && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            permissionLauncher.launch(
                                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")),
                            )
                        } else {
                            onInstallUpdate()
                        }
                    },
                ) {
                    Text(when { !canInstall -> stringResource(R.string.ws_grant_permission); downloading -> stringResource(R.string.ws_downloading_ellipsis); installing -> stringResource(R.string.tools_installing); else -> stringResource(R.string.ws_download_and_install) })
                }
            },
            dismissButton = { if (!installing) TextButton(onClick = { showUpdateDialog = false }) { Text(stringResource(R.string.ws_later)) } },
        )
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ProjectRow(
    project: Project,
    taskRunning: Boolean,
    terminalRunning: Boolean,
    buildRunning: Boolean,
    onOpen: () -> Unit,
    onRename: (String) -> Unit,
    onDelete: () -> Unit,
    divider: Boolean = true,
) {
    var menuOpen by rememberSaveable(project.id) { mutableStateOf(false) }
    var showRename by rememberSaveable(project.id) { mutableStateOf(false) }
    var showDelete by rememberSaveable(project.id) { mutableStateOf(false) }
    var renameText by rememberSaveable(project.id) { mutableStateOf(project.name) }
    val c = OutlawTheme.colors
    val busyLabel = when {
        taskRunning -> stringResource(R.string.ws_task_running)
        buildRunning -> stringResource(R.string.an_android_build)
        terminalRunning -> stringResource(R.string.ws_terminal_running)
        else -> null
    }
    // ONE subtitle line (« TypeScript · il y a 2 h »); the description lives on the project page (LAYOUT_PLAN §2).
    val meta = listOf(project.language, project.localizedUpdatedAt()).filter { it.isNotBlank() }.joinToString(com.jarves.mh.ui.design.joinSeparator())
    val subtitle = busyLabel ?: meta.ifBlank { null }
    Box {
        InsetGroupedRow(
            // 0.2.0 CO: a folder-style name reads as words (« Site boulangerie »).
            title = com.jarves.mh.ui.search.SearchWords.humanProjectName(project.name),
            value = subtitle,
            leading = {
                Icon(
                    if (project.type == ProjectType.ANDROID) Icons.Outlined.Android else Icons.Outlined.Folder,
                    null,
                    Modifier.size(22.dp),
                    tint = c.accentText,
                )
            },
            trailing = if (busyLabel != null) ({ Box(Modifier.size(8.dp).background(c.accent, CircleShape)) }) else null,
            chevron = true,
            divider = divider,
            // Long-press = context menu (Renommer / Supprimer); the Android « ⋮ » button is gone.
            modifier = Modifier.combinedClickable(
                onClick = onOpen,
                onLongClick = { menuOpen = true },
                onLongClickLabel = stringResource(R.string.ws_project_options),
            ),
        )
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.ws_rename_project)) },
                leadingIcon = { Icon(OutlawIcons.Pencil, null) },
                onClick = { menuOpen = false; renameText = project.name; showRename = true },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.ws_delete_project), color = c.danger) },
                leadingIcon = { Icon(Icons.Outlined.Delete, null, tint = c.danger) },
                onClick = { menuOpen = false; showDelete = true },
            )
        }
    }
    if (showRename) {
        AlertDialog(
            onDismissRequest = { showRename = false },
            title = { Text(stringResource(R.string.ws_rename_project)) },
            text = { OutlinedTextField(renameText, { renameText = it }, label = { Text(stringResource(R.string.ws_project_name)) }, singleLine = true) },
            confirmButton = { TextButton(onClick = { onRename(renameText); showRename = false }, enabled = renameText.isNotBlank()) { Text(stringResource(R.string.action_save)) } },
            dismissButton = { TextButton(onClick = { showRename = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    if (showDelete) {
        AlertDialog(
            onDismissRequest = { showDelete = false },
            title = { Text(stringResource(R.string.ws_delete_project_title)) },
            text = { Text(stringResource(R.string.ws_delete_project_desc)) },
            confirmButton = { TextButton(onClick = { onDelete(); showDelete = false }) { Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { showDelete = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

/** DSP-A2: the « + » sheet — create first (Projet rapide, Nouveau projet), then every import source. */
@Composable
private fun ProjectsAddSheet(
    state: AppUiState,
    onDismiss: () -> Unit,
    onQuick: () -> Unit,
    onSource: (ProjectSource) -> Unit,
    onGitHub: () -> Unit,
) {
    val c = OutlawTheme.colors
    val busy = state.projectImporting || state.gitCloneRunning
    val icon: @Composable (androidx.compose.ui.graphics.vector.ImageVector) -> Unit = { v -> Icon(v, null, Modifier.size(22.dp), tint = c.textPrimary) }
    com.jarves.mh.ui.design.ios.OutlawSheet(onDismiss = onDismiss) {
        Text(
            stringResource(R.string.dspa_projects_add),
            style = IosType.headline,
            color = c.textPrimary,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 4.dp).semantics { heading() },
        )
        InsetGroupedSection(header = stringResource(R.string.dspa_projects_create)) {
            InsetGroupedRow(title = stringResource(R.string.projects_quick_project), leading = { icon(Icons.AutoMirrored.Outlined.Chat) }, chevron = true, onClick = onQuick)
            InsetGroupedRow(title = stringResource(R.string.projects_new_project), leading = { icon(OutlawIcons.Plus) }, chevron = true, divider = false, onClick = { onSource(ProjectSource.NEW) })
        }
        InsetGroupedSection(header = stringResource(R.string.dspa_projects_import)) {
            InsetGroupedRow(title = stringResource(R.string.projsheet_source_folder), leading = { icon(Icons.Outlined.Folder) }, chevron = true, onClick = if (busy) null else ({ onSource(ProjectSource.FOLDER) }))
            InsetGroupedRow(title = stringResource(R.string.projects_zip_file), leading = { icon(Icons.Outlined.FolderZip) }, chevron = true, onClick = if (busy) null else ({ onSource(ProjectSource.ZIP) }))
            InsetGroupedRow(title = stringResource(R.string.projects_git_url), leading = { icon(Icons.Outlined.Link) }, chevron = true, onClick = if (busy) null else ({ onSource(ProjectSource.GIT) }))
            InsetGroupedRow(
                title = state.githubLogin?.let { stringResource(R.string.projects_github_account, it) } ?: stringResource(R.string.projects_connect_github),
                leading = { icon(Icons.Outlined.Code) },
                chevron = true,
                divider = false,
                onClick = if (state.gitCloneRunning) null else onGitHub,
            )
        }
        Spacer(Modifier.navigationBarsPadding().height(16.dp))
    }
}

/** DSP-A2: empty Projets — icon, « Aucun projet », ONE primary « Nouveau projet », quiet « Projet rapide » under it. */
@Composable
private fun ProjectsEmptyState(onNew: () -> Unit, onQuick: () -> Unit) {
    val c = OutlawTheme.colors
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Space.s2),
    ) {
        Icon(Icons.Outlined.CreateNewFolder, null, Modifier.size(44.dp), tint = c.textTertiary)
        Text(stringResource(R.string.projects_empty_title), style = IosType.headline, color = c.textPrimary, textAlign = TextAlign.Center)
        Spacer(Modifier.height(Space.s2))
        PrimaryButton(text = stringResource(R.string.projects_new_project), onClick = onNew, icon = OutlawIcons.Plus, modifier = Modifier.fillMaxWidth())
        TextButton(onClick = onQuick) { Text(stringResource(R.string.projects_quick_project), color = c.textPrimary, style = IosType.body) }
    }
}

/** DSP-A2: iOS search field under the large title (filters by project name). */
@Composable
private fun ProjectsSearchField(query: String, onQuery: (String) -> Unit) {
    val c = OutlawTheme.colors
    val label = stringResource(R.string.dspa_projects_search)
    Row(
        Modifier
            .padding(horizontal = IosMetrics.layoutMargin, vertical = 4.dp)
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(IosColors.segmentTrack(c))
            .padding(start = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Search, null, Modifier.size(18.dp), tint = c.textSecondary)
        Spacer(Modifier.width(8.dp))
        androidx.compose.foundation.text.BasicTextField(
            value = query,
            onValueChange = onQuery,
            singleLine = true,
            textStyle = IosType.body.copy(color = c.textPrimary),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(c.accent),
            modifier = Modifier.weight(1f).semantics { contentDescription = label },
            decorationBox = { inner ->
                // DSP-A3: the editable field itself is the 48 dp target (a11y audit), not only its grey capsule.
                Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) Text(label, style = IosType.body, color = c.textSecondary, maxLines = 1)
                    inner()
                }
            },
        )
        if (query.isNotEmpty()) {
            IconButton(onClick = { onQuery("") }) { Icon(Icons.Outlined.Close, stringResource(R.string.action_cancel), Modifier.size(18.dp), tint = c.textSecondary) }
        } else {
            Spacer(Modifier.width(10.dp))
        }
    }
}

/** UX-B S2: the projects the Projects tab and Réglages › Projets et approbations list: free chats (QUICK_PROJECT containers) are conversations, not projects, and live in Récent. */
internal fun projectsTabList(projects: List<Project>): List<Project> = projects.filter { it.kind != ProjectKind.QUICK_PROJECT }
