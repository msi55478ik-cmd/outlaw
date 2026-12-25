package com.jarves.mh.ui.firstrun

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.IconButton
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.VisualTransformation
import com.jarves.mh.ui.design.ios.OutlawSheet
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarves.mh.R
import com.jarves.mh.ui.design.ButtonKind
import com.jarves.mh.ui.design.OutlawButton
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.Space
import com.jarves.mh.ui.design.tabular
import com.jarves.mh.ui.localizedFileSize
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.theme.OutlawType

/*
 * Onboarding V3 (Guest 2026-10-26 11:27Z « Fait un bon écran de démarrage outlaw, il est confus »): three calm screens
 * before the first chat — Bienvenue, « Comment faire marcher l’IA ? », Ubuntu — in Guest's approved look: page-colour
 * band, opaque, thin monochrome Lucide glyphs, no coloured tiles, no emoji, 48 dp targets, 4/8 dp grid.
 */

internal const val ONB3_WELCOME_TAG = "onb3-welcome"
internal const val ONB3_WELCOME_BLOCK_TAG = "onb3-welcome-block"
internal const val ONB3_WELCOME_PROMISES_TAG = "onb3-welcome-promises"
internal const val ONB3_AI_TAG = "onb3-ai"
internal const val ONB3_UBUNTU_TAG = "onb3-ubuntu"
internal const val ONB3_LAUNCH_TAG = "onb3-launch"
internal const val ONB3_KEY_FIELD_TAG = "onb3-key-field"
internal const val ONB3_CHIP_CHECK_TAG = "onb3-chip-check"
internal const val ONB3_ERROR_RAW_TAG = "onb3-error-raw"
internal const val ONB3_STEP_TAG = "onb3-step"

/** Where a beginner makes a key (S1). console.anthropic.com redirects to Anthropic's current console (checked 2026-10-26). */
internal const val ONB3_ANTHROPIC_KEYS_URL = "https://console.anthropic.com/settings/keys"
internal const val ONB3_OPENROUTER_KEYS_URL = "https://openrouter.ai/keys"
internal const val ONB3_STEPS = 3

/** The page every V3 step sits on: an opaque page-colour band (back link) at the top, content, a bottom action area. */
@Composable
internal fun Onb3Page(
    tag: String,
    title: String,
    body: String?,
    onBack: (() -> Unit)?,
    step: Int? = null,
    bottom: @Composable ColumnScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = OutlawTheme.colors
    val scroll = rememberScrollState()
    Surface(Modifier.fillMaxSize().testTag(tag), color = c.background, contentColor = c.textPrimary) {
        Column(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
            // The band: 56 dp, page colour, the back link alone at the start (nothing when there is no earlier step).
            Box(Modifier.fillMaxWidth().height(56.dp).background(c.background).padding(horizontal = Space.s1), contentAlignment = Alignment.CenterStart) {
                if (onBack != null) com.jarves.mh.ui.engines.IosBackLink(stringResource(R.string.onb3_back), onBack = onBack)
                step?.let { Onb3StepDots(it, Modifier.align(Alignment.Center)) }
            }
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(horizontal = 24.dp),
                verticalArrangement = Arrangement.spacedBy(Space.s2),
            ) {
                Text(title, style = OutlawType.display, color = c.textPrimary, modifier = Modifier.semantics { heading() })
                body?.let { Text(it, style = OutlawType.body, color = c.textSecondary) }
                Spacer(Modifier.height(Space.s3))
                content()
                Spacer(Modifier.height(Space.s2))
            }
            // N5: a hairline over the actions while the page still scrolls (150 %: the next card sits under them).
            Box(Modifier.fillMaxWidth().height(1.dp).background(if (scroll.canScrollForward) c.border else c.background))
            Column(
                Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = Space.s2, bottom = Space.s4),
                verticalArrangement = Arrangement.spacedBy(Space.s1),
                content = bottom,
            )
        }
    }
}

