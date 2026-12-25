package com.jarves.mh

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.LayoutDirection.Ltr
import androidx.compose.ui.unit.LayoutDirection.Rtl
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import com.jarves.mh.ui.AppStrings
import com.jarves.mh.ui.LocaleHelper
import com.jarves.mh.ui.MainViewModel
import com.jarves.mh.ui.PocketDevApp
import com.jarves.mh.ui.theme.PocketTheme

class MainActivity : ComponentActivity() {
    private var appliedLanguageCode: String? = null

    /** 0.2.5.1: the recovery screen is up (the app itself, and its view model, are not started yet). */
    private var showingRecovery = false

    /** 0.2.5.1: the recovery screen was answered in this process (a recreate() does not show it again). */
    private var recoveryAnswered: Boolean
        get() = recoveryAnsweredInProcess
        set(value) { recoveryAnsweredInProcess = value }

    // Apply the in-app language to the Activity itself, not only to the Compose tree:
    // dialogs, dropdown menus and popups get their own window whose context is the Activity.
    override fun attachBaseContext(newBase: Context) {
        appliedLanguageCode = AppStrings.languageCode(newBase)
        super.attachBaseContext(AppStrings.context(newBase))
    }
    // FL4 R4-M5: application-owned, so a run outlives this activity (swipe from Recents) while work is live.
    private val mainViewModel: MainViewModel by lazy { com.jarves.mh.ui.AppViewModels.main(application) }

