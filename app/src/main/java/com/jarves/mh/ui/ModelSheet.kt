package com.jarves.mh.ui

import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.foldedBehindShowAll
import com.jarves.mh.ui.design.ellipsisIsIntended
import androidx.compose.ui.semantics.heading
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.selection.toggleable

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.border
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import com.jarves.mh.ui.design.PrimaryButton
import com.jarves.mh.ui.design.SkeletonRows
import com.jarves.mh.R
import com.jarves.mh.ui.design.Radius
import com.jarves.mh.ui.design.Space
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.design.ios.OutlawSwitch

/** Everything the model sheet shows; built from AppUiState so the sheet stays a pure view. */
internal data class ModelSheetState(
    val models: List<String>,
    val selected: String,
    val effort: String,
    val mode: com.jarves.mh.harness.AgyMode,
    val loading: Boolean,
    val error: String?,
    val verifyEnabled: Boolean = true,
    val verifyCommand: String = "",
    val detectedVerifyCommand: String? = null,
    /** False when agy says it is signed out: the sheet offers "Sign in with Google", not "Retry". */
    val signedIn: Boolean = true,
    /** 0.3: "Relecture auto", per project, off by default. */
    val autoReview: Boolean = false,
)

/** v2i: the one place agy's sheet state is read from the app state (chat header and Moteurs open the same sheet). */
internal fun agySheetStateOf(state: AppUiState) = ModelSheetState(
    models = state.antigravityModels,
    selected = state.antigravityModel,
    effort = state.antigravityEffort,
    mode = state.antigravityMode,
    loading = state.antigravityModelsLoading,
    error = state.antigravityModelsError,
    verifyEnabled = state.verifyEnabled,
    verifyCommand = state.verifyCommand,
    detectedVerifyCommand = state.detectedVerifyCommand,
    autoReview = state.harness.autoReview,
    signedIn = state.agyReady,
)

/** One model family with the efforts agy offers for it (from the ids in `agy models`). */
internal data class ModelFamily(val family: String, val label: String, val variants: Map<String, String>)

/**
 * Minor 6: the ONE effort rule, shared by the model sheet and the Agent screen: only the steps
 * the selected model really has; agy's --effort steps for the default (blank) model; none when
 * the model has a single variant (R3-M1: the same rule as [com.jarves.mh.runtime.AgyEffort.takesFlag]).
 */
internal fun effortsFor(models: List<String>, selected: String): List<String> {
    val family = groupModels(models).firstOrNull { selected in it.variants.values }
    return when {
        family != null -> ModelNames.efforts.filter { it in family.variants.keys }
        com.jarves.mh.runtime.AgyEffort.takesFlag(selected) -> com.jarves.mh.runtime.ANTIGRAVITY_EFFORTS
        else -> emptyList()
    }
}

internal fun groupModels(ids: List<String>): List<ModelFamily> =
    ids.map(ModelNames::parse)
        .groupBy { it.family }
        .map { (family, names) ->
            ModelFamily(
                family = family,
                label = names.first().label,
                variants = names.associate { (it.effort ?: "") to it.id },
            )
        }


/**
 * agy's own settings inside « Moteur et modèle » (v2i: the picker's ONE scroll holds them; nothing scrolls in here). One
 * compact « Modèle » row (current model, ›, refresh) opens the model list as a page of the sheet ([onOpenModels]); then
 * Effort and Mode as segmented controls, the selected mode's description under them, and the two switches in one card.
 */
