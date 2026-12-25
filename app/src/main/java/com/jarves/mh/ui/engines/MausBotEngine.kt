package com.jarves.mh.ui.engines

import android.annotation.SuppressLint
import com.jarves.mh.ui.design.forMessage
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.CookieManager
import com.jarves.mh.runtime.mausbot.MausBotSignIn
import androidx.compose.runtime.produceState
import android.webkit.WebResourceResponse
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.jarves.mh.R
import com.jarves.mh.runtime.RuntimeInstaller
import com.jarves.mh.runtime.mausbot.MausBotFailure
import com.jarves.mh.runtime.mausbot.MausBotGates
import com.jarves.mh.runtime.mausbot.MausBotInstaller
import com.jarves.mh.runtime.mausbot.MausBotPins
import com.jarves.mh.runtime.mausbot.MausBotServer
import com.jarves.mh.runtime.mausbot.MausBotStatus
import com.jarves.mh.ui.design.ButtonKind
import com.jarves.mh.ui.design.OutlawButton
import com.jarves.mh.ui.design.PrimaryButton
import com.jarves.mh.ui.design.SecondaryButton
import com.jarves.mh.ui.design.Space
import com.jarves.mh.ui.design.isLargeText
import com.jarves.mh.ui.design.ios.IosMetrics
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.design.ios.InsetGroupedRow
import com.jarves.mh.ui.design.ios.InsetGroupedSection
import com.jarves.mh.ui.design.ios.OutlawSheet
import com.jarves.mh.ui.theme.OutlawTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import com.jarves.mh.ui.design.ios.OutlawSwitch

/** ENG-M « Moteurs expérimentaux »: MausBot (installable, off by default) and the « Ouvrir OpenBot » link. */
data class ExperimentalEnginesUi(
    val enabled: Boolean = false,
    val installed: Boolean = false,
    val version: String? = null,
    val installing: Boolean = false,
    /** 0..1 while installing. */
    val progress: Float = 0f,
    val installFailed: Boolean = false,
    val onSetEnabled: (Boolean) -> Unit = {},
    /** 0.2.5 item 7: « Garder MausBot actif en arrière-plan » and what its inbox holds for the person right now. */
    val background: Boolean = false,
    val onSetBackground: (Boolean) -> Unit = {},
    val inbox: List<com.jarves.mh.runtime.mausbot.MausBotInbox.Row> = emptyList(),
    /** 0.2.6 item 3: answering a row from here (null: the list only reads), and how each answer went. */
    val onAnswer: ((com.jarves.mh.runtime.mausbot.MausBotInbox.Row, String) -> Unit)? = null,
    val answerOutcomes: Map<String, com.jarves.mh.runtime.mausbot.MausBotAnswers.Outcome> = emptyMap(),
    val onInstall: () -> Unit = {},
    val onCancelInstall: () -> Unit = {},
    val onOpen: () -> Unit = {},
    val onRemove: () -> Unit = {},
    val onOpenOpenBot: () -> Unit = {},
    /** ENG-C: the Codync row; null = hidden (EngmShots goldens stay as they are). */
    val codync: CodyncUi? = null,
    /** ENG-R: the « Rakazo (serveur distant) » row; null = not shown (the ENG-M goldens render without it). */
    val rakazo: RakazoUi? = null,
    /** 0.2.5 item 8: the Herdr row (agents that keep running, native Agents panel); null = hidden. */
    val herdr: com.jarves.mh.ui.herdr.HerdrEngineUi? = null,
)

/** MausBot stays off until the person turns it on (« expérimental » until a real-phone test). */
object MausBotPrefs {
    private const val FILE = "outlaw_engm"
    private const val KEY = "mausbot_enabled"
    fun enabled(context: Context): Boolean = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(KEY, false)
    fun setEnabled(context: Context, value: Boolean) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean(KEY, value).apply()
    }

    /** 0.2.5 item 7: keep MausBot running (foreground notification + « À traiter » notifications) when its screen closes. */
    private const val BACKGROUND = "mausbot_background"
    fun background(context: Context): Boolean = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(BACKGROUND, false)
    fun setBackground(context: Context, value: Boolean) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean(BACKGROUND, value).apply()
    }
}

internal data class MausBotInstallState(val installing: Boolean = false, val progress: Float = 0f, val failed: Boolean = false, val tick: Int = 0)

