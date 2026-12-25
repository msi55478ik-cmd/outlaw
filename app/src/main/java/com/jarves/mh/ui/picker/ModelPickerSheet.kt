package com.jarves.mh.ui.picker

import androidx.activity.compose.BackHandler
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import com.jarves.mh.ui.brand
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.provider.KeyStatus
import com.jarves.mh.ui.design.Radius
import com.jarves.mh.ui.design.Space
import com.jarves.mh.ui.engines.BrandTile
import com.jarves.mh.ui.engines.EngineConnection
import com.jarves.mh.ui.engines.EngineId
import com.jarves.mh.ui.engines.logo
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.sheetHairline
import com.jarves.mh.ui.design.ellipsisIsIntended

/** What the picker can do; every action lands on the real view model / Moteurs flows. */
class PickerActions(
    /** Make this engine the one new chats run on (MainViewModel.selectAgent). */
    val onUseEngine: (EngineId) -> Unit = {},
    /**
     * « Se connecter » / « Installer » / OpenCode: open Moteurs on that engine. S1 SHOULD 4: an installed engine is made
     * the engine in use first, so its sign-in section is open on arrival (no « Utiliser » needed before signing in).
     */
    val onOpenEngine: (EngineId) -> Unit = {},
    /** Claude Code / DeepSeek: save the profile's model (MainViewModel.setProviderModel). */
    val onSelectProviderModel: (String) -> Unit = {},
    /** P2: « Actualiser » — re-read the provider's models from its API (MainViewModel.refreshProviderModels). */
    val onRefreshProviderModels: (() -> Unit)? = null,
)

/** v2i: the pages of « Moteur et modèle ». MAIN is everything on one scroll; ENGINES and MODELS are pushed over it. */
enum class PickerPage { MAIN, ENGINES, MODELS }

/**
 * Lane P: the Codex-style « Moteur et modèle » sheet. v2i (Guest, 25 Oct: « difficile de naviguer »): the 9 engines no
 * longer fill the sheet. It opens at half height, drags to full screen, and shows ONE scroll: the token meter, a compact
 * « Moteur » row (opens the engine list as a page, back arrow, Installer / Se connecter kept there), then the model row,
 * Effort and Mode. Nothing scrolls inside anything; the last row clears the navigation bar.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelPickerSheet(
    state: PickerState,
    actions: PickerActions,
    onDismiss: () -> Unit,
    /** agy's own « Modèle » page (its full list); [close] returns to the main page. */
    antigravityModels: (@Composable (close: () -> Unit) -> Unit)? = null,
    antigravityContent: @Composable (openModels: () -> Unit) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        // 2.0: an iOS grouped sheet — elevated grouped background, white / #25252B cards inside.
        containerColor = com.jarves.mh.ui.design.ios.IosColors.groupedSheetBackground(OutlawTheme.colors),
    ) {
        // v2i: full height, so the sheet rests half open (Material's partial anchor) and drags up to the whole screen.
        ModelPickerContent(state, actions, Modifier.fillMaxHeight(), antigravityModels = antigravityModels, antigravityContent = antigravityContent)
    }
}