/** S3: three quiet dots in the band, the current one an ink pill; read as « Étape 2 sur 3 ». */
@Composable
private fun Onb3StepDots(step: Int, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    val label = stringResource(R.string.onb3_step, step, ONB3_STEPS)
    Row(
        modifier.testTag(ONB3_STEP_TAG).clearAndSetSemantics { contentDescription = label },
        horizontalArrangement = Arrangement.spacedBy(Space.s2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Critic R2-S3: the other steps in textTertiary (≥ 3:1 on the band in both themes), the current one a 16 dp pill,
        // so the position does not rest on colour alone.
        for (i in 1..ONB3_STEPS) {
            val current = i == step
            Box(Modifier.size(width = if (current) 16.dp else 6.dp, height = 6.dp).clip(CircleShape).background(if (current) c.textPrimary else c.textTertiary))
        }
    }
}

/** Screen 1 — Bienvenue: the mark, one line, « Commencer »; the language is the phone's, changeable from a quiet link. */
@Composable
fun FirstRunWelcome(currentLanguageCode: String, onLanguage: (String) -> Unit, onStart: () -> Unit) {
    val c = OutlawTheme.colors
    val current = FIRST_RUN_LANGUAGES.firstOrNull { it.code == currentLanguageCode } ?: FIRST_RUN_LANGUAGES.first()
    var languages by remember { mutableStateOf(false) }
    Surface(Modifier.fillMaxSize().testTag(ONB3_WELCOME_TAG), color = c.background, contentColor = c.textPrimary) {
        Column(Modifier.fillMaxSize().systemBarsPadding().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            // Design loop r3 (judge r2: a 204 dp hole above « Commencer », the block stuck at the top): a scrolling column has no
            // height to centre in, so it is given at least the free space and its block sits in the middle of it (ChatGPT).
            androidx.compose.foundation.layout.BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val free = maxHeight
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = free).testTag(ONB3_WELCOME_BLOCK_TAG),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Spacer(Modifier.height(Space.s6))
                com.jarves.mh.ui.obsidian.OutlawLogoMark(72.dp, busy = false, label = "Outlaw")
                Spacer(Modifier.height(Space.s5))
                // Design loop r1 (judge r0: « Bienvenue dans / Outlaw » broke on an orphan word, and nothing said what the
                // app does): 28 sp semi-bold that holds the line at 360 dp, then ONE value sentence (Claude, ChatGPT).
                Text(
                    stringResource(R.string.onb3_welcome_title),
                    style = OutlawType.largeTitle.copy(fontSize = 28.sp, lineHeight = 34.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold),
                    color = c.textPrimary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { heading() },
                )
                Spacer(Modifier.height(Space.s2))
                Text(
                    stringResource(R.string.v027d_welcome_value),
                    style = OutlawType.bodyLarge.copy(fontSize = 16.sp, lineHeight = 22.sp),
                    color = c.textSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
                // Design loop r2 (judge r1, Dots / Claude welcome): three short promises with thin icons, start-aligned
                // under the centred title, instead of an empty half screen.
                // Design loop r9 (judges r7b + r8b: 204 dp of white under the promises): the promises are one grouped card on
                // the page (iOS Réglages, Claude's welcome list), 48 dp rows, so the block carries the screen's middle.
                Spacer(Modifier.height(Space.s6))
                Column(
                    Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(20.dp)).background(c.surfaceOverlay)
                        .padding(horizontal = 16.dp, vertical = 8.dp).testTag(ONB3_WELCOME_PROMISES_TAG),
                ) {
                    listOf(
                        OutlawIcons.Code to R.string.v027d_value_1,
                        OutlawIcons.Bot to R.string.v027d_value_2,
                        OutlawIcons.ShieldCheck to R.string.v027d_value_3,
                    ).forEach { (icon, res) ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(icon, null, Modifier.size(20.dp), tint = c.textPrimary)
                            Spacer(Modifier.width(14.dp))
                            Text(stringResource(res), style = OutlawType.bodyLarge.copy(fontSize = 15.sp, lineHeight = 20.sp), color = c.textPrimary)
                        }
                    }
                }
                Spacer(Modifier.height(Space.s6))
            }
            }
            OutlawButton(stringResource(R.string.onb3_start), onClick = onStart, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp))
            Spacer(Modifier.height(Space.s1))
            Box {
                val languageLabel = stringResource(R.string.onb3_language, current.nativeName)
                TextButton(
                    onClick = { languages = true },
                    modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = languageLabel },
                ) {
                    Icon(OutlawIcons.Languages, null, Modifier.size(16.dp), tint = c.textSecondary)
                    Spacer(Modifier.width(Space.s2))
                    Text(current.nativeName, style = OutlawType.labelLarge, color = c.textSecondary, maxLines = 1)
                }
                DropdownMenu(expanded = languages, onDismissRequest = { languages = false }) {
                    FIRST_RUN_LANGUAGES.forEach { language ->
                        DropdownMenuItem(
                            text = { Text(language.nativeName) },
                            trailingIcon = { if (language.code == current.code) Icon(OutlawIcons.Check, null, Modifier.size(18.dp)) },
                            onClick = { languages = false; onLanguage(language.code) },
                        )
                    }
                }
            }
            Spacer(Modifier.height(Space.s2))
        }
    }
}

