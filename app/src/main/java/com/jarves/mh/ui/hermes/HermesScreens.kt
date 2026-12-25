package com.jarves.mh.ui.hermes

import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.geometry.Offset
import androidx.compose.runtime.mutableIntStateOf
import kotlin.math.roundToInt
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarves.mh.R
import com.jarves.mh.outlaw.hermes.AgentSkills
import com.jarves.mh.outlaw.hermes.HermesKit
import com.jarves.mh.outlaw.hermes.MemoryTarget
import com.jarves.mh.outlaw.hermes.SkillEdits
import com.jarves.mh.outlaw.hermes.SkillCurator
import com.jarves.mh.ui.design.BadgeTone
import com.jarves.mh.ui.design.ButtonKind
import com.jarves.mh.ui.design.OutlawBadge
import com.jarves.mh.ui.design.OutlawButton
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.OutlawTextField
import com.jarves.mh.ui.glass.GlassKind
import com.jarves.mh.ui.glass.GlassSectionTitle
import com.jarves.mh.ui.glass.GlassSurface
import com.jarves.mh.ui.glass.GlassTopBar
import com.jarves.mh.ui.motion.OutlawSprings
import com.jarves.mh.ui.motion.outlawSpring
import com.jarves.mh.ui.theme.OutlawTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/*
 * HM1b: « Mémoire et skills » (Hermes features, lot 1) on the Outlaw design system: Apple-style large title that
 * collapses into the glass top bar on scroll, Réglages-style grouped lists, glass sheets for editing and for the
 * curator's confirmation. Stateless [HermesScreen] (goldens) + stateful [HermesRoute] (the app).
 * Safety: the curator only PROPOSES; a proposal is applied only from the confirmation sheet's explicit tap.
 */

@Immutable
data class HermesMemoryUi(val target: MemoryTarget, val text: String, val entries: Int, val used: Int, val limit: Int)

@Immutable
data class HermesSkillUi(val slug: String, val description: String, val agentMade: Boolean, val uses: Int)

@Immutable
data class HermesProposalUi(val proposal: SkillCurator.Proposal, val reason: String, val removedText: String, @androidx.annotation.StringRes val previewError: Int? = null)

@Immutable
data class HermesUiState(
    val memory: List<HermesMemoryUi>,
    val skills: List<HermesSkillUi>,
    val proposals: List<HermesProposalUi>? = null,
)

/**
 * B-M4: saves the memory EDIT sheet (target, typed draft, error) across rotation and process death. A curator
 * confirmation is not saved: it is rebuilt from the proposals, so it simply closes.
 */
private const val SKILL_SHEET_KEY = "f4-skill"

internal val HermesSheetSaver: Saver<HermesSheet?, Any> = Saver(
    save = { s ->
        when (s) {
            is HermesSheet.Edit -> arrayListOf(s.target.name, s.draft, s.error.orEmpty())
            is HermesSheet.Skill -> arrayListOf(SKILL_SHEET_KEY, s.slug, s.draft, s.confirmDelete.toString())
            else -> null
        }
    },
    restore = { v ->
        (v as? List<*>)?.let { l ->
            if (l.getOrNull(0) == SKILL_SHEET_KEY) {
                return@let HermesSheet.Skill(l.getOrNull(1) as? String ?: return@let null, l.getOrNull(2) as? String ?: "", confirmDelete = l.getOrNull(3) == "true")
            }
            val target = MemoryTarget.entries.firstOrNull { it.name == l.getOrNull(0) } ?: return@let null
            HermesSheet.Edit(target, l.getOrNull(1) as? String ?: "", (l.getOrNull(2) as? String)?.takeIf { it.isNotEmpty() })
        }
    },
)

sealed interface HermesSheet {
    data class Edit(val target: MemoryTarget, val draft: String, val error: String? = null) : HermesSheet

    /** F4 (audit B #43): one skill opened from its row: read, edit, delete ([confirmDelete] = the delete question). */
    data class Skill(val slug: String, val draft: String, @androidx.annotation.StringRes val error: Int? = null, val confirmDelete: Boolean = false) : HermesSheet
    data class Confirm(val item: HermesProposalUi, val applyFailed: Boolean = false) : HermesSheet
}

