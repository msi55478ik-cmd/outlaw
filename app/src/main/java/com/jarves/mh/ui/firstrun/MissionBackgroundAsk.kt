package com.jarves.mh.ui.firstrun

import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.jarves.mh.R
import com.jarves.mh.ui.design.ButtonKind
import com.jarves.mh.ui.design.ListRow
import com.jarves.mh.ui.design.RowValue
import com.jarves.mh.ui.design.OutlawButton
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.Space
import com.jarves.mh.ui.design.ios.OutlawSheet
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.theme.OutlawType

/*
 * Onboarding V3, round 2 (critic CRITIC_ONB_R1 S5): the old first run had a « Fiabilité en arrière-plan » screen (battery
 * optimisation exemption) that V3 removed from startup. Without it, a long mission can be paused by Android on an itel
 * as soon as the person leaves. It is now asked once, in context: the first time a mission keeps running in the
 * background — the person leaves the mission while it works (« La tâche continue en arrière-plan »), or leaves the app
 * while it works (asked when they come back). Never when Outlaw is already exempt; never twice — Réglages carries
 * the way back (BackgroundReliabilityRow, critic R2-S1).
 */
object MissionBackgroundAskRule {
    /** Ask now? [backgrounded] = a running mission went out of sight (left the mission, or left the app). */
    fun shouldAsk(backgrounded: Boolean, alreadyAsked: Boolean, exempt: Boolean): Boolean = backgrounded && !alreadyAsked && !exempt
}

internal fun batteryExempt(context: Context): Boolean =
    context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true

/**
 * F4 (audit B #30): Android's own « Autoriser Outlaw à s'exécuter en arrière-plan ? » dialog for Outlaw (the direct
 * request, REQUEST_IGNORE_BATTERY_OPTIMIZATIONS in the manifest), so the person answers once instead of hunting for the
 * app in the general battery list. Fallbacks, when a skin refuses the dialog: the list, then the app's details page.
 * Used by the sheet and the Réglages row.
 */
fun openBatterySettings(context: Context) {
    // Critic F4 S9: a Play build keeps the list (Play restricts the direct request to listed app kinds).
    for (intent in batteryIntents(context.packageName, direct = !com.jarves.mh.BuildConfig.IS_PLAY_BUILD)) {
        if (runCatching { context.startActivity(intent) }.isSuccess) return
    }
}

/** The intents [openBatterySettings] tries, in order. */
internal fun batteryIntents(packageName: String, direct: Boolean = true): List<Intent> = listOfNotNull(
    if (direct) Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:$packageName".toUri()) else null,
    Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:$packageName".toUri()),
).onEach { it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }

/** The Réglages row's state word: « Activée » when Outlaw is exempt, « Désactivée » otherwise (critic R2-S1). */
@androidx.annotation.StringRes
fun backgroundReliabilityState(exempt: Boolean): Int = if (exempt) R.string.onb3_bg_on else R.string.onb3_bg_off

/**
 * Critic R2-S1: the in-context ask is one-shot, so Réglages carries the way back — « Fiabilité en arrière-plan », its
 * live state (re-read each time Réglages comes back to the front), one tap to the same battery settings.
 */
@Composable
fun BackgroundReliabilityRow() {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var exempt by remember { mutableStateOf(batteryExempt(context)) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) exempt = batteryExempt(context) }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    ListRow(
        // Design loop r5 (judge r4: two lines, a value and no chevron — « lien ou réglage ? »): the row's short name in the
        // list (« Arrière-plan »), its value, and the chevron of every row that opens a page.
        title = stringResource(R.string.v027d_background_row),
        icon = OutlawIcons.Zap,
        onClick = { openBatterySettings(context) },
        trailing = { RowValue(stringResource(backgroundReliabilityState(exempt)))
            Icon(androidx.compose.material.icons.Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, Modifier.size(20.dp), tint = OutlawTheme.colors.textTertiary)
        },
        modifier = Modifier.testTag(BACKGROUND_RELIABILITY_ROW_TAG),
    )
}

const val BACKGROUND_RELIABILITY_ROW_TAG = "settings_background_reliability"

/** Hosted once over the app (PocketDevApp): [busy] = a mission runs, [workspaceVisible] = that mission is on screen. */
@Composable
fun MissionBackgroundAsk(busy: Boolean, workspaceVisible: Boolean) {
    val context = LocalContext.current
    val store = remember(context) { FirstRunStore(context) }
    val owner = LocalLifecycleOwner.current
    val busyNow by rememberUpdatedState(busy)
    var leftAppWhileBusy by remember { mutableStateOf(false) }
    var show by remember { mutableStateOf(false) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP && busyNow) leftAppWhileBusy = true }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    val backgrounded = (busy && !workspaceVisible) || leftAppWhileBusy
    LaunchedEffect(backgrounded) {
        if (MissionBackgroundAskRule.shouldAsk(backgrounded, store.backgroundAsked, batteryExempt(context))) {
            store.backgroundAsked = true
            show = true
        }
        leftAppWhileBusy = false
    }
    if (!show) return
    OutlawSheet(onDismiss = { show = false }, mediumDetent = false) {
        MissionBackgroundAskContent(
            onAllow = {
                show = false
                openBatterySettings(context)
            },
            onLater = { show = false },
        )
    }
}

/** The sheet's words: the old screen's strings (7 locales), one primary action, « Je verrai plus tard ». */
@Composable
internal fun MissionBackgroundAskContent(onAllow: () -> Unit, onLater: () -> Unit) {
    val c = OutlawTheme.colors
    Column(
        Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 24.dp, end = 24.dp, bottom = Space.s4),
        verticalArrangement = Arrangement.spacedBy(Space.s2),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(OutlawIcons.Zap, null, Modifier.size(20.dp), tint = c.textPrimary)
            Spacer(Modifier.width(Space.s2))
            Text(stringResource(R.string.bg_reliability_title), style = OutlawType.titleMedium, color = c.textPrimary, modifier = Modifier.semantics { heading() })
        }
        Text(stringResource(R.string.bg_reliability_desc), style = OutlawType.body, color = c.textSecondary)
        Spacer(Modifier.height(Space.s2))
        OutlawButton(stringResource(R.string.bg_reliability_settings), onClick = onAllow, modifier = Modifier.fillMaxWidth())
        OutlawButton(stringResource(R.string.onb3_later), onClick = onLater, kind = ButtonKind.Quiet, modifier = Modifier.fillMaxWidth())
    }
}
