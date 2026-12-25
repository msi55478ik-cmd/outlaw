package com.jarves.mh.ui.engines

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.jarves.mh.R
import com.jarves.mh.runtime.RuntimeInstaller
import com.jarves.mh.runtime.codync.CodyncInstaller
import com.jarves.mh.runtime.codync.CodyncLaunch
import com.jarves.mh.runtime.codync.CodyncPins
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
import com.jarves.mh.ui.design.ios.InsetGroupedRow
import com.jarves.mh.ui.design.ios.InsetGroupedSection
import com.jarves.mh.ui.design.ios.IosMetrics
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.design.ios.OutlawSheet
import com.jarves.mh.ui.design.isLargeText
import com.jarves.mh.ui.theme.OutlawTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import com.jarves.mh.ui.design.ios.OutlawSwitch

/**
 * ENG-C: Codync, « expérimental », OFF by default. Codync has no web UI, so « Ouvrir Codync » runs its own TUI in
 * Outlaw's terminal (DECISION ENG-C-1); the host serves on 127.0.0.1 only while that terminal command runs (ENG-C-2).
 */
data class CodyncUi(
    val enabled: Boolean = false,
    val installed: Boolean = false,
    val version: String? = null,
    val installing: Boolean = false,
    val progress: Float = 0f,
    val installFailed: Boolean = false,
    val onSetEnabled: (Boolean) -> Unit = {},
    val onInstall: () -> Unit = {},
    val onCancelInstall: () -> Unit = {},
    val onOpen: () -> Unit = {},
    val onRemove: () -> Unit = {},
)

object CodyncPrefs {
    private const val FILE = "outlaw_engines_experimental"
    private const val KEY = "codync_enabled"
    fun enabled(context: Context): Boolean = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(KEY, false)
    fun setEnabled(context: Context, value: Boolean) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean(KEY, value).apply()
    }
}

/** Pure gates (tested): nothing installs or opens while Codync is off, and only a loopback-only launch line runs. */
object CodyncGates {
    fun canInstall(enabled: Boolean): Boolean = enabled
    fun canOpen(enabled: Boolean, installed: Boolean): Boolean = enabled && installed
    fun launchLine(enabled: Boolean, installed: Boolean): String? =
        if (!canOpen(enabled, installed)) null else CodyncLaunch.command().takeIf(CodyncLaunch::isLoopbackOnly)
}

/**
 * ENG-C2: where « Ouvrir Codync » lands. The app's only visible terminal is a project's (Mission → Outils → Terminal);
 * the global terminal has no screen (PocketDevApp DOC §2), so a command sent there would run unseen. Codync goes to the
 * open project, else Poste's current project, else nowhere (the person is told to open a project first).
 */
object CodyncTerminalRoute {
    fun pick(activeProjectId: String?, posteProjectId: String?, knownIds: Collection<String>): String? =
        activeProjectId?.takeIf { it in knownIds } ?: posteProjectId?.takeIf { it in knownIds }
}

internal object CodyncController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutable = MutableStateFlow(MausBotInstallState())
    val state: StateFlow<MausBotInstallState> = mutable.asStateFlow()
    private var job: Job? = null

    fun install(context: Context) {
        if (job?.isActive == true) return
        val app = context.applicationContext
        mutable.value = MausBotInstallState(installing = true, tick = mutable.value.tick)
        job = scope.launch {
            val ok = runCatching {
                CodyncInstaller(app, RuntimeInstaller(app)).install { p -> mutable.value = mutable.value.copy(progress = p.fraction.coerceIn(0f, 1f)) }
            }.isSuccess
            mutable.value = MausBotInstallState(failed = !ok && isActive, tick = mutable.value.tick + 1)
        }
    }

    fun cancel() {
        job?.cancel()
        mutable.value = MausBotInstallState(tick = mutable.value.tick + 1)
    }

    fun remove(context: Context) {
        val app = context.applicationContext
        scope.launch {
            runCatching { CodyncInstaller(app, RuntimeInstaller(app)).uninstall() }
            mutable.value = MausBotInstallState(tick = mutable.value.tick + 1)
        }
    }
}

@Composable
fun rememberCodyncUi(onOpenInTerminal: (String) -> Unit): CodyncUi {
    val context = LocalContext.current
    val install by CodyncController.state.collectAsState()
    var enabled by remember { mutableStateOf(CodyncPrefs.enabled(context)) }
    val installer = remember(install.tick) { CodyncInstaller(context.applicationContext, RuntimeInstaller(context.applicationContext)) }
    val installed = remember(install.tick) { installer.isInstalled() }
    val version = remember(install.tick) { installer.installedVersion() }
    return CodyncUi(
        enabled = enabled,
        installed = installed,
        version = version,
        installing = install.installing,
        progress = install.progress,
        installFailed = install.failed,
        onSetEnabled = { enabled = it; CodyncPrefs.setEnabled(context, it); if (!it) CodyncController.cancel() },
        onInstall = { if (CodyncGates.canInstall(enabled)) CodyncController.install(context) },
        onCancelInstall = { CodyncController.cancel() },
        onOpen = { CodyncGates.launchLine(enabled, installed)?.let(onOpenInTerminal) },
        onRemove = { CodyncController.remove(context) },
    )
}