@Composable
fun ModelPickerContent(
    state: PickerState,
    actions: PickerActions,
    modifier: Modifier = Modifier,
    initialPage: PickerPage = PickerPage.MAIN,
    antigravityModels: (@Composable (close: () -> Unit) -> Unit)? = null,
    antigravityContent: @Composable (openModels: () -> Unit) -> Unit,
) {
    var page by rememberSaveable { mutableStateOf(initialPage) }
    // System back closes a pushed page before it closes the sheet.
    BackHandler(enabled = page != PickerPage.MAIN) { page = PickerPage.MAIN }
    val close = { page = PickerPage.MAIN }
    // The main page keeps its place: back from « Moteur » or « Modèle » returns to where Mode was.
    val mainScroll = rememberScrollState()
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    // A pushed page slides in from the trailing edge (the leading one in Arabic) and back out, like a navigation push.
    androidx.compose.animation.AnimatedContent(
        targetState = page,
        modifier = modifier.fillMaxWidth(),
        transitionSpec = {
            val forward = targetState != PickerPage.MAIN
            val sign = (if (forward) 1 else -1) * (if (rtl) -1 else 1)
            (androidx.compose.animation.slideInHorizontally { w -> sign * w / 4 } + androidx.compose.animation.fadeIn())
                .togetherWith(androidx.compose.animation.slideOutHorizontally { w -> -sign * w / 4 } + androidx.compose.animation.fadeOut())
        },
        label = "picker_page",
    ) { shown ->
        // v2i: the ONE vertical scroll of the sheet (asserted by PickerOneScrollTest); a pushed page starts at its top.
        val scroll = if (shown == PickerPage.MAIN) mainScroll else rememberScrollState()
        // Read through derivedStateOf: the page recomposes when it starts or stops being scrolled, not on every frame.
        val scrolled by remember(scroll) { androidx.compose.runtime.derivedStateOf { scroll.value > 0 } }
        Column(Modifier.fillMaxWidth()) {
            // A pushed page's header (back arrow, title) stays pinned above its scroll, so « Retour » is always in reach.
            when (shown) {
                PickerPage.MAIN -> Unit
                PickerPage.ENGINES -> PickerPageHeader(stringResource(R.string.picker_engine_row), scrolled = scrolled, onBack = close)
                PickerPage.MODELS -> PickerPageHeader(stringResource(R.string.chat_model_title), scrolled = scrolled, onBack = close)
            }
            Column(
                Modifier
                    .weight(1f, fill = false)
                    .fillMaxWidth()
                    .verticalScroll(scroll)
                    .padding(horizontal = Space.s4, vertical = Space.s2)
                    .testTag("model_picker"),
            ) {
                when (shown) {
                    PickerPage.MAIN -> PickerMain(state, actions, openEngines = { page = PickerPage.ENGINES }, openModels = { page = PickerPage.MODELS }, antigravityContent)
                    PickerPage.ENGINES -> PickerGroup {
                        state.engines.forEachIndexed { i, engine ->
                            EngineLine(engine, actions, onUsed = close, divider = i < state.engines.lastIndex)
                        }
                    }
                    PickerPage.MODELS -> when (val body = state.body) {
                        is PickerBody.Antigravity -> antigravityModels?.invoke(close)
                        is PickerBody.Provider -> ProviderModels(body, actions, close)
                        // The engine in use has no model list here (Outlaw, managed engines): back to the main page.
                        else -> LaunchedEffect(Unit) { close() }
                    }
                }
                // Clears the navigation bar (0 when the sheet already took the inset), then a little air under the last row.
                Spacer(Modifier.navigationBarsPadding())
                Spacer(Modifier.size(Space.s4))
            }
        }
    }
}

