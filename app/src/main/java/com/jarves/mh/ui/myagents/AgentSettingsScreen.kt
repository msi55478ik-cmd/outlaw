package com.jarves.mh.ui.myagents

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.agents.AgentHue
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.outlaw.agents.AgentShape
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.ui.design.PrimaryButton
import com.jarves.mh.ui.design.ios.InsetGroupedRow
import com.jarves.mh.ui.design.ios.InsetGroupedSection
import com.jarves.mh.ui.design.ios.IosMetrics
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.design.ios.LargeTitleScaffold
import com.jarves.mh.ui.design.ios.OutlawSwitch
import com.jarves.mh.ui.theme.OutlawTheme

const val AGENT_SETTINGS_TAG = "ab2-agent-settings"
const val AGENT_SETTINGS_SAVE_TAG = "ab2-agent-settings-save"

class AgentSettingsActions(
    val onBack: () -> Unit = {},
    /** The agent as edited (same id, same tasks): written to the agent store. */
    val onSave: (PersonalAgent) -> Unit = {},
)

/** What the settings page changes on an agent (pure: the page and the tests use it). */
fun PersonalAgent.withSettings(name: String, title: String, description: String, look: AgentLook, hidden: Boolean): PersonalAgent = copy(
    name = name.trim().take(40).ifEmpty { this.name },
    title = title.trim().take(24).ifEmpty { null },
    role = description.trim().take(600),
    mascot = look.mascot?.name,
    shape = if (look.mascot == null) (look.shape ?: AgentShape.CIRCLE).name else null,
    tint = look.tint?.name ?: if (look.mascot == null) AgentHue.INDIGO.name else null,
    hue = look.tint?.name ?: look.face?.color?.name ?: hue,
    hidden = hidden,
    outfit = look.outfit.encode(),
    face = look.face?.encode(),
    emoji = look.emoji,
    photo = look.photo,
)

/** 0.2.0 AB2: the agent’s « Notifications » row. */
const val AGENT_NOTIFICATIONS_TAG = "v020-agent-notifications"

/** 0.2.0 Z2: the « Identité » section (name, tag, instructions, personality). */
const val AGENT_IDENTITY_TAG = "v020-agent-identity"