@Composable
internal fun ModelSheetContent(
    state: ModelSheetState,
    onSelectModel: (String) -> Unit,
    onSelectEffort: (String) -> Unit,
    onSetMode: (com.jarves.mh.harness.AgyMode) -> Unit,
    onRefresh: () -> Unit,
    onSetVerify: (Boolean) -> Unit = {},
    onSetVerifyCommand: (String) -> Unit = {},
    onStartSignIn: (() -> Unit)? = null,
    onSetAutoReview: (Boolean) -> Unit = {},
    /** Opens the sheet's « Modèle » page ([AgyModelList]); a pick there calls [onSelectModel]. */
    onOpenModels: () -> Unit = {},
) {
    val colors = OutlawTheme.colors
    val view = LocalView.current
    val families = remember(state.models) { groupModels(state.models) }
    val selectedFamily = families.firstOrNull { state.selected in it.variants.values }
    // M7: the model is the primary choice, effort depends on it, mode comes last.
    Column(Modifier.fillMaxWidth()) {
        when {
            !agyShowsModelRow(families.size, state.loading) && !state.signedIn -> SheetEmpty(
                text = stringResource(R.string.hci_antigravity_sign_in_for_models),
                action = onStartSignIn?.let { stringResource(R.string.agent_google_signin) to it },
            )
            !agyShowsModelRow(families.size, state.loading) -> SheetEmpty(
                text = state.error ?: stringResource(R.string.chat_models_empty),
                action = stringResource(R.string.hci_models_retry) to onRefresh,
                error = state.error != null,
            )
            else -> {
                SummaryRow(
                    title = stringResource(R.string.chat_model_title),
                    value = when {
                        families.isEmpty() -> stringResource(R.string.chat_models_loading)
                        selectedFamily != null -> selectedFamily.label
                        else -> state.selected.ifBlank { stringResource(R.string.chat_model_default) }
                    },
                    // 0.2.4 backlog 2: the model's human name only — no raw id (« gemini-4-argon-medium ») under it; raw ids
                    // stay on the engines list and each engine's page.
                    detail = null,
                    openLabel = stringResource(R.string.picker_model_change),
                    tag = "picker_model_row",
                    onOpen = if (families.isEmpty()) null else onOpenModels,
                    loading = state.loading,
                    onRefresh = onRefresh,
                    // Under « Moteur », in one card with it (the picker draws « Moteur » as the top row).
                    group = RowGroup.BOTTOM,
                )
                // A failed refresh with a list still on hand: said here too, not only on the model page.
                state.error?.let { SheetNote(it, error = true) }
            }
        }

        // Effort (only the steps this model really has, or agy's --effort for the default model)
        val efforts = remember(state.models, state.selected) { effortsFor(state.models, state.selected) }
        // 0.2.3 Hermes Bot Mode (#25): in an agent's chat, the effort is Hermes' stepped track and the modes are three tiles.
        val botMode = com.jarves.mh.ui.myagents.LocalChatAgent.current != null
        if (efforts.size > 1 && botMode) {
            SheetSectionTitle(stringResource(R.string.chat_effort))
            BotEffortSlider(
                stops = efforts.map { effort -> effort to (agyEffortLabelRes(effort)?.let { stringResource(it) } ?: effort) },
                selected = state.effort,
                onSelect = { effort -> performHaptic(view, HapticKind.Tick); onSelectEffort(effort) },
            )
        } else if (efforts.size > 1) {
            SheetSectionTitle(stringResource(R.string.chat_effort))
            Segments(
                items = efforts.map { effort -> Triple(effort, agyEffortLabelRes(effort)?.let { stringResource(it) } ?: effort, "agy_effort_$effort") },
                selected = state.effort,
                onSelect = { effort -> performHaptic(view, HapticKind.Tick); onSelectEffort(effort) },
            )
        }

        // Mode, remembered for this project: Plan · Demander · Auto, from the safest to the most autonomous.
        SheetSectionTitle(stringResource(R.string.chat_mode_title), caption = stringResource(R.string.d03_sheet_remembered))
        val modes = listOf<Triple<com.jarves.mh.harness.AgyMode, Int, Int?>>(
            Triple(com.jarves.mh.harness.AgyMode.PLAN, R.string.chat_mode_plan, R.string.chat_mode_plan_desc),
            // REVIEW_A item 2: this content is agy-only; its « Demander » text says what agy really does.
            Triple(com.jarves.mh.harness.AgyMode.REVIEW, R.string.l03_mode_review, com.jarves.mh.ui.approval.ModeDescriptions.reviewDesc(com.jarves.mh.hooks.ModeMigration.Engine.AGY)),
            Triple(com.jarves.mh.harness.AgyMode.AUTO, R.string.chat_mode_auto, R.string.chat_mode_auto_desc),
        )
        if (botMode) {
            BotModeTiles(
                items = modes.map { (mode, title, _) ->
                    Triple(mode, stringResource(title), when (mode) {
                        com.jarves.mh.harness.AgyMode.PLAN -> com.jarves.mh.ui.design.OutlawIcons.Eye
                        com.jarves.mh.harness.AgyMode.AUTO -> com.jarves.mh.ui.design.OutlawIcons.Zap
                        else -> com.jarves.mh.ui.design.OutlawIcons.ShieldCheck
                    })
                },
                selected = state.mode,
                subtitle = { m -> modes.firstOrNull { it.first == m }?.third?.let { stringResource(it) } ?: stringResource(R.string.v023_mode_review_short) },
                onSelect = { mode -> performHaptic(view, HapticKind.Tick); onSetMode(mode) },
            )
            Spacer(Modifier.height(12.dp))
        } else {
            Segments(
                items = modes.map { (mode, title, _) -> Triple(mode, stringResource(title), "agy_mode_${mode.name}") },
                selected = state.mode,
                onSelect = { mode -> performHaptic(view, HapticKind.Tick); onSetMode(mode) },
            )
            modes.firstOrNull { it.first == state.mode }?.third?.let { desc -> ModeDescription(stringResource(desc)) }
        }

        // The two switches, one grouped card. D8 a11y: each whole row is the switch (one target, read as
        // "title, description, switch, on"). The gap above is ModeDescription's (shorter under « En savoir plus »).
        Column(
            Modifier
                .fillMaxWidth()
                .clip(com.jarves.mh.ui.design.ios.ContinuousCornerShape(com.jarves.mh.ui.design.ios.IosMetrics.groupedRadius))
                .background(com.jarves.mh.ui.design.ios.IosColors.groupedCellElevated(colors)),
        ) {
            // Verify loop (0.3): run the project's check after each change, fix failures on its own.
            SwitchRow(
                title = stringResource(R.string.chat_verify_title),
                checked = state.verifyEnabled,
                onChange = { performHaptic(view, HapticKind.Tick); onSetVerify(it) },
            )
            if (state.verifyEnabled) {
                OutlinedTextField(
                    value = state.verifyCommand,
                    onValueChange = onSetVerifyCommand,
                    singleLine = true,
                    // A shell command reads left to right in every locale (Arabic included).
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        fontFamily = com.jarves.mh.ui.design.JetBrainsMono,
                        textDirection = androidx.compose.ui.text.style.TextDirection.Ltr,
                    ),
                    // v2i: no autocorrect, no capitals, ASCII (a command, not prose). A key belongs in the Coffre, not here.
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        autoCorrectEnabled = false,
                        capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.None,
                        keyboardType = androidx.compose.ui.text.input.KeyboardType.Ascii,
                    ),
                    // FD2: a sample command in the one-line field; the "nothing detected" sentence goes underneath, where it can wrap.
                    placeholder = {
                        Text(
                            state.detectedVerifyCommand ?: VERIFY_EXAMPLE,
                            style = MaterialTheme.typography.bodyMedium.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Ltr),
                            fontFamily = com.jarves.mh.ui.design.JetBrainsMono,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                        unfocusedBorderColor = com.jarves.mh.ui.design.ios.IosColors.separator(colors),
                        // UXA P4: amber is a state, never decoration — the focused border is textPrimary like every other field.
                        focusedBorderColor = colors.textPrimary,
                        cursorColor = colors.accent,
                        focusedTextColor = colors.textPrimary,
                        unfocusedTextColor = colors.textPrimary,
                        unfocusedPlaceholderColor = colors.textTertiary,
                        focusedPlaceholderColor = colors.textTertiary,
                    ),
                    shape = Radius.shapeS,
                    isError = com.jarves.mh.outlaw.connect.KeyDetector.containsKey(state.verifyCommand),
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp).testTag("agy_verify_command"),
                )
                // The helper sentence under the field, on the cards' 16 dp text edge (not the field's own inner inset).
                // v21 (v2i open item): a key typed into the command is never saved in clear — say so where it is typed.
                val keyInCommand = com.jarves.mh.outlaw.connect.KeyDetector.containsKey(state.verifyCommand)
                Text(
                    stringResource(
                        when {
                            keyInCommand -> R.string.v21_verify_key_refused
                            // 0.2.2 A3-9 (Guest's audit: the switch is on, the caption said « Aucune vérification »): with the
                            // switch on and no command typed or found, the caption asks for the command instead.
                            state.detectedVerifyCommand == null && state.verifyCommand.isBlank() -> R.string.v022e_verify_needs_command
                            else -> R.string.chat_verify_command
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (keyInCommand) colors.danger else colors.textSecondary,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = Space.s1, bottom = Space.s3),
                )
            }
            HorizontalDivider(Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = com.jarves.mh.ui.design.ios.IosColors.separator(colors))
            // Reviewer pass (0.3): a second plan-mode agy call reads each turn's diff.
            SwitchRow(
                title = stringResource(R.string.l4_auto_review_title),
                checked = state.autoReview,
                onChange = { performHaptic(view, HapticKind.Tick); onSetAutoReview(it) },
            )
        }
    }
}