internal object MausBotController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutable = MutableStateFlow(MausBotInstallState())
    val state: StateFlow<MausBotInstallState> = mutable.asStateFlow()
    private var job: Job? = null

    fun install(context: Context) {
        if (job?.isActive == true) return
        val app = context.applicationContext
        mutable.value = MausBotInstallState(installing = true)
        job = scope.launch { installNow(app) }
    }

    /**
     * ENGM6-a (DR-ENGM2 SHOULD-1): the integrity-failure way out. Stops the server, removes the files that failed the
     * pinned check, then installs again through the same [MausBotInstaller.install] (same pinned URLs, same sha256 checks,
     * same patch check at the next start): nothing is trusted from the old files and no check is skipped.
     */
    fun reinstall(context: Context) {
        if (job?.isActive == true) return
        val app = context.applicationContext
        mutable.value = MausBotInstallState(installing = true)
        job = scope.launch {
            MausBotServer.stop(app)
            runCatching { MausBotInstaller(app, RuntimeInstaller(app)).uninstall() }
            installNow(app)
        }
    }

    private suspend fun installNow(app: Context) {
        val ok = runCatching {
            val installer = RuntimeInstaller(app)
            MausBotInstaller(app, installer).install { p -> mutable.value = mutable.value.copy(progress = p.fraction.coerceIn(0f, 1f)) }
        }.isSuccess
        mutable.value = MausBotInstallState(failed = !ok, tick = mutable.value.tick + 1)
    }

    fun cancel() {
        job?.cancel()
        mutable.value = MausBotInstallState(tick = mutable.value.tick + 1)
    }

    fun remove(context: Context) {
        val app = context.applicationContext
        scope.launch {
            MausBotServer.stop(app)
            runCatching { MausBotInstaller(app, RuntimeInstaller(app)).uninstall() }
            mutable.value = MausBotInstallState(tick = mutable.value.tick + 1)
        }
    }

    fun start(context: Context) {
        val app = context.applicationContext
        scope.launch {
            runCatching { val installer = RuntimeInstaller(app); MausBotServer.start(app, installer, MausBotInstaller(app, installer)) }
        }
    }

    fun stop(context: Context) {
        val app = context.applicationContext
        scope.launch { MausBotServer.stop(app) }
    }
}

/** What the stopped/failed MausBot screen offers (ENGM6-a, DR-ENGM2 SHOULD-1). */
internal enum class MausBotRecovery {
    /** Stopped, no failure: « Démarrer ». */
    START,
    /** A transient failure (port busy, timeout, exited, lock-down probe, orphan): « Réessayer » can help. */
    RETRY,
    /** The files failed the pinned integrity check: retrying fails the same way; « Réinstaller » or « Désinstaller ». */
    REINSTALL,
}

internal fun mausBotRecovery(failure: MausBotFailure?): MausBotRecovery = when (failure) {
    null -> MausBotRecovery.START
    MausBotFailure.PATCH_MISMATCH -> MausBotRecovery.REINSTALL
    MausBotFailure.PORT_IN_USE, MausBotFailure.TIMEOUT, MausBotFailure.EXITED, MausBotFailure.NOT_LOCKED_DOWN,
    MausBotFailure.PAIRING_REFUSED, MausBotFailure.STOP_FAILED -> MausBotRecovery.RETRY
}

