package com.jarves.mh.ui.firstrun

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import com.jarves.mh.R
import com.jarves.mh.model.AgentKind
import com.jarves.mh.ui.AppUiState
import com.jarves.mh.ui.MainViewModel
import com.jarves.mh.ui.StartupStage
import com.jarves.mh.ui.engines.EngineConnection
import com.jarves.mh.ui.engines.EngineId
import com.jarves.mh.ui.engines.EngineInputs
import com.jarves.mh.ui.engines.buildEngineRows
import com.jarves.mh.ui.rememberOnlineState
import com.jarves.mh.ui.setupDownloadBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** The engine each account signs in to (inside Ubuntu). */
internal fun FirstRunAccount.agent(): AgentKind = when (this) {
    FirstRunAccount.CLAUDE -> AgentKind.CLAUDE_CODE
    FirstRunAccount.GOOGLE -> AgentKind.ANTIGRAVITY
}

/** The account the current engine stands for, when it is one of the two the « IA » screen offers. */
internal fun accountOf(agent: AgentKind): FirstRunAccount? = when (agent) {
    AgentKind.CLAUDE_CODE -> FirstRunAccount.CLAUDE
    AgentKind.ANTIGRAVITY -> FirstRunAccount.GOOGLE
    else -> null
}

/** The step to show now, with the AI path the person chose (persisted) and whether the chosen engine has an account. */
@Composable
internal fun rememberFirstRunStep(state: AppUiState, viewModel: MainViewModel): FirstRunStep {
    val context = LocalContext.current
    val store = remember { FirstRunStore(context.applicationContext) }
    val path = remember(state.firstRunEngineChosen, state.startupStage) { store.aiPath }
    val connected = remember(state) {
        if (path != AiPath.ACCOUNT || state.startupStage != StartupStage.MODEL_SETUP) false
        else buildEngineRows(EngineInputs(state, providerConfigured = viewModel::providerConfigured))
            .firstOrNull { it.id == EngineId.of(state.agentKind) }?.connection == EngineConnection.CONNECTED
    }
    return firstRunStepOf(state, path, connected)
}

/** Onboarding V3: routes the current first-run step to its screen; every action is a real ViewModel / installer call. */
@Composable
fun FirstRunHost(state: AppUiState, viewModel: MainViewModel, step: FirstRunStep, signInContent: @Composable () -> Unit) {
    val context = LocalContext.current
    val store = remember { FirstRunStore(context.applicationContext) }
    when (step) {
        FirstRunStep.WELCOME -> FirstRunWelcome(
            currentLanguageCode = state.languageCode,
            onLanguage = viewModel::setLanguage,
            onStart = viewModel::finishInitialLanguageSetup,
        )
        FirstRunStep.AI -> AiStepHost(state, viewModel, store)
        FirstRunStep.RUNTIME -> RuntimeStepHost(state, viewModel)
        FirstRunStep.CONNECT -> {
            val engine = EngineId.of(state.agentKind)
            FirstRunConnect(
                engineName = engine.brand,
                onLater = {
                    store.aiPath = AiPath.LATER
                    viewModel.finishFirstRunSignIn()
                },
                content = signInContent,
            )
        }
        // Nothing left to ask (key saved, « plus tard », or the account is already connected): end the first run here.
        FirstRunStep.FINISHING -> {
            LaunchedEffect(Unit) { viewModel.finishFirstRunSignIn() }
            FirstRunLaunch()
        }
        FirstRunStep.DONE -> Unit
    }
}