@Composable
private fun memoryTitle(t: MemoryTarget): String =
    stringResource(if (t == MemoryTarget.MEMORY) R.string.hm_mem_agent else R.string.hm_mem_user)

@Composable
private fun proposalTitle(p: SkillCurator.Proposal): String = when (p) {
    is SkillCurator.Proposal.Prune -> stringResource(R.string.hm_prune, p.skill)
    is SkillCurator.Proposal.Merge -> stringResource(R.string.hm_merge, p.skill, p.into)
}

@Composable
fun HermesScreen(
    state: HermesUiState,
    modifier: Modifier = Modifier,
    sheet: HermesSheet? = null,
    onBack: (() -> Unit)? = null,
    onEditMemory: (MemoryTarget) -> Unit = {},
    onDraft: (String) -> Unit = {},
    onSave: () -> Unit = {},
    onCurate: () -> Unit = {},
    onPickProposal: (HermesProposalUi) -> Unit = {},
    onConfirm: () -> Unit = {},
    onDismissSheet: () -> Unit = {},
    /** F4: the global store (no project open): its own title, so the person knows these hold in every chat. */
    global: Boolean = false,
    /** F4 (audit B #43): a skill row opens that skill; [onDeleteSkill] asks, then (in the question) deletes. */
    onOpenSkill: (String) -> Unit = {},
    onDeleteSkill: () -> Unit = {},
    /** Critic F4 S6: inside a project, a row to the global memory and skills the agent also reads (null = none). */
    onOpenGlobal: (() -> Unit)? = null,
) {
    val c = OutlawTheme.colors
    val list = rememberLazyListState()
    val collapsed by remember { derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 48 } }
    val smallTitle by animateFloatAsState(if (collapsed) 1f else 0f, outlawSpring(OutlawSprings.collapse), label = "hm-title")
    val title = stringResource(if (global) R.string.hm_title_global else R.string.hm_title)
    // HM1c: where the open sheet starts (px from this screen's top), -1 = no sheet. The content behind is laid out only
    // above it: what the sheet covers is not drawn through its glass (no ghost text on unblurred B_BLUR sheets) and is
    // not a visible node any more (the legibility gate reads the unmerged tree, which keeps cleared children).
    // B-M4: system back closes the open sheet (like its « Annuler »: an edit draft is dropped), not the whole screen.
    BackHandler(enabled = sheet != null) { onDismissSheet() }
    var sheetTop by remember { mutableIntStateOf(-1) }
    val host = remember { arrayOfNulls<LayoutCoordinates>(1) }
    LaunchedEffect(sheet == null) { if (sheet == null) sheetTop = -1 }
    Box(modifier.fillMaxSize().background(HermesColors.groupedBackground(c.isDark)).testTag("hm_screen").onGloballyPositioned { host[0] = it }) {
        // A sheet is modal: the content behind it leaves the accessibility tree (and the legibility gate) while it is open.
        val behind = if (sheet != null) Modifier.clearAndSetSemantics {} else Modifier
        LazyColumn(state = list, modifier = Modifier.clipToBounds().layout { m, k ->
            // Outermost, so the reported height is not coerced back to the full size by fillMaxSize's fixed constraints.
            val p = m.measure(k)
            val cut = sheetTop
            val h = if (sheet != null && cut >= 0) cut.coerceIn(0, p.height) else p.height
            layout(p.width, h) { p.place(0, 0) }
        }.fillMaxSize().then(behind), contentPadding = PaddingValues(top = 52.dp, bottom = 32.dp)) {
            item(key = "large") {
                Text(
                    title,
                    style = OutlawTheme.type.display.copy(fontSize = 32.sp, lineHeight = 38.sp),
                    color = c.textPrimary,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 12.dp)
                        .graphicsLayer { alpha = 1f - smallTitle }.semantics { heading() },
                )
            }
            if (onOpenGlobal != null && !global) item(key = "global") {
                // No heading of its own (it would repeat the row's words); the chevron says it opens a page.
                Group(null, null) {
                    Box(Modifier.testTag(HERMES_GLOBAL_ROW_TAG)) { ActionRow(stringResource(R.string.hm_title_global), onOpenGlobal, chevron = true) }
                }
            }
            item(key = "mem") {
                Group(stringResource(R.string.hm_mem_section), null) {
                    state.memory.forEachIndexed { i, m ->
                        if (i > 0) Divider()
                        MemoryRow(m, onClick = { onEditMemory(m.target) })
                    }
                }
            }
            item(key = "skills") {
                Group(stringResource(R.string.hm_skills_section), null) {
                    if (state.skills.isEmpty()) {
                        Text(stringResource(R.string.hm_skills_empty), style = OutlawTheme.type.bodyMedium, color = c.textSecondary,
                            modifier = Modifier.padding(16.dp))
                    }
                    state.skills.forEachIndexed { i, s ->
                        if (i > 0) Divider()
                        SkillRow(s, onClick = { onOpenSkill(s.slug) })
                    }
                }
            }
            item(key = "curator") {
                Group(stringResource(R.string.hm_curator_section), null) {
                    ActionRow(stringResource(R.string.hm_curator_run), onCurate)
                    val props = state.proposals
                    if (props != null) {
                        Divider()
                        if (props.isEmpty()) {
                            Text(stringResource(R.string.hm_curator_none), style = OutlawTheme.type.bodyMedium, color = c.textSecondary,
                                modifier = Modifier.padding(16.dp))
                        }
                        props.forEachIndexed { i, p ->
                            if (i > 0) Divider()
                            TwoLineRow(proposalTitle(p.proposal), proposalReason(p), chevron = true, danger = true, onClick = { onPickProposal(p) })
                        }
                    }
                }
            }
        }
        GlassTopBar(scrolledUnder = collapsed, modifier = Modifier.align(Alignment.TopCenter).then(behind)) {
            Box(Modifier.fillMaxWidth().height(52.dp)) {
                if (onBack != null) {
                    Row(
                        Modifier.align(Alignment.CenterStart).heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onBack).padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(OutlawIcons.ChevronRight, contentDescription = stringResource(R.string.hm_back), tint = c.textPrimary,
                            modifier = Modifier.size(22.dp).graphicsLayer { rotationZ = 180f })
                    }
                }
                if (smallTitle > 0.01f) {
                    Text(title, style = OutlawTheme.type.titleCapsule, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.align(Alignment.Center).graphicsLayer { alpha = smallTitle })
                }
            }
        }
        HermesSheetHost(sheet, state, onDraft, onSave, onConfirm, onDismissSheet, onDeleteSkill) { coords ->
            val h = host[0]?.takeIf { it.isAttached }
            sheetTop = (h?.localPositionOf(coords, Offset.Zero)?.y ?: coords.positionInRoot().y).roundToInt()
        }
    }
}