/** The account the person can sign in with on the account path (each one is an engine that signs in inside Ubuntu). */
enum class FirstRunAccount(val brandRes: Int) { CLAUDE(R.string.onb3_account_claude), GOOGLE(R.string.onb3_account_google) }

/** Screen 2 — how the AI runs: ONE choice, the recommended key preselected, « Je verrai plus tard » always there. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun FirstRunAiChoice(
    path: AiPath,
    onPath: (AiPath) -> Unit,
    key: String,
    onKey: (String) -> Unit,
    detectedProvider: String?,
    account: FirstRunAccount,
    onAccount: (FirstRunAccount) -> Unit,
    onContinue: () -> Unit,
    onLater: () -> Unit,
    onBack: () -> Unit,
) {
    val c = OutlawTheme.colors
    val canContinue = path == AiPath.ACCOUNT || (path == AiPath.KEY && detectedProvider != null)
    Onb3Page(
        tag = ONB3_AI_TAG,
        title = stringResource(R.string.onb3_ai_title),
        body = null,
        onBack = onBack,
        step = 2,
        bottom = {
            OutlawButton(stringResource(R.string.onb3_continue), onClick = onContinue, enabled = canContinue, modifier = Modifier.fillMaxWidth())
            OutlawButton(stringResource(R.string.onb3_later), onClick = onLater, kind = ButtonKind.Quiet, modifier = Modifier.fillMaxWidth())
        },
    ) {
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(Space.s3)) {
            Onb3Option(
                icon = OutlawIcons.Key,
                title = stringResource(R.string.onb3_ai_key_title),
                tag = stringResource(R.string.onb3_recommended),
                selected = path == AiPath.KEY,
                onClick = { onPath(AiPath.KEY) },
            ) {
                // S2: « Coller » (48 dp) + show/hide; no autocorrect, no IME learning. The key lives only in the host's
                // plain `remember` (never saved state) and is cleared once it is in the Coffre.
                var visible by remember { mutableStateOf(false) }
                var help by remember { mutableStateOf(false) }
                val context = LocalContext.current
                OutlinedTextField(
                    value = key,
                    onValueChange = onKey,
                    singleLine = true,
                    label = { Text(stringResource(R.string.onb3_ai_key_field)) },
                    placeholder = { Text(stringResource(R.string.onb3_key_placeholder), color = c.textTertiary) },
                    visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Password,
                    ),
                    trailingIcon = {
                        IconButton(onClick = { visible = !visible }, modifier = Modifier.size(48.dp)) {
                            Icon(
                                if (visible) OutlawIcons.EyeOff else OutlawIcons.Eye,
                                stringResource(if (visible) R.string.onb3_key_hide else R.string.onb3_key_show),
                                Modifier.size(20.dp),
                                tint = c.textSecondary,
                            )
                        }
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = c.textPrimary,
                        unfocusedBorderColor = c.borderStrong,
                        focusedLabelColor = c.textSecondary,
                        unfocusedLabelColor = c.textSecondary,
                        cursorColor = c.textPrimary,
                    ),
                    modifier = Modifier.fillMaxWidth().testTag(ONB3_KEY_FIELD_TAG),
                )
                val hint = when {
                    key.isBlank() -> null
                    detectedProvider != null -> stringResource(R.string.onb3_ai_key_ok, detectedProvider)
                    else -> stringResource(R.string.onb3_ai_key_unknown)
                }
                hint?.let {
                    Row(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (detectedProvider != null) OutlawIcons.Check else OutlawIcons.AlertTriangle, null, Modifier.size(16.dp), tint = c.textSecondary)
                        Spacer(Modifier.width(Space.s2))
                        Text(it, style = OutlawType.bodySmall, color = c.textSecondary)
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    OutlawButton(
                        stringResource(R.string.onb3_key_paste),
                        onClick = { clipboardText(context)?.let(onKey) },
                        kind = ButtonKind.Secondary,
                        icon = OutlawIcons.ClipboardPaste,
                    )
                    Spacer(Modifier.width(Space.s2))
                    Onb3TextLink(stringResource(R.string.onb3_key_where), Modifier.weight(1f, fill = false)) { help = true }
                }
                if (help) OutlawSheet(onDismiss = { help = false }, mediumDetent = false) { Onb3KeyHelp() }
            }
            Onb3Option(
                icon = OutlawIcons.Users,
                title = stringResource(R.string.onb3_ai_account_title),
                tag = null,
                selected = path == AiPath.ACCOUNT,
                onClick = { onPath(AiPath.ACCOUNT) },
            ) {
                Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(Space.s2)) {
                    FirstRunAccount.entries.forEach { a ->
                        Onb3Segment(stringResource(a.brandRes), selected = a == account, onClick = { onAccount(a) }, modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

/**
 * One choice card: hairline border (strong when selected), a thin glyph, the title on its own full-width line, the quiet
 * tag under it (M1: beside the title it squeezed « Coller une clé API » onto 2–3 lines), one line; [expanded] under it.
 */
