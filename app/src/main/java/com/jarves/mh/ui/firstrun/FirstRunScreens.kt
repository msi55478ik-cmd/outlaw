package com.jarves.mh.ui.firstrun

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import com.jarves.mh.ui.design.OutlawButton
import com.jarves.mh.ui.design.ButtonKind
import androidx.compose.ui.platform.testTag
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Key
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import com.jarves.mh.ui.design.Space
import androidx.compose.foundation.layout.fillMaxWidth

import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.ui.semantics.contentDescription
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.design.ios.IosColors
import com.jarves.mh.ui.design.ios.IosMetrics
import com.jarves.mh.ui.design.ios.ContinuousCornerShape
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.ui.unit.sp
import com.jarves.mh.ui.obsidian.radialGlow
import com.jarves.mh.ui.obsidian.obsidianGlass
import com.jarves.mh.ui.obsidian.SquircleShape
import com.jarves.mh.ui.obsidian.obsidianGlassFill
import com.jarves.mh.ui.obsidian.specularBorder
import com.jarves.mh.ui.design.*
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.theme.OutlawType
import com.jarves.mh.ui.engines.EngineId
import com.jarves.mh.ui.engines.engineStatusLine
import com.jarves.mh.ui.engines.EngineRowState
import com.jarves.mh.ui.localizedFileSize
import com.jarves.mh.ui.theme.AppLanguage
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import com.jarves.mh.ui.engines.BrandTile
import com.jarves.mh.ui.engines.logo

/**
 * S2: the frame of every first-run step: « Étape n sur 5 », a heading, a body, then a pinned action area.
 * S2b: a null [step] drops the step line and bar (the same project sheet opened from the Projets screen).
 */
/**
 * Onboarding V3 (Guest 2026-10-26 11:27Z): the S2 steps below (language welcome, 9-engine list, Linux step, embedded
 * sign-in) are no longer shown by [FirstRunHost] — the V3 screens are in FirstRunV3Screens.kt. They stay, unchanged,
 * for the component tests and goldens that still render them; [FirstRunFrame] is also the project sheet's frame.
 * Their dots keep the old five-step numbering so those goldens do not move.
 */
internal const val LEGACY_STEP_COUNT = 5

private fun legacyStepNumber(step: FirstRunStep): Int = when (step) {
    FirstRunStep.WELCOME -> 1
    FirstRunStep.AI -> 2
    FirstRunStep.RUNTIME -> 3
    FirstRunStep.CONNECT -> 4
    FirstRunStep.FINISHING, FirstRunStep.DONE -> 5
}

/** Test tag of the v3 welcome page. */
internal const val OBSIDIAN_WELCOME_TAG = "obsidian-welcome"

@Composable
internal fun FirstRunFrame(
    stepNumber: Int?,
    title: String,
    body: String?,
    scrollable: Boolean = true,
    bottom: @Composable ColumnScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = OutlawTheme.colors
    Surface(Modifier.fillMaxSize(), color = IosColors.groupedBackground(c), contentColor = c.textPrimary) {
        Column(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
            Column(Modifier.fillMaxWidth().padding(start = Space.s5, end = Space.s5, top = Space.s4), verticalArrangement = Arrangement.spacedBy(Space.s2)) {
                if (stepNumber != null) {
                    val n = stepNumber
                    val total = LEGACY_STEP_COUNT
                    val label = stringResource(R.string.firstrun_step, n, total)
                    // DSP-A2 (LAYOUT_PLAN §1): quiet page dots replace « Étape n sur N » + the progress bar (words kept for TalkBack).
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 16.dp).semantics { contentDescription = label },
                        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        repeat(total) { i ->
                            Box(Modifier.size(if (i + 1 == n) 8.dp else 6.dp).clip(CircleShape).background(if (i + 1 <= n) c.accent else c.textTertiary))
                        }
                    }
                }
                // ONE large title + ONE line of value; the primary action is bottom-anchored (thumb).
                // 2.0.0-beta2: one of the six mascots keeps you company on each step (a different one per step).
                Row(Modifier.fillMaxWidth().padding(top = Space.s3), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, style = IosType.largeTitle, color = c.textPrimary, modifier = Modifier.weight(1f).semantics { heading() })
                    if (stepNumber != null) {
                        val m = com.jarves.mh.outlaw.agents.AgentMascot.entries[(stepNumber - 1).mod(com.jarves.mh.outlaw.agents.AgentMascot.entries.size)]
                        Spacer(Modifier.width(Space.s2))
                        com.jarves.mh.ui.agents.Mascot(m, 52.dp)
                    }
                }
                body?.let { Text(it, style = IosType.body, color = c.textSecondary) }
            }
            val area = Modifier.weight(1f).fillMaxWidth()
            Column(
                if (scrollable) area.verticalScroll(rememberScrollState()).padding(horizontal = Space.s5, vertical = Space.s3) else area.padding(top = Space.s2),
                verticalArrangement = Arrangement.spacedBy(Space.s2),
                content = content,
            )
            Column(Modifier.fillMaxWidth().padding(horizontal = Space.s5, vertical = Space.s3), verticalArrangement = Arrangement.spacedBy(Space.s2), content = bottom)
        }
    }
}