/** One switch row of the settings card: the whole row toggles (48 dp minimum). */
@Composable
private fun SwitchRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val colors = OutlawTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = Space.s3),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 2.2 copy cut (fix 5): a switch is one line, its label only (iOS / Android settings).
        Text(title, style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(Space.s3))
        OutlawSwitch(checked = checked, onCheckedChange = null)
    }
}

/**
 * The models agy lists, grouped by family (a tap keeps the current effort when that family has it), then the free
 * entry for an id agy does not list. v2i: the « Modèle » page of « Moteur et modèle ».
 */
@Composable
internal fun AgyModelList(
    state: ModelSheetState,
    onSelectModel: (String) -> Unit,
    onRefresh: () -> Unit,
    onStartSignIn: (() -> Unit)? = null,
) {
    val colors = OutlawTheme.colors
    val view = LocalView.current
    val families = remember(state.models) { groupModels(state.models) }
    val selectedFamily = families.firstOrNull { state.selected in it.variants.values }
    Column(Modifier.fillMaxWidth()) {
        // Loading with a list on screen: a thin bar, the list stays usable.
        if (state.loading && families.isNotEmpty()) {
            LinearProgressIndicator(
                Modifier.fillMaxWidth().height(2.dp),
                color = colors.accent,
                trackColor = colors.border,
            )
        }
        when {
            families.isEmpty() && state.loading -> SkeletonRows(count = 5)
            families.isEmpty() && !state.signedIn -> SheetEmpty(
                text = stringResource(R.string.hci_antigravity_sign_in_for_models),
                action = onStartSignIn?.let { stringResource(R.string.agent_google_signin) to it },
            )
            families.isEmpty() -> SheetEmpty(
                text = state.error ?: stringResource(R.string.chat_models_empty),
                action = stringResource(R.string.hci_models_retry) to onRefresh,
                error = state.error != null,
            )
            else -> {
                state.error?.let { SheetNote(it, error = true) }
                // The families in one grouped card, like the engine list (a check on the one in use, hairlines between).
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(com.jarves.mh.ui.design.ios.ContinuousCornerShape(com.jarves.mh.ui.design.ios.IosMetrics.groupedRadius))
                        .background(com.jarves.mh.ui.design.ios.IosColors.groupedCellElevated(colors))
                        .selectableGroup(),
                ) {
                    families.forEachIndexed { index, family ->
                        val selected = family == selectedFamily
                        val keep = family.variants[state.effort]
                        val fallback = family.variants["medium"] ?: family.variants["high"] ?: family.variants.values.first()
                        ModelRow(
                            label = family.label,
                            // The id a tap would use: the same subtitle before and after the pick.
                            detail = if (selected) state.selected else (keep ?: fallback),
                            selected = selected,
                            divider = index < families.lastIndex,
                            onClick = {
                                performHaptic(view, HapticKind.Tick)
                                onSelectModel(keep ?: fallback)
                            },
                        )
                    }
                }
                // FL5: an id agy does not list (yet) can be typed and is sent as is.
                CustomModelEntry(state.selected, state.models, onUse = onSelectModel)
            }
        }
        if (families.isNotEmpty()) {
            SheetActionRow(OutlawIcons.RefreshCw, stringResource(R.string.chat_models_refresh), "picker_agy_refresh", enabled = !state.loading, onClick = onRefresh)
        }
    }
}

