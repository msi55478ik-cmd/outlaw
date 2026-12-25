package com.jarves.mh.ui

import androidx.compose.ui.draw.clip
import com.jarves.mh.ui.design.OutlawIcons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.unit.LayoutDirection
import com.jarves.mh.ui.design.CodeTextStyle
import com.jarves.mh.ui.design.JetBrainsMono
import com.jarves.mh.ui.design.PrimaryButton
import com.jarves.mh.ui.design.SecondaryButton
import com.jarves.mh.ui.design.Space
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.design.TypeScale
import com.jarves.mh.ui.design.Radius
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.animation.core.keyframes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.jarves.mh.ui.design.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import com.jarves.mh.ui.theme.PocketGreen
import com.jarves.mh.ui.theme.PocketOrange
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.res.stringResource
import com.jarves.mh.R
import com.jarves.mh.ui.theme.AppThemeMode
import com.jarves.mh.ui.design.byteSizeLabel
import com.jarves.mh.ui.design.ellipsisIsIntended



@Composable
@OptIn(ExperimentalMaterial3Api::class)
internal fun StartupLoadingScreen(
    state: AppUiState,
    themeMode: AppThemeMode = AppThemeMode.DARK,
    onToggleTheme: () -> Unit = {},
) {
    val view = LocalView.current
    // Runtime download + install can take 10+ minutes; keep the screen on while this
    // screen is visible. Released automatically when setup finishes or leaves.
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    // DS-E E4: a still logo and ONE message; the grey activity indicator appears only after 1 s (no pulsing logo,
    // no message changing every 3 s, which ignored reduced motion).
    var showIndicator by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(STARTUP_INDICATOR_DELAY_MS)
        showIndicator = true
    }
    // 2.0.0-beta2 (Guest 2026-10-25 08:11Z « Tu n'as pas changé ce écran de démarrage »): a Liquid Glass launch screen.
    // The mark enters once on a spring (it never pulses), the six mascots live under it, the title stays the one
    // message, and the real bootstrap step (state.startupMessage) sits under it with the Outlaw bar once a fraction is
    // known; before that, the app's one grey indicator after 1 s.
    val reduced = com.jarves.mh.ui.motion.LocalReducedMotion.current
    var entered by remember { mutableStateOf(reduced) }
    LaunchedEffect(Unit) { entered = true }
    val appear by androidx.compose.animation.core.animateFloatAsState(
        if (entered) 1f else 0f,
        com.jarves.mh.ui.motion.motionSpec(com.jarves.mh.ui.motion.OutlawSprings.enter, reduced),
        label = "launch-tile",
    )
    val c = OutlawTheme.colors
    val fraction = state.startupProgress.takeIf { it > 0f && it.isFinite() }?.coerceAtMost(1f)
    val shownFraction by androidx.compose.animation.core.animateFloatAsState(
        fraction ?: 0f,
        com.jarves.mh.ui.motion.motionSpec(com.jarves.mh.ui.motion.OutlawSprings.width, reduced),
        label = "launch-progress",
    )
    com.jarves.mh.ui.agents.MascotGazeHost(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().testTag(STARTUP_SCREEN_TAG), contentAlignment = Alignment.Center) {
            com.jarves.mh.ui.agents.LiquidBackdrop()
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 40.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                com.jarves.mh.ui.agents.GlassAppTile(84.dp, appear = appear)
                Spacer(Modifier.height(6.dp))
                com.jarves.mh.ui.agents.MascotParade(40.dp, gap = 4.dp, arc = 12.dp)
                Spacer(Modifier.height(30.dp))
                Text(
                    text = stringResource(R.string.startup_msg_setting_up),
                    color = c.textPrimary,
                    style = com.jarves.mh.ui.design.ios.IosType.title3,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = state.startupMessage.trim().ifEmpty { stringResource(R.string.startup_msg_preparing_tools) },
                    color = c.textSecondary,
                    style = com.jarves.mh.ui.design.ios.IosType.subheadline,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(20.dp))
                Box(Modifier.width(240.dp).height(26.dp), contentAlignment = Alignment.Center) {
                    if (fraction != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            // The Outlaw bar as a capsule in a glass track (8 dp fill in a 16 dp glass groove).
                            Box(
                                Modifier
                                    .weight(1f)
                                    .height(16.dp)
                                    .clip(RoundedCornerShape(50))
                                    .background(if (c.isDark) androidx.compose.ui.graphics.Color.White.copy(alpha = 0.06f) else androidx.compose.ui.graphics.Color.White.copy(alpha = 0.75f))
                                    .border(0.75.dp, c.border, RoundedCornerShape(50))
                                    .padding(horizontal = 4.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                com.jarves.mh.ui.design.OutlawProgressBar(shownFraction, fill = c.accent, modifier = Modifier.height(8.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = "${(fraction * 100).toInt()} %",
                                color = c.textTertiary,
                                style = com.jarves.mh.ui.design.ios.IosType.footnote,
                            )
                        }
                    } else if (showIndicator) {
                        AnimatedThinkingDots()
                    }
                }
            }
        }
    }
}

internal const val STARTUP_SCREEN_TAG = "v2b2-startup"

/** DS-E E4: the startup indicator only shows when the wait is longer than this. */
internal const val STARTUP_INDICATOR_DELAY_MS = 1_000L