/** One radio choice (language, approval mode): 56 dp, the whole row is the target. */
@Composable
internal fun ChoiceRow(title: String, subtitle: String?, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .border(1.dp, if (selected) c.textPrimary else c.border, RoundedCornerShape(OutlawTheme.radius.md))
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = Space.s3, vertical = Space.s2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(Space.s2))
        Column(Modifier.weight(1f)) {
            Text(title, style = OutlawType.bodyMedium, color = c.textPrimary)
            subtitle?.let { Text(it, style = OutlawType.bodySmall, color = c.textSecondary) }
        }
    }
}

/** The 7 languages, French first; the native name leads, the English name follows. */
internal val FIRST_RUN_LANGUAGES: List<AppLanguage> =
    AppLanguage.entries.filter { it != AppLanguage.SYSTEM }.sortedBy { if (it == AppLanguage.FRENCH) 0 else 1 }

@Composable
fun FirstRunLanguageStep(currentLanguageCode: String, onSelect: (String) -> Unit, onContinue: () -> Unit) {
    // OBSIDIAN v3 « welcome » (AUDIT v3): the emblem over a faint halo, ONE line of value, the four things Outlaw brings as
    // plain rows (small semantic glyphs, no boxes), the language as a glass pill, a white « Continuer ».
    val c = OutlawTheme.colors
    val current = FIRST_RUN_LANGUAGES.firstOrNull { it.code == currentLanguageCode } ?: FIRST_RUN_LANGUAGES.first()
    var languages by remember { mutableStateOf(false) }
    val n = legacyStepNumber(FirstRunStep.WELCOME)
    val stepLabel = stringResource(R.string.firstrun_step, n, LEGACY_STEP_COUNT)
    Surface(Modifier.fillMaxSize(), color = c.background, contentColor = c.textPrimary) {
        Column(
            Modifier.fillMaxSize().systemBarsPadding().padding(horizontal = 24.dp).testTag(OBSIDIAN_WELCOME_TAG),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(Modifier.height(24.dp).semantics { contentDescription = stepLabel })
                Box(
                    Modifier.size(170.dp).radialGlow(com.jarves.mh.ui.obsidian.ObsidianColors.ice, alpha = 0.06f, radiusFraction = 0.5f),
                    contentAlignment = Alignment.Center,
                ) {
                    com.jarves.mh.ui.obsidian.OutlawLogoMark(72.dp, busy = false, label = "Outlaw")
                }
                // 2.0.0-beta2 (Guest 2026-10-25): the six mascots say hello under the mark, one after the other.
                com.jarves.mh.ui.agents.MascotParade(40.dp, gap = 4.dp, arc = 10.dp)
                // 2.2 copy cut (fix 8, Claude/ChatGPT first run): the mark, the name, then the button. No slogan, no list.
                Spacer(Modifier.height(18.dp))
                Text(
                    "Outlaw",
                    style = com.jarves.mh.ui.obsidian.ObsidianType.welcome,
                    color = c.textPrimary,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.semantics { heading() },
                )
            }
            Box {
                com.jarves.mh.ui.obsidian.GlassPill(onClick = { languages = true }, height = 44.dp) {
                    Icon(com.jarves.mh.ui.design.OutlawIcons.Languages, null, Modifier.size(17.dp), tint = c.textSecondary)
                    Text(current.nativeName, style = com.jarves.mh.ui.obsidian.ObsidianType.pill, color = c.textPrimary, maxLines = 1)
                    Icon(Icons.Outlined.KeyboardArrowDown, stringResource(R.string.firstrun_language_title), Modifier.size(18.dp), tint = c.textTertiary)
                }
                DropdownMenu(expanded = languages, onDismissRequest = { languages = false }) {
                    FIRST_RUN_LANGUAGES.forEach { language ->
                        DropdownMenuItem(
                            text = { Text(language.nativeName) },
                            trailingIcon = { if (language.code == current.code) Icon(Icons.Outlined.Check, null) },
                            onClick = { languages = false; onSelect(language.code) },
                        )
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            com.jarves.mh.ui.obsidian.WhitePill(stringResource(R.string.firstrun_continue), onContinue, Modifier.fillMaxWidth(), height = 52.dp)
            Spacer(Modifier.height(16.dp))
        }
    }
}


@Composable
fun FirstRunEngineStep(rows: List<EngineRowState>, selected: EngineId, onSelect: (EngineId) -> Unit, onContinue: () -> Unit) {
    FirstRunFrame(
        stepNumber = legacyStepNumber(FirstRunStep.AI),
        title = stringResource(R.string.firstrun_engine_title),
        body = null,
        bottom = { OutlawButton(stringResource(R.string.firstrun_continue), onClick = onContinue, modifier = Modifier.fillMaxWidth()) },
    ) {
        // DSP-A3: one inset-grouped choice card (same cell as the language step), check on the selected engine;
        // the old per-engine card wrapped EngineRow's own card and drew a doubled border.
        val recommended = stringResource(R.string.firstrun_engine_recommended)
        FirstRunCard {
            rows.forEachIndexed { index, row ->
                val status = engineStatusLine(row)
                FirstRunChoiceCell(
                    title = row.id.brand,
                    subtitle = if (row.id == EngineId.OUTLAW) "$recommended${com.jarves.mh.ui.design.joinSeparator()}$status" else status,
                    selected = row.id == selected,
                    onClick = { onSelect(row.id) },
                    divider = index < rows.lastIndex,
                    leading = { BrandTile(row.id.logo(), 29.dp) },
                )
            }
        }
    }
}

@Composable
fun FirstRunRuntimeStep(ui: RuntimeDownloadUi, estimatedBytes: Long?, onStart: () -> Unit, onStop: (() -> Unit)? = null) {
    val c = OutlawTheme.colors
    FirstRunFrame(
        stepNumber = legacyStepNumber(FirstRunStep.RUNTIME),
        title = stringResource(R.string.firstrun_runtime_title),
        body = stringResource(R.string.firstrun_runtime_body),
        bottom = {
            when {
                ui.canStart -> OutlawButton(stringResource(R.string.firstrun_runtime_start), onClick = onStart, modifier = Modifier.fillMaxWidth())
                ui.canResume -> OutlawButton(stringResource(R.string.firstrun_runtime_resume), onClick = onStart, modifier = Modifier.fillMaxWidth())
                // UXV1: a running download can be stopped (it resumes where it stopped: « Reprendre »).
                onStop != null && (ui.phase == DownloadPhase.DOWNLOADING || ui.phase == DownloadPhase.WEAK_NETWORK) -> Column(verticalArrangement = Arrangement.spacedBy(Space.s2)) {
                    OutlawButton(stringResource(R.string.uxv1_dl_stop), onClick = onStop, kind = ButtonKind.Secondary, modifier = Modifier.fillMaxWidth())
                }
                else -> Unit
            }
        },
    ) {
        OutlawCard {
            Column(verticalArrangement = Arrangement.spacedBy(Space.s2)) {
                when (ui.phase) {
                    DownloadPhase.NOT_STARTED -> {
                        estimatedBytes?.let { Text(stringResource(R.string.firstrun_runtime_size, localizedFileSize(it)), style = OutlawType.bodyMedium) }
                        // UXV1: the cost on 4G before anything starts.
                        estimatedBytes?.let {
                            Text(
                                stringResource(R.string.uxv1_dl_estimate, com.jarves.mh.ui.engines.EngineDownloads.minutesOn4g(it)),
                                style = OutlawType.bodySmall,
                                color = c.textSecondary,
                            )
                        }
                    }
                    DownloadPhase.INTERRUPTED -> {
                        Text(
                            if (ui.downloaded > 0L) stringResource(R.string.firstrun_runtime_interrupted, localizedFileSize(ui.downloaded))
                            else stringResource(R.string.firstrun_runtime_stopped),
                            style = OutlawType.bodyMedium,
                        )
                        // DRFIX MUST 11: a paused download's bar is neutral (no state colour while nothing moves).
                        ui.total?.takeIf { it > 0L }?.let { total -> DownloadBar(ui.downloaded, total, fill = c.textTertiary) }
                    }
                    DownloadPhase.DOWNLOADING, DownloadPhase.WEAK_NETWORK -> {
                        DownloadBar(ui.downloaded, ui.total ?: 0L, fill = if (ui.phase == DownloadPhase.WEAK_NETWORK) c.warning else c.accent)
                        // UXV1: speed and time left, both measured (nothing shown before the rate is known).
                        ui.bytesPerSecond?.takeIf { ui.phase == DownloadPhase.DOWNLOADING }?.let { rate ->
                            Text(
                                transferLine(rate, ui.secondsLeft),
                                style = OutlawType.labelMedium.tabular(),
                                color = c.textSecondary,
                                modifier = Modifier.testTag(DOWNLOAD_RATE_TAG),
                            )
                        }
                        if (ui.phase == DownloadPhase.WEAK_NETWORK) {
                            Text(stringResource(R.string.firstrun_runtime_weak), style = OutlawType.bodyMedium, color = c.warning)
                        }
                    }
                    DownloadPhase.INSTALLING -> {
                        Text(stringResource(R.string.firstrun_runtime_installing), style = OutlawType.bodyMedium)
                        com.jarves.mh.ui.design.OutlawProgressBar(ui.fraction, fill = c.accent) // DRFIX MUST 11: no stop dot
                    }
                }
            }
        }
    }
}

const val DOWNLOAD_RATE_TAG = "download-rate"

/** « 1,2 Mo/s · ~3 min restantes » (or the speed alone while the total is unknown). */
@Composable
internal fun transferLine(bytesPerSecond: Long, secondsLeft: Long?, minutesRes: Int = R.string.uxv1_dl_left_minutes): String {
    val speed = stringResource(R.string.uxv1_dl_speed, localizedFileSize(bytesPerSecond))
    val left = secondsLeft ?: return speed
    // Onboarding V3 N2 passes its own « encore environ 2 min » (no tilde in prose); the older screens keep theirs.
    val tail = if (left < 60) stringResource(R.string.uxv1_dl_left_seconds) else stringResource(minutesRes, ((left + 59) / 60).toInt())
    return speed + com.jarves.mh.ui.design.joinSeparator() + tail
}

@Composable
private fun DownloadBar(downloaded: Long, total: Long, fill: androidx.compose.ui.graphics.Color) {
    val c = OutlawTheme.colors
    if (total > 0L) {
        // DRFIX MUST 11 (E6): neutral track + state-tinted fill, no amber stop dot; « 41 % · 88 Mo sur 212 Mo » under it.
        // UXV1: the time left comes from the measured rate (TransferRate), never from a guess.
        val fraction = downloaded.toFloat() / total
        com.jarves.mh.ui.design.OutlawProgressBar(fraction, fill = fill)
        Text(
            com.jarves.mh.ui.design.localizedProgressCaption(fraction, stringResource(R.string.firstrun_runtime_bytes, localizedFileSize(downloaded), localizedFileSize(total))),
            style = OutlawType.labelMedium.tabular(),
            color = c.textSecondary,
        )
    } else {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = c.accent, trackColor = c.border)
    }
}

/** Step 4: the chosen engine's own sign-in, i.e. the real « Moteurs » screen (ui/engines), not a copy of it. */
@Composable
fun FirstRunSignInStep(engineName: String, canContinue: Boolean, onContinue: () -> Unit, onLater: () -> Unit, content: @Composable () -> Unit) {
    FirstRunFrame(
        stepNumber = legacyStepNumber(FirstRunStep.CONNECT),
        title = stringResource(R.string.firstrun_signin_title, engineName),
        body = null,
        scrollable = false,
        bottom = {
            OutlawButtonPair(
                primary = ButtonSpec(stringResource(R.string.firstrun_continue), onContinue, enabled = canContinue),
                secondary = ButtonSpec(stringResource(R.string.firstrun_later), onLater, kind = ButtonKind.Secondary),
            )
        },
    ) {
        Box(Modifier.fillMaxSize()) { content() }
    }
}

/** DSP-A2: an inset-grouped card for first-run choices (white / 1C1C1E cell on the grouped background). */
@Composable
private fun FirstRunCard(content: @Composable ColumnScope.() -> Unit) {
    val c = OutlawTheme.colors
    Column(Modifier.fillMaxWidth().clip(ContinuousCornerShape(IosMetrics.groupedRadius)).background(IosColors.groupedCell(c)), content = content)
}

/** DSP-A2: an iOS choice row — title, one subtitle, a trailing checkmark when selected (no radio, no border). */
@Composable
private fun FirstRunChoiceCell(title: String, subtitle: String?, selected: Boolean, onClick: () -> Unit, divider: Boolean, leading: (@Composable () -> Unit)? = null) {
    val c = OutlawTheme.colors
    Column(Modifier.fillMaxWidth().selectable(selected = selected, role = Role.RadioButton, onClick = onClick)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leading != null) {
                leading()
                Spacer(Modifier.width(12.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = IosType.body, color = c.textPrimary)
                subtitle?.let { Text(it, style = IosType.footnote, color = c.textSecondary) }
            }
            if (selected) Icon(Icons.Outlined.Check, null, Modifier.size(20.dp), tint = c.textPrimary)
        }
        if (divider) Box(Modifier.padding(start = 16.dp).fillMaxWidth().height(0.5.dp).background(c.border))
    }
}