@Composable
private fun Onb3Option(
    icon: ImageVector,
    title: String,
    tag: String?,
    selected: Boolean,
    onClick: () -> Unit,
    expanded: @Composable ColumnScope.() -> Unit,
) {
    val c = OutlawTheme.colors
    val shape = RoundedCornerShape(OutlawTheme.radius.md)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .border(if (selected) 1.5.dp else 1.dp, if (selected) c.textPrimary else c.border, shape)
            .background(c.surface),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
                .padding(horizontal = Space.s4, vertical = Space.s3),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(icon, null, Modifier.padding(top = 2.dp).size(20.dp), tint = c.textPrimary)
            Spacer(Modifier.width(Space.s3))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = OutlawType.titleSmall, color = c.textPrimary, modifier = Modifier.fillMaxWidth())
                tag?.let {
                    Text(
                        it,
                        style = OutlawType.labelSmall,
                        color = c.textSecondary,
                        maxLines = 1,
                        modifier = Modifier.padding(vertical = 2.dp).border(1.dp, c.borderStrong, RoundedCornerShape(50)).padding(horizontal = Space.s2, vertical = 2.dp),
                    )
                }
            }
            Spacer(Modifier.width(Space.s2))
            Onb3Radio(selected)
        }
        if (selected) {
            Column(
                Modifier.fillMaxWidth().padding(start = Space.s4, end = Space.s4, bottom = Space.s4),
                verticalArrangement = Arrangement.spacedBy(Space.s2),
                content = expanded,
            )
        }
    }
}

/** A monochrome radio: ring, filled dot when selected (no accent colour in the chrome). */
@Composable
private fun Onb3Radio(selected: Boolean) {
    val c = OutlawTheme.colors
    Box(Modifier.padding(top = 2.dp).size(20.dp).border(1.5.dp, if (selected) c.textPrimary else c.borderStrong, CircleShape), contentAlignment = Alignment.Center) {
        if (selected) Box(Modifier.size(10.dp).clip(CircleShape).background(c.textPrimary))
    }
}

@Composable
private fun Onb3Segment(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    val shape = RoundedCornerShape(OutlawTheme.radius.sm)
    Box(
        modifier
            .heightIn(min = 48.dp)
            .clip(shape)
            .border(if (selected) 1.5.dp else 1.dp, if (selected) c.textPrimary else c.borderStrong, shape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = Space.s3),
        contentAlignment = Alignment.Center,
    ) {
        // S4: both chips read as choices (a visible border each); the chosen one carries a Check, not only a heavier line.
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (selected) {
                Icon(OutlawIcons.Check, null, Modifier.size(16.dp).testTag(ONB3_CHIP_CHECK_TAG), tint = c.textPrimary)
                Spacer(Modifier.width(Space.s1))
            }
            Text(text, style = OutlawType.labelLarge, color = if (selected) c.textPrimary else c.textSecondary, maxLines = 1)
        }
    }
}