/** App wiring for the Moteurs screen: the section's state, and the MausBot screen while it is open. */
@Composable
fun rememberExperimentalEnginesUi(onOpenCodyncInTerminal: ((String) -> Unit)? = null): ExperimentalEnginesUi {
    val context = LocalContext.current
    val rakazo = rememberRakazoUi()
    val install by MausBotController.state.collectAsState()
    var enabled by remember { mutableStateOf(MausBotPrefs.enabled(context)) }
    var background by remember { mutableStateOf(MausBotPrefs.background(context)) }
    val inbox by com.jarves.mh.runtime.mausbot.MausBotInboxPoller.rows.collectAsState()
    val answerOutcomes by com.jarves.mh.runtime.mausbot.MausBotInboxPoller.outcomes.collectAsState()
    // ENGM3-e (SHOULD-1): saveable, so a rotation / dark-mode / font / language change brings the screen back instead of
    // dropping it without onDismissRequest and orphaning the server; MausBotRoute stops it on any real exit.
    var open by rememberSaveable { mutableStateOf(false) }
    val installer = remember(install.tick) { MausBotInstaller(context.applicationContext, RuntimeInstaller(context.applicationContext)) }
    val installed = remember(install.tick) { installer.isInstalled() }
    val version = remember(install.tick) { installer.installedVersion() }
    val codync = onOpenCodyncInTerminal?.let { rememberCodyncUi(it) }
    val herdr = onOpenCodyncInTerminal?.let { com.jarves.mh.ui.herdr.rememberHerdrEngineUi(it) }
    if (open) {
        Dialog(
            onDismissRequest = { open = false; if (!MausBotPrefs.background(context)) MausBotController.stop(context) },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            MausBotRoute(onClose = { open = false; if (!MausBotPrefs.background(context)) MausBotController.stop(context) })
        }
    }
    return ExperimentalEnginesUi(
        codync = codync,
        enabled = enabled,
        installed = installed,
        version = version,
        installing = install.installing,
        progress = install.progress,
        installFailed = install.failed,
        onSetEnabled = { enabled = it; MausBotPrefs.setEnabled(context, it); if (MausBotGates.stopOnToggle(it)) MausBotController.stop(context) },
        background = background,
        onSetBackground = { background = it; MausBotPrefs.setBackground(context, it) },
        inbox = inbox,
        onAnswer = { row, words -> com.jarves.mh.runtime.mausbot.MausBotInboxPoller.answerInBackground(context, row.id, words) },
        answerOutcomes = answerOutcomes,
        onInstall = { if (MausBotGates.canInstall(enabled)) MausBotController.install(context) },
        onCancelInstall = { MausBotController.cancel() },
        onOpen = { if (MausBotGates.canOpen(enabled, installed)) { open = true; MausBotController.start(context) } },
        onRemove = { MausBotController.remove(context) },
        onOpenOpenBot = {
            runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(MausBotPins.OPENBOT_URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        },
        rakazo = rakazo,
        herdr = herdr,
    )
}

/** DR-ENGM MUST-2 / LOGOS2-e: the official marks of the two experimental rows (DECISION ENGM5-b). */
internal object ExperimentalEngineMarks {
    val mausBot: BrandLogo = BrandLogo.MAUSBOT
    val openBot: BrandLogo = BrandLogo.OPENBOT
}


/** The « expérimental » mark of an engine's own page (2.2: shown once on the page, never repeated on list rows). */
@Composable
internal fun ExperimentalPill() {
    StatusPill(OutlawTheme.colors.accent, stringResource(R.string.engm_badge))
}

@Composable
internal fun mausBotSubtitle(ui: ExperimentalEnginesUi): String = when {
    ui.installing -> stringResource(R.string.engm_installing, (ui.progress * 100).toInt())
    !ui.enabled -> stringResource(R.string.engm_off)
    ui.installed -> stringResource(R.string.installed)
    else -> stringResource(R.string.engm_not_installed, MausBotPins.DOWNLOAD_MB_APPROX)
}

/** The Moteurs section (inset-grouped, like the rest of the redesign); the sheet opens from the MausBot row. */
@Composable
fun ExperimentalEnginesSection(ui: ExperimentalEnginesUi, initiallySheetOpen: Boolean = false) {
    var sheet by remember { mutableStateOf(initiallySheetOpen) }
    var codyncSheet by rememberSaveable { mutableStateOf(false) }
    var herdrSheet by rememberSaveable { mutableStateOf(false) }
    val large = isLargeText()
    InsetGroupedSection(
        header = stringResource(R.string.engm_section_header),
    ) {
        InsetGroupedRow(
            title = "MausBot",
            // 2.2 fix 3: no « expérimental » pill per row — the section header already says it.
            value = mausBotSubtitle(ui),
            leading = { BrandTile(ExperimentalEngineMarks.mausBot, 29.dp) },
            chevron = true,
            onClick = { sheet = true },
            modifier = Modifier.testTag("engine_MAUSBOT"),
        )
        ui.codync?.let { cd ->
            InsetGroupedRow(
                title = "Codync",
                value = codyncSubtitle(cd),
                leading = { CodyncMark() },
                chevron = true,
                onClick = { codyncSheet = true },
                modifier = Modifier.testTag("engine_CODYNC"),
            )
        }
        ui.rakazo?.let { RakazoRow(it, large) }
        ui.herdr?.let { hd ->
            val waiting = hd.agents.count { it.state == com.jarves.mh.outlaw.herdr.Herdr.State.QUESTION || it.state == com.jarves.mh.outlaw.herdr.Herdr.State.BLOQUE }
            InsetGroupedRow(
                title = "Herdr",
                value = when {
                    hd.installing -> stringResource(R.string.engm_installing, (hd.progress * 100).toInt())
                    !hd.on -> stringResource(R.string.engm_off)
                    !hd.installed -> stringResource(R.string.engm_not_installed, com.jarves.mh.runtime.herdr.HerdrPins.DOWNLOAD_MB_APPROX)
                    waiting > 0 -> stringResource(R.string.v025_herdr_blocked) + " " + waiting
                    else -> stringResource(R.string.v025_herdr_all, hd.agents.size)
                },
                chevron = true,
                onClick = { herdrSheet = true },
                modifier = Modifier.testTag("engine_HERDR"),
            )
        }
        InsetGroupedRow(
            title = stringResource(R.string.engm_openbot),
            value = stringResource(R.string.engm_openbot_sub),
            leading = { BrandTile(ExperimentalEngineMarks.openBot, 29.dp) },
            // ENGM5-e (DR SHOULD-4): it opens openbot.run outside the app — the external-link mark, not the in-app chevron.
            trailing = { Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, Modifier.size(18.dp), tint = OutlawTheme.colors.textTertiary) },
            chevron = false,
            divider = false,
            onClick = ui.onOpenOpenBot,
            modifier = Modifier.testTag("engine_OPENBOT_link"),
        )
    }
    // IH25 (DEV12-M1): engine sheets open at full height. The half-height detent left the last row (« Installer »,
    // « Activer Rakazo ») under the 3-button navigation bar on a Galaxy S24 until the sheet was dragged up.
    if (sheet) OutlawSheet(onDismiss = { sheet = false }, mediumDetent = false) { MausBotSheetContent(ui) }
    if (herdrSheet) ui.herdr?.let { hd -> OutlawSheet(onDismiss = { herdrSheet = false }, mediumDetent = false) { com.jarves.mh.ui.herdr.HerdrSheetContent(hd.copy(onOpenAgent = { a -> herdrSheet = false; hd.onOpenAgent(a) })) } }
    if (codyncSheet) ui.codync?.let { cd -> OutlawSheet(onDismiss = { codyncSheet = false }, mediumDetent = false) { CodyncSheetContent(cd.copy(onOpen = { codyncSheet = false; cd.onOpen() })) } }
}

