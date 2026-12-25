package com.jarves.mh.ui

import com.jarves.mh.ui.design.OutlawIcons
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.runtime.collectAsState
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import com.jarves.mh.ui.engines.GeminiKeyDialog

import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import com.jarves.mh.ui.tools.WorkspaceOverflowMenu
import com.jarves.mh.ui.tools.WorkspaceToolsContent
import com.jarves.mh.ui.sheets.OutlawSheetHost
import com.jarves.mh.ui.sheets.OutlawSheetKind
import com.jarves.mh.ui.sheets.OutlawToolSheet
import com.jarves.mh.ui.tools.WorkspaceToolsPage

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.drop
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
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.BatterySaver
import androidx.compose.material.icons.outlined.BugReport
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
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.Edit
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
import androidx.compose.material.icons.outlined.Language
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
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Undo
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material.icons.outlined.Web
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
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
import androidx.compose.material3.OutlinedButton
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
import com.jarves.mh.model.AndroidTemplate
import com.jarves.mh.model.ChangeItem
import com.jarves.mh.model.ChatAttachment
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.DEEPSEEK_HARNESS_PROVIDERS
import com.jarves.mh.model.DSH_PROTOCOL_PROVIDERS
import com.jarves.mh.model.DevStack
import com.jarves.mh.model.DiffLine
import com.jarves.mh.model.DiffLineType
import com.jarves.mh.model.Project
import com.jarves.mh.model.ProjectChat
import com.jarves.mh.model.ProjectKind
import com.jarves.mh.model.ProjectType
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.model.ProviderProfile
import com.jarves.mh.model.ToolRequest
import com.jarves.mh.model.WorkspaceEntry
import com.jarves.mh.model.inferredDshApiForUrl
import com.jarves.mh.model.projectSlug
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
import com.jarves.mh.ui.design.OutlawLogo
import com.jarves.mh.ui.design.Radius
import com.jarves.mh.ui.design.SegmentedChoice
import com.jarves.mh.ui.design.Space
import com.jarves.mh.ui.design.TypeScale
import com.jarves.mh.ui.theme.AppLanguage
import com.jarves.mh.ui.theme.AppThemeMode
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.obsidian.frostedBar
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
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarDuration
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.semantics.onLongClick

/* Project workspace: header (conversation title), drawer, 4-tab bar (Chat · Fichiers · Terminal · Web) and the tab hosts.
 * Extracted from PocketDevApp.kt (M14). */

/**
 * DRFIX MUST 2: the chat header's hairline alpha: visible only once content is under it. 2.2 « pro » (Guest « Opaque »):
 * the whole border colour, so the edge is exactly the chrome's hairline ([com.jarves.mh.ui.obsidian.chromeBorder]).
 */
internal fun chatHeaderEdgeAlpha(scrolledUnder: Boolean): Float = if (scrolledUnder) CHAT_HEADER_EDGE_ALPHA else 0f

internal const val CHAT_HEADER_EDGE_ALPHA = 1f

/** 2.2.0-beta2 (critic R3 N5): how the bar's hairline appears — a Motion.short fade, or at once under reduced motion. */
internal fun chatHeaderEdgeSpec(reduced: Boolean): androidx.compose.animation.core.AnimationSpec<Float> =
    if (reduced) androidx.compose.animation.core.snap() else androidx.compose.animation.core.tween(com.jarves.mh.ui.design.Motion.short)