/** No official Codync mark is bundled (ENG-C-5): a monospace « C » tile in the app's own tokens, 29 dp like the others. */
@Composable
internal fun CodyncMark(size: Dp = 29.dp) {
    val c = OutlawTheme.colors
    Box(Modifier.size(size).background(c.surfaceOverlay, RoundedCornerShape(size * 0.225f)), contentAlignment = Alignment.Center) {
        Text("C", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold, color = c.textPrimary, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
internal fun codyncSubtitle(ui: CodyncUi): String = when {
    ui.installing -> stringResource(R.string.engm_installing, (ui.progress * 100).toInt())
    !ui.enabled -> stringResource(R.string.engm_off)
    ui.installed -> stringResource(R.string.installed)
    else -> stringResource(R.string.engc_not_installed, CodyncPins.DOWNLOAD_MB)
}

@Composable
fun CodyncSheetContent(ui: CodyncUi, initiallyConfirmingRemove: Boolean = false) {
    val c = OutlawTheme.colors
    var confirmRemove by remember { mutableStateOf(initiallyConfirmingRemove) }
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = IosMetrics.layoutMargin, vertical = Space.s3),
        verticalArrangement = Arrangement.spacedBy(Space.s3),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.s2)) {
            CodyncMark()
            Text("Codync", style = MaterialTheme.typography.titleLarge, color = c.textPrimary, modifier = Modifier.weight(1f, fill = false))
            ExperimentalPill()
        }
        Text(stringResource(R.string.engc_no_web), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
        Text(stringResource(R.string.engc_size, CodyncPins.DOWNLOAD_MB, CodyncPins.INSTALLED_MB_APPROX), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
        Text(stringResource(R.string.engc_untested), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
        Row(Modifier.fillMaxWidth().heightIn(min = IosMetrics.minTouch), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.engc_enable), style = MaterialTheme.typography.bodyLarge, color = c.textPrimary, modifier = Modifier.weight(1f))
            OutlawSwitch(checked = ui.enabled, onCheckedChange = ui.onSetEnabled, modifier = Modifier.testTag("codync_enable"))
        }
        when {
            ui.installing -> {
                // DRFIX6 (DR-DRFIX N2): the app's one progress block (no stop dot), caption « Installation · 42 % » under it.
                com.jarves.mh.ui.design.OutlawProgress(ui.progress, stringResource(R.string.engm_installing, (ui.progress * 100).toInt()))
                SecondaryButton(text = stringResource(R.string.engm_cancel), onClick = ui.onCancelInstall, modifier = Modifier.fillMaxWidth())
            }
            ui.installed && confirmRemove -> {
                Text(stringResource(R.string.engc_remove_confirm), style = MaterialTheme.typography.bodyMedium, color = c.textPrimary)
                OutlawButton(text = stringResource(R.string.engm_remove), onClick = { confirmRemove = false; ui.onRemove() }, kind = ButtonKind.Danger, modifier = Modifier.fillMaxWidth().testTag("codync_remove_confirm"))
                SecondaryButton(text = stringResource(R.string.engm_cancel), onClick = { confirmRemove = false }, modifier = Modifier.fillMaxWidth())
            }
            ui.installed -> {
                PrimaryButton(text = stringResource(R.string.engc_open), onClick = ui.onOpen, enabled = ui.enabled, modifier = Modifier.fillMaxWidth().testTag("codync_open"))
                OutlawButton(text = stringResource(R.string.engm_remove), onClick = { confirmRemove = true }, kind = ButtonKind.Danger, modifier = Modifier.fillMaxWidth().testTag("codync_remove"))
            }
            else -> {
                if (ui.installFailed) Row(horizontalArrangement = Arrangement.spacedBy(Space.s2), modifier = Modifier.testTag("codync_install_failed")) {
                    Icon(Icons.Outlined.WarningAmber, null, Modifier.padding(top = 1.dp).size(18.dp), tint = c.warning)
                    Text(stringResource(R.string.engc_install_failed), style = MaterialTheme.typography.bodySmall, color = c.warning)
                }
                // IH24 (ENG-C DR SHOULD-2): after a failure the button reads « Réessayer »; the download resumes (.part + Range).
                PrimaryButton(
                    text = stringResource(if (ui.installFailed) R.string.engm_retry else R.string.engm_install),
                    onClick = ui.onInstall,
                    enabled = ui.enabled,
                    modifier = Modifier.fillMaxWidth().testTag(if (ui.installFailed) "codync_retry" else "codync_install"),
                )
            }
        }
    }
}