/** A quiet 48 dp text link that lines up with the content above it (no button padding before the words). */
@Composable
private fun Onb3TextLink(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = OutlawTheme.colors
    Box(
        modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(OutlawTheme.radius.sm)).clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = Space.s2),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(text, style = OutlawType.labelLarge, color = c.textPrimary)
    }
}

/** The text on the clipboard, trimmed, read once on « Coller »; null when there is none. */
private fun clipboardText(context: android.content.Context): String? =
    context.getSystemService(android.content.ClipboardManager::class.java)?.primaryClip
        ?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()?.takeIf { it.isNotEmpty() }

/** S1: « Où trouver une clé ? » — two lines and the two places a beginner makes a key (opened in the browser). */
@Composable
internal fun Onb3KeyHelp() {
    val c = OutlawTheme.colors
    val uri = LocalUriHandler.current
    Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 24.dp, end = 24.dp, bottom = Space.s6), verticalArrangement = Arrangement.spacedBy(Space.s2)) {
        Text(stringResource(R.string.onb3_key_where_title), style = OutlawType.titleMedium, color = c.textPrimary, modifier = Modifier.semantics { heading() })
        Spacer(Modifier.height(Space.s1))
        Onb3LinkRow(stringResource(R.string.onb3_key_where_anthropic), "console.anthropic.com") { runCatching { uri.openUri(ONB3_ANTHROPIC_KEYS_URL) } }
        Onb3LinkRow(stringResource(R.string.onb3_key_where_openrouter), "openrouter.ai/keys") { runCatching { uri.openUri(ONB3_OPENROUTER_KEYS_URL) } }
    }
}

@Composable
private fun Onb3LinkRow(title: String, host: String, onClick: () -> Unit) {
    val c = OutlawTheme.colors
    val shape = RoundedCornerShape(OutlawTheme.radius.md)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(shape).border(1.dp, c.border, shape).background(c.surface)
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = Space.s4, vertical = Space.s2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = OutlawType.titleSmall, color = c.textPrimary)
            // A web address reads left to right in every locale.
            Text("\u2066$host\u2069", style = OutlawType.bodySmall, color = c.textSecondary)
        }
        Spacer(Modifier.width(Space.s2))
        Icon(OutlawIcons.ExternalLink, null, Modifier.size(18.dp), tint = c.textSecondary)
    }
}

/** What the Ubuntu screen knows about the phone's storage (free bytes; null while unread). */
data class Onb3Space(val freeBytes: Long?, val downloadBytes: Long?)

/** Free space under ~4× the download (archive + unpacked tree + margin) is worth a calm warning before it fails. */
internal fun Onb3Space.isLow(): Boolean {
    val free = freeBytes ?: return false
    val dl = downloadBytes ?: return false
    return free < dl * LOW_SPACE_FACTOR
}

internal const val LOW_SPACE_FACTOR = 4L