/**
 * The agent's « Modifier » page (opened from its page): name, title (the grey tag), its instructions (read before every
 * task), the engine, « Masquer cet agent ». Brief R4 (one entry per thing, no helper sentences): the avatar is changed in
 * « Changer l’avatar » only (the shape-and-colour picker that repeated it is gone), no footers, no greyed « Bientôt » row.
 * Everything is written to the agent store on « Enregistrer ».
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun AgentSettingsScreen(
    agent: PersonalAgent,
    actions: AgentSettingsActions,
    modifier: Modifier = Modifier,
    engines: List<com.jarves.mh.outlaw.agents.EngineFacts> = emptyList(),
) {
    val c = OutlawTheme.colors
    androidx.activity.compose.BackHandler(onBack = actions.onBack)
    var name by rememberSaveable(agent.id) { mutableStateOf(agent.name) }
    var title by rememberSaveable(agent.id) { mutableStateOf(agent.title ?: agentTag(agent).orEmpty()) }
    var description by rememberSaveable(agent.id) { mutableStateOf(agent.role) }
    var hidden by rememberSaveable(agent.id) { mutableStateOf(agent.hidden) }
    // 0.2.0 AB2: this agent's « Notifications » (« a fini » / « t’attend »).
    var notify by rememberSaveable(agent.id) { mutableStateOf(agent.notify) }
    // 0.2.0 Z2: « Identité » — its personality beside its standing instructions.
    var personality by rememberSaveable(agent.id) { mutableStateOf(agent.personality.orEmpty()) }
    val start = AgentLook.of(agent)
    var mascotName by rememberSaveable(agent.id) { mutableStateOf(start.mascot?.name) }
    var shapeName by rememberSaveable(agent.id) { mutableStateOf(start.shape?.name) }
    var tintName by rememberSaveable(agent.id) { mutableStateOf(start.tint?.name) }
    // 2.2: the shape-and-face avatar and the outfit are edited in « Changer l’avatar » (opened from the preview).
    var faceText by rememberSaveable(agent.id) { mutableStateOf(agent.face) }
    var outfitText by rememberSaveable(agent.id) { mutableStateOf(agent.outfit) }
    var emojiText by rememberSaveable(agent.id) { mutableStateOf(start.emoji) }
    val look = AgentLook(
        AgentMascot.of(mascotName), AgentShape.of(shapeName), tintName?.let { t -> AgentHue.entries.firstOrNull { it.name == t } },
        outfit = com.jarves.mh.outlaw.agents.AgentOutfit.decode(outfitText), face = com.jarves.mh.outlaw.agents.AgentFace.decode(faceText),
        emoji = emojiText,
    )
    // 2.2: the agent's model (« Par défaut » = Outlaw's at the time of the task).
    var engineId by rememberSaveable(agent.id) { mutableStateOf(agent.engine) }
    var modelId by rememberSaveable(agent.id) { mutableStateOf(agent.model) }
    var picking by rememberSaveable(agent.id) { mutableStateOf(false) }
    var editingAvatar by rememberSaveable(agent.id) { mutableStateOf(false) }
    val edited = agent.withSettings(name, title, description, look, hidden).copy(engine = engineId, model = modelId, notify = notify, personality = personality.trim().ifEmpty { null })
    if (editingAvatar) {
        // 0.2.0 M1: « Personnaliser » saves the look and the name on its own « Enregistrer ».
        AvatarEditorScreen(look, onBack = { editingAvatar = false }, name = name, onName = { name = it }, onDone = { l ->
            mascotName = l.mascot?.name; shapeName = l.shape?.name; tintName = l.tint?.name
            faceText = l.face?.encode(); outfitText = l.outfit.encode(); emojiText = l.emoji
            editingAvatar = false
            actions.onSave(agent.withSettings(name, title, description, l, hidden).copy(engine = engineId, model = modelId, notify = notify, personality = personality.trim().ifEmpty { null }))
        })
        return
    }
    val gradientOnly = start.mascot == null && start.shape == null && look == start
    val changed = (if (gradientOnly) edited.copy(mascot = agent.mascot, shape = agent.shape, tint = agent.tint, hue = agent.hue) else edited) != agent
    LargeTitleScaffold(
        title = stringResource(R.string.ab2_settings_title),
        grouped = true,
        navigation = { com.jarves.mh.ui.engines.IosBackLink(agent.name, onBack = actions.onBack) },
        modifier = modifier.testTag(AGENT_SETTINGS_TAG),
    ) {
        item(key = "look-preview") {
            Column(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                val editLabel = stringResource(R.string.f22c_edit_avatar)
                Box(
                    Modifier.size(96.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(24.dp))
                        .clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = editLabel) { editingAvatar = true },
                    contentAlignment = Alignment.Center,
                ) {
                    if (gradientOnly) AgentAvatar(agent, 80.dp) else AgentLookFigure(look, 88.dp)
                }
                Text(editLabel, style = IosType.footnote, color = c.accent, modifier = Modifier.padding(top = 4.dp))
            }
        }
        item(key = "identity") {
            InsetGroupedSection(header = stringResource(R.string.v020_identity), modifier = Modifier.testTag(AGENT_IDENTITY_TAG)) {
                SettingsField(stringResource(R.string.v2_agent_name_label), name, stringResource(R.string.v2_agent_name_hint), true) { name = it.take(40) }
                Hairline()
                SettingsField(stringResource(R.string.ab2_title_label), title, stringResource(R.string.ab2_title_hint), true) { title = it.take(24) }
                Hairline()
                SettingsField(stringResource(R.string.ab2_settings_description), description, stringResource(R.string.v2_agent_role_hint), false) { description = it.take(600) }
                Hairline()
                SettingsField(stringResource(R.string.v020_personality), personality, stringResource(R.string.v020_personality_hint), false) { personality = it.take(400) }
            }
        }
        item(key = "model") {
            Box(Modifier.padding(horizontal = IosMetrics.layoutMargin, vertical = 8.dp)) {
                ModelRow(com.jarves.mh.outlaw.agents.AgentEngineResolver.label(com.jarves.mh.outlaw.agents.AgentEngineChoice(engineId, modelId), engines) ?: stringResource(R.string.f22m_default)) { picking = true }
            }
        }
        item(key = "hide") {
            InsetGroupedSection {
                InsetGroupedRow(
                    title = stringResource(R.string.v020_agent_notifications),
                    modifier = Modifier.testTag(AGENT_NOTIFICATIONS_TAG),
                    trailing = { OutlawSwitch(checked = notify, onCheckedChange = null) },
                    onClick = { notify = !notify },
                )
                InsetGroupedRow(
                    title = stringResource(R.string.ab2_settings_hide),
                    trailing = { OutlawSwitch(checked = hidden, onCheckedChange = null) },
                    divider = false,
                    onClick = { hidden = !hidden },
                )
            }
        }
        if (picking) item(key = "picker") {
            androidx.compose.material3.ModalBottomSheet(onDismissRequest = { picking = false }, containerColor = c.surface) {
                AgentModelPickerContent(com.jarves.mh.outlaw.agents.AgentEngineChoice(engineId, modelId), engines, onPick = { engineId = it.engine; modelId = it.model; picking = false })
            }
        }
        item(key = "save") {
            PrimaryButton(
                stringResource(R.string.ab2_settings_save),
                onClick = { if (changed) actions.onSave(if (gradientOnly) edited.copy(mascot = agent.mascot, shape = agent.shape, tint = agent.tint, hue = agent.hue) else edited) },
                enabled = changed && name.isNotBlank(),
                modifier = Modifier.padding(horizontal = IosMetrics.layoutMargin, vertical = 12.dp).fillMaxWidth().testTag(AGENT_SETTINGS_SAVE_TAG),
            )
        }
    }
}

@Composable
private fun Hairline() {
    Box(Modifier.padding(start = 16.dp).fillMaxWidth().height(0.5.dp).background(OutlawTheme.colors.border))
}

@Composable
private fun SettingsField(label: String, value: String, hint: String, singleLine: Boolean, onChange: (String) -> Unit) {
    val c = OutlawTheme.colors
    Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text(label, style = IosType.footnote, color = c.textSecondary)
        Spacer(Modifier.height(2.dp))
        Box {
            if (value.isEmpty()) Text(hint, style = IosType.body, color = c.textTertiary, maxLines = if (singleLine) 1 else 3)
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = singleLine,
                minLines = if (singleLine) 1 else 3,
                // B1 R8: a French description in an Arabic layout keeps its full stop at its end (like the memory field).
                textStyle = IosType.body.copy(color = c.textPrimary, textDirection = androidx.compose.ui.text.style.TextDirection.Content),
                cursorBrush = SolidColor(c.textPrimary),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