@Composable
private fun SetupLogPanel(logs: List<String>) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var followLatest by rememberSaveable { mutableStateOf(true) }
    val scrollState = rememberScrollState()
    val scope = rememberCoroutineScope()

    LaunchedEffect(logs.size, logs.lastOrNull()) {
        if (expanded && followLatest) {
            delay(20)
            scrollState.animateScrollTo(scrollState.maxValue)
        }
    }
    LaunchedEffect(scrollState.isScrollInProgress) {
        if (!scrollState.isScrollInProgress && expanded) {
            followLatest = scrollState.maxValue - scrollState.value < 32
        }
    }

    val c = OutlawTheme.colors
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = Space.touchTarget)
            .clickable { expanded = !expanded },
        color = c.codeBackground,
        contentColor = c.textPrimary,
        shape = Radius.shapeM,
        border = BorderStroke(1.dp, c.border),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Outlined.Terminal,
                    contentDescription = null,
                    tint = c.textTertiary,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (expanded) stringResource(R.string.setup_live_terminal) else localizeRuntimeMessage(logs.lastOrNull().orEmpty()),
                    // FD4: the collapsed panel previews the last log line on one line; a tap opens the whole log.
                    modifier = Modifier.weight(1f).ellipsisIsIntended(),
                    fontFamily = JetBrainsMono,
                    fontSize = TypeScale.caption,
                    color = c.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Icon(
                    if (expanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                    contentDescription = if (expanded) stringResource(R.string.ws_setup_collapse_details) else stringResource(R.string.ws_setup_expand_details),
                    tint = c.textTertiary,
                )
            }

            if (expanded) {
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 8.dp),
                    color = c.border,
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 170.dp)
                        .verticalScroll(scrollState),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    logs.forEach { line ->
                        Text(
                            text = localizeRuntimeMessage(line),
                            fontFamily = JetBrainsMono,
                            fontSize = TypeScale.caption,
                            lineHeight = 16.sp,
                            color = c.textSecondary,
                        )
                    }
                    Text(
                        text = "▌",
                        fontFamily = JetBrainsMono,
                        fontSize = TypeScale.caption,
                        color = c.accent,
                    )
                }
                if (!followLatest) {
                    TextButton(
                        onClick = {
                            followLatest = true
                            scope.launch { scrollState.animateScrollTo(scrollState.maxValue) }
                        },
                        modifier = Modifier.align(Alignment.End),
                    ) { Text(stringResource(R.string.ws_jump_to_latest)) }
                }
            }
        }
    }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StartupErrorScreen(
    message: String?,
    isOffline: Boolean,
    logs: List<String>,
    themeMode: AppThemeMode = AppThemeMode.DARK,
    onToggleTheme: () -> Unit = {},
    onRetry: () -> Unit,
) {
    // 0.4 D5: setup failed. Plain words first, the raw line behind "Détails", Réessayer + Copier le journal.
    val context = LocalContext.current
    @Suppress("DEPRECATION") // B0: LocalClipboard (suspend) migration is lane T/M work, not a mechanical bump
    val clipboard = LocalClipboardManager.current
    val c = OutlawTheme.colors
    var showDetails by rememberSaveable { mutableStateOf(false) }
    OnboardingFrame(
        step = OnboardingStep.LINUX,
        themeMode = themeMode,
        onToggleTheme = onToggleTheme,
        bottomBar = {
            PrimaryButton(stringResource(R.string.ws_try_again), onClick = onRetry, icon = OutlawIcons.RefreshCw, modifier = Modifier.fillMaxWidth())
            if (isOffline) {
                SecondaryButton(
                    stringResource(R.string.ws_open_internet_settings),
                    onClick = {
                        val action = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            Settings.Panel.ACTION_INTERNET_CONNECTIVITY
                        } else {
                            Settings.ACTION_WIRELESS_SETTINGS
                        }
                        context.startActivity(Intent(action))
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (logs.isNotEmpty()) {
                SecondaryButton(
                    stringResource(R.string.d04_copy_log),
                    onClick = {
                        clipboard.setText(AnnotatedString(logs.joinToString("\n")))
                        Toast.makeText(context, context.getString(R.string.ws_setup_log_copied), Toast.LENGTH_SHORT).show()
                    },
                    icon = com.jarves.mh.ui.design.OutlawIcons.Copy,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
    ) {
        Icon(
            if (isOffline) Icons.Outlined.WifiOff else Icons.Outlined.ErrorOutline,
            null,
            Modifier.size(32.dp),
            tint = if (isOffline) c.warning else c.danger,
        )
        Spacer(Modifier.height(Space.s4))
        OnboardingHeading(
            stringResource(if (isOffline) R.string.ws_error_offline else R.string.ws_error_start_failed),
            stringResource(if (isOffline) R.string.d04_setup_error_offline_body else R.string.d04_setup_error_body),
        )
        if (!message.isNullOrBlank()) {
            Spacer(Modifier.height(Space.s4))
            TextButton(onClick = { showDetails = !showDetails }, modifier = Modifier.heightIn(min = Space.touchTarget)) {
                Text(stringResource(R.string.d04_details), color = c.textSecondary)
                Icon(if (showDetails) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown, null, tint = c.textSecondary)
            }
            if (showDetails) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Text(
                        message,
                        style = CodeTextStyle.copy(fontSize = TypeScale.caption),
                        color = c.textSecondary,
                        modifier = Modifier.fillMaxWidth().background(c.codeBackground, Radius.shapeS).border(1.dp, c.border, Radius.shapeS).padding(Space.s3),
                    )
                }
            }
        }
    }
}