/**
 * v2i: an action of the sheet as a plain row (« Actualiser la liste », « Ajouter une clé »): icon and label in the
 * accent colour, 48 dp, the icon on the cards' 16 dp text edge, like « Modèle personnalisé… » right above it.
 */
@Composable
internal fun SheetActionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tag: String,
    enabled: Boolean = true,
    subtitle: String? = null,
    onClick: () -> Unit,
) {
    val colors = OutlawTheme.colors
    val tint = if (enabled) colors.accentText else colors.textDisabled
    Row(
        Modifier
            .fillMaxWidth()
            .clip(Radius.shapeS)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 16.dp, vertical = Space.s2)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = tint)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge, color = tint)
            if (subtitle != null) {
                Text(
                    breakableId(subtitle),
                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = com.jarves.mh.ui.design.JetBrainsMono),
                    color = colors.textTertiary,
                    modifier = Modifier.semantics { contentDescription = subtitle },
                )
            }
        }
    }
}



@Composable
private fun SheetEmpty(text: String, action: Pair<String, () -> Unit>?, error: Boolean = false) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = Space.s4),
        verticalArrangement = Arrangement.spacedBy(Space.s3),
    ) {
        Text(
            if (error) displayError(text) else text,
            style = MaterialTheme.typography.bodyMedium,
            color = if (error) OutlawTheme.colors.danger else OutlawTheme.colors.textSecondary,
            maxLines = if (error) ERROR_MAX_LINES else Int.MAX_VALUE,
            overflow = TextOverflow.Ellipsis,
            modifier = if (error) Modifier.errorNote() else Modifier,
        )
        if (action != null) PrimaryButton(text = action.first, onClick = action.second)
    }
}