/** Screen 3 — Ubuntu: size + free space, a real bar, « Continuer en arrière-plan », a clear error with its reason. */
@Composable
fun FirstRunUbuntu(
    ui: RuntimeDownloadUi,
    space: Onb3Space,
    errorRaw: String?,
    errorIsOffline: Boolean,
    onStart: () -> Unit,
    onBackground: () -> Unit,
    onPause: (() -> Unit)?,
    onBack: (() -> Unit)?,
    detailsInitiallyOpen: Boolean = false,
) {
    val c = OutlawTheme.colors
    val running = ui.phase == DownloadPhase.DOWNLOADING || ui.phase == DownloadPhase.WEAK_NETWORK || ui.phase == DownloadPhase.INSTALLING
    val failed = ui.phase == DownloadPhase.INTERRUPTED && (errorRaw != null || errorIsOffline)
    Onb3Page(
        tag = ONB3_UBUNTU_TAG,
        title = stringResource(R.string.onb3_ubuntu_title),
        body = null,
        onBack = onBack,
        step = 3,
        bottom = {
            when {
                running -> {
                    OutlawButton(stringResource(R.string.onb3_ubuntu_background), onClick = onBackground, modifier = Modifier.fillMaxWidth())
                    if (onPause != null && ui.phase != DownloadPhase.INSTALLING) {
                        OutlawButton(stringResource(R.string.onb3_ubuntu_pause), onClick = onPause, kind = ButtonKind.Quiet, modifier = Modifier.fillMaxWidth())
                    }
                }
                failed -> OutlawButton(stringResource(R.string.onb3_retry), onClick = onStart, icon = OutlawIcons.RefreshCw, modifier = Modifier.fillMaxWidth())
                ui.phase == DownloadPhase.INTERRUPTED -> OutlawButton(stringResource(R.string.onb3_resume), onClick = onStart, modifier = Modifier.fillMaxWidth())
                else -> OutlawButton(
                    space.downloadBytes?.let { stringResource(R.string.onb3_ubuntu_install, localizedFileSize(it)) } ?: stringResource(R.string.onb3_ubuntu_install_plain),
                    onClick = onStart,
                    icon = OutlawIcons.Download,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
    ) {
        val shape = RoundedCornerShape(OutlawTheme.radius.md)
        Column(
            Modifier.fillMaxWidth().clip(shape).border(1.dp, c.border, shape).background(c.surface).padding(Space.s4)
                .semantics { liveRegion = LiveRegionMode.Polite },
            verticalArrangement = Arrangement.spacedBy(Space.s2),
        ) {
            when {
                failed -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (errorIsOffline) OutlawIcons.WifiOff else OutlawIcons.AlertTriangle, null, Modifier.size(20.dp), tint = c.danger)
                        Spacer(Modifier.width(Space.s2))
                        Text(stringResource(R.string.onb3_ubuntu_error_title), style = OutlawType.titleSmall, color = c.textPrimary)
                    }
                    Onb3ErrorBody(errorRaw, errorIsOffline, space, detailsInitiallyOpen)
                    if (ui.downloaded > 0L) Text(stringResource(R.string.onb3_ubuntu_kept, localizedFileSize(ui.downloaded)), style = OutlawType.bodySmall, color = c.textSecondary)
                }
                ui.phase == DownloadPhase.NOT_STARTED -> {
                    Onb3Fact(OutlawIcons.Download, space.downloadBytes?.let { stringResource(R.string.onb3_ubuntu_size, localizedFileSize(it)) })
                    Onb3Fact(OutlawIcons.Save, space.freeBytes?.let { stringResource(R.string.onb3_ubuntu_free, localizedFileSize(it)) })
                    Onb3Fact(OutlawIcons.Clock, stringResource(R.string.onb3_ubuntu_once))
                }
                ui.phase == DownloadPhase.INTERRUPTED -> {
                    Text(stringResource(R.string.onb3_ubuntu_paused, localizedFileSize(ui.downloaded)), style = OutlawType.bodyMedium, color = c.textPrimary)
                    ui.total?.takeIf { it > 0L }?.let { Onb3Bar(ui.downloaded, it, c.textTertiary) }
                }
                ui.phase == DownloadPhase.INSTALLING -> {
                    Text(stringResource(R.string.onb3_ubuntu_unpacking), style = OutlawType.bodyMedium, color = c.textPrimary)
                    com.jarves.mh.ui.design.OutlawProgressBar(ui.fraction, fill = c.textPrimary)
                }
                else -> {
                    Text(stringResource(R.string.onb3_ubuntu_downloading), style = OutlawType.bodyMedium, color = c.textPrimary)
                    Onb3Bar(ui.downloaded, ui.total ?: 0L, if (ui.phase == DownloadPhase.WEAK_NETWORK) c.warning else c.textPrimary)
                    ui.bytesPerSecond?.takeIf { ui.phase == DownloadPhase.DOWNLOADING }?.let { rate ->
                        Text(transferLine(rate, ui.secondsLeft, R.string.onb3_dl_left_minutes), style = OutlawType.labelMedium.tabular(), color = c.textSecondary, modifier = Modifier.testTag(DOWNLOAD_RATE_TAG))
                    }
                    if (ui.phase == DownloadPhase.WEAK_NETWORK) Text(stringResource(R.string.firstrun_runtime_weak), style = OutlawType.bodySmall, color = c.textSecondary)
                }
            }
        }
        if (!running && !failed && space.isLow()) {
            Row(verticalAlignment = Alignment.Top) {
                Icon(OutlawIcons.AlertTriangle, null, Modifier.padding(top = 1.dp).size(16.dp), tint = c.warning)
                Spacer(Modifier.width(Space.s2))
                Text(stringResource(R.string.onb3_ubuntu_low_space), style = OutlawType.bodySmall, color = c.textSecondary)
            }
        }
    }
}