/** Install sheet: what MausBot is, its size before any download, the on switch, then install / open / remove. */
@Composable
fun MausBotSheetContent(ui: ExperimentalEnginesUi) {
    val c = OutlawTheme.colors
    Column(
        // ENGM5-j: at font150 the installed sheet is taller than the screen (the last note was cut off): it scrolls.
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = IosMetrics.layoutMargin, vertical = Space.s3),
        verticalArrangement = Arrangement.spacedBy(Space.s3),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.s2)) {
            BrandTile(ExperimentalEngineMarks.mausBot, 29.dp)
            Text("MausBot", style = MaterialTheme.typography.titleLarge, color = c.textPrimary, modifier = Modifier.weight(1f, fill = false))
            ExperimentalPill()
        }
        Text(
            stringResource(R.string.engm_size, MausBotPins.DOWNLOAD_MB_APPROX, MausBotPins.INSTALLED_MB_APPROX),
            style = MaterialTheme.typography.bodySmall,
            color = c.textSecondary,
        )
        Row(Modifier.fillMaxWidth().heightIn(min = IosMetrics.minTouch), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.engm_enable), style = MaterialTheme.typography.bodyLarge, color = c.textPrimary, modifier = Modifier.weight(1f))
            OutlawSwitch(checked = ui.enabled, onCheckedChange = ui.onSetEnabled, modifier = Modifier.testTag("mausbot_enable"), contentDescription = stringResource(R.string.engm_enable))
        }
        when {
            ui.installing -> {
                // DRFIX6 (DR-DRFIX N2): the app's one progress block (no stop dot), caption « Installation · 42 % » under it.
                com.jarves.mh.ui.design.OutlawProgress(ui.progress, stringResource(R.string.engm_installing, (ui.progress * 100).toInt()))
                SecondaryButton(text = stringResource(R.string.engm_cancel), onClick = ui.onCancelInstall, modifier = Modifier.fillMaxWidth())
            }
            ui.installed -> {
                PrimaryButton(text = stringResource(R.string.engm_open), onClick = ui.onOpen, enabled = ui.enabled, modifier = Modifier.fillMaxWidth())
                // 0.2.5 item 7: MausBot can stay up behind the app; its « À traiter » then reaches Outlaw's notifications.
                Row(Modifier.fillMaxWidth().heightIn(min = IosMetrics.minTouch), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.v025_mausbot_background), style = MaterialTheme.typography.bodyLarge, color = c.textPrimary)
                        Text(stringResource(R.string.v025_mausbot_background_hint), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
                    }
                    OutlawSwitch(checked = ui.background, onCheckedChange = ui.onSetBackground, enabled = ui.enabled, modifier = Modifier.testTag(MAUSBOT_BACKGROUND_TAG), contentDescription = stringResource(R.string.v025_mausbot_background))
                }
                if (ui.inbox.isNotEmpty()) MausBotInboxList(ui.inbox, ui.onAnswer, ui.answerOutcomes)
                // ENGM5-f (DR SHOULD-6): removing ≈ 170 MB reads as destructive, like the app's other remove actions.
                OutlawButton(text = stringResource(R.string.engm_remove), onClick = ui.onRemove, kind = ButtonKind.Danger, modifier = Modifier.fillMaxWidth().testTag("mausbot_remove"))
                // ENGM3-i (SHOULD-6): say plainly that uninstalling keeps the person's MausBot chats on the phone.
                Text(stringResource(R.string.engm_remove_keeps_data), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
            }
            else -> {
                // ENGM6-c (DR-ENGM2 SHOULD-3): the failure reads at a glance — the app's warning glyph and warning token.
                if (ui.installFailed) Row(horizontalArrangement = Arrangement.spacedBy(Space.s2), modifier = Modifier.testTag("mausbot_install_failed")) {
                    Icon(Icons.Outlined.WarningAmber, null, Modifier.padding(top = 1.dp).size(18.dp), tint = c.warning)
                    Text(stringResource(R.string.engm_install_failed), style = MaterialTheme.typography.bodySmall, color = c.warning)
                }
                // IH25 (DR-IH24 SHOULD-1): after a failed install the button says « Réessayer », like Codync's sheet.
                PrimaryButton(text = stringResource(if (ui.installFailed) R.string.engm_retry else R.string.engm_install), onClick = ui.onInstall, enabled = ui.enabled, modifier = Modifier.fillMaxWidth().testTag("mausbot_install"))
            }
        }
    }
}