/** A section header of the sheet, in the picker's grouped style (footnote, inset to the cards' text), with an optional caption. */
@Composable
private fun SheetSectionTitle(text: String, caption: String? = null) {
    val modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = Space.s4, bottom = Space.s2)
    val title: @Composable (Modifier) -> Unit = { m ->
        Text(text, style = com.jarves.mh.ui.design.ios.IosType.footnote, color = OutlawTheme.colors.textSecondary, modifier = m.semantics { heading() })
    }
    val note: @Composable () -> Unit = {
        if (caption != null) Text(caption, style = com.jarves.mh.ui.design.ios.IosType.footnote, color = OutlawTheme.colors.textTertiary)
    }
    // 150 % text: the caption goes under the header (side by side, « Mode » was squeezed against « Gardé pour ce projet »).
    if (com.jarves.mh.ui.design.isLargeText()) {
        Column(modifier) { title(Modifier); note() }
    } else {
        Row(modifier, verticalAlignment = Alignment.Bottom) {
            title(Modifier.weight(1f))
            if (caption != null) Spacer(Modifier.width(Space.s2))
            note()
        }
    }
}

@Composable
private fun SheetNote(text: String, error: Boolean = false) {
    Text(
        if (error) displayError(text) else text,
        style = MaterialTheme.typography.bodySmall,
        color = if (error) OutlawTheme.colors.danger else OutlawTheme.colors.textSecondary,
        maxLines = if (error) ERROR_MAX_LINES else Int.MAX_VALUE,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = Space.s2).then(if (error) Modifier.errorNote() else Modifier),
    )
}

/** v2i security: an engine's or a provider's error text is untrusted — secrets masked, at most [ERROR_MAX_CHARS] shown. */
internal const val ERROR_MAX_CHARS = 280
internal const val ERROR_MAX_LINES = 4
internal fun displayError(raw: String): String {
    // Known secrets of this phone (vault keys, tokens) first, then every secret-shaped token.
    val masked = com.jarves.mh.outlaw.context.SecretRedaction.redact(com.jarves.mh.runtime.redactKnownSecrets(raw)).trim()
    return if (masked.length <= ERROR_MAX_CHARS) masked else masked.take(ERROR_MAX_CHARS).trimEnd() + "…"
}

/** An error note is cut on purpose ([ERROR_MAX_LINES]); TalkBack still reads the masked text whole. */
internal fun Modifier.errorNote(): Modifier = this.ellipsisIsIntended()


/**
 * v2i: a segmented control (effort steps, Plan · Demander · Auto) in the app's one selection language ([SegmentedChoice]:
 * in Light a white chip with a hairline and a soft shadow on the warm track, in Dark the raised fill with a hairline).
 * Each segment is a 48 dp radio target in one radio group. All the segments sit on ONE row when every word of every
 * label fits its cell (measured, so it holds in the 7 locales); otherwise — 150 % text, Russian « Очень высокий »… —
 * the choices stack as a list of rows with a check, never a broken grid and never a word cut in two
 * (PickerOneScrollTest checks, in French, Arabic and at 150 %).
 */