@Composable
private fun Group(title: String?, footer: String?, content: @Composable () -> Unit) {
    val c = OutlawTheme.colors
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        if (title != null) GlassSectionTitle(title, Modifier.padding(start = 4.dp))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(HermesColors.groupedCell(c.isDark))) { content() }
        if (footer != null) {
            Text(footer, style = OutlawTheme.type.bodySmall, color = c.textSecondary, modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 6.dp))
        }
    }
}

@Composable
private fun Divider() {
    Box(Modifier.padding(start = 16.dp).fillMaxWidth().height(1.dp).background(OutlawTheme.colors.border))
}

@Composable
private fun MemoryRow(m: HermesMemoryUi, onClick: () -> Unit) {
    val c = OutlawTheme.colors
    val frac = if (m.limit <= 0) 0f else (m.used.toFloat() / m.limit).coerceIn(0f, 1f)
    val shown by animateFloatAsState(frac, outlawSpring(OutlawSprings.width), label = "hm-bar")
    val near = frac >= 0.9f
    Column(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag("hm_mem_${m.target.name.lowercase()}"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(memoryTitle(m.target), style = OutlawTheme.type.titleSmall, color = c.textPrimary)
                Text(m.target.fileName + com.jarves.mh.ui.design.joinSeparator() + stringResource(R.string.hm_entries, m.entries), style = OutlawTheme.type.bodySmall, color = c.textSecondary)
            }
            Text(stringResource(R.string.hm_usage, m.used, m.limit), style = OutlawTheme.type.labelMedium, color = if (near) c.warning else c.textSecondary)
            Spacer(Modifier.width(6.dp))
            Icon(OutlawIcons.ChevronRight, contentDescription = null, tint = c.textTertiary, modifier = Modifier.size(18.dp))
        }
        Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(c.border)) {
            Box(Modifier.fillMaxWidth(shown).height(6.dp).clip(RoundedCornerShape(3.dp)).background(if (near) c.warning else c.accent))
        }
    }
}