/** The MausBot screen: its own web UI in a WebView on 127.0.0.1:8799, signed in with the one-time pairing link. */
@Composable
internal fun MausBotRoute(onClose: () -> Unit) {
    val context = LocalContext.current
    val server by MausBotServer.state.collectAsState()
    // ENGM3-e (SHOULD-1): leaving this screen for any reason other than a configuration change stops the server.
    DisposableEffect(Unit) {
        onDispose {
            val changing = (context.findActivity()?.isChangingConfigurations) ?: false
            if (MausBotGates.stopOnLeave(changing, MausBotPrefs.background(context))) MausBotController.stop(context)
        }
    }
    MausBotScreen(
        status = server.status,
        failure = server.failure,
        onBack = onClose,
        onStop = { MausBotController.stop(context) },
        onRetry = { MausBotController.start(context) },
        // ENGM6-a: both leave the screen; the Moteurs row and sheet show the (re)install progress or « Non installé ».
        onReinstall = {
            if (MausBotGates.canInstall(MausBotPrefs.enabled(context))) MausBotController.reinstall(context)
            onClose()
        },
        onUninstall = {
            MausBotController.remove(context)
            onClose()
        },
    ) {
        // B4.4 E: a new WebView signs in with the held one-time link or a fresh one (the screen reopened, the activity
        // recreated, the server restarted): never MausBot's « not signed in » page with no way back. While the link is
        // minted the screen shows its loading state; when no link can be had, or the repairs ran out, one line and
        // « Réessayer » (a fresh WebView, a fresh link).
        val held = remember { server.pairUrl }
        val base = remember { server.url }
        var attempt by rememberSaveable { mutableStateOf(0) }
        var gaveUp by remember(attempt) { mutableStateOf(false) }
        val signIn = remember(attempt) { MausBotSignIn(mint = { MausBotServer.freshPairUrl() }) }
        val first by produceState<String?>(initialValue = if (attempt == 0) held else null, attempt) {
            if (value == null) value = signIn.firstUrl(null, base) ?: MAUSBOT_NO_LINK
        }
        val url = first
        when {
            url == null -> MausBotSigningIn()
            url == MAUSBOT_NO_LINK || gaveUp -> MausBotSignInFailed(onRetry = { attempt++ })
            else -> key(attempt) { MausBotWebView(url, signIn, onGiveUp = { gaveUp = true }) }
        }
        // ENGM3-h (SHOULD-4): forget the one-time link in an effect, not as a side effect of composition.
        LaunchedEffect(Unit) { MausBotServer.consumePairing() }
    }
}

private const val MAUSBOT_NO_LINK = "outlaw:mausbot-no-link"

@Composable
private fun MausBotSigningIn() {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Space.s3)) {
        CircularProgressIndicator()
        Text(stringResource(R.string.b44_mausbot_signing_in), color = OutlawTheme.colors.textSecondary)
    }
}