@Composable
private fun <T> Segments(items: List<Triple<T, String, String>>, selected: T, onSelect: (T) -> Unit) {
    val style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val density = androidx.compose.ui.platform.LocalDensity.current
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
        val gap = Space.s1
        // Cell width for one row: track padding (4 dp each side), gaps, the label's 4 dp side padding.
        val cell = (maxWidth - gap * 2 - gap * (items.size - 1)) / items.size - Space.s2
        val cellPx = with(density) { cell.roundToPx() }.coerceAtLeast(1)
        // One row only when every word fits its cell AND every whole label fits in 2 lines there (no ellipsis ever).
        val fits = remember(items.map { it.second }, style, density, cellPx) {
            items.all { (_, label, _) ->
                val wordsFit = label.split(' ', '\u00A0', '\u202F').all { word ->
                    measurer.measure(word, style, softWrap = false, maxLines = 1).size.width <= cellPx
                }
                wordsFit && measurer.measure(label, style, constraints = androidx.compose.ui.unit.Constraints(maxWidth = cellPx)).lineCount <= 2
            }
        }
        val oneRow = !com.jarves.mh.ui.design.isLargeText() && fits
        if (oneRow) SegmentTrack(items, selected, onSelect, style) else SegmentList(items, selected, onSelect)
    }
}

@Composable
private fun <T> SegmentTrack(items: List<Triple<T, String, String>>, selected: T, onSelect: (T) -> Unit, style: androidx.compose.ui.text.TextStyle) {
    val colors = OutlawTheme.colors
    val light = !colors.isDark
    val outer = androidx.compose.foundation.shape.RoundedCornerShape(12.dp)
    // Concentric corners: the chip's radius is the track's minus its 4 dp inset.
    val inner = androidx.compose.foundation.shape.RoundedCornerShape(8.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .height(androidx.compose.foundation.layout.IntrinsicSize.Min)
            .clip(outer)
            .background(if (light) com.jarves.mh.ui.design.SegmentLight.track else colors.surface)
            .selectableGroup()
            .padding(Space.s1),
        horizontalArrangement = Arrangement.spacedBy(Space.s1),
    ) {
        items.forEach { (key, label, tag) ->
            val on = key == selected
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .heightIn(min = 48.dp)
                    .then(
                        when {
                            !on -> Modifier
                            light -> Modifier
                                .shadow(3.dp, inner, ambientColor = com.jarves.mh.ui.design.SegmentLight.shadow, spotColor = com.jarves.mh.ui.design.SegmentLight.shadow)
                                .background(com.jarves.mh.ui.design.SegmentLight.chip, inner)
                                .border(0.5.dp, com.jarves.mh.ui.design.SegmentLight.hairline, inner)
                            // Dark: a lighter chip that reads against the track and the cards (iOS dark selected segment).
                            else -> Modifier.background(colors.surfaceRaised, inner).background(colors.textPrimary.copy(alpha = 0.22f), inner)
                        },
                    )
                    .clip(inner)
                    .selectable(selected = on, role = Role.RadioButton) { onSelect(key) }
                    .testTag(tag),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    style = style,
                    fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                    color = if (on) (if (light) com.jarves.mh.ui.design.SegmentLight.text else colors.textPrimary) else colors.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.padding(horizontal = Space.s1, vertical = Space.s1),
                )
            }
        }
    }
}

/** The stacked form of [Segments]: one 48 dp radio row per choice in a grouped card, a check on the selected one. */
@Composable
private fun <T> SegmentList(items: List<Triple<T, String, String>>, selected: T, onSelect: (T) -> Unit) {
    val colors = OutlawTheme.colors
    Column(
        Modifier
            .fillMaxWidth()
            .clip(com.jarves.mh.ui.design.ios.ContinuousCornerShape(com.jarves.mh.ui.design.ios.IosMetrics.groupedRadius))
            .background(com.jarves.mh.ui.design.ios.IosColors.groupedCellElevated(colors))
            .selectableGroup(),
    ) {
        items.forEachIndexed { index, (key, label, tag) ->
            val on = key == selected
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .selectable(selected = on, role = Role.RadioButton) { onSelect(key) }
                    .then(if (index < items.lastIndex) Modifier.sheetHairline(com.jarves.mh.ui.design.ios.IosColors.separator(colors), 16.dp) else Modifier)
                    .padding(horizontal = 16.dp, vertical = Space.s2)
                    .testTag(tag),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    label,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                if (on) Icon(OutlawIcons.Check, null, Modifier.padding(start = Space.s2).size(20.dp), tint = colors.accentText)
            }
        }
    }
}