internal const val CHAT_HEADER_TAG = "chat_header"

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun WorkspaceScreen(
    state: AppUiState,
    /** 2.2 (design B1 R1 S8): the header menu's « Page de l’agent ». Null = not offered. */
    onOpenAgentPage: ((agentId: String) -> Unit)? = null,
    /** 0.2 item 4: « Sur l’écran d’accueil » in the Aperçu (null = not offered). */
    onPinToHome: (() -> Unit)? = null,
    /** Brief R4 « Ordinateur »: the agent computer's live screen (terminal tail) and the real Linux update, when there is one. */
    computerFeed: com.jarves.mh.ui.myagents.AgentComputerFeed = com.jarves.mh.ui.myagents.AgentComputerFeed(),
    /** DSP-A (C70/P22): opens the project's Hermes from the chat's « … » menu. */
    onOpenHermes: (() -> Unit)? = null,
    /** M4: the streamed answer, outside [state] (MainViewModel.liveStream). */
    liveStream: kotlinx.coroutines.flow.StateFlow<LiveStream>? = null,
    /** 0.3 lane L: "Résumer et continuer" (header ⋮) and "Relire" (diff cards); see ChatHarness. */
    harnessActions: ChatHarnessActions? = null,
    outlawRun: OutlawRunActions? = null,
    onBack: () -> Unit = {},
    onSend: (String) -> Unit = {},
    onStop: () -> Unit = {},
    onSteerFollowUp: (String) -> Unit = {},
    onRemoveFollowUp: (String) -> Unit = {},
    onApproval: (Boolean) -> Unit = {},
    onRefreshFiles: () -> Unit = {},
    onLoadProjectDirectory: (String) -> Unit = {},
    onCreateWorkspaceEntry: (String, String, Boolean) -> Unit = { _, _, _ -> },
    onRenameWorkspaceEntry: (String, String) -> Unit = { _, _ -> },
    onDeleteWorkspaceEntry: (String) -> Unit = {},
    onUploadToWorkspace: (String, List<Uri>) -> Unit = { _, _ -> },
    onShareWorkspaceFile: (String) -> Unit = {},
    onSaveWorkspaceFileCopy: (String, Uri) -> Unit = { _, _ -> },
    onOpenFile: (WorkspaceEntry) -> Unit = {},
    onCloseFile: () -> Unit = {},
    onBeginFileEdit: () -> Unit = {},
    onUpdateFileDraft: (String) -> Unit = {},
    onCancelFileEdit: () -> Unit = {},
    onSaveFile: () -> Unit = {},
    onReloadFile: () -> Unit = {},
    onDismissFileConflict: () -> Unit = {},
    onKeepTurnChanges: (String, String?) -> Unit = { _, _ -> },
    onRevertTurnChanges: (String, String?) -> Unit = { _, _ -> },
    onReapplyTurnChanges: (String, String?) -> Unit = { _, _ -> },
    loadTurnFileDiff: suspend (String, String) -> List<com.jarves.mh.model.DiffLine> = { _, _ -> emptyList() },
    onRerunInAuto: () -> Unit = {},
    onDismissReviewStall: () -> Unit = {},
    onCreateChat: () -> Unit = {},
    onSwitchChat: (String) -> Unit = {},
    onTerminalRun: (String) -> Unit = {},
    onTerminalInput: (String) -> Unit = {},
    onTerminalInterrupt: () -> Unit = {},
    onTerminalPrepare: (String) -> Unit = {},
    onTerminalDraftConsumed: () -> Unit = {},
    onTerminalOpened: () -> Unit = {},
    onInstallOpenCode: () -> Unit = {},
    onStartAntigravitySignIn: () -> Unit = {},
    /** FL5: "Changer de compte" on Google's account refusal. */
    onSwitchAntigravityAccount: (() -> Unit)? = null,
    /** FL6: Gemini key actions (the account refusal card's third action opens the key dialog). */
    agyKeyActions: AgyKeyActions? = null,
    /** FL4 + I5: "Faire confiance à ce projet ?" (vm.projectTrustRequest and its two answers). */
    projectTrustRequest: com.jarves.mh.hooks.ProjectTrust.Request? = null,
    onTrustProject: ((String) -> Unit)? = null,
    onDismissProjectTrust: () -> Unit = {},
    onSubmitAntigravityCode: (String) -> Unit = {},
    onStartOpenCode: () -> Unit = {},
    onStopOpenCode: () -> Unit = {},
    onTerminalStop: () -> Unit = {},
    onTerminalClear: () -> Unit = {},
    onTerminalConfirm: () -> Unit = {},
    onTerminalCancel: () -> Unit = {},
    onUseSuggestedProjectRoot: () -> Unit = {},
    onExportProject: (Uri, ExportSelection) -> Unit = { _, _ -> },
    onAddAttachments: (List<Uri>) -> Unit = {},
    onRemoveAttachment: (String) -> Unit = {},
    onOpenAttachment: (ChatAttachment) -> Unit = {},
    onBuildAndRunAndroid: () -> Unit = {},
    onAndroidAction: (AndroidAction) -> Unit = {},
    onRefreshAndroidDashboard: () -> Unit = {},
    onShareAndroidApk: () -> Unit = {},
    onSaveAndroidApk: (Uri) -> Unit = {},
    onOpenAndroidAppDetails: () -> Unit = {},
    onUninstallAndroidApp: () -> Unit = {},
    onOpenAndroidIssue: (AndroidBuildIssue) -> Unit = {},
    onAndroidHealthFix: (AndroidHealthFix) -> Unit = {},
    onRefreshAndroidHealth: () -> Unit = {},
    onStartAndroidLogcat: () -> Unit = {},
    onStopAndroidLogcat: () -> Unit = {},
    onToggleAndroidLogcatPause: () -> Unit = {},
    onClearAndroidLogcat: () -> Unit = {},
    onAndroidLogcatQuery: (String) -> Unit = {},
    onAndroidLogcatLevel: (AndroidLogLevel) -> Unit = {},
    onOpenAndroidLogLine: (AndroidLogLine) -> Unit = {},
    onCancelAndroidBuild: () -> Unit = {},
    onCleanAndroid: () -> Unit = {},
    onInstallAndroidTools: () -> Unit = {},
    onRetry: () -> Unit = {},
    onEditLast: (String) -> Unit = {},
    onRunPlan: () -> Unit = {},
    onSelectModel: (String) -> Unit = {},
    onSelectEffort: (String) -> Unit = {},
    onSetMode: (com.jarves.mh.harness.AgyMode) -> Unit = {},
    onRefreshModels: () -> Unit = {},
    /** Lane P: the « Moteur et modèle » picker's engines (the Moteurs rows, real state) and its actions. */
    pickerRows: List<com.jarves.mh.ui.engines.EngineRowState> = emptyList(),
    pickerOutlawKeys: List<com.jarves.mh.outlaw.provider.ProviderKey> = emptyList(),
    pickerOutlawSharedGemini: Boolean = false,
    pickerActions: com.jarves.mh.ui.picker.PickerActions = com.jarves.mh.ui.picker.PickerActions(),
    onRestoreCheckpoint: (String) -> Unit = {},
    /** F5 (AUDIT A P0 #2): « Annuler la restauration » and its close. */
    onUndoRestore: () -> Unit = {},
    onDismissRestoreUndo: () -> Unit = {},
    onResumeTask: () -> Unit = {},
    onLoadOlderMessages: () -> Unit = {},
    /** 0.4 L5: the notification card was answered (Lane L: viewModel::answerNotificationAsk). */
    onNotificationAsk: () -> Unit = {},
    readProjectMemory: () -> String = { "" },
    onSaveProjectMemory: (String) -> Unit = {},
    onSetVerify: (Boolean) -> Unit = {},
    onSetVerifyCommand: (String) -> Unit = {},
    /** Purge a deleted chat (messages + list entry) once its Undo window is over. Lane L: viewModel::deleteChat. */
    onDeleteChat: (String) -> Unit = {},
    /** H1b: open the Agent page (the Outlaw engine's keys card) from the engine's key failure card. */
    onOpenEngineKeys: (() -> Unit)? = null,
    /** Test hook: open on a given tab ("web" opens the merged Aperçu/OpenCode tab). */
    initialTab: String? = null,
) {
    // Lane N (DESIGN_DOC §2): the Mission route. No conversation drawer and no bottom tabs: back goes to Poste, and
    // Fichiers / Terminal / Aperçu / Revue / Mémoire / Automatisations / Build Android / Export live in the tools sheet.
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val isAndroidProject = state.androidProjectDetected
    var pendingAndroidAction by remember { mutableStateOf<AndroidAction?>(null) }
    // F4 (audit C #29): saved across an activity recreation (the system picker is open when it happens).
    var exportSelection by rememberSaveable(state.activeProject?.id, stateSaver = ExportSelectionSaver) { mutableStateOf(ExportSelection()) }
    var exportSelectionMode by rememberSaveable(state.activeProject?.id) { mutableStateOf(false) }
    val exportProjectLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip"),
        onResult = { uri -> if (uri != null) onExportProject(uri, exportSelection) },
    )
    // 0.4 L5: Android 13+ notification permission, asked from the chat's one-time card.
    val notificationPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val attachmentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
        onResult = onAddAttachments,
    )
    // OUTLAW 0.2.2 D (like ChatGPT / Claude / Gemini): « + » → Photos opens the system photo picker's half-sheet (no
    // permission, several at once); the picked photos join the attachments shown above the composer.
    val photoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(PhotoPick.MAX),
        onResult = onAddAttachments,
    )
    var pendingUploadParent by rememberSaveable { mutableStateOf<String?>(null) }
    val uploadLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
        onResult = { uris ->
            pendingUploadParent?.let { parent -> onUploadToWorkspace(parent, uris) }
            pendingUploadParent = null
        },
    )
    var pendingCopyPath by rememberSaveable { mutableStateOf<String?>(null) }
    val saveCopyLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*"),
        onResult = { uri ->
            val path = pendingCopyPath
            if (uri != null && path != null) onSaveWorkspaceFileCopy(path, uri)
            pendingCopyPath = null
        },
    )
    // OBSIDIAN (AUDIT v3 §2.3, user → agent): « Capture annotée » (pick → draw → PNG) and « Vidéo d'écran » (six JPEG frames).
    var annotating by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    val mediaScope = rememberCoroutineScope()
    val annotatePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) mediaScope.launch {
            annotating = withContext(Dispatchers.IO) { com.jarves.mh.ui.obsidian.FrameExtractor.loadForAnnotation(context, uri) }
        }
    }
    val framesLabel = androidx.compose.ui.res.pluralStringResource(R.plurals.obs_frames_extracted, com.jarves.mh.ui.obsidian.FrameExtractor.FRAMES, com.jarves.mh.ui.obsidian.FrameExtractor.FRAMES)
    val screenVideoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) mediaScope.launch {
            val frames = withContext(Dispatchers.IO) {
                com.jarves.mh.ui.obsidian.FrameExtractor.extract(context, uri, java.io.File(context.cacheDir, "camera/frames"))
            }
            if (frames.isNotEmpty()) {
                onAddAttachments(frames.map { Uri.fromFile(it) })
                Toast.makeText(context, framesLabel, Toast.LENGTH_SHORT).show()
            }
        }
    }
    annotating?.let { bmp ->
        com.jarves.mh.ui.obsidian.AnnotationEditor(
            bitmap = bmp,
            outDir = java.io.File(context.cacheDir, "camera/annotated"),
            onDone = { file -> annotating = null; onAddAttachments(listOf(Uri.fromFile(file))) },
            onCancel = { annotating = null },
        )
    }
    var pendingVideoUri by rememberSaveable { mutableStateOf<String?>(null) }
    val recordVideoLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CaptureVideo()) { saved ->
        val uri = pendingVideoUri?.let(Uri::parse)
        pendingVideoUri = null
        if (saved && uri != null) onAddAttachments(listOf(uri))
    }
    val composerMedia = remember(annotatePicker, screenVideoPicker, recordVideoLauncher) {
        com.jarves.mh.ui.obsidian.ComposerMediaActions(
            annotateScreenshot = { annotatePicker.launch("image/*") },
            screenVideo = { screenVideoPicker.launch("video/*") },
            recordVideo = {
                runCatching {
                    val uri = com.jarves.mh.ui.obsidian.ChatMediaB2.createCameraVideoUri(context)
                    pendingVideoUri = uri.toString()
                    recordVideoLauncher.launch(uri)
                }.onFailure {
                    pendingVideoUri = null
                    Toast.makeText(context, context.getString(R.string.chat_camera_unavailable), Toast.LENGTH_LONG).show()
                }
            },
        )
    }
    var pendingPhotoUri by rememberSaveable { mutableStateOf<String?>(null) }
    val takePhotoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture(),
        onResult = { saved ->
            val uri = pendingPhotoUri?.let(Uri::parse)
            pendingPhotoUri = null
            if (saved && uri != null) onAddAttachments(listOf(uri))
        },
    )
    val unknownAppsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
        onResult = {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()) {
                pendingAndroidAction?.let(onAndroidAction)
            } else {
                Toast.makeText(context, context.getString(R.string.ws_allow_app_installs), Toast.LENGTH_LONG).show()
            }
            pendingAndroidAction = null
        },
    )
    val saveApkLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/vnd.android.package-archive"),
        onResult = { uri -> if (uri != null) onSaveAndroidApk(uri) },
    )
    val chatListState = rememberLazyListState()
    var userScrolledUp by rememberSaveable { mutableStateOf(false) }

    // DRFIX9 (RV-DRFIX6 S2): the same conditions as ChatScreen's LazyColumn items (older-messages button: the loader is
    // always wired here; work row: `isRunning || liveProcess.isNotEmpty()`), so the end index is a real item.
    val chatItemCount = state.messages.size + (if (state.chat.olderCount > 0) 1 else 0) +
        (if (state.isRunning || state.liveProcess.isNotEmpty()) 1 else 0) +
        (if (state.pendingApproval != null) 1 else 0)

    // 1.0 process death (0.4 L8): a chat reopens where the reader left it (roughly), else at the bottom.
    val scrollStore = rememberScrollStore()
    LaunchedEffect(state.activeChatId) {
        val anchor = state.activeChatId?.let { id -> scrollStore?.scroll(id) }
        val index = com.jarves.mh.session.AppRestore.scrollIndex(anchor, chatItemCount)
        userScrolledUp = index != null
        if (index != null) chatListState.scrollToItem(index, anchor?.offset ?: 0)
        else if (chatItemCount > 0) chatListState.scrollToChatEnd(chatItemCount - 1) // DRFIX MUST 3: the very end
    }
    LaunchedEffect(state.activeChatId, scrollStore) {
        val id = state.activeChatId ?: return@LaunchedEffect
        val store = scrollStore ?: return@LaunchedEffect
        snapshotFlow { chatListState.isScrollInProgress }.drop(1).collect { scrolling ->
            if (!scrolling) store.saveScroll(id, com.jarves.mh.session.AppRestore.anchorFor(
                chatListState.firstVisibleItemIndex, chatListState.firstVisibleItemScrollOffset,
                chatListState.layoutInfo.totalItemsCount, atBottom = !chatListState.canScrollForward,
            ))
        }
    }

    // When the user actively scrolls/touches the screen, detect if they scrolled up to read thinking/messages.
    LaunchedEffect(chatListState.isScrollInProgress) {
        if (chatListState.isScrollInProgress) {
            if (chatListState.canScrollForward) {
                userScrolledUp = true
            }
        } else {
            // If user scrolled back down to the very bottom, re-enable follow mode
            if (!chatListState.canScrollForward) {
                userScrolledUp = false
            }
        }
    }

    // Follow new tokens/updates only when user is at the bottom and has not scrolled up to read.
    LaunchedEffect(
        state.messages.size,
        state.liveProcess.size,
        state.liveProcess.lastOrNull()?.detail,
        state.pendingApproval,
    ) {
        if (!state.isRunning || chatItemCount <= 0 || userScrolledUp || chatListState.isScrollInProgress) return@LaunchedEffect
        if (!chatListState.canScrollForward) {
            chatListState.scrollToChatEnd(chatItemCount - 1) // DRFIX MUST 3: follow the end of a tall last message
        }
    }

    var selectedTab by rememberSaveable { mutableStateOf(if (initialTab == "web") WorkspaceTab.OPENCODE else WorkspaceTab.CHAT) }
    // ENG-C2: a terminal draft prepared from outside the mission (« Ouvrir Codync » on Moteurs) opens the Terminal tab on it.
    LaunchedEffect(state.projectTerminalDraft) {
        if (state.projectTerminalDraft != null && selectedTab != WorkspaceTab.TERMINAL) {
            selectedTab = WorkspaceTab.TERMINAL
            onTerminalOpened()
        }
    }
    var webTab by rememberSaveable { mutableStateOf(WorkspaceTab.PREVIEW) }
    // 0.2 item 1: the agent's new server opens the Aperçu over the chat (an older one does not, on opening the screen).
    var previewSeen by rememberSaveable { mutableIntStateOf(state.previewOpenSeq) }
    LaunchedEffect(state.previewOpenSeq) {
        if (state.previewOpenSeq > previewSeen) {
            previewSeen = state.previewOpenSeq
            if (selectedTab == WorkspaceTab.CHAT && state.previewReady) {
                webTab = WorkspaceTab.PREVIEW
                selectedTab = WorkspaceTab.PREVIEW
            }
        }
    }
    var showAndroidBuild by rememberSaveable { mutableStateOf(false) }
    var showMissionTools by rememberSaveable { mutableStateOf(false) }
    var showConversationShare by rememberSaveable { mutableStateOf(false) }
    // A panel (Fichiers, Terminal, Aperçu) is open over the mission: back returns to the Fil first.
    // System back closes the open sheet first: OutlawSheetHost's own BackHandler.
    // 0.4 D6: Git / hooks page over the workspace (backends from lane L via LocalToolsBackends).
    val toolsBackends = com.jarves.mh.ui.tools.LocalToolsBackends.current
    var toolsPage by rememberSaveable { mutableStateOf<WorkspaceToolsPage?>(null) }
    // Keyed by project id (rootPath is blank for most projects): lane L's backends resolve it. Shown as a sheet (lane S3).
    val lastToolsPage = remember { mutableStateOf<WorkspaceToolsPage?>(null) }.apply { if (toolsPage != null) value = toolsPage }.value
    // The sheet that is open (or closing: its content stays while it slides away).
    val sheetTab = remember { mutableStateOf(WorkspaceTab.FILES) }.apply { if (selectedTab != WorkspaceTab.CHAT) value = selectedTab }.value
    val activeChat = state.projectChats.firstOrNull { it.id == state.activeChatId }
    val requestAndroidAction: (AndroidAction) -> Unit = { action ->
        val mayInstall = action in setOf(AndroidAction.INSTALL, AndroidAction.RUN, AndroidAction.BUILD_AND_RUN)
        if (mayInstall && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            pendingAndroidAction = action
            unknownAppsLauncher.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
        } else {
            onAndroidAction(action)
        }
    }

    LaunchedEffect(state.projectExportSucceededAtMillis) {
        if (state.projectExportSucceededAtMillis != null) {
            exportSelectionMode = false
            exportSelection = ExportSelection()
        }
    }

    // Lane S3: Build Android is a sheet over the Fil (was a full-screen replacement).
    val androidBuildSheet: @Composable () -> Unit = {
        AndroidDashboardScreen(
            state = state,
            onClose = { onStopAndroidLogcat(); showAndroidBuild = false },
            onAction = requestAndroidAction,
            onCancelBuild = onCancelAndroidBuild,
            onRefresh = onRefreshAndroidDashboard,
            onInstallTools = onInstallAndroidTools,
            onShareApk = onShareAndroidApk,
            onSaveApk = { state.androidApkInfo?.let { saveApkLauncher.launch(it.fileName) } },
            onOpenAppDetails = onOpenAndroidAppDetails,
            onUninstallApp = onUninstallAndroidApp,
            onOpenIssue = { issue -> showAndroidBuild = false; onOpenAndroidIssue(issue) },
            onHealthFix = onAndroidHealthFix,
            onRefreshHealth = onRefreshAndroidHealth,
            onStartLogcat = onStartAndroidLogcat,
            onStopLogcat = onStopAndroidLogcat,
            onToggleLogcatPause = onToggleAndroidLogcatPause,
            onClearLogcat = onClearAndroidLogcat,
            onLogcatQuery = onAndroidLogcatQuery,
            onLogcatLevel = onAndroidLogcatLevel,
            onOpenLogLine = { line -> showAndroidBuild = false; onOpenAndroidLogLine(line) },
        )
    }

    // If a file is open, show the FileViewerScreen on top
    if (state.openedFile != null) {
        FileViewerScreen(
            file = state.openedFile,
            editingAllowed = !state.isRunning && !state.projectTerminalRunning && !state.androidBuildRunning,
            onClose = {
                onCloseFile()
                selectedTab = WorkspaceTab.FILES
            },
            onBeginEdit = onBeginFileEdit,
            onDraftChange = onUpdateFileDraft,
            onCancelEdit = onCancelFileEdit,
            onSave = onSaveFile,
            onReload = onReloadFile,
            onDismissConflict = onDismissFileConflict,
        )
        return
    }

    var showModelSheet by rememberSaveable { mutableStateOf(false) }
    // The header pill's tap on Antigravity: agy's own /usage rows (its real plan limits), run once per opening.
    var agyUsageOpen by rememberSaveable { mutableStateOf(false) }
    if (agyUsageOpen) {
        com.jarves.mh.ui.agy.AgyReportHost("usage", com.jarves.mh.ui.agy.LocalAgyCommandSource.current, onClose = { agyUsageOpen = false })
    }
    var showKeyDialog by rememberSaveable { mutableStateOf(false) }
    if (showKeyDialog && agyKeyActions != null) {
        GeminiKeyDialog(state.agyKey, agyKeyActions, onDismiss = { showKeyDialog = false })
    }
    var showMemory by rememberSaveable { mutableStateOf(false) }
    var memoryText by rememberSaveable { mutableStateOf("") }
    if (showMemory) {
        ProjectMemoryScreen(
            projectName = state.activeProject?.name.orEmpty(),
            initialText = memoryText,
            onSave = onSaveProjectMemory,
            onClose = { showMemory = false },
            projectId = state.activeProject?.id,
        )
    }
    val online = rememberOnlineState()
    // M12 metadata (rename / pin / archive / delete tombstones), persisted per project, keyed by chat id. Poste edits
    // it now (the drawer is gone); the mission reads the title and still purges expired tombstones on open.
    val projectId = state.activeProject?.id
    val chatIndex = remember(projectId) { projectId?.let { ChatIndexStore.forProject(context.filesDir, it) } }
    var chatMeta by remember(chatIndex, state.activeChatId) { mutableStateOf(chatIndex?.all().orEmpty()) }
    val metaIo = kotlinx.coroutines.Dispatchers.IO
    val currentOnDeleteChat by rememberUpdatedState(onDeleteChat)
    // Deletes whose Undo window ended earlier (closed project, process death) are purged now; purged ids are pruned.
    LaunchedEffect(chatIndex) {
        chatIndex?.let { store -> withContext(metaIo) { store.expiredTombstones() } }?.forEach { currentOnDeleteChat(it) }
    }
    LaunchedEffect(chatIndex, state.projectChats) {
        val ids = state.projectChats.map { it.id }
        val store = chatIndex
        if (store != null && ids.isNotEmpty() && chatMeta.keys.any { it !in ids }) chatMeta = withContext(metaIo) { store.prune(ids) }
    }
    if (showModelSheet) {
        EngineModelSheet(
            state, pickerRows, pickerOutlawKeys, pickerOutlawSharedGemini, pickerActions,
            onDismiss = { showModelSheet = false },
            onSelectModel = onSelectModel, onSelectEffort = onSelectEffort, onSetMode = onSetMode, onRefreshModels = onRefreshModels,
            onSetVerify = onSetVerify, onSetVerifyCommand = onSetVerifyCommand, onStartAntigravitySignIn = onStartAntigravitySignIn,
            onSetAutoReview = { enabled -> harnessActions?.setAutoReview(enabled) },
        )
    }
    state.pendingTerminalCommand?.let { command ->
        AlertDialog(
            onDismissRequest = onTerminalCancel,
            icon = { Icon(Icons.Outlined.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text(stringResource(R.string.ws_destructive_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.ws_destructive_desc))
                    Surface(color = Color(0xFF14171E), shape = Radius.shapeS) {
                        Text(
                            command,
                            Modifier.fillMaxWidth().padding(10.dp),
                            fontFamily = FontFamily.Monospace,
                            color = Color(0xFFE2E8F0),
                        )
                    }
                }
            },
            confirmButton = { Button(onClick = onTerminalConfirm) { Text(stringResource(R.string.ws_run_anyway)) } },
            dismissButton = { TextButton(onClick = onTerminalCancel) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    if (showConversationShare) {
        // B4.4 gap #10: the conversation as text, Markdown or PDF, for any engine (who spoke, secrets masked).
        val shareContext = LocalContext.current
        val shareTitle = state.projectChats.firstOrNull { it.id == state.activeChatId }?.title ?: state.activeProject?.name.orEmpty()
        val shareLabels = com.jarves.mh.ui.share.ConversationExport.Labels(
            you = stringResource(R.string.b44_share_you),
            agent = com.jarves.mh.ui.myagents.LocalChatAgent.current?.name ?: state.agentKind.title,
            speaker = run { val f = stringResource(R.string.b44_share_speaker); { who: String -> String.format(f, who) } },
            untitled = stringResource(R.string.b44_share_untitled),
        )
        val chooser = stringResource(R.string.b44_share_title)
        val failed = stringResource(R.string.b44_share_failed)
        val shareScope = rememberCoroutineScope()
        com.jarves.mh.ui.share.ConversationShareSheet(
            onDismiss = { showConversationShare = false },
            onPick = { format ->
                showConversationShare = false
                val lines = com.jarves.mh.ui.share.ConversationExport.lines(state.messages, shareLabels)
                shareScope.launch {
                    val intent = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        com.jarves.mh.ui.share.ConversationShare.intent(shareContext, shareTitle, lines, shareLabels, format, chooser)
                    }
                    if (intent == null) android.widget.Toast.makeText(shareContext, failed, android.widget.Toast.LENGTH_LONG).show()
                    else runCatching { shareContext.startActivity(intent) }
                }
            },
        )
    }
    if (showMissionTools) {
        val toolsPath = state.activeProject?.rootPath?.takeIf { it.isNotBlank() }
        val openTab: (WorkspaceTab) -> Unit = { tab ->
            selectedTab = tab
            if (tab == WorkspaceTab.FILES) onRefreshFiles()
            if (tab == WorkspaceTab.TERMINAL) onTerminalOpened()
        }
        com.jarves.mh.ui.nav.MissionToolsSheet(
            tools = buildList {
                add(com.jarves.mh.ui.nav.MissionTool.FILES)
                add(com.jarves.mh.ui.nav.MissionTool.TERMINAL)
                add(com.jarves.mh.ui.nav.MissionTool.PREVIEW)
                if (toolsBackends.git != null && toolsPath != null) add(com.jarves.mh.ui.nav.MissionTool.REVIEW)
                if (toolsBackends.hooks != null && toolsPath != null) add(com.jarves.mh.ui.nav.MissionTool.HOOKS)
                if (isAndroidProject) add(com.jarves.mh.ui.nav.MissionTool.ANDROID)
                add(com.jarves.mh.ui.nav.MissionTool.EXPORT)
            },
            onDismiss = { showMissionTools = false },
            onPick = { tool ->
                showMissionTools = false
                when (tool) {
                    com.jarves.mh.ui.nav.MissionTool.FILES, com.jarves.mh.ui.nav.MissionTool.EXPORT -> openTab(WorkspaceTab.FILES)
                    com.jarves.mh.ui.nav.MissionTool.TERMINAL -> openTab(WorkspaceTab.TERMINAL)
                    com.jarves.mh.ui.nav.MissionTool.PREVIEW -> openTab(webTab)
                    com.jarves.mh.ui.nav.MissionTool.REVIEW -> toolsPage = WorkspaceToolsPage.GIT
                    com.jarves.mh.ui.nav.MissionTool.HOOKS -> toolsPage = WorkspaceToolsPage.HOOKS
                    com.jarves.mh.ui.nav.MissionTool.MCP -> toolsPage = WorkspaceToolsPage.MCP
                    com.jarves.mh.ui.nav.MissionTool.MEMORY -> { memoryText = readProjectMemory(); showMemory = true }
                    com.jarves.mh.ui.nav.MissionTool.ANDROID -> showAndroidBuild = true
                }
            },
        )
    }
    // Lane S3: while a sheet is open the Fil behind it is covered (scrim): like a modal, TalkBack reads only the sheet.
    val sheetOpen = selectedTab != WorkspaceTab.CHAT || toolsPage != null || showAndroidBuild
    // DRFIX MUST 2 (chat part): once the Fil scrolls under the header, the header shows its scroll edge (the chrome's
    // hairline under the opaque bar), so a cut bubble reads as « under the bar », not as a glitch.
    val chatScrolledUnder by remember { derivedStateOf { chatListState.canScrollBackward } }
    // 2.2.0-beta2 (critic R3 N5): the hairline fades in and out (Motion.short, 150 ms); instant under reduced motion.
    val headerEdgeAlpha by androidx.compose.animation.core.animateFloatAsState(
        targetValue = chatHeaderEdgeAlpha(chatScrolledUnder && selectedTab == WorkspaceTab.CHAT),
        animationSpec = chatHeaderEdgeSpec(com.jarves.mh.ui.motion.LocalReducedMotion.current),
        label = "chat-header-edge",
    )
    val headerEdge = OutlawTheme.colors.border.copy(alpha = headerEdgeAlpha)
    // ChatGPT iOS glass: one shared backdrop — the Fil is its source, the header glass and the composer frost it.
    val chatBackdrop = com.jarves.mh.ui.glass.rememberGlassBackdrop()
    // 0.2.0 (root steer « mascottes vivantes »): the header's mascot sees the finger and the text being typed (it reads
    // touches on the way down and never consumes them).
    // 0.2.0 lot H: « Ouvrir » on the live card — the browser full screen (take-over) or the agent's computer.
    var liveOpen by remember { mutableStateOf<com.jarves.mh.ui.chat.LiveComputerView?>(null) }
    val liveAgent = com.jarves.mh.ui.myagents.LocalChatAgent.current
    // 0.2.0 G1: an agent's or a group's chat is pure black in dark (Muse), its bubbles and round buttons a step above.
    com.jarves.mh.ui.theme.AgentChatPalette(com.jarves.mh.ui.myagents.LocalChatAgent.current != null || com.jarves.mh.ui.myagents.LocalChatGroup.current != null) {
    com.jarves.mh.ui.agents.MascotGazeHost(Modifier.fillMaxSize()) {
    CompositionLocalProvider(
        com.jarves.mh.ui.glass.LocalGlassBackdrop provides chatBackdrop,
        com.jarves.mh.ui.chat.LocalOpenLiveComputer provides (if (liveAgent != null) ({ v: com.jarves.mh.ui.chat.LiveComputerView -> liveOpen = v }) else null),
    ) {
    Scaffold(
        modifier = if (sheetOpen) Modifier.clearAndSetSemantics { } else Modifier,
        topBar = {
          // 2.2 « pro » (Guest « Opaque »): the bar's pills draw their own fill over the opaque bar; they never frost the Fil
          // scrolling under it (no blurred text inside them). The composer keeps the shared backdrop.
          CompositionLocalProvider(com.jarves.mh.ui.glass.LocalGlassBackdrop provides (if (com.jarves.mh.ui.motion.ChatEdgeToEdge.HEADER_FROSTS) chatBackdrop else null)) {
            // OBSIDIAN (spec v2.0.0 « top_floating_header », AUDIT v3 §1.2): ONE floating header — ≡ (drawer) or ‹ (back to the
            // chat from a tool tab), the glass project pill that also carries the live state (« ⟳ Build 62% »,
            // « Lecture SPEC.md », « Autorisation ») and opens the project menu, the live timer « ● 12s », « + ».
            val drawer = com.jarves.mh.ui.obsidian.LocalObsidianDrawer.current
            var menuOpen by remember { mutableStateOf(false) }
            var agentComputer by remember { mutableStateOf(false) }
            val workspaceContext = androidx.compose.ui.platform.LocalContext.current
            val hooksRepo = remember(toolsBackends, state.activeProject?.id) { state.activeProject?.id?.let { key -> toolsBackends.hooks?.invoke(key) } }
            val pendingHooks = hooksRepo?.pendingApprovals?.collectAsState()?.value.orEmpty()
            val toolsPath = state.activeProject?.rootPath?.takeIf { it.isNotBlank() }
            val branch = com.jarves.mh.ui.obsidian.rememberProjectBranch(toolsPath)
            val headerMenu: @Composable () -> Unit = {
                // 0.4 D6 / DSP-A2: the one menu of the chat (new mission, tools, compaction, Git, hooks, Hermes, Android build).
                val compactAvailable = harnessActions != null && state.agentKind == AgentKind.ANTIGRAVITY && selectedTab == WorkspaceTab.CHAT
                com.jarves.mh.ui.tools.WorkspaceOverflowMenu(
                    canCompact = if (compactAvailable) state.canCompact() else null,
                    onCompact = { harnessActions?.compact() },
                    // 2.2 (DUPLICATES #11–#12): Git and Automatisations live in the « Outils » sheet only; no memory entry here.
                    onOpenGit = null,
                    onOpenHooks = null,
                    onOpenLoaded = if (toolsPath != null) ({ toolsPage = WorkspaceToolsPage.LOADED }) else null,
                    onNewMission = { onCreateChat(); selectedTab = WorkspaceTab.CHAT },
                    newMissionEnabled = !state.isRunning,
                    onOpenTools = { showMissionTools = true },
                    expanded = menuOpen,
                    onExpandedChange = { menuOpen = it },
                    showButton = false,
                    title = state.projectChats.firstOrNull { it.id == state.activeChatId }?.title?.takeIf { selectedTab == WorkspaceTab.CHAT },
                    onShare = if (selectedTab == WorkspaceTab.CHAT && state.messages.any { !it.welcome && !it.auto && it.text.isNotBlank() }) ({ showConversationShare = true }) else null,
                )
            }
            val headerModifier = Modifier
                // 2.2 « pro » (Guest 2026-10-25 22:49Z « Opaque », like ChatGPT; replaces the beta3 88 % scrim + 32 dp fade):
                // the bar is the page colour, opaque, behind the status bar and the pills, on every tab.
                // Its edge: the chrome's one hairline (chromeBorder), only while the Fil is scrolled under the bar.
                // OUTLAW 0.2.2 (Hark): the bar is frosted glass — the Fil blurs under it behind an 80 % veil of the page
                // colour (never readable through), opaque where the phone has no blur; the hairline stays scroll-driven.
                .frostedBar(chatBackdrop, OutlawTheme.colors.background, headerEdge, com.jarves.mh.ui.obsidian.ObsidianFinesse.hairline)
                .statusBarsPadding()
                .testTag(CHAT_HEADER_TAG)
            val headerAgent = com.jarves.mh.ui.myagents.LocalChatAgent.current
            val headerGroup = com.jarves.mh.ui.myagents.LocalChatGroup.current
            // 0.1.3 (Guest 2026-11-01, refs Espresso / Puck): an agent's or a group's chat has no bar — the header is the
            // chat's background, no hairline, and the Fil fades out softly under it.
            // OUTLAW 0.2.2 (Hark): the agent's header is the same frosted bar, its hairline once the Fil scrolls under it.
            val identityHeaderModifier = Modifier
                .frostedBar(chatBackdrop, OutlawTheme.colors.background, headerEdge, com.jarves.mh.ui.obsidian.ObsidianFinesse.hairline)
                .statusBarsPadding()
                .testTag(CHAT_HEADER_TAG)
            val waitingForPerson = pendingHooks.isNotEmpty() || state.pendingApproval != null
            if (headerGroup != null && selectedTab == WorkspaceTab.CHAT) {
                // 0.1.1 groups (Guest 31 Oct): a group's conversation opens like a WhatsApp group — its name, every member.
                GroupChatHeader(
                    group = headerGroup,
                    running = state.isRunning,
                    waiting = waitingForPerson,
                    onBack = { if (drawer != null) drawer.open() else onBack() },
                    backLabel = stringResource(R.string.n_back_poste),
                    onOpenPage = onOpenAgentPage?.let { open -> { open(com.jarves.mh.ui.myagents.GROUP_PAGE_PREFIX + headerGroup.group.id) } },
                    modifier = identityHeaderModifier,
                    onCanvas = if (com.jarves.mh.ui.buzz.LocalRoomCanvas.current != null) ({ com.jarves.mh.ui.buzz.RoomCanvasUi.open.value = headerGroup.group.id }) else null,
                )
            } else if (headerAgent != null && selectedTab == WorkspaceTab.CHAT) {
                // 2.0.0-beta2 (Guest 10:23Z, refs Duet / Muse / Dot): an agent's chat opens like a contact in Messages.
                AgentChatHeader(
                    agent = headerAgent,
                    running = state.isRunning,
                    waiting = waitingForPerson,
                    verb = ChatPolish.verbOf(state.activity.lastOrNull { it.kind != com.jarves.mh.model.ActivityKind.EARLIER }, false),
                    step = com.jarves.mh.ui.v022.LiveStatus.of(
                        running = state.isRunning,
                        waiting = waitingForPerson,
                        latest = state.activity.lastOrNull { it.kind != com.jarves.mh.model.ActivityKind.EARLIER },
                        streaming = state.messages.lastOrNull()?.let { !it.fromUser && it.text.isNotBlank() } == true,
                    ),
                    onBack = { if (drawer != null) drawer.open() else onBack() },
                    backLabel = stringResource(R.string.n_back_poste),
                    onName = { menuOpen = true },
                    modifier = identityHeaderModifier,
                    nameMenu = headerMenu,
                    // 2.2 (Guest 09:56Z–10:00Z): the computer button / mascot menu — its computer, Pause, Supprimer.
                    // Code critic B1 R3 S2: an archived agent's chat is read-only — no computer, Pause or Supprimer.
                    actions = if (headerAgent.archived) AgentHeaderActions(readOnly = true) else AgentHeaderActions(
                        onComputer = { agentComputer = true },
                        // Brief R4: the pill opens the agent's page — its avatar, routines and Supprimer live there, once.
                        onOpenPage = onOpenAgentPage?.let { open -> { open(headerAgent.id) } },
                    ),
                )
                if (agentComputer) androidx.compose.ui.window.Dialog(
                    onDismissRequest = { agentComputer = false },
                    properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
                ) {
                    com.jarves.mh.ui.myagents.AgentComputerScreen(
                        headerAgent, state.isRunning,
                        onBack = { agentComputer = false },
                        onOpenTerminal = { agentComputer = false; selectedTab = WorkspaceTab.TERMINAL },
                        feed = computerFeed,
                        onOpenFiles = { agentComputer = false; selectedTab = WorkspaceTab.FILES },
                        onStopAll = { com.jarves.mh.outlaw.run.RunService.stopAll() },
                        onOpenBrowser = com.jarves.mh.outlaw.devtools.LiveComputer.screen.collectAsState().value?.let { s -> { agentComputer = false; liveOpen = com.jarves.mh.ui.chat.LiveComputerView.Browser(s) } },
                        browserFrame = com.jarves.mh.ui.myagents.rememberLiveFrame(),
                        browserHost = com.jarves.mh.outlaw.devtools.LiveComputer.screen.collectAsState().value?.host,
                    )
                }
            } else {
            val gate = toolHeaderGate(headerAgent)
            com.jarves.mh.ui.obsidian.ObsidianHeader(
                projectName = state.activeProject?.name,
                branch = branch,
                onMenu = {
                    if (selectedTab != WorkspaceTab.CHAT) selectedTab = WorkspaceTab.CHAT
                    else if (drawer != null) drawer.open() else onBack()
                },
                menuIcon = if (selectedTab != WorkspaceTab.CHAT || drawer == null) com.jarves.mh.ui.design.OutlawIcons.ChevronLeft else com.jarves.mh.ui.design.OutlawIcons.Menu,
                // DRFIX10: the leading button says « Retour au Poste » only on the chat tab (a tool tab goes back to the chat).
                menuLabel = run {
                    val backLabel = stringResource(R.string.n_back_poste)
                    val description = backLabel.takeIf { selectedTab == WorkspaceTab.CHAT }
                    if (selectedTab != WorkspaceTab.CHAT) stringResource(R.string.tab_chat) else if (drawer == null) description else null
                },
                // Code critic B1 R5 S2: an archived agent's chat is read-only on every tab — on a tool tab (Terminal, reached by
                // a code block's run button) the pill and ⋯ open nothing (no Compact, Nouvelle mission, Git, Hooks, Tools)
                // and there is no « nouvelle discussion ».
                onPill = { if (gate.menu) menuOpen = true },
                showMore = gate.menu,
                // ChatGPT iOS: the centre pill names the engine (« Antigravity › ») and opens the engine sheet.
                modelLabel = composerModelFor(state)?.label?.takeIf { it.isNotBlank() },
                onModel = if (selectedTab == WorkspaceTab.CHAT) ({ showModelSheet = true }) else null,
                onNew = if (gate.newChat && !state.isRunning) ({ onCreateChat(); selectedTab = WorkspaceTab.CHAT }) else null,
                // Design loop r1 (judge r0: « • Réflexion », « • Autorisation », a timer = machinery in the header): the
                // header keeps the engine's pill (Guest, Oct 31 A1) and never shows a live state, a timer or a gauge — the
                // thread's one quiet line says the work.
                timerSeconds = null,
                island = null,
                // ChatGPT iOS: on the chat the header's glass buttons float over the Fil (no bar), under a soft page fade
                // that keeps the status bar legible; tool tabs keep the opaque page colour.
                modifier = headerModifier,
                pillMenu = if (gate.menu) headerMenu else ({}),
                extraTrailing = {
                    if (isAndroidProject) {
                        com.jarves.mh.ui.obsidian.GlassCircleButton(
                            Icons.Default.PlayArrow,
                            stringResource(R.string.ws_build_run_android),
                            { if (!state.isRunning && !state.projectTerminalRunning) showAndroidBuild = true },
                            modifier = Modifier.padding(end = 6.dp),
                        )
                    }
                },
            )
            }
          }
        },
    ) { padding ->
        // ChatGPT iOS: the Fil starts under the floating header (its height becomes the list's top padding) so the
        // header glass frosts it; the other tabs keep the plain padding.
        val chatUnder = selectedTab == WorkspaceTab.CHAT
        Box(
            Modifier.fillMaxSize().padding(
                top = if (chatUnder) 0.dp else padding.calculateTopPadding(),
                bottom = padding.calculateBottomPadding(),
            ),
        ) {
            CompositionLocalProvider(
                LocalChatTopInset provides if (chatUnder) padding.calculateTopPadding() else 0.dp,
                // v2f: the composer's « + » reaches the camera video (and the other media launchers above).
                com.jarves.mh.ui.obsidian.LocalComposerMedia provides composerMedia,
                // R11: a file link in an answer opens that file in Fichiers (its name is all the answer shows).
                LocalOpenWorkspaceFile provides { path ->
                    workspaceRelativePath(path, state.activeProject?.slug)?.let { rel ->
                        selectedTab = WorkspaceTab.FILES
                        onOpenFile(WorkspaceEntry(path = rel, name = rel.substringAfterLast('/'), isDirectory = false, depth = 0))
                    }
                },
            ) {
            ChatTab(
                    state = ChatTabState(
                        projectKey = state.activeProject?.id,
                        projectSlug = state.activeProject?.slug,
                        imageRoot = state.activeProject?.rootPath,
                        uxTodo = state.chat.uxTodo,
                        uxSuggestions = state.chat.uxSuggestions,
                        uxRecap = state.chat.uxRecap,
                        accountBlock = state.antigravityAccountBlock,
                        trustRequest = projectTrustRequest,
                        olderMessages = state.chat.olderCount,
                        messages = state.messages,
                        approval = state.pendingApproval,
                        liveProcess = state.liveProcess,
                        isRunning = state.isRunning,
                        taskStartedAtMillis = state.workSegmentStartedAtMillis ?: state.taskStartedAtMillis,
                        taskFinishedAtMillis = state.taskFinishedAtMillis,
                        thinkingActive = state.liveThinking,
                        agentKind = state.agentKind,
                        pendingAttachments = state.pendingAttachments,
                        queuedFollowUps = state.queuedFollowUps,
                        antigravityAuth = state.agyAuthForChat,
                        antigravityChecking = state.antigravityModelsLoading,
                        projectName = state.activeProject?.name.orEmpty(),
                        liveThinkingText = state.liveThinkingText,
                        composerModel = composerModelFor(state),
                        online = online,
                        storageFull = state.transcriptSaveFailed,
                        verifyRunning = state.verifyRunning,
                        chatId = state.activeChatId,
                        reviewStalled = state.reviewStalled,
                        networkResuming = state.networkResuming,
                        restoreUndo = state.chat.restoreUndo?.count,
                        canReview = state.canReview(),
                        harness = state.harness,
                        waitingBehindChat = state.runningChatId?.takeIf { it != state.activeChatId }
                            ?.let { id -> state.projectChats.firstOrNull { it.id == id }?.title },
                        notificationAsk = state.notificationAsk,
                    ),
                    actions = ChatTabActions(
                        send = onSend,
                        stop = onStop,
                        // H6b: long-press on Stop = the emergency stop, the same path as the notification's « Arrêter ».
                        stopAll = { com.jarves.mh.outlaw.run.RunService.stopAll() },
                        approval = onApproval,
                        // OUTLAW 0.2.2 B2: an image pasted from the keyboard joins the attachments like a picked photo.
                        pasteImages = { uris -> if (uris.isNotEmpty()) onAddAttachments(uris) },
                        attach = {
                            // v2f (Guest 2026-10-25): any file — videos, PDFs, archives — not only images and text.
                            attachmentLauncher.launch(arrayOf("*/*"))
                        },
                        pick = { types ->
                            runCatching {
                                if (PhotoPick.isPhotos(types)) photoLauncher.launch(PhotoPick.request()) else attachmentLauncher.launch(types)
                            }.recoverCatching { if (PhotoPick.isPhotos(types)) attachmentLauncher.launch(types) }
                        },
                        takePhoto = {
                            runCatching {
                                val uri = createCameraPhotoUri(context)
                                pendingPhotoUri = uri.toString()
                                takePhotoLauncher.launch(uri)
                            }.onFailure {
                                pendingPhotoUri = null
                                Toast.makeText(context, context.getString(R.string.chat_camera_unavailable), Toast.LENGTH_LONG).show()
                            }
                        },
                        removeAttachment = onRemoveAttachment,
                        openAttachment = onOpenAttachment,
                        runInTerminal = { command ->
                            selectedTab = WorkspaceTab.TERMINAL
                            onTerminalOpened()
                            onTerminalPrepare(command)
                        },
                        steerFollowUp = onSteerFollowUp,
                        removeFollowUp = onRemoveFollowUp,
                        startSignIn = onStartAntigravitySignIn,
                        switchAccount = onSwitchAntigravityAccount,
                        useGeminiKey = agyKeyActions?.let { { showKeyDialog = true } },
                        openEngineKeys = onOpenEngineKeys,
                        trustProject = onTrustProject,
                        dismissTrust = onDismissProjectTrust,
                        submitSignInCode = onSubmitAntigravityCode,
                        openModelSheet = { showModelSheet = true },
                        retry = onRetry,
                        editLast = onEditLast,
                        runPlan = onRunPlan,
                        restoreCheckpoint = onRestoreCheckpoint,
                        undoRestore = onUndoRestore,
                        dismissRestoreUndo = onDismissRestoreUndo,
                        resume = onResumeTask,
                        loadOlder = onLoadOlderMessages,
                        turnChangeActions = TurnChangeActions(
                            keep = onKeepTurnChanges,
                            revert = onRevertTurnChanges,
                            reapply = onReapplyTurnChanges,
                            loadDiff = loadTurnFileDiff,
                        ),
                        rerunInAuto = onRerunInAuto,
                        dismissReviewStall = onDismissReviewStall,
                        harnessActions = harnessActions,
                        outlawRun = outlawRun,
                        notificationAsk = { allow ->
                            if (allow && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                                runCatching { notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS) }
                            }
                            onNotificationAsk()
                        },
                    ),
                    listState = chatListState,
                    liveStream = liveStream,
                )
            }
        }
    }
    }
    // Lane S3 « Feuilles »: the project's tools open as Outlaw sheets over the Fil (the Fil stays composed underneath).
    val closeSheet: () -> Unit = { selectedTab = WorkspaceTab.CHAT }
    OutlawSheetHost(visible = selectedTab != WorkspaceTab.CHAT, onDismiss = closeSheet) {
        when (sheetTab) {
            WorkspaceTab.FILES -> OutlawToolSheet(OutlawSheetKind.FILES, closeSheet, subtitle = state.activeProject?.name) {
                FilesTab(
                    files = state.workspaceFiles,
                    loading = state.filesLoading,
                    suggestedProjectRoot = state.suggestedProjectRoot,
                    onRefresh = onRefreshFiles,
                    onLoadDirectory = onLoadProjectDirectory,
                    onOpenFile = onOpenFile,
                    onUseSuggestedProjectRoot = onUseSuggestedProjectRoot,
                    selectionMode = exportSelectionMode,
                    exportSelection = exportSelection,
                    exportRunning = state.projectExportRunning,
                    exportEnabled = !state.isRunning && !state.projectTerminalRunning && !state.androidBuildRunning,
                    onEnterSelection = {
                        exportSelection = ExportSelection()
                        exportSelectionMode = true
                    },
                    onCancelSelection = {
                        exportSelectionMode = false
                        exportSelection = ExportSelection()
                    },
                    onToggleSelection = { entry -> exportSelection = exportSelection.toggled(entry.path, entry.isDirectory) },
                    onSelectAll = { exportSelection = ExportSelection() },
                    onDownloadSelection = {
                        exportProjectLauncher.launch("${state.activeProject?.slug ?: "project"}.zip")
                    },
                    fileOpsEnabled = !state.isRunning && !state.projectTerminalRunning &&
                        !state.androidBuildRunning && !state.projectExportRunning,
                    onCreateEntry = onCreateWorkspaceEntry,
                    onRenameEntry = onRenameWorkspaceEntry,
                    onDeleteEntry = onDeleteWorkspaceEntry,
                    onUploadInto = { parent ->
                        pendingUploadParent = parent
                        uploadLauncher.launch(arrayOf("*/*"))
                    },
                    onShareFile = onShareWorkspaceFile,
                    onSaveFileCopy = { path ->
                        pendingCopyPath = path
                        saveCopyLauncher.launch(path.substringAfterLast('/'))
                    },
                )
            }
            WorkspaceTab.TERMINAL -> TerminalScreen(
                    lines = state.projectTerminalLines,
                    isRunning = state.projectTerminalRunning,
                    onRun = onTerminalRun,
                    onInput = onTerminalInput,
                    onInterrupt = onTerminalInterrupt,
                    onClear = onTerminalClear,
                    onToggleTheme = {},
                    themeMode = state.themeMode,
                    title = stringResource(R.string.workspace_project_terminal),
                    onClose = closeSheet,
                    subtitle = state.projectTerminalCwd, // 2.2: no product name outside « À propos »
                    liveOutput = state.projectTerminalLiveOutput,
                    currentCommand = state.projectTerminalCommand,
                    commandDraft = state.projectTerminalDraft,
                    onCommandDraftConsumed = onTerminalDraftConsumed,
                    promptPath = state.projectTerminalCwd,
                    onStop = onTerminalStop,
                    showThemeAction = false,
                    showQuickCommands = false,
                    compactHeader = true,
                )
            WorkspaceTab.PREVIEW, WorkspaceTab.OPENCODE -> OutlawToolSheet(
                if (sheetTab == WorkspaceTab.PREVIEW) OutlawSheetKind.PREVIEW else OutlawSheetKind.OPENCODE,
                closeSheet,
                subtitle = state.activeProject?.name,
            ) {
                Column(Modifier.fillMaxSize()) {
                    SegmentedChoice(
                        options = listOf(WorkspaceTab.PREVIEW, WorkspaceTab.OPENCODE),
                        selected = sheetTab,
                        label = { stringResource(if (it == WorkspaceTab.PREVIEW) R.string.tab_preview else R.string.tab_opencode) },
                        onSelect = { selectedTab = it; webTab = it },
                        modifier = Modifier.padding(horizontal = Space.screen, vertical = Space.s2),
                    )
                    Box(Modifier.weight(1f)) {
                        if (sheetTab == WorkspaceTab.PREVIEW) {
                            PreviewTab(state.previewReady, state.previewUrl, state.previewReloadSeq, onPinToHome)
                        } else {
                            OpenCodeTab(
                                installed = state.openCodeInstalled,
                                installing = state.openCodeInstalling,
                                installProgress = state.openCodeInstallProgress,
                                installMessage = state.openCodeInstallMessage,
                                installBytes = state.openCodeInstallBytes,
                                server = state.openCodeServer,
                                activeProjectId = state.activeProject?.id,
                                onInstall = onInstallOpenCode,
                                onStart = onStartOpenCode,
                                onStop = onStopOpenCode,
                            )
                        }
                    }
                }
            }
            WorkspaceTab.CHAT -> Unit
        }
    }
    OutlawSheetHost(visible = toolsPage != null, onDismiss = { toolsPage = null }) {
        val page = toolsPage ?: lastToolsPage
        val key = state.activeProject?.id
        // 0.2.2 B3: « Autoriser et réessayer » in this agent's « Récemment bloqué » sends the retry to its own chat.
        val retryText = androidx.compose.ui.res.stringResource(R.string.b3a_retry_prompt, "%s")
        val allowRetry: (com.jarves.mh.hooks.ApprovalHistory.Entry) -> Unit = { e ->
            if (e.slug == key) { onSend(com.jarves.mh.ui.approval.AllowRetry.prompt(retryText, e)); toolsPage = null }
        }
        androidx.compose.runtime.CompositionLocalProvider(com.jarves.mh.ui.approval.LocalAllowAndRetry provides allowRetry) {
            if (page != null && key != null) WorkspaceToolsContent(page, key, state.activeProject.name, onClose = { toolsPage = null })
        }
    }
    OutlawSheetHost(visible = showAndroidBuild, onDismiss = { onStopAndroidLogcat(); showAndroidBuild = false }) {
        androidBuildSheet()
    }
    val openLive = liveOpen
    if (openLive != null && liveAgent != null) androidx.compose.ui.window.Dialog(
        onDismissRequest = { liveOpen = null },
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        when (openLive) {
            is com.jarves.mh.ui.chat.LiveComputerView.Browser -> com.jarves.mh.ui.chat.LiveBrowserScreen(liveAgent.name, onBack = { liveOpen = null }, onStop = { onStop(); liveOpen = null })
            is com.jarves.mh.ui.chat.LiveComputerView.Terminal -> com.jarves.mh.ui.myagents.AgentComputerScreen(
                liveAgent, state.isRunning,
                onBack = { liveOpen = null },
                onOpenTerminal = { liveOpen = null; selectedTab = WorkspaceTab.TERMINAL },
                feed = computerFeed,
                onOpenFiles = { liveOpen = null; selectedTab = WorkspaceTab.FILES },
                onStopAll = { com.jarves.mh.outlaw.run.RunService.stopAll() },
            )
        }
    }
    }
    }
}