/**
 * M2 + N1: one plain sentence for the cause, in the screen's language (no « Raison : », no exception text); the
 * runtime's raw words only behind « Détails », selectable, with « Copier » for a bug report.
 */
@Composable
private fun Onb3ErrorBody(raw: String?, offline: Boolean, space: Onb3Space, detailsInitiallyOpen: Boolean) {
    val c = OutlawTheme.colors
    val res = LocalContext.current.resources
    val texts = remember(res) {
        StartupErrorTexts(
            noSpaceFormat = res.getString(R.string.rt_install_no_space),
            corruptFormats = listOf(res.getString(R.string.rt_bundle_checksum_mismatch), res.getString(R.string.rt_install_verify_failed)),
            network = setOf(res.getString(R.string.rt_setup_network_dropped), res.getString(R.string.rt_setup_offline), res.getString(R.string.vm_setup_offline)),
            // Critic R2-S2: the runtime's other people sentences carry their own advice; shown as they are.
            friendly = setOf(
                res.getString(R.string.rt_setup_dpkg_interrupted),
                res.getString(R.string.rt_install_incomplete),
                res.getString(R.string.rt_install_unsupported_arch),
            ),
        )
    }
    val info = remember(raw, offline, texts) { StartupErrors.classify(raw, offline, texts) }
    val message = when (info.kind) {
        StartupErrorKind.OFFLINE -> stringResource(R.string.onb3_ubuntu_error_offline)
        StartupErrorKind.NO_SPACE -> {
            // Critic R2-S4: a raw ENOSPC carries no sizes; the need is the one the start screen checks (isLow()).
            val needed = info.neededBytes ?: space.downloadBytes?.times(LOW_SPACE_FACTOR)
            val free = info.freeBytes ?: space.freeBytes
            when {
                needed != null && free != null -> stringResource(R.string.onb3_err_space, localizedFileSize(needed), localizedFileSize(free))
                free != null -> stringResource(R.string.onb3_err_space_free, localizedFileSize(free))
                else -> stringResource(R.string.onb3_err_space_plain)
            }
        }
        StartupErrorKind.NETWORK -> stringResource(R.string.onb3_err_network)
        StartupErrorKind.CERTIFICATE -> stringResource(R.string.onb3_err_cert)
        StartupErrorKind.SERVER -> stringResource(R.string.onb3_err_server)
        StartupErrorKind.CORRUPT -> stringResource(R.string.onb3_err_corrupt)
        StartupErrorKind.FRIENDLY -> raw.orEmpty()
        StartupErrorKind.OTHER -> stringResource(R.string.onb3_err_other)
    }
    Text(message, style = OutlawType.bodySmall, color = c.textSecondary)
    // The raw words are worth a look only when they are not already the sentence the person read.
    val technical = raw?.trim()?.takeIf {
        it.isNotEmpty() && info.kind != StartupErrorKind.OFFLINE && info.kind != StartupErrorKind.FRIENDLY &&
            it !in texts.network && info.neededBytes == null
    } ?: return
    var open by remember(technical) { mutableStateOf(detailsInitiallyOpen) }
    var copied by remember(technical) { mutableStateOf(false) }
    val context = LocalContext.current
    Row(
        Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(OutlawTheme.radius.sm))
            .clickable(role = Role.Button, onClick = { open = !open }).padding(end = Space.s2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(if (open) R.string.onb3_err_details_hide else R.string.onb3_err_details), style = OutlawType.labelMedium, color = c.textPrimary)
        Spacer(Modifier.width(Space.s1))
        Icon(if (open) OutlawIcons.ChevronUp else OutlawIcons.ChevronDown, null, Modifier.size(16.dp), tint = c.textSecondary)
    }
    if (open) {
        val shape = RoundedCornerShape(OutlawTheme.radius.sm)
        SelectionContainer {
            Text(
                technical,
                // Critic R2 N1: code reads left to right, left-aligned, in RTL too.
                style = OutlawType.codeSmall.copy(textDirection = TextDirection.Ltr, textAlign = TextAlign.Left),
                color = c.textSecondary,
                modifier = Modifier.fillMaxWidth().clip(shape).background(c.background).padding(Space.s3).testTag(ONB3_ERROR_RAW_TAG),
            )
        }
        OutlawButton(
            stringResource(if (copied) R.string.onb3_err_copied else R.string.onb3_err_copy),
            onClick = {
                context.getSystemService(android.content.ClipboardManager::class.java)
                    ?.setPrimaryClip(android.content.ClipData.newPlainText("Outlaw", technical))
                copied = true
            },
            kind = ButtonKind.Quiet,
            icon = if (copied) OutlawIcons.Check else OutlawIcons.Copy,
        )
    }
}