    // 0.2.0 AC3: the phone's calendar or contacts permission, asked at the moment an agent's approved call needs it.
    private var permissionAnswer: kotlinx.coroutines.CompletableDeferred<Boolean>? = null
    private val phonePermission = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { ok ->
        permissionAnswer?.complete(ok)
        permissionAnswer = null
    }
    private val askPhonePermission: suspend (String) -> Boolean = { permission ->
        val answer = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
            if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) null
            else kotlinx.coroutines.CompletableDeferred<Boolean>().also { d ->
                permissionAnswer?.complete(false)
                permissionAnswer = d
                phonePermission.launch(permission)
            }
        }
        answer?.await() ?: false
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.jarves.mh.outlaw.connect.PhonePermissions.asker = askPhonePermission
        com.jarves.mh.outlaw.connect.PhonePermissions.onScreen = { lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) }
        // 0.2.5.1: the display settings read at launch never close the app (a bad value = the default).
        runCatching { com.jarves.mh.ui.theme.AppTextSize.load(this) }
        runCatching { com.jarves.mh.ui.theme.ChatDetails.load(this) }
        runCatching { com.jarves.mh.ui.theme.AccentPick.load(this) }
        enableEdgeToEdge()
        // 0.2.5.1: the launch after one that crashed opens the recovery screen first (report, « mode sûr », réessayer).
        val launch = com.jarves.mh.boot.BootGuard.current
        if (savedInstanceState == null && launch?.recovery == true && !recoveryAnswered) {
            showingRecovery = true
            setContent {
                com.jarves.mh.ui.boot.BootRecoveryScreen(
                    report = launch.report,
                    onSafeMode = {
                        recoveryAnswered = true
                        showingRecovery = false
                        com.jarves.mh.boot.BootGuard.safeMode = true
                        mainViewModel.onAppForegrounded()
                        openMain(null)
                    },
                    onRetry = { retryNormally() },
                    onShare = { text -> shareReport(text) },
                )
            }
            return
        }
        openMain(savedInstanceState)
    }

    /** The app itself (after the recovery screen, or straight away). */
    private fun openMain(savedInstanceState: Bundle?) {
        holdSystemSplashWhileChecking()
        if (savedInstanceState == null) openChatFrom(intent)
        afterFirstFrame()
        setContent {
            val vm = mainViewModel
            val state by vm.state.collectAsStateWithLifecycle()
            LaunchedEffect(state.languageCode) {
                if (state.languageCode != appliedLanguageCode) recreate()
            }
            val context = LocalContext.current
            val localizedContext = remember(state.languageCode, context) {
                LocaleHelper.applyLanguage(context, state.languageCode)
            }
            val localizedConfiguration = localizedContext.resources.configuration
            val layoutDirection: LayoutDirection =
                if (localizedConfiguration.layoutDirection == android.view.View.LAYOUT_DIRECTION_RTL) Rtl else Ltr
            CompositionLocalProvider(
                LocalContext provides localizedContext,
                LocalConfiguration provides localizedConfiguration,
                LocalLayoutDirection provides layoutDirection,
                LocalActivityResultRegistryOwner provides this,
            ) {
                // Atelier level 1: the runtime design tokens, applied live (no restart) from the versioned store.
                val atelier = remember { com.jarves.mh.atelier.Atelier.get(applicationContext, com.jarves.mh.ui.theme.AtelierThemeApply::readabilityProblems) }
                val atelierState by atelier.store.state.collectAsStateWithLifecycle()
                LaunchedEffect(atelierState.tokens) { com.jarves.mh.ui.theme.AtelierTheme.active = atelierState.tokens }
                // Onboarding V3: from the next cold start the system splash wears Outlaw's own theme (Android 13+).
                LaunchedEffect(state.themeMode) {
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                        runCatching { splashScreen.setSplashScreenTheme(com.jarves.mh.ui.firstrun.LaunchSplash.splashTheme(state.themeMode)) }
                    }
                }
                PocketTheme(themeMode = state.themeMode, tokens = atelierState.tokens) {
                    // Onboarding V3: the window behind the first frame is the page colour, never a white or wrong-theme flash.
                    val page = com.jarves.mh.ui.theme.OutlawTheme.colors.background
                    LaunchedEffect(page) { window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(page.toArgb())) }
                    // DS-LEAD root cause A: the glass system is switched on for the whole app here.
                    com.jarves.mh.ui.glass.OutlawGlassRoot(window) {
                        // beta2 « @ »: the composer's mention list reads the open project's files and Outlaw's sessions.
                        val mentions = remember(vm) { com.jarves.mh.ui.mention.VmMentionSource(vm) }
                        // v22-ag: the Antigravity composer's « / » commands and skills.
                        val agyCommands = remember(vm) { com.jarves.mh.ui.agy.VmAgyCommandSource(vm) }
                        androidx.compose.runtime.CompositionLocalProvider(
                            com.jarves.mh.ui.mention.LocalMentionSource provides mentions,
                            com.jarves.mh.ui.agy.LocalAgyCommandSource provides agyCommands,
                            com.jarves.mh.ui.agy.LocalAgyCloud provides vm.agyCloud,
                        ) { PocketDevApp(vm) }
                    }
                }
            }
        }
    }

    /**
     * Onboarding V3 (Guest 2026-10-26 11:27Z « il est confus »): ONE splash. The first frame is held back while the app
     * still checks what is installed (StartupStage.CHECKING), at most [com.jarves.mh.ui.firstrun.LaunchSplash.HOLD_MAX_MS],
     * so the system splash stays up instead of handing over to a second, different launch screen.
     */
    /**
     * 0.2.5.1: what may wait for the first frame does — the optional background parts (« Garder MausBot actif », Herdr)
     * start a moment after it, and the launch counts as good once the screen has stayed up [BootGuard.STABLE_AFTER_MS].
     */
    private fun afterFirstFrame() {
        val content = findViewById<android.view.View>(android.R.id.content)
        content.post {
            lifecycleScope.launch {
                kotlinx.coroutines.delay(OPTIONAL_START_DELAY_MS)
                runCatching { (application as? OutlawApplication)?.startOptionalServices() }
                kotlinx.coroutines.delay((com.jarves.mh.boot.BootGuard.STABLE_AFTER_MS - OPTIONAL_START_DELAY_MS).coerceAtLeast(0))
                markLaunchStable()
            }
        }
    }

    private fun markLaunchStable() {
        com.jarves.mh.boot.BootGuard.stable(java.io.File(filesDir, com.jarves.mh.boot.BootGuard.DIR))
    }

    /** « Réessayer normalement »: the strikes go back to zero and the app starts again, in a new process. */
    private fun retryNormally() {
        markLaunchStable()
        com.jarves.mh.boot.BootGuard.safeMode = false
        val again = packageManager.getLaunchIntentForPackage(packageName)
            ?.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK)
        if (again != null) runCatching { startActivity(again) }
        finishAffinity()
        Runtime.getRuntime().exit(0)
    }

    private fun shareReport(text: String) {
        val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
            .putExtra(android.content.Intent.EXTRA_SUBJECT, "Outlaw " + BuildConfig.VERSION_NAME)
            .putExtra(android.content.Intent.EXTRA_TEXT, text)
        runCatching { startActivity(android.content.Intent.createChooser(send, null)) }
    }

    private fun holdSystemSplashWhileChecking() {
        val content = findViewById<android.view.View>(android.R.id.content)
        val started = android.os.SystemClock.uptimeMillis()
        content.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                val keep = com.jarves.mh.ui.firstrun.LaunchSplash.keepSystemSplash(
                    mainViewModel.state.value.startupStage,
                    android.os.SystemClock.uptimeMillis() - started,
                )
                if (!keep) content.viewTreeObserver.removeOnPreDrawListener(this)
                return !keep
            }
        })
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        openChatFrom(intent)
    }

    /** 0.4 L5: a "Terminé / Échec · <chat>" notification opens its chat. */
    private fun openChatFrom(intent: android.content.Intent?) {
        // 0.2.0 AC2: the phone's assistant gesture — the main agent's latest chat, in a voice call.
        if (intent?.action == com.jarves.mh.ui.voice.AssistEntry.ACTION) {
            intent.action = null
            // Gauntlet R1: only Outlaw's own assistant entry (its one-time token) can start the call.
            if (!com.jarves.mh.ui.voice.AssistEntry.accept(intent.getStringExtra(com.jarves.mh.ui.voice.AssistEntry.EXTRA_TOKEN))) return
            val app = applicationContext
            lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                val target = runCatching { com.jarves.mh.ui.voice.AssistEntry.target(com.jarves.mh.ui.myagents.agentStore(app.filesDir).all()) }.getOrNull()
                    ?: return@launch
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    com.jarves.mh.ui.voice.AssistEntry.arm(target.agentId)
                    mainViewModel.openChatFromNotification(target.projectId, target.chatId)
                }
            }
            return
        }
        // 0.2.0 Z5: an agent file opened or shared to Outlaw adds the agent (read off the main thread).
        com.jarves.mh.ui.myagents.AgentShareIntake.agentUri(applicationContext, intent)?.let { uri ->
            intent?.action = null
            val app = applicationContext
            lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                val name = com.jarves.mh.ui.myagents.AgentShareIntake.import(app, uri)
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    android.widget.Toast.makeText(app, if (name != null) app.getString(R.string.v020_share_added, name) else app.getString(R.string.v020_share_bad), android.widget.Toast.LENGTH_LONG).show()
                }
            }
            return
        }
        // B4.4 gap #7: a share from another app goes to the home composer (files copied off the main thread).
        if (intent?.action == android.content.Intent.ACTION_SEND || intent?.action == android.content.Intent.ACTION_SEND_MULTIPLE) {
            val share = android.content.Intent(intent)
            intent.action = null
            val app = applicationContext
            lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                com.jarves.mh.ui.share.ShareIntake.fromIntent(app, share)?.let { com.jarves.mh.ui.share.ShareIntake.offer(it) }
            }
            return
        }
        // MCPX-B: outlaw://oauth/callback?code&state — an MCP OAuth redirect (never logged).
        if (com.jarves.mh.outlaw.tool.mcp.oauth.McpOAuthAndroid.handleRedirect(this, intent?.data?.toString())) {
            intent?.data = null
            return
        }
        // Lane N: outlaw://mission/{projectId}/{missionId} (ADR 0002). Opening only focuses; nothing is answered.
        com.jarves.mh.ui.nav.OutlawDeepLinks.parseMission(intent?.data)?.let { link ->
            intent?.data = null
            mainViewModel.openChatFromNotification(link.projectId, link.missionId)
            return
        }
        val projectId = intent?.getStringExtra(com.jarves.mh.runtime.ChatRunNotice.EXTRA_OPEN_PROJECT) ?: return
        val chatId = intent.getStringExtra(com.jarves.mh.runtime.ChatRunNotice.EXTRA_OPEN_CHAT) ?: return
        intent.removeExtra(com.jarves.mh.runtime.ChatRunNotice.EXTRA_OPEN_PROJECT)
        mainViewModel.openChatFromNotification(projectId, chatId)
    }

    override fun onStart() {
        super.onStart()
        if (showingRecovery) return
        mainViewModel.onAppForegrounded()
    }

    override fun onStop() {
        super.onStop()
        // 0.2.5.1: leaving the app normally means this launch did not crash.
        if (!isChangingConfigurations) markLaunchStable()
        if (showingRecovery) return
        if (!isChangingConfigurations) mainViewModel.onAppBackgrounded()
    }

    override fun onDestroy() {
        if (com.jarves.mh.outlaw.connect.PhonePermissions.asker === askPhonePermission) {
            com.jarves.mh.outlaw.connect.PhonePermissions.asker = null
            com.jarves.mh.outlaw.connect.PhonePermissions.onScreen = { false }
        }
        permissionAnswer?.complete(false)
        if (isFinishing && !isChangingConfigurations && !showingRecovery) {
            com.jarves.mh.ui.AppViewModels.activityFinished(mainViewModel.hasLiveWork())
        }
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (showingRecovery) return
        mainViewModel.onTrimMemory(level)
        // 0.1.1 J (perf audit P0-3): on leaving the screen, Outlaw reads the memory itself (Android 14+ sends no RUNNING_LOW).
        if (level >= 20) mainViewModel.probeMemory()
    }

    private companion object {
        const val OPTIONAL_START_DELAY_MS = 2_500L
        @Volatile var recoveryAnsweredInProcess = false
    }
}