@Composable
private fun AiStepHost(state: AppUiState, viewModel: MainViewModel, store: FirstRunStore) {
    var path by rememberSaveable { mutableStateOf(store.aiPath?.takeIf { it != AiPath.LATER } ?: AiPath.KEY) }
    var account by rememberSaveable { mutableStateOf(accountOf(state.agentKind) ?: FirstRunAccount.CLAUDE) }
    // The key is never put in saved-instance state (a Bundle can reach disk): a rotation clears the field, nothing else.
    var key by remember { mutableStateOf("") }
    val detected = remember(key) { FirstRunKeys.kindFor(key) }
    BackHandler { viewModel.reopenInitialLanguageSetup() }
    FirstRunAiChoice(
        path = path,
        onPath = { path = it },
        key = key,
        onKey = { key = it },
        detectedProvider = detected?.let(FirstRunKeys::brand),
        account = account,
        onAccount = { account = it },
        onContinue = {
            when (path) {
                AiPath.KEY -> detected?.let { kind ->
                    viewModel.selectAgent(AgentKind.OUTLAW)
                    viewModel.saveFirstRunKey(kind, key)
                    key = ""
                }
                AiPath.ACCOUNT -> viewModel.selectAgent(account.agent())
                AiPath.LATER -> Unit
            }
            store.aiPath = path
            viewModel.chooseFirstRunEngine()
        },
        onLater = {
            viewModel.selectAgent(AgentKind.OUTLAW)
            store.aiPath = AiPath.LATER
            viewModel.chooseFirstRunEngine()
        },
        onBack = viewModel::reopenInitialLanguageSetup,
    )
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
private fun RuntimeStepHost(state: AppUiState, viewModel: MainViewModel) {
    val online = rememberOnlineState()
    val view = LocalView.current
    var pending by remember { mutableLongStateOf(0L) }
    var free by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(state.startupStage) {
        pending = withContext(Dispatchers.IO) { viewModel.pendingRuntimeDownloadBytes() }
        free = withContext(Dispatchers.IO) { runCatching { android.os.StatFs(view.context.filesDir.absolutePath).availableBytes }.getOrNull() }
    }
    // A download with no new byte for STALL_MS reads as « Réseau faible », not as a frozen bar.
    var lastChange by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val bytes = state.startupBytes
    LaunchedEffect(bytes?.first) { lastChange = System.currentTimeMillis() }
    LaunchedEffect(state.startupStage) {
        while (state.startupStage == StartupStage.INSTALLING) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }
    // UXV1: speed and time left, measured on the byte counter (no estimate before 2 s of samples).
    val rate = remember { TransferRate() }
    var bytesPerSecond by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(bytes?.first) {
        bytes?.first?.let { rate.sample(it, android.os.SystemClock.elapsedRealtime()); bytesPerSecond = rate.bytesPerSecond() }
    }
    val ui = RuntimeDownload.ui(state.startupStage, state.startupProgress, bytes, online, pending, (now - lastChange).coerceAtLeast(0L))
        .let { if (it.phase == DownloadPhase.DOWNLOADING) it.copy(bytesPerSecond = bytesPerSecond) else it }
    LaunchedEffect(online, ui.phase) {
        if (RuntimeDownload.shouldAutoResume(ui, online, state.startupErrorIsOffline)) viewModel.startRuntimeSetup()
    }
    // « Continuer en arrière-plan »: the setup service keeps downloading; the notification is what brings the person back,
    // so this is the moment notifications are asked for (Android 13+), then Outlaw steps aside.
    val toBackground = { view.context.findActivity()?.moveTaskToBack(true); Unit }
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { toBackground() }
    val onBackground = {
        val needsAsk = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            androidx.core.content.ContextCompat.checkSelfPermission(view.context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (needsAsk) notifications.launch(Manifest.permission.POST_NOTIFICATIONS) else toBackground()
    }
    val canBack = FirstRunFlow.canGoBack(FirstRunStep.RUNTIME, state.startupStage)
    BackHandler(enabled = canBack) { viewModel.reopenFirstRunEngine() }
    FirstRunUbuntu(
        ui = ui,
        space = Onb3Space(free, setupDownloadBytes(emptySet(), state.agentKind)),
        errorRaw = state.startupError?.takeIf { state.startupStage == StartupStage.ERROR },
        errorIsOffline = state.startupStage == StartupStage.ERROR && state.startupErrorIsOffline,
        onStart = viewModel::startRuntimeSetup,
        onBackground = onBackground,
        onPause = viewModel::pauseRuntimeSetup,
        onBack = if (canBack) viewModel::reopenFirstRunEngine else null,
    )
}

/** INITIALIZING (Linux starting on an installed phone): the launch view, with « Démarrage… » once the wait passes 1 s. */
@Composable
fun FirstRunStartingHost() {
    var late by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(LAUNCH_LINE_DELAY_MS)
        late = true
    }
    FirstRunLaunch(if (late) stringResource(R.string.onb3_launch_starting) else null)
}

internal const val LAUNCH_LINE_DELAY_MS = 1_000L