@Composable
private fun PickerMain(
    state: PickerState,
    actions: PickerActions,
    openEngines: () -> Unit,
    openModels: () -> Unit,
    antigravityContent: @Composable (openModels: () -> Unit) -> Unit,
) {
    val colors = OutlawTheme.colors
    // 2.0: the iOS sheet title (Headline, centred) over inset-grouped cards.
    Text(
        stringResource(R.string.picker_title),
        style = com.jarves.mh.ui.design.ios.IosType.headline,
        color = colors.textPrimary,
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        modifier = Modifier.fillMaxWidth().semantics { heading() },
    )
    // 2.0: the live session's context ring, tok/s and tokens in/out, centred under the title while a turn reports them
    // (only the running turn's: a finished session's numbers may be another chat's; nothing drawn without a report).
    val telemetry by com.jarves.mh.v2arch.coordinator.TelemetryHub.current.collectAsState()
    telemetry?.takeIf { it.running && com.jarves.mh.v2arch.telemetry.TelemetryPill.of(it).visible }?.let { snap ->
        Spacer(Modifier.size(Space.s2))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { com.jarves.mh.ui.v2arch.TelemetryGauge(snap, showTokens = true) }
    }
    Spacer(Modifier.size(Space.s3))
    // « Moteur » and « Modèle » are one card of two rows when the engine has a model row (Antigravity, Claude Code…).
    val body = state.body
    val withModelRow = when (body) {
        is PickerBody.Antigravity -> com.jarves.mh.ui.agyShowsModelRow(body.families, body.loading)
        is PickerBody.Provider -> true
        else -> false
    }
    com.jarves.mh.ui.SummaryRow(
        title = stringResource(R.string.picker_engine_row),
        value = state.active.brand,
        // A sign-in the engine in use still needs is said on the row itself (« À connecter », « Compte refusé »…).
        detail = state.engines.firstOrNull { it.active }?.let { connectionProblemRes(it) }?.let { stringResource(it) },
        detailMono = false,
        openLabel = stringResource(R.string.picker_engine_change),
        tag = "picker_engine_row",
        onOpen = openEngines,
        leading = { BrandTile(state.active.logo(), 26.dp) },
        group = if (withModelRow) com.jarves.mh.ui.RowGroup.TOP else com.jarves.mh.ui.RowGroup.SINGLE,
    )
    when (body) {
        is PickerBody.Antigravity -> antigravityContent(openModels)
        is PickerBody.Provider -> {
            val current = body.models.firstOrNull { it.id == body.selected }
            com.jarves.mh.ui.SummaryRow(
                title = stringResource(R.string.chat_model_title),
                value = when {
                    current != null -> current.label
                    body.loading -> stringResource(R.string.picker_provider_loading)
                    else -> body.selected.ifBlank { stringResource(R.string.chat_model_default) }
                },
                detail = current?.id,
                openLabel = stringResource(R.string.picker_model_change),
                tag = "picker_model_row",
                onOpen = openModels,
                loading = body.loading,
                onRefresh = actions.onRefreshProviderModels,
                group = com.jarves.mh.ui.RowGroup.BOTTOM,
            )
            when {
                body.error != null -> PickerNote(body.error, error = true)
                !body.loading && body.models.isEmpty() -> PickerNote(stringResource(R.string.picker_provider_empty))
            }
        }
        is PickerBody.Outlaw -> {
            // Critic SHOULD-4: no helper sentence and no empty « Modèle » header; « Niveau » shows the model taken.
            // F8: « Éco / Normal / Max » and the model it really takes — the only model control here (root decision 3a:
            // F4's « Modèle » row repeated the same model). The shared Gemini key counts only while it exists.
            OutlawTierSection(body.keys, sharedGemini = body.sharedGemini)
            if (body.keys.isNotEmpty()) {
                // The keys under their own header; a problem reads in warning / danger colour, not like « Fonctionne ».
                PickerSection(stringResource(R.string.provider_api_keys))
                PickerGroup { body.keys.forEachIndexed { i, key ->
                    val (status, tone) = when (key.status) {
                        KeyStatus.OK -> R.string.picker_key_ok to null
                        KeyStatus.NO_QUOTA -> R.string.picker_key_no_quota to colors.warning
                        KeyStatus.UNREACHABLE -> R.string.picker_key_unreachable to colors.danger
                        else -> R.string.picker_key_unchecked to null
                    }
                    ChoiceLine(
                        title = stringResource(R.string.picker_key_line, key.label.ifBlank { key.provider.name }, key.hint),
                        detail = stringResource(status),
                        detailColor = tone,
                        selected = false,
                        tag = "picker_key_${key.alias}",
                        onClick = null,
                        divider = i < body.keys.lastIndex,
                    )
                } }
            }
            // Always a way to the keys: add the first one, or manage them.
            com.jarves.mh.ui.SheetActionRow(
                if (body.keys.isEmpty()) com.jarves.mh.ui.design.OutlawIcons.Plus else com.jarves.mh.ui.design.OutlawIcons.Shield,
                stringResource(if (body.keys.isEmpty()) R.string.picker_outlaw_add_key else R.string.picker_outlaw_manage_keys),
                "picker_outlaw_keys",
            ) { actions.onOpenEngine(EngineId.OUTLAW) }
        }
        is PickerBody.Managed -> PickerNote(stringResource(R.string.picker_managed, body.engine.brand))
    }
}

/** Claude Code / DeepSeek: the provider's models (its live list when read), a tap saves it and returns. */
@Composable
private fun ProviderModels(body: PickerBody.Provider, actions: PickerActions, close: () -> Unit) {
    val colors = OutlawTheme.colors
    // Loading with a list on screen: a thin bar, the list stays usable (the same as the Antigravity page).
    if (body.loading && body.models.isNotEmpty()) {
        androidx.compose.material3.LinearProgressIndicator(
            Modifier.fillMaxWidth().padding(bottom = Space.s1).heightIn(max = 2.dp),
            color = colors.accent,
            trackColor = colors.border,
        )
    }
    when {
        body.loading && body.models.isEmpty() -> com.jarves.mh.ui.design.SkeletonRows(count = 4)
        body.error != null -> PickerNote(body.error, error = true)
        body.models.isEmpty() -> PickerNote(stringResource(R.string.picker_provider_empty))
        body.discovered -> PickerNote(stringResource(R.string.picker_provider_discovered))
    }
    if (body.models.isNotEmpty()) PickerGroup {
        body.models.forEachIndexed { i, model ->
            ChoiceLine(
                title = model.label,
                detail = model.id.takeIf { it != model.label },
                detailIsId = true,
                selected = model.id == body.selected,
                tag = "picker_model_${model.id}",
                onClick = { actions.onSelectProviderModel(model.id); close() },
                divider = i < body.models.lastIndex,
            )
        }
    }
    actions.onRefreshProviderModels?.let { refresh ->
        com.jarves.mh.ui.SheetActionRow(
            com.jarves.mh.ui.design.OutlawIcons.RefreshCw,
            stringResource(R.string.chat_models_refresh),
            "picker_provider_refresh",
            enabled = !body.loading,
            onClick = refresh,
        )
    }
}