@Composable
private fun MausBotSignInFailed(onRetry: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(IosMetrics.layoutMargin),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Space.s3),
    ) {
        Text(
            stringResource(R.string.b44_mausbot_signin_failed),
            style = MaterialTheme.typography.bodyMedium,
            color = OutlawTheme.colors.textPrimary,
            textAlign = TextAlign.Center,
        )
        PrimaryButton(stringResource(R.string.engm_retry), onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp).testTag("mausbot_signin_retry"))
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun MausBotWebView(url: String, signIn: MausBotSignIn, onGiveUp: () -> Unit) {
    val scope = rememberCoroutineScope()
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            WebView(ctx).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                CookieManager.getInstance().setAcceptCookie(true)
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        val u = request.url
                        if (u.scheme == "http" && u.host == MausBotPins.HOST && u.port == MausBotPins.PORT) return false
                        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        return true
                    }

                    // B4.4 E: MausBot says « not signed in » (401 on the page itself) → a fresh one-time link, twice at most.
                    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                        if (request.isForMainFrame && signIn.httpError(request.url.toString(), response.statusCode)) {
                            repair(view, request.url.toString(), response.statusCode, null)
                        }
                    }

                    override fun onPageFinished(view: WebView, url: String?) {
                        // The session cookie MausBot set on /pair outlives this WebView (flushed to disk, off the main thread).
                        if (MausBotSignIn.isOurs(url)) scope.launch(kotlinx.coroutines.Dispatchers.IO) { runCatching { CookieManager.getInstance().flush() } }
                        // Code review SHOULD 8: a page whose 401 already started a repair is not read a second time.
                        if (MausBotSignIn.isOurs(url) && !MausBotSignIn.isPairPage(url) && signIn.bodyCheckWanted(url)) {
                            view.evaluateJavascript("(function(){return document.body?document.body.innerText.slice(0,200):''})()") { result ->
                                val head = MausBotSignIn.jsString(result)
                                if (MausBotSignIn.signedOut(null, head)) repair(view, url, null, head) else signIn.signedIn(url)
                            }
                        }
                    }

                    private fun repair(view: WebView, url: String?, status: Int?, head: String?) {
                        if (!MausBotSignIn.signedOut(status, head)) return
                        if (signIn.exhausted) {
                            onGiveUp()
                            return
                        }
                        scope.launch { signIn.onPage(url, status, head)?.let { view.loadUrl(it) } }
                    }
                }
                loadUrl(url)
            }
        },
    )
}

/** Chrome of the MausBot screen (the golden renders it with a placeholder in place of the WebView). */
@Composable
fun MausBotScreen(
    status: MausBotStatus,
    failure: MausBotFailure?,
    onBack: () -> Unit,
    onStop: () -> Unit,
    onRetry: () -> Unit,
    onReinstall: () -> Unit,
    onUninstall: () -> Unit,
    web: @Composable () -> Unit,
) {
    val c = OutlawTheme.colors
    Column(Modifier.fillMaxSize().padding(top = 0.dp).statusBarsPadding()) {
        // ENGM5-a (DR-ENGM MUST-1): the nav row carries only the redesign's back link (« ‹ Moteurs », like every pushed
        // engines page — ENGM5-c, DR SHOULD-1) and « Arrêter »; the title and its « expérimental » pill get their own
        // full-width row below it, which wraps the pill under the title instead of cutting the title at large font sizes.
        Row(
            Modifier.fillMaxWidth().heightIn(min = IosMetrics.navBarHeight).padding(horizontal = Space.s1),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IosBackLink(stringResource(R.string.engines_title), onBack = onBack)
            Spacer(Modifier.weight(1f))
            if (status == MausBotStatus.RUNNING || status == MausBotStatus.STARTING) {
                TextButton(onClick = onStop, modifier = Modifier.testTag("mausbot_stop")) {
                    Text(stringResource(R.string.engm_stop), maxLines = 1, softWrap = false)
                }
            }
        }
        MausBotTitleRow()
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            when (status) {
                MausBotStatus.RUNNING -> web()
                MausBotStatus.STARTING -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Space.s3)) {
                    CircularProgressIndicator()
                    Text(stringResource(R.string.engm_starting), color = c.textSecondary)
                }
                else -> Column(
                    Modifier.fillMaxWidth().padding(IosMetrics.layoutMargin),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Space.s3),
                ) {
                    // ENGM6-c (DR-ENGM2 SHOULD-3): a failure carries the app's warning glyph in the warning token.
                    if (failure != null) {
                        Icon(Icons.Outlined.WarningAmber, null, Modifier.size(36.dp).testTag("mausbot_failure_icon"), tint = c.warning)
                    }
                    Text(
                        stringResource(
                            when (failure) {
                                MausBotFailure.PORT_IN_USE -> R.string.engm_fail_port
                                MausBotFailure.NOT_LOCKED_DOWN, MausBotFailure.PAIRING_REFUSED -> R.string.engm_fail_locked
                                MausBotFailure.TIMEOUT -> R.string.engm_fail_timeout
                                MausBotFailure.EXITED -> R.string.engm_fail_exited
                                MausBotFailure.PATCH_MISMATCH -> R.string.engm_fail_patch
                                MausBotFailure.STOP_FAILED -> R.string.engm_fail_orphan
                                null -> R.string.engm_stopped
                            },
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.textPrimary,
                        // ENGM6-b (DR-ENGM2 SHOULD-1): centred, like the centred actions under it.
                        textAlign = TextAlign.Center,
                    )
                    when (mausBotRecovery(failure)) {
                        // ENGM6-a (DR-ENGM2 SHOULD-1): the pinned check failed — « Réessayer » would fail the same way.
                        MausBotRecovery.REINSTALL -> {
                            PrimaryButton(
                                text = stringResource(R.string.engm_reinstall),
                                onClick = onReinstall,
                                modifier = Modifier.fillMaxWidth().testTag("mausbot_reinstall"),
                            )
                            OutlawButton(
                                text = stringResource(R.string.engm_remove),
                                onClick = onUninstall,
                                kind = ButtonKind.Danger,
                                modifier = Modifier.fillMaxWidth().testTag("mausbot_uninstall"),
                            )
                        }
                        MausBotRecovery.RETRY -> PrimaryButton(
                            text = stringResource(R.string.engm_retry),
                            onClick = onRetry,
                            modifier = Modifier.fillMaxWidth().testTag("mausbot_retry"),
                        )
                        MausBotRecovery.START -> PrimaryButton(
                            text = stringResource(R.string.engm_start),
                            onClick = onRetry,
                            modifier = Modifier.fillMaxWidth().testTag("mausbot_start"),
                        )
                    }
                }
            }
        }
    }
}