/** The 0.5 dp separator at a row's bottom edge, inset [start] on the leading side (mirrored in RTL), drawn to the end. */
internal fun Modifier.sheetHairline(color: androidx.compose.ui.graphics.Color, start: androidx.compose.ui.unit.Dp): Modifier = drawWithContent {
    drawContent()
    val stroke = 0.5.dp.toPx()
    val y = size.height - stroke / 2f
    val rtl = layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl
    val from = if (rtl) 0f else start.toPx()
    val to = if (rtl) size.width - start.toPx() else size.width
    drawLine(color, androidx.compose.ui.geometry.Offset(from, y), androidx.compose.ui.geometry.Offset(to, y), strokeWidth = stroke)
}

/**
 * The selected mode's description under the segments. DRFIX MUST 12: a long one (« Demander » on Antigravity, 6 lines)
 * shows 2 lines, the rest behind « En savoir plus ». The text itself is unchanged (pinned by AgyModeTruthTest); TalkBack
 * always reads it whole.
 */
@Composable
private fun ModeDescription(body: String) {
    // 2.2 copy cut: one short line under the segments, no fold and no « En savoir plus ».
    // 0.2.2 A3-9 (Guest's audit: « Modifications appliquées · commandes non de… » cut): the sentence wraps instead of
    // being cut — at 150 % text or in a longer language it takes a second line.
    Text(
        body,
        style = MaterialTheme.typography.bodySmall,
        color = OutlawTheme.colors.textSecondary,
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = Space.s2, bottom = Space.s4).testTag("agy_mode_desc"),
    )
}

/**
 * Whether Antigravity's main page shows its « Modèle » row (a list on hand, or one loading): the one rule both the
 * picker (« Moteur » as the top row of a two-row card) and [ModelSheetContent] (« Modèle » as its bottom row) read.
 */
internal fun agyShowsModelRow(familyCount: Int, loading: Boolean): Boolean = familyCount > 0 || loading

/** Where a [SummaryRow] sits in its grouped card: alone, or the top / bottom row of a two-row card (« Moteur » over « Modèle »). */
internal enum class RowGroup { SINGLE, TOP, BOTTOM }

/**
 * v2i: one compact grouped row « title · value (refresh) › » that opens a page of the sheet: « Modèle » here, « Moteur »
 * in the picker. 56 dp tall; the row and the refresh button are separate 48 dp targets; the chevron is always the last
 * thing on the row, so « Moteur » and « Modèle » line their chevrons up.
 */
@Composable
internal fun SummaryRow(
    title: String,
    value: String,
    detail: String?,
    openLabel: String,
    tag: String,
    onOpen: (() -> Unit)?,
    leading: (@Composable () -> Unit)? = null,
    loading: Boolean = false,
    onRefresh: (() -> Unit)? = null,
    detailMono: Boolean = true,
    group: RowGroup = RowGroup.SINGLE,
) {
    val colors = OutlawTheme.colors
    val r = com.jarves.mh.ui.design.ios.IosMetrics.groupedRadius
    val shape = when (group) {
        RowGroup.SINGLE -> com.jarves.mh.ui.design.ios.ContinuousCornerShape(r)
        RowGroup.TOP -> androidx.compose.foundation.shape.RoundedCornerShape(topStart = r, topEnd = r)
        RowGroup.BOTTOM -> androidx.compose.foundation.shape.RoundedCornerShape(bottomStart = r, bottomEnd = r)
    }
    val large = com.jarves.mh.ui.design.isLargeText()
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = if (group == RowGroup.BOTTOM) 0.dp else 4.dp, bottom = if (group == RowGroup.TOP) 0.dp else 4.dp)
            .clip(shape)
            .background(com.jarves.mh.ui.design.ios.IosColors.groupedCellElevated(colors))
            .heightIn(min = 56.dp)
            .then(if (onOpen != null) Modifier.clickable(onClickLabel = openLabel, role = Role.Button, onClick = onOpen) else Modifier)
            // The top row of a two-row card carries the hairline, inset to the text.
            .then(if (group == RowGroup.TOP) Modifier.sheetHairline(com.jarves.mh.ui.design.ios.IosColors.separator(colors), 16.dp) else Modifier)
            .padding(start = 16.dp, end = 12.dp, top = Space.s2, bottom = Space.s2)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (large) {
            // 150 % text: the title on its own line, the value under it with the whole width (no word broken in two).
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary, maxLines = 1)
                Row(verticalAlignment = Alignment.Top) {
                    if (leading != null) {
                        Box(Modifier.padding(top = 2.dp)) { leading() }
                        Spacer(Modifier.width(Space.s2))
                    }
                    SummaryValue(value, detail, detailMono, androidx.compose.ui.text.style.TextAlign.Start)
                }
            }
        } else {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = colors.textSecondary, maxLines = 1)
            Spacer(Modifier.width(Space.s2))
            // The value takes all the room left and may wrap to a second line (long model names) — never cut short.
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                if (leading != null) {
                    leading()
                    Spacer(Modifier.width(Space.s2))
                }
                SummaryValue(value, detail, detailMono, androidx.compose.ui.text.style.TextAlign.End)
            }
        }
        if (onRefresh != null) {
            Box(Modifier.padding(start = Space.s1).size(48.dp), contentAlignment = Alignment.Center) {
                if (loading) {
                    val loadingLabel = stringResource(R.string.chat_models_loading)
                    CircularProgressIndicator(
                        Modifier.size(20.dp).semantics { contentDescription = loadingLabel },
                        strokeWidth = 2.dp,
                        color = colors.textTertiary,
                    )
                } else {
                    IconButton(onClick = onRefresh, modifier = Modifier.size(48.dp).testTag("${tag}_refresh")) {
                        Icon(OutlawIcons.RefreshCw, stringResource(R.string.chat_models_refresh), Modifier.size(20.dp), tint = colors.textTertiary)
                    }
                }
            }
        }
        if (onOpen != null) {
            Icon(OutlawIcons.ChevronRight, null, Modifier.padding(start = Space.s1).size(20.dp), tint = colors.textTertiary)
        }
    }
}