@Composable
private fun SkillRow(s: HermesSkillUi, onClick: () -> Unit) {
    val c = OutlawTheme.colors
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)
        .testTag("hm_skill_${s.slug}").padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(s.slug, style = OutlawTheme.type.titleSmall, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (s.description.isNotBlank()) {
                Text(s.description, style = OutlawTheme.type.bodySmall, color = c.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (s.agentMade) OutlawBadge(stringResource(R.string.hm_badge_agent), tone = BadgeTone.Neutral)
            Text(androidx.compose.ui.res.pluralStringResource(R.plurals.hm_uses, s.uses, s.uses), style = OutlawTheme.type.labelMedium, color = c.textSecondary)
        }
    }
}

@Composable
private fun ActionRow(label: String, onClick: () -> Unit, chevron: Boolean = false) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = OutlawTheme.type.titleSmall, color = OutlawTheme.colors.textPrimary, modifier = Modifier.weight(1f))
        // Critic F4 R3 N-3: a row that opens a page shows it.
        if (chevron) Icon(OutlawIcons.ChevronRight, contentDescription = null, tint = OutlawTheme.colors.textTertiary, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun TwoLineRow(title: String, subtitle: String, chevron: Boolean, danger: Boolean, onClick: () -> Unit) {
    val c = OutlawTheme.colors
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = OutlawTheme.type.titleSmall, color = if (danger) c.danger else c.textPrimary)
            Text(subtitle, style = OutlawTheme.type.bodySmall, color = c.textSecondary)
        }
        if (chevron) Icon(OutlawIcons.ChevronRight, contentDescription = null, tint = c.textTertiary, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun HermesSheetHost(
    sheet: HermesSheet?,
    state: HermesUiState,
    onDraft: (String) -> Unit,
    onSave: () -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    onDeleteSkill: () -> Unit = {},
    onSheetPlaced: (LayoutCoordinates) -> Unit = {},
) {
    val c = OutlawTheme.colors
    AnimatedVisibility(sheet != null, enter = fadeIn(outlawSpring(OutlawSprings.sheet)), exit = fadeOut(outlawSpring(OutlawSprings.dismiss))) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.32f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss))
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        AnimatedVisibility(
            sheet != null,
            enter = slideInVertically(outlawSpring(OutlawSprings.sheet)) { it },
            exit = slideOutVertically(outlawSpring(OutlawSprings.dismiss)) { it },
        ) {
            val s = sheet ?: return@AnimatedVisibility
            GlassSurface(kind = GlassKind.SHEET, modifier = Modifier.fillMaxWidth().testTag("hm_sheet").onGloballyPositioned(onSheetPlaced), shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)) {
                // B-M4 (whole-app audit): under enableEdgeToEdge() the window no longer resizes for the keyboard, so the
                // sheet pads itself above the navigation bar and the keyboard (the background still runs under both).
                Column(Modifier.clip(RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)).background(HermesColors.groupedSheetBackground(c.isDark))
                    .navigationBarsPadding().imePadding()
                    // Design critic r1 S3: a tall sheet (landscape, big font) scrolls instead of pushing its buttons under the keyboard.
                    .verticalScroll(rememberScrollState())
                    .then(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 20.dp)), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.padding(top = 8.dp).align(Alignment.CenterHorizontally).size(width = 36.dp, height = 5.dp).clip(RoundedCornerShape(3.dp)).background(c.borderStrong))
                    when (s) {
                        is HermesSheet.Edit -> {
                            val limit = state.memory.firstOrNull { it.target == s.target }?.limit ?: s.target.limit
                            Text(stringResource(R.string.hm_edit_title, memoryTitle(s.target)), style = OutlawTheme.type.titleLarge, color = c.textPrimary,
                                modifier = Modifier.semantics { heading() })
                            OutlawTextField(
                                value = s.draft,
                                onValueChange = onDraft,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp, max = 280.dp),
                                singleLine = false,
                                supportingText = s.error ?: (stringResource(R.string.hm_usage, s.draft.length, limit) + com.jarves.mh.ui.design.joinSeparator() + stringResource(R.string.hm_edit_hint)),
                                isError = s.error != null || s.draft.length > limit,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                OutlawButton(stringResource(R.string.hm_cancel), onDismiss, Modifier.weight(1f), kind = ButtonKind.Secondary)
                                OutlawButton(stringResource(R.string.hm_save), onSave, Modifier.weight(1f), enabled = s.draft.length <= limit)
                            }
                        }
                        is HermesSheet.Skill -> if (s.confirmDelete) {
                            Text(stringResource(R.string.f4_hm_skill_delete_title, s.slug), style = OutlawTheme.type.titleLarge, color = c.textPrimary,
                                modifier = Modifier.semantics { heading() })
                            Text(stringResource(R.string.f4_hm_skill_delete_body), style = OutlawTheme.type.bodyMedium, color = c.textSecondary)
                            s.error?.let { Text(stringResource(it), style = OutlawTheme.type.bodySmall, color = c.danger, modifier = Modifier.testTag("hm_skill_error")) }
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                OutlawButton(stringResource(R.string.hm_cancel), onDismiss, Modifier.weight(1f), kind = ButtonKind.Secondary)
                                OutlawButton(stringResource(R.string.f4_hm_skill_delete), onConfirm, Modifier.weight(1f).testTag("hm_skill_delete_yes"), kind = ButtonKind.Danger)
                            }
                        } else {
                            Text(s.slug, style = OutlawTheme.type.titleLarge, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.semantics { heading() })
                            OutlawTextField(
                                value = s.draft,
                                onValueChange = onDraft,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp, max = 320.dp).testTag("hm_skill_text"),
                                singleLine = false,
                                mono = true,
                                supportingText = s.error?.let { e ->
                                    if (e == R.string.f4_hm_skill_too_long) stringResource(e, AgentSkills.MAX_CHARS) else stringResource(e)
                                },
                                isError = s.error != null || s.draft.length > AgentSkills.MAX_CHARS,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                OutlawButton(stringResource(R.string.f4_hm_skill_delete), onDeleteSkill, Modifier.weight(1f).testTag("hm_skill_delete"), kind = ButtonKind.Secondary)
                                OutlawButton(stringResource(R.string.hm_save), onSave, Modifier.weight(1f).testTag("hm_skill_save"),
                                    enabled = s.draft.length <= AgentSkills.MAX_CHARS)
                            }
                        }
                        is HermesSheet.Confirm -> {
                            Text(stringResource(R.string.hm_confirm_title), style = OutlawTheme.type.titleLarge, color = c.textPrimary,
                                modifier = Modifier.semantics { heading() })
                            Text(proposalTitle(s.item.proposal) + " — " + proposalReason(s.item), style = OutlawTheme.type.bodyMedium, color = c.textPrimary)
                            Text(stringResource(R.string.hm_confirm_body, "${AgentSkills.DIR}/${s.item.proposal.skill}/SKILL.md"), style = OutlawTheme.type.bodySmall, color = c.textSecondary)
                            Box(Modifier.fillMaxWidth().heightIn(max = 200.dp).clip(RoundedCornerShape(10.dp)).background(HermesColors.groupedCellElevated(c.isDark))
                                .verticalScroll(rememberScrollState()).padding(10.dp)) {
                                Text(s.item.removedText.lines().take(40).joinToString("\n") { "- $it" }, style = OutlawTheme.type.codeSmall, color = c.danger)
                            }
                            (s.item.previewError?.let { stringResource(R.string.hm_preview_failed, stringResource(it)) } ?: if (s.applyFailed) stringResource(R.string.hm_apply_failed) else null)?.let { msg ->
                                Text(msg, style = OutlawTheme.type.bodySmall, color = c.danger, modifier = Modifier.testTag("hm_confirm_error"))
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                OutlawButton(stringResource(R.string.hm_cancel), onDismiss, Modifier.weight(1f), kind = ButtonKind.Secondary)
                                OutlawButton(stringResource(R.string.hm_confirm), onConfirm, Modifier.weight(1f).testTag("hm_confirm"), kind = ButtonKind.Danger, enabled = s.item.previewError == null)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Reads the kit into UI state (IO). */
fun loadHermesUi(kit: HermesKit, projectId: String, workspace: File, proposals: List<SkillCurator.Proposal>?): HermesUiState {
    val memory = MemoryTarget.entries.map { t ->
        HermesMemoryUi(t, kit.memory.read(projectId, t), kit.memory.entries(projectId, t).size, kit.memory.usage(projectId, t), t.limit)
    }
    val skills = kit.curator.list(workspace).map { l ->
        HermesSkillUi(l.slug, l.description, l.agentMade, kit.usage.entry(projectId, l.slug)?.uses ?: 0)
    }
    val props = proposals?.map { p ->
        val text = runCatching { AgentSkills.file(workspace, p.skill).readText() }.getOrDefault("")
        val reason = when (p) {
            is SkillCurator.Proposal.Prune -> p.reason
            is SkillCurator.Proposal.Merge -> "" // built on screen by proposalReason (string resource)
        }
        val f = AgentSkills.file(workspace, p.skill)
        val err = when {
            !AgentSkills.safePath(workspace, f) -> R.string.hm_err_unsafe_path
            !f.isFile -> R.string.hm_err_missing_file
            else -> null
        }
        HermesProposalUi(p, reason, text, err)
    }
    return HermesUiState(memory, skills, props)
}

/**
 * DR-HM1 MUST-2 (HM1e): the iOS grouped neutrals, with the SAME names and values as dslead's IosColors so DS-POLISH
 * swaps this object for IosColors one line per colour.
 */
internal object HermesColors {
    fun groupedBackground(dark: Boolean) = if (dark) Color(0xFF000000) else Color(0xFFF2F2F7)
    fun groupedCell(dark: Boolean) = if (dark) Color(0xFF1C1C1E) else Color(0xFFFFFFFF)
    fun groupedCellElevated(dark: Boolean) = if (dark) Color(0xFF2C2C2E) else Color(0xFFFFFFFF)
    fun groupedSheetBackground(dark: Boolean) = if (dark) Color(0xFF1C1C1E) else Color(0xFFF2F2F7)
}

/** DR-HM1 MUST-1 (HM1e): the reason a person reads, from string resources (the goldens use this same builder). */
@Composable
internal fun proposalReason(item: HermesProposalUi): String = when (val p = item.proposal) {
    is SkillCurator.Proposal.Merge -> stringResource(R.string.hm_merge_reason, p.overlapPct, p.into)
    is SkillCurator.Proposal.Prune -> item.reason
}

/** The app's « Mémoire et skills » screen for one project. Nothing is applied without an explicit tap. */
@Composable
fun HermesRoute(kit: HermesKit, projectId: String, workspace: File, onBack: (() -> Unit)? = null, global: Boolean = false, onOpenGlobal: (() -> Unit)? = null) {
    val scope = rememberCoroutineScope()
    var proposals by remember { mutableStateOf(kit.pendingProposals[projectId]) }
    var ui by remember { mutableStateOf<HermesUiState?>(null) }
    // B-M4: the edit sheet and its typed text survive a rotation or a process death (rememberSaveable, [HermesSheetSaver]).
    var sheet by rememberSaveable(stateSaver = HermesSheetSaver) { mutableStateOf<HermesSheet?>(null) }
    var reload by remember { mutableStateOf(0) }
    // F4 (audit B #24): a read that fails is shown with « Réessayer » (it was uncaught), and the page shows that it is
    // loading instead of nothing.
    var loadFailed by remember { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(projectId, reload) {
        val r = withContext(Dispatchers.IO) { runCatching { loadHermesUi(kit, projectId, workspace, proposals) } }
        r.onSuccess { ui = it; loadFailed = false }.onFailure { e -> if (e is kotlinx.coroutines.CancellationException) throw e; loadFailed = true }
    }
    val state = ui ?: return HermesLoadingOrError(loadFailed, onRetry = { loadFailed = false; reload++ })
    HermesScreen(
        state = state,
        sheet = sheet,
        onBack = onBack,
        global = global,
        onOpenGlobal = onOpenGlobal,
        onEditMemory = { t -> sheet = HermesSheet.Edit(t, state.memory.first { it.target == t }.text) },
        onDraft = { d ->
            when (val sh = sheet) {
                is HermesSheet.Edit -> sheet = sh.copy(draft = d, error = null)
                is HermesSheet.Skill -> sheet = sh.copy(draft = d, error = null)
                else -> Unit
            }
        },
        onSave = {
            when (val sh = sheet) {
                is HermesSheet.Edit -> scope.launch {
                    val r = withContext(Dispatchers.IO) { kit.memory.setAll(projectId, sh.target, sh.draft) }
                    if (r.ok) { sheet = null; reload++ } else sheet = sh.copy(error = r.message)
                }
                is HermesSheet.Skill -> scope.launch {
                    // Closes only once the file is written; a failure stays in the sheet with the typed text.
                    val f = withContext(Dispatchers.IO) { SkillEdits.save(workspace, sh.slug, sh.draft) }
                    if (f == null) { sheet = null; reload++ } else sheet = sh.copy(error = skillFailure(f, save = true))
                }
                else -> Unit
            }
        },
        onOpenSkill = { slug ->
            scope.launch {
                val text = withContext(Dispatchers.IO) { SkillEdits.read(workspace, slug) }
                if (text == null) android.widget.Toast.makeText(context, context.getString(R.string.f4_hm_skill_unreadable), android.widget.Toast.LENGTH_SHORT).show()
                else sheet = HermesSheet.Skill(slug, text)
            }
        },
        onDeleteSkill = { (sheet as? HermesSheet.Skill)?.let { sheet = it.copy(confirmDelete = true, error = null) } },
        onCurate = {
            scope.launch {
                // F4 (audit B #24): a curator that cannot read the skills says so instead of crashing the page.
                val r = withContext(Dispatchers.IO) { runCatching { kit.curator.propose(workspace, projectId) } }
                r.onSuccess { proposals = it; reload++ }.onFailure { e ->
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    android.widget.Toast.makeText(context, context.getString(R.string.f4_hm_curate_failed), android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        },
        onPickProposal = { p -> sheet = HermesSheet.Confirm(p) },
        onConfirm = {
            (sheet as? HermesSheet.Skill)?.takeIf { it.confirmDelete }?.let { sk ->
                scope.launch {
                    val f = withContext(Dispatchers.IO) {
                        SkillEdits.delete(workspace, sk.slug) { runCatching { kit.usage.forget(projectId, sk.slug) } }
                    }
                    if (f == null) { proposals = proposals?.filterNot { it.skill == sk.slug }; sheet = null; reload++ }
                    else sheet = sk.copy(error = skillFailure(f, save = false))
                }
                return@HermesScreen
            }
            val cf = sheet as? HermesSheet.Confirm ?: return@HermesScreen
            scope.launch {
                // RV-HM1 / DR-HM1 SHOULD (HM1e): an apply failure is shown in the sheet, never silent.
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        kit.curator.applyConfirmed(workspace, projectId, cf.item.proposal) &&
                            !AgentSkills.file(workspace, cf.item.proposal.skill).exists()
                    }.getOrDefault(false)
                }
                if (!ok) { sheet = cf.copy(applyFailed = true); return@launch }
                proposals = proposals?.filterNot { it == cf.item.proposal }
                sheet = null
                reload++
            }
        },
        onDismissSheet = { sheet = null },
    )
}

@androidx.annotation.StringRes
private fun skillFailure(f: SkillEdits.Failure, save: Boolean): Int = when (f) {
    SkillEdits.Failure.TOO_LONG -> R.string.f4_hm_skill_too_long
    else -> if (save) R.string.f4_hm_skill_save_failed else R.string.f4_hm_skill_delete_failed
}

/** F4 (audit B #24): while « Mémoire et skills » is read, a spinner; when the read failed, why and « Réessayer ». */
@Composable
private fun HermesLoadingOrError(failed: Boolean, onRetry: () -> Unit) {
    val c = OutlawTheme.colors
    Box(Modifier.fillMaxSize().background(HermesColors.groupedBackground(c.isDark)).testTag("hm_loading"), contentAlignment = Alignment.Center) {
        if (!failed) {
            androidx.compose.material3.CircularProgressIndicator()
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(24.dp)) {
                Text(stringResource(R.string.f4_hm_load_failed), style = OutlawTheme.type.bodyMedium, color = c.textPrimary, modifier = Modifier.testTag("hm_load_failed"))
                OutlawButton(stringResource(R.string.f4_hm_retry), onRetry, kind = ButtonKind.Secondary)
            }
        }
    }
}

/** F4: the project page's row to the global store. */
internal const val HERMES_GLOBAL_ROW_TAG = "hm_global_row"