@Composable
private fun Onb3Fact(icon: ImageVector, text: String?) {
    if (text == null) return
    val c = OutlawTheme.colors
    Row(Modifier.heightIn(min = 24.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(18.dp), tint = c.textSecondary)
        Spacer(Modifier.width(Space.s3))
        Text(text, style = OutlawType.bodyMedium, color = c.textPrimary)
    }
}

@Composable
private fun Onb3Bar(downloaded: Long, total: Long, fill: androidx.compose.ui.graphics.Color) {
    val c = OutlawTheme.colors
    if (total > 0L) {
        val fraction = downloaded.toFloat() / total
        com.jarves.mh.ui.design.OutlawProgressBar(fraction, fill = fill)
        Text(
            com.jarves.mh.ui.design.localizedProgressCaption(fraction, stringResource(R.string.firstrun_runtime_bytes, localizedFileSize(downloaded), localizedFileSize(total))),
            style = OutlawType.labelMedium.tabular(),
            color = c.textSecondary,
        )
    } else {
        com.jarves.mh.ui.design.OutlawProgressBar(0f, fill = fill)
    }
}

/**
 * Account path only: Ubuntu is ready, the engine's own sign-in (the real « Moteurs » section) under a plain header. The
 * step ends by itself once the account is connected; « Je verrai plus tard » is always there.
 */
@Composable
fun FirstRunConnect(engineName: String, onLater: () -> Unit, content: @Composable () -> Unit) {
    val c = OutlawTheme.colors
    Surface(Modifier.fillMaxSize(), color = c.background, contentColor = c.textPrimary) {
        Column(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
            Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = Space.s6), verticalArrangement = Arrangement.spacedBy(Space.s2)) {
                Text(stringResource(R.string.onb3_connect_title, engineName), style = OutlawType.display, color = c.textPrimary, modifier = Modifier.semantics { heading() })
            }
            Box(Modifier.weight(1f).fillMaxWidth().padding(top = Space.s2)) { content() }
            OutlawButton(
                stringResource(R.string.onb3_later),
                onClick = onLater,
                kind = ButtonKind.Quiet,
                modifier = Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = Space.s2, bottom = Space.s4),
            )
        }
    }
}

/**
 * The launch view = the system splash, drawn again (the launcher mark on its 160 dp plate, page colour around it), so
 * the hand-off from the Android 12 splash to the app shows no second, different splash. [message] (« Démarrage… »)
 * only when the wait outlives a second; it fades in, or just appears under reduce-motion.
 */
@Composable
fun FirstRunLaunch(message: String? = null) {
    val c = OutlawTheme.colors
    val reduced = com.jarves.mh.ui.motion.LocalReducedMotion.current
    Box(Modifier.fillMaxSize().background(c.background).testTag(ONB3_LAUNCH_TAG), contentAlignment = Alignment.Center) {
        Box(Modifier.size(160.dp).clip(CircleShape).background(colorResource(R.color.outlaw_icon_plate)), contentAlignment = Alignment.Center) {
            Image(painterResource(R.drawable.ic_launcher_foreground), contentDescription = "Outlaw", modifier = Modifier.requiredSize(240.dp))
        }
        if (message != null) {
            var shown by remember { mutableStateOf(reduced) }
            androidx.compose.runtime.LaunchedEffect(Unit) { shown = true }
            val a by androidx.compose.animation.core.animateFloatAsState(
                if (shown) 1f else 0f,
                com.jarves.mh.ui.motion.motionSpec(com.jarves.mh.ui.motion.OutlawSprings.enter, reduced),
                label = "launch-line",
            )
            Text(
                message,
                style = OutlawType.bodySmall,
                color = c.textSecondary,
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = Space.s7).alpha(a),
            )
        }
    }
}