/** A model id with a break opportunity after each hyphen, so « claude-3-7-sonnet-20250219 » never wraps inside « 2025… ». */
internal fun breakableId(id: String): String = id.replace("-", "-\u200B")

/** The value of a [SummaryRow] (semibold, up to 2 lines) and its detail under it (the model id, in mono). */
@Composable
private fun SummaryValue(value: String, detail: String?, detailMono: Boolean, align: androidx.compose.ui.text.style.TextAlign) {
    val colors = OutlawTheme.colors
    Column(horizontalAlignment = if (align == androidx.compose.ui.text.style.TextAlign.End) Alignment.End else Alignment.Start) {
        Text(
            value,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.SemiBold,
            color = colors.textPrimary,
            textAlign = align,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (detail != null && detail != value) {
            Text(
                if (detailMono) breakableId(detail) else detail,
                // Read and matched as written (the zero-width breaks are for layout only).
                modifier = if (detailMono) Modifier.semantics { contentDescription = detail } else Modifier,
                style = if (detailMono) MaterialTheme.typography.labelSmall.copy(fontFamily = com.jarves.mh.ui.design.JetBrainsMono) else MaterialTheme.typography.bodySmall,
                color = if (detailMono) colors.textTertiary else colors.textSecondary,
                textAlign = align,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ModelRow(label: String, detail: String, selected: Boolean, divider: Boolean, onClick: () -> Unit) {
    val colors = OutlawTheme.colors
    // The engine list's language: no fill, a check on the one in use, a hairline inset to the text between rows.
    Row(
        Modifier
            .fillMaxWidth()
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 56.dp)
            .then(if (divider) Modifier.sheetHairline(com.jarves.mh.ui.design.ios.IosColors.separator(colors), 16.dp) else Modifier)
            .padding(horizontal = 16.dp, vertical = Space.s2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                label,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = colors.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (detail.isNotBlank()) {
                // The technical id, as agy names it (PRD 8.4); it may wrap, at a hyphen only.
                Text(
                    breakableId(detail),
                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = com.jarves.mh.ui.design.JetBrainsMono),
                    color = colors.textTertiary,
                    modifier = Modifier.semantics { contentDescription = detail },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Box(Modifier.padding(start = Space.s3).size(24.dp), contentAlignment = Alignment.Center) {
            if (selected) Icon(OutlawIcons.Check, null, Modifier.size(20.dp), tint = colors.accentText)
        }
    }
}

/** Sample shown in an empty verify field: a command, so it is the same in every language. */
private const val VERIFY_EXAMPLE = "npm test"