/** A pushed page's header, pinned above the scroll: back arrow (48 dp, « Retour »), the page title centred; a hairline under it once the page scrolls. */
@Composable
private fun PickerPageHeader(title: String, scrolled: Boolean, onBack: () -> Unit) {
    val colors = OutlawTheme.colors
    Box(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .then(if (scrolled) Modifier.sheetHairline(com.jarves.mh.ui.design.ios.IosColors.separator(colors), 0.dp) else Modifier)
            .padding(horizontal = Space.s1),
    ) {
        IconButton(onClick = onBack, modifier = Modifier.align(Alignment.CenterStart).size(48.dp).testTag("picker_back")) {
            Icon(com.jarves.mh.ui.design.OutlawIcons.ChevronLeft, stringResource(R.string.action_back), tint = colors.textPrimary)
        }
        Text(
            title,
            style = com.jarves.mh.ui.design.ios.IosType.headline,
            color = colors.textPrimary,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.align(Alignment.Center).padding(horizontal = 56.dp).semantics { heading() },
        )
    }
}

/** The engine in use's connection problem, if any, for the compact « Moteur » row. */
private fun connectionProblemRes(engine: PickerEngine): Int? = when (engine.connection) {
    EngineConnection.ACCOUNT_BLOCKED -> R.string.picker_state_blocked
    EngineConnection.KEY_REFUSED -> R.string.picker_state_key_refused
    EngineConnection.TO_CONNECT -> R.string.picker_state_to_connect
    else -> null
}