@Composable
internal fun ChatSwitcherDialog(
    chats: List<ProjectChat>,
    activeChatId: String?,
    switchingEnabled: Boolean,
    onDismiss: () -> Unit,
    onCreate: () -> Unit,
    onSwitch: (String) -> Unit,
    allowCreate: Boolean = true,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ws_project_chats)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (allowCreate) {
                    Button(onClick = onCreate, enabled = switchingEnabled, modifier = Modifier.fillMaxWidth()) {
                        Icon(OutlawIcons.Plus, null)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.ws_new_chat))
                    }
                }
                if (!switchingEnabled) {
                    Text(stringResource(R.string.ws_finish_task_before_switch), fontSize = TypeScale.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(chats, key = { it.id }) { chat ->
                        Surface(
                            modifier = Modifier.fillMaxWidth().clickable(enabled = switchingEnabled) { onSwitch(chat.id) },
                            shape = Radius.shapeM,
                            color = if (chat.id == activeChatId) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                        ) {
                            Row(Modifier.padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(OutlawIcons.Chat, null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(chat.localizedTitle(), fontWeight = if (chat.id == activeChatId) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1)
                                    Text(
                                        if (chat.id == activeChatId) stringResource(R.string.ws_current_chat) else stringResource(R.string.ws_saved_conversation),
                                        fontSize = TypeScale.caption,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (chat.id == activeChatId) Icon(Icons.Outlined.Check, stringResource(R.string.ws_current), tint = PocketGreen)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) } },
    )
}

internal enum class AndroidDashboardSection { OVERVIEW, BUILD, LOGCAT, HEALTH }

/** 1.0 process death (0.4 L8): per-chat scroll anchors on disk (null in previews). */
@Composable
private fun rememberScrollStore(): com.jarves.mh.session.RestoreStore? {
    if (androidx.compose.ui.platform.LocalInspectionMode.current) return null
    val context = LocalContext.current
    return remember(context) { com.jarves.mh.session.RestoreStore(context.applicationContext) }
}

/** What the workspace header offers on a tool tab (code critic B1 R5 S2): nothing that acts on an archived agent's chat. */
internal data class ToolHeaderGate(val menu: Boolean, val newChat: Boolean)

internal fun toolHeaderGate(agent: com.jarves.mh.outlaw.agents.PersonalAgent?): ToolHeaderGate =
    if (agent?.archived == true) ToolHeaderGate(menu = false, newChat = false) else ToolHeaderGate(menu = true, newChat = true)

/**
 * The engine and model sheet (Lane P: one picker for every engine; agy's own model content inside it). The open chat's
 * centre pill opens it, and since 0.2.0 audit A1 the empty home's pill too — the same sheet in both places.
 */
@Composable
internal fun EngineModelSheet(
    state: AppUiState,
    pickerRows: List<com.jarves.mh.ui.engines.EngineRowState>,
    pickerOutlawKeys: List<com.jarves.mh.outlaw.provider.ProviderKey>,
    pickerOutlawSharedGemini: Boolean,
    pickerActions: com.jarves.mh.ui.picker.PickerActions,
    onDismiss: () -> Unit,
    onSelectModel: (String) -> Unit,
    onSelectEffort: (String) -> Unit,
    onSetMode: (com.jarves.mh.harness.AgyMode) -> Unit,
    onRefreshModels: () -> Unit,
    onSetVerify: (Boolean) -> Unit,
    onSetVerifyCommand: (String) -> Unit,
    onStartAntigravitySignIn: () -> Unit,
    onSetAutoReview: (Boolean) -> Unit,
) {
    val pickerState = com.jarves.mh.ui.picker.buildPickerState(
        com.jarves.mh.ui.picker.pickerInputsFor(state, pickerRows, pickerOutlawKeys, pickerOutlawSharedGemini),
    )
    val agySheetState = com.jarves.mh.ui.agySheetStateOf(state)
    com.jarves.mh.ui.picker.ModelPickerSheet(
        state = pickerState,
        actions = com.jarves.mh.ui.picker.PickerActions(
            onUseEngine = pickerActions.onUseEngine,
            onOpenEngine = { id -> onDismiss(); pickerActions.onOpenEngine(id) },
            onSelectProviderModel = pickerActions.onSelectProviderModel,
            onRefreshProviderModels = pickerActions.onRefreshProviderModels,
        ),
        onDismiss = onDismiss,
        // v2i: agy's model list is the sheet's « Modèle » page; a pick returns to the main page.
        antigravityModels = { close ->
            AgyModelList(
                agySheetState,
                onSelectModel = { onSelectModel(it); close() },
                onRefresh = onRefreshModels,
                onStartSignIn = { onDismiss(); onStartAntigravitySignIn() },
            )
        },
    ) { openModels ->
        ModelSheetContent(
            agySheetState,
            onSelectModel,
            onSelectEffort,
            onSetMode,
            onRefreshModels,
            onSetVerify,
            onSetVerifyCommand,
            { onDismiss(); onStartAntigravitySignIn() },
            onSetAutoReview,
            onOpenModels = openModels,
        )
    }
}