/** « MausBot » + « expérimental »: never truncated; the pill flows under the title when both do not fit one line. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MausBotTitleRow() {
    FlowRow(
        Modifier.fillMaxWidth().padding(start = IosMetrics.layoutMargin, end = IosMetrics.layoutMargin, bottom = Space.s2)
            .testTag("mausbot_title"),
        horizontalArrangement = Arrangement.spacedBy(Space.s2),
        verticalArrangement = Arrangement.spacedBy(Space.s1),
    ) {
        Text(
            "MausBot",
            style = IosType.title2,
            color = OutlawTheme.colors.textPrimary,
            modifier = Modifier.align(Alignment.CenterVertically),
        )
        Box(Modifier.align(Alignment.CenterVertically)) { ExperimentalPill() }
    }
}

/** The Activity behind a (possibly wrapped) Compose context. */
private tailrec fun Context.findActivity(): android.app.Activity? = when (this) {
    is android.app.Activity -> this
    is android.content.ContextWrapper -> baseContext.findActivity()
    else -> null
}

const val MAUSBOT_BACKGROUND_TAG = "mausbot_background"
const val MAUSBOT_INBOX_ROW_TAG = "mausbot_inbox_row_"

/**
 * 0.2.5 item 7: MausBot's « À traiter », native — what waits on the person (asks first), one line each.
 * 0.2.6 item 3: with [onAnswer], each line answers right here, the way MausBot's own inbox does: an approval Allow /
 * Deny, a question its choices or typed words, a teammate's message a typed reply, news Done; [outcomes] says if an
 * answer went (« Envoyé à … ») or did not (then it can be tried again).
 */
@Composable
internal fun MausBotInboxList(
    rows: List<com.jarves.mh.runtime.mausbot.MausBotInbox.Row>,
    onAnswer: ((com.jarves.mh.runtime.mausbot.MausBotInbox.Row, String) -> Unit)? = null,
    outcomes: Map<String, com.jarves.mh.runtime.mausbot.MausBotAnswers.Outcome> = emptyMap(),
) {
    val c = OutlawTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(Space.s2)) {
        Text(stringResource(R.string.v025_mausbot_inbox_title, rows.size), style = MaterialTheme.typography.titleSmall, color = c.textPrimary)
        rows.take(5).forEachIndexed { i, r ->
            // 0.2.6 polish: each row on its own, a hairline and air between them (it read as one dense block).
            if (i > 0) androidx.compose.material3.HorizontalDivider(Modifier.testTag(MAUSBOT_INBOX_DIVIDER_TAG), thickness = com.jarves.mh.ui.genui.Astryx.hairline, color = c.border)
            Column(Modifier.fillMaxWidth().padding(vertical = Space.s2).testTag(MAUSBOT_INBOX_ROW_TAG + r.id)) {
                Text(
                    if (r.isAsk) stringResource(R.string.v025_mausbot_inbox_ask, com.jarves.mh.ui.design.bidiIsolate(r.from.ifBlank { "MausBot" })) else stringResource(R.string.v025_mausbot_inbox_from, com.jarves.mh.ui.design.bidiIsolate(r.from.ifBlank { "MausBot" })),
                    style = MaterialTheme.typography.labelLarge, color = if (r.isAsk) com.jarves.mh.ui.theme.Spatial.accent(c.isDark) else c.textSecondary,
                )
                Text(r.text, style = MaterialTheme.typography.bodyMedium.forMessage(), color = c.textPrimary, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                if (onAnswer != null) Column(Modifier.padding(top = Space.s1), verticalArrangement = Arrangement.spacedBy(Space.s1)) { MausBotRowAnswer(r, outcomes[r.id]) { words -> onAnswer(r, words) } }
            }
        }
    }
}