@Composable
private fun EngineLine(engine: PickerEngine, actions: PickerActions, onUsed: () -> Unit = {}, divider: Boolean = false) {
    val colors = OutlawTheme.colors
    val state = when {
        engine.active -> connectionProblemRes(engine) ?: R.string.picker_state_in_use
        engine.action == PickerAction.INSTALL -> R.string.picker_state_not_installed
        engine.action == PickerAction.MANAGE -> R.string.picker_state_own_tab
        engine.connection == EngineConnection.ACCOUNT_BLOCKED -> R.string.picker_state_blocked
        engine.connection == EngineConnection.KEY_REFUSED -> R.string.picker_state_key_refused
        engine.connection == EngineConnection.TO_CONNECT -> R.string.picker_state_to_connect
        else -> R.string.picker_state_connected
    }
    val rowClick: (() -> Unit)? = when {
        engine.active -> null
        engine.action == PickerAction.USE -> ({ actions.onUseEngine(engine.id); onUsed() })
        else -> null
    }
    // 150 % text: the action button goes under the name, so the name and its state keep the row's width.
    val stackAction = com.jarves.mh.ui.design.isLargeText()
    Row(
        Modifier
            .fillMaxWidth()
            // Every engine row the same height, with or without its action pill.
            .heightIn(min = 64.dp)
            .then(if (rowClick != null) Modifier.clickable(role = Role.RadioButton, onClick = rowClick) else Modifier)
            .semantics { selected = engine.active }
            // The hairline at the row's bottom edge, from the text column (16 + 26 tile + 12) to the trailing edge.
            .then(if (divider) Modifier.sheetHairline(com.jarves.mh.ui.design.ios.IosColors.separator(colors), 54.dp) else Modifier)
            .padding(horizontal = 16.dp, vertical = Space.s2)
            .testTag("picker_engine_${engine.id.name}"),
        verticalAlignment = if (stackAction) Alignment.Top else Alignment.CenterVertically,
    ) {
        // At 150 % the tile sits on the name's first line, not floating between the name and the button.
        Box(Modifier.padding(top = if (stackAction) 2.dp else 0.dp)) { BrandTile(engine.id.logo(), 26.dp) }
        Spacer(Modifier.width(12.dp))
        val action: (@Composable () -> Unit)? = when {
            // The engine in use that still needs a sign-in offers it here (the « Moteur » row says « À connecter »).
            engine.active && engine.action == PickerAction.CONNECT -> ({ PickerButton(R.string.picker_connect, "picker_connect_${engine.id.name}") { actions.onOpenEngine(engine.id) } })
            engine.active -> null
            engine.action == PickerAction.CONNECT -> ({ PickerButton(R.string.picker_connect, "picker_connect_${engine.id.name}") { actions.onOpenEngine(engine.id) } })
            engine.action == PickerAction.INSTALL -> ({ PickerButton(R.string.picker_install, "picker_install_${engine.id.name}") { actions.onOpenEngine(engine.id) } })
            engine.action == PickerAction.MANAGE -> ({ PickerButton(R.string.picker_manage, "picker_manage_${engine.id.name}") { actions.onOpenEngine(engine.id) } })
            else -> null
        }
        Column(Modifier.weight(1f)) {
            Text(
                engine.id.brand,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (engine.active) FontWeight.SemiBold else FontWeight.Normal,
                color = colors.textPrimary,
                maxLines = if (stackAction) 2 else 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(stringResource(state), style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            if (stackAction && action != null) {
                Spacer(Modifier.size(Space.s1))
                action()
            }
        }
        if (!stackAction && action != null) {
            Spacer(Modifier.width(Space.s2))
            action()
        }
        if (engine.active && action == null) Icon(com.jarves.mh.ui.design.OutlawIcons.Check, null, tint = colors.accentText, modifier = Modifier.size(20.dp))
    }
}

/** A row's action (Installer, Se connecter, Gérer): a 32 dp capsule, label centred, inside a 48 dp touch target. */
@Composable
private fun PickerButton(label: Int, tag: String, onClick: () -> Unit) {
    val colors = OutlawTheme.colors
    Box(
        Modifier
            .heightIn(min = 48.dp)
            .clip(Radius.shapeL)
            .clickable(role = Role.Button, onClick = onClick)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .heightIn(min = 32.dp)
                .clip(Radius.shapeL)
                .background(colors.textPrimary.copy(alpha = 0.08f))
                .padding(horizontal = Space.s3, vertical = Space.s2),
            contentAlignment = Alignment.Center,
        ) {
            Text(stringResource(label), style = MaterialTheme.typography.labelLarge, color = colors.textPrimary, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
}

@Composable
internal fun ChoiceLine(
    title: String,
    detail: String?,
    selected: Boolean,
    tag: String,
    onClick: (() -> Unit)?,
    divider: Boolean = false,
    detailIsId: Boolean = false,
    detailColor: androidx.compose.ui.graphics.Color? = null,
) {
    val colors = OutlawTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            // A row you cannot pick (an Outlaw key) is not announced as « not selected ».
            .then(if (onClick != null) Modifier.clickable(role = Role.RadioButton, onClick = onClick).semantics { this.selected = selected } else Modifier)
            .then(if (divider) Modifier.sheetHairline(com.jarves.mh.ui.design.ios.IosColors.separator(colors), 16.dp) else Modifier)
            .padding(horizontal = 16.dp, vertical = Space.s2)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary)
            if (detail != null) {
                Text(
                    // A model id wraps at a hyphen only (zero-width breaks, silent for TalkBack).
                    if (detailIsId) com.jarves.mh.ui.breakableId(detail) else detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = detailColor ?: colors.textSecondary,
                    modifier = if (detailIsId) Modifier.semantics { contentDescription = detail } else Modifier,
                )
            }
        }
        if (selected) {
            Spacer(Modifier.width(Space.s2))
            Icon(com.jarves.mh.ui.design.OutlawIcons.Check, null, tint = colors.accentText, modifier = Modifier.size(20.dp))
        }
    }
}

/** 2.0: one inset-grouped card of the picker (continuous corners, elevated cell colour, rows separated by hairlines). */
@Composable
internal fun PickerGroup(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clip(com.jarves.mh.ui.design.ios.ContinuousCornerShape(com.jarves.mh.ui.design.ios.IosMetrics.groupedRadius))
            .background(com.jarves.mh.ui.design.ios.IosColors.groupedCellElevated(OutlawTheme.colors)),
        content = content,
    )
}

@Composable
internal fun PickerSection(text: String) {
    Text(
        text,
        style = com.jarves.mh.ui.design.ios.IosType.footnote,
        color = OutlawTheme.colors.textSecondary,
        modifier = Modifier.padding(start = 16.dp, top = Space.s2, bottom = 6.dp).semantics { heading() },
    )
}

@Composable
private fun PickerNote(text: String, error: Boolean = false) {
    Text(
        if (error) com.jarves.mh.ui.displayError(text) else text,
        style = MaterialTheme.typography.bodySmall,
        color = if (error) OutlawTheme.colors.danger else OutlawTheme.colors.textSecondary,
        maxLines = if (error) com.jarves.mh.ui.ERROR_MAX_LINES else Int.MAX_VALUE,
        overflow = TextOverflow.Ellipsis,
        // On the cards' 16 dp text edge, like the section headers.
        modifier = Modifier.padding(horizontal = 16.dp, vertical = Space.s2).then(if (error) Modifier.ellipsisIsIntended() else Modifier),
    )
}