const val MAUSBOT_ANSWER_TAG = "mausbot_answer_"
const val MAUSBOT_INBOX_DIVIDER_TAG = "mausbot_inbox_divider"
const val MAUSBOT_SENT_TAG = "mausbot_sent_"

/** « Envoyé à … »: 14 sp, in a colour that keeps AA (4.5:1) on the sheet in light and dark (0.2.6 polish). */
internal val MAUSBOT_SENT_SP = 14
internal fun mausBotSentColor(c: com.jarves.mh.ui.theme.OutlawColors) = c.textPrimary
const val MAUSBOT_ANSWER_FIELD_TAG = "mausbot_answer_field_"
const val MAUSBOT_ANSWER_SEND_TAG = "mausbot_answer_send_"

@Composable
private fun MausBotRowAnswer(r: com.jarves.mh.runtime.mausbot.MausBotInbox.Row, outcome: com.jarves.mh.runtime.mausbot.MausBotAnswers.Outcome?, answer: (String) -> Unit) {
    val c = OutlawTheme.colors
    when (outcome) {
        com.jarves.mh.runtime.mausbot.MausBotAnswers.Outcome.SENT, com.jarves.mh.runtime.mausbot.MausBotAnswers.Outcome.ALREADY -> {
            Row(Modifier.testTag(MAUSBOT_SENT_TAG + r.id), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.s1)) {
                androidx.compose.material3.Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = c.success, modifier = Modifier.size(16.dp))
                Text(
                    stringResource(R.string.v026_mausbot_sent, com.jarves.mh.ui.design.bidiIsolate(r.from.ifBlank { "MausBot" })),
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = MAUSBOT_SENT_SP.sp), color = mausBotSentColor(c),
                )
            }
            return
        }
        com.jarves.mh.runtime.mausbot.MausBotAnswers.Outcome.REFUSED -> Text(stringResource(R.string.v026_mausbot_not_sent), style = MaterialTheme.typography.bodyMedium, color = c.danger)
        else -> Unit
    }
    var typed by rememberSaveable(r.id) { mutableStateOf("") }
    @Composable fun field() = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.s2)) {
        androidx.compose.material3.OutlinedTextField(
            value = typed, onValueChange = { typed = it.take(com.jarves.mh.runtime.mausbot.MausBotInbox.MAX_ANSWER) },
            placeholder = { Text(stringResource(R.string.v026_mausbot_answer_hint)) }, maxLines = 3,
            modifier = Modifier.weight(1f).testTag(MAUSBOT_ANSWER_FIELD_TAG + r.id),
        )
        TextButton(
            onClick = { answer(typed.trim()) }, enabled = typed.isNotBlank(),
            modifier = Modifier.heightIn(min = IosMetrics.minTouch).testTag(MAUSBOT_ANSWER_SEND_TAG + r.id),
        ) { Text(stringResource(R.string.v026_mausbot_send)) }
    }
    when (r.answer) {
        com.jarves.mh.runtime.mausbot.MausBotInbox.Answer.APPROVE -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.s2)) {
            PrimaryButton(text = stringResource(R.string.v026_mausbot_allow), onClick = { answer(com.jarves.mh.runtime.mausbot.MausBotInbox.APPROVE_ALLOW) }, modifier = Modifier.weight(1f).testTag(MAUSBOT_ANSWER_TAG + r.id + "_allow"))
            SecondaryButton(text = stringResource(R.string.v026_mausbot_deny), onClick = { answer(com.jarves.mh.runtime.mausbot.MausBotInbox.APPROVE_DENY) }, modifier = Modifier.weight(1f).testTag(MAUSBOT_ANSWER_TAG + r.id + "_deny"))
        }
        com.jarves.mh.runtime.mausbot.MausBotInbox.Answer.QUESTION -> {
            if (r.options.isNotEmpty()) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.s2)) {
                r.options.forEach { o ->
                    SecondaryButton(text = o, onClick = { answer(o) }, modifier = Modifier.testTag(MAUSBOT_ANSWER_TAG + r.id + "_" + o))
                }
            }
            field()
        }
        com.jarves.mh.runtime.mausbot.MausBotInbox.Answer.REPLY -> field()
        com.jarves.mh.runtime.mausbot.MausBotInbox.Answer.DONE -> TextButton(onClick = { answer("") }, modifier = Modifier.heightIn(min = IosMetrics.minTouch).testTag(MAUSBOT_ANSWER_TAG + r.id + "_done")) {
            Text(stringResource(R.string.v026_mausbot_done))
        }
        com.jarves.mh.runtime.mausbot.MausBotInbox.Answer.NONE -> Unit
    }
}
