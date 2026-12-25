package com.jarves.mh.ui.myagents

import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.launch
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.agents.AgentEngineChoice
import com.jarves.mh.outlaw.agents.AgentEngineResolver
import com.jarves.mh.outlaw.agents.AgentFace
import com.jarves.mh.outlaw.agents.AgentHue
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.outlaw.agents.AgentOutfit
import com.jarves.mh.outlaw.agents.EngineFacts
import com.jarves.mh.outlaw.agents.FaceExpression
import com.jarves.mh.outlaw.agents.FaceShape
import com.jarves.mh.outlaw.agents.OutfitAccessory
import com.jarves.mh.outlaw.agents.OutfitGlasses
import com.jarves.mh.outlaw.agents.OutfitHat
import com.jarves.mh.ui.agents.AgentColors
import com.jarves.mh.ui.agents.palette
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.obsidian.MIN_TOUCH
import com.jarves.mh.ui.obsidian.ObsidianFinesse
import com.jarves.mh.ui.obsidian.ObsidianType
import com.jarves.mh.ui.theme.OutlawTheme
import kotlin.random.Random

const val AGENT_CREATE_SHEET_TAG = "f22-agent-create"
const val AGENT_CREATE_BUTTON_TAG = "f22-agent-create-button"
const val AGENT_CREATE_NAME_TAG = "f22-agent-create-name"
const val AGENT_AVATAR_EDIT_TAG = "f22-agent-avatar-edit"
const val AVATAR_EDITOR_TAG = "f22-avatar-editor"
const val AVATAR_EDITOR_DONE_TAG = "f22-avatar-editor-done"

/** The look a new agent starts with (Guest's reference: a plain square with a calm face). */
val DEFAULT_CREATE_LOOK = AgentLook(mascot = null, face = AgentFace(FaceShape.SQUARE, FaceExpression.CALM, AgentHue.INDIGO))

/** Pure edits of a look in « Changer l’avatar » (unit-tested). */
object AvatarEdits {
    /** A shape keeps the face and colour; leaving a mascot for a shape keeps the tint as the colour. */
    fun shape(look: AgentLook, shape: FaceShape): AgentLook {
        val base = look.face ?: AgentFace(shape, FaceExpression.CALM, look.tint ?: AgentHue.INDIGO)
        return look.copy(mascot = null, shape = null, tint = null, face = base.copy(shape = shape), emoji = null, photo = null)
    }

    fun expression(look: AgentLook, e: FaceExpression): AgentLook {
        val base = look.face ?: AgentFace(FaceShape.SQUARE, e, look.tint ?: AgentHue.INDIGO)
        return look.copy(mascot = null, shape = null, tint = null, face = base.copy(expression = e), emoji = null, photo = null)
    }

    /** A mascot drops the face; its colour is its own until a colour is picked. */
    fun mascot(look: AgentLook, m: AgentMascot): AgentLook = look.copy(mascot = m, shape = null, tint = null, face = null, emoji = null, photo = null)

    /** OUTLAW 0.2.2 B2: a full-colour emoji avatar; the chosen colour stays as the agent's accent (never on the emoji). */
    fun emoji(look: AgentLook, e: String): AgentLook =
        AgentLook(mascot = null, shape = null, tint = selectedColor(look), outfit = look.outfit, face = null, emoji = e)

    /** OUTLAW 0.2.2 B3: a photo avatar (already cropped and kept in the app's files); the colour stays as the accent. */
    fun photo(look: AgentLook, path: String): AgentLook =
        AgentLook(mascot = null, shape = null, tint = selectedColor(look), outfit = look.outfit, face = null, emoji = null, photo = path)

    /** null = the mascot's own colours (only meaningful on a mascot). */
    fun color(look: AgentLook, hue: AgentHue?): AgentLook =
        if (look.emoji != null || look.photo != null) look.copy(tint = hue)
        else if (look.face != null) look.copy(face = look.face.copy(color = hue ?: look.face.color)) else look.copy(tint = hue)

    fun selectedColor(look: AgentLook): AgentHue? = look.face?.color ?: look.tint

    fun surprise(look: AgentLook, random: Random): AgentLook = AgentLook(
        mascot = null,
        face = AgentFace.random(random, look.face),
        outfit = com.jarves.mh.outlaw.agents.AgentOutfit.random(random, look.outfit),
    )
}

/** What survives a configuration change or process death of the creator: the look, as text. */
internal fun encodeLook(look: AgentLook): String =
    listOf(look.mascot?.name.orEmpty(), look.tint?.name.orEmpty(), look.face?.encode().orEmpty(), look.outfit.encode().orEmpty(), look.emoji.orEmpty(), look.photo.orEmpty()).joinToString(";")

internal fun decodeLook(text: String?): AgentLook {
    val p = text?.split(';')?.takeIf { it.size in 4..6 } ?: return DEFAULT_CREATE_LOOK
    // OUTLAW 0.2.2 B3: a photo avatar wins over everything else.
    p.getOrNull(5)?.takeIf { com.jarves.mh.outlaw.agents.AgentPhoto.isPhoto(it) }?.let { ph ->
        return AgentLook(mascot = null, tint = AgentHue.entries.firstOrNull { it.name == p[1] }, outfit = AgentOutfit.decode(p[3].ifEmpty { null }), photo = ph)
    }
    // OUTLAW 0.2.2 B2: an emoji avatar wins over everything else (the colour stays as the agent's accent).
    p.getOrNull(4)?.takeIf { com.jarves.mh.outlaw.agents.AgentEmoji.isEmoji(it) }?.let { e ->
        return AgentLook(mascot = null, tint = AgentHue.entries.firstOrNull { it.name == p[1] }, outfit = AgentOutfit.decode(p[3].ifEmpty { null }), emoji = e)
    }
    val face = AgentFace.decode(p[2])
    return AgentLook(
        mascot = if (face == null) AgentMascot.of(p[0].ifEmpty { null }) else null,
        tint = AgentHue.entries.firstOrNull { it.name == p[1] },
        face = face,
        outfit = AgentOutfit.decode(p[3].ifEmpty { null }),
    ).let { if (it.mascot == null && it.face == null) DEFAULT_CREATE_LOOK.copy(outfit = it.outfit) else it }
}

/**
 * 2.2 « Créer un agent » (Guest 2026-10-26 09:56Z, Manus): a full-screen sheet — ✕ on the start side, the title, the
 * « Créer » pill on the end side (off until a name is typed); the big avatar with a pencil badge (« Changer l’avatar »);
 * « Surprends-moi »; the rounded name field; what it does (optional); its model (« Par défaut » unless chosen).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AgentCreateScreen(
    engines: List<EngineFacts>,
    onCancel: () -> Unit,
    onCreate: (name: String, role: String, look: AgentLook, engine: AgentEngineChoice) -> Unit,
    modifier: Modifier = Modifier,
    // OUTLAW 0.2.2 B2: a new agent starts with a random tasteful emoji (the person can pick another, or a face).
    startLook: AgentLook = androidx.compose.runtime.remember { DEFAULT_CREATE_LOOK.copy(face = null, emoji = com.jarves.mh.outlaw.agents.AgentEmoji.random()) },
) {
    val c = OutlawTheme.colors
    var name by rememberSaveable { mutableStateOf("") }
    var role by rememberSaveable { mutableStateOf("") }
    var lookText by rememberSaveable { mutableStateOf(encodeLook(startLook)) }
    var engine by rememberSaveable { mutableStateOf<String?>(null) }
    var model by rememberSaveable { mutableStateOf<String?>(null) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var picking by rememberSaveable { mutableStateOf(false) }
    val look = decodeLook(lookText)
    val choice = AgentEngineChoice(engine, model)
    if (editing) {
        AvatarEditorScreen(look, onBack = { editing = false }, onDone = { lookText = encodeLook(it); editing = false })
        return
    }
    androidx.activity.compose.BackHandler(onBack = onCancel)
    val canCreate = name.isNotBlank()
    Column(modifier.fillMaxSize().background(c.background).statusBarsPadding().navigationBarsPadding().imePadding().testTag(AGENT_CREATE_SHEET_TAG)) {
        SheetTopBar(
            title = stringResource(R.string.f22c_create_title),
            leading = { RoundGlyph(OutlawIcons.Close, stringResource(R.string.f22c_cancel), onCancel) },
            trailing = {
                val label = stringResource(R.string.f22c_create)
                Box(
                    Modifier.heightIn(min = MIN_TOUCH).clip(RoundedCornerShape(50)).clickable(enabled = canCreate, role = Role.Button) {
                        onCreate(name.trim(), role.trim(), look, choice)
                    }.testTag(AGENT_CREATE_BUTTON_TAG),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier.clip(RoundedCornerShape(50)).background(if (canCreate) c.accent else ObsidianFinesse.tonalFill()).padding(horizontal = 16.dp, vertical = 8.dp),
                    ) { Text(label, style = ObsidianType.pill, color = if (canCreate) c.onAccent else c.textTertiary) }
                }
            },
        )
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(20.dp))
            val editLabel = stringResource(R.string.f22c_edit_avatar)
            Box(
                Modifier.size(148.dp).clip(RoundedCornerShape(28.dp)).clickable(role = Role.Button, onClickLabel = editLabel) { editing = true }.testTag(AGENT_AVATAR_EDIT_TAG)
                    .semantics { contentDescription = editLabel },
            ) {
                MorphingLookFigure(look, 132.dp, Modifier.align(Alignment.Center))
                Box(
                    Modifier.align(Alignment.BottomEnd).padding(6.dp).size(34.dp).clip(CircleShape).background(c.surface).border(BorderStroke(ObsidianFinesse.hairline, c.border), CircleShape),
                    contentAlignment = Alignment.Center,
                ) { Icon(OutlawIcons.Pencil, null, tint = c.textPrimary, modifier = Modifier.size(16.dp)) }
            }
            Box(
                Modifier.heightIn(min = MIN_TOUCH).clip(RoundedCornerShape(50)).clickable(role = Role.Button) { lookText = encodeLook(AvatarEdits.surprise(look, Random.Default)) }.padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) { Text(stringResource(R.string.f22c_surprise), style = ObsidianType.pill, color = c.textSecondary) }
            Spacer(Modifier.height(12.dp))
            RoundedField(name, { name = it.take(40) }, stringResource(R.string.f22c_name_hint), singleLine = true, fieldModifier = Modifier.testTag(AGENT_CREATE_NAME_TAG))
            Spacer(Modifier.height(12.dp))
            RoundedField(role, { role = it.take(600) }, stringResource(R.string.f22c_role_hint), singleLine = false)
            Spacer(Modifier.height(12.dp))
            ModelRow(AgentEngineResolver.label(choice, engines) ?: stringResource(R.string.f22m_default)) { picking = true }
            Spacer(Modifier.height(24.dp))
        }
    }
    if (picking) {
        ModalBottomSheet(onDismissRequest = { picking = false }, containerColor = c.surface) {
            AgentModelPickerContent(choice, engines, onPick = { engine = it.engine; model = it.model; picking = false })
        }
    }
}

/** « Modèle » with the agent's choice and a chevron (the creator and the agent's settings). */
@Composable
internal fun ModelRow(value: String, onClick: () -> Unit) {
    val c = OutlawTheme.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(16.dp)).background(ObsidianFinesse.tonalFill())
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(OutlawIcons.Brain, null, tint = c.textSecondary, modifier = Modifier.size(ObsidianFinesse.iconSmall))
        Spacer(Modifier.width(12.dp))
        Text(stringResource(R.string.f22m_row), style = ObsidianType.quietRow, color = c.textPrimary)
        Spacer(Modifier.width(12.dp))
        Text(value, style = ObsidianType.quietRow, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
        Icon(OutlawIcons.ChevronRight, null, tint = c.textTertiary, modifier = Modifier.padding(start = 4.dp).size(14.dp))
    }
}

@Composable
private fun RoundedField(value: String, onChange: (String) -> Unit, hint: String, singleLine: Boolean, modifier: Modifier = Modifier, fieldModifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    Box(
        modifier.fillMaxWidth().heightIn(min = if (singleLine) 52.dp else 96.dp).clip(RoundedCornerShape(16.dp)).background(ObsidianFinesse.tonalFill())
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        if (value.isEmpty()) Text(hint, style = ObsidianType.quietRow, color = c.textTertiary, maxLines = if (singleLine) 1 else 3)
        BasicTextField(
            value, onChange, singleLine = singleLine, minLines = if (singleLine) 1 else 3,
            textStyle = ObsidianType.quietRow.copy(color = c.textPrimary),
            cursorBrush = SolidColor(c.textPrimary),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = hint }.then(fieldModifier),
        )
    }
}

@Composable
internal fun SheetTopBar(title: String, leading: @Composable () -> Unit, trailing: @Composable () -> Unit) {
    val c = OutlawTheme.colors
    Box(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 8.dp)) {
        Box(Modifier.align(Alignment.CenterStart)) { leading() }
        Text(
            title, style = ObsidianType.chromeTitle, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.Center).padding(horizontal = 96.dp).semantics { heading() },
        )
        Box(Modifier.align(Alignment.CenterEnd)) { trailing() }
    }
}

@Composable
internal fun RoundGlyph(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    Box(modifier.size(MIN_TOUCH).clip(CircleShape).clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Box(Modifier.size(ObsidianFinesse.chromeButton).clip(CircleShape).background(ObsidianFinesse.tonalFill()), contentAlignment = Alignment.Center) {
            Icon(icon, label, tint = c.textPrimary, modifier = Modifier.size(ObsidianFinesse.chromeIcon))
        }
    }
}

/**
 * 2.2 « Changer l’avatar » (Guest 09:56Z Manus + 09:57Z dots): ‹ and ✓, the big preview, the colours, ten faces, ten
 * shapes and our six clay mascots, then the dots accessories (hat, glasses, accessory) — each cell shows the avatar as it
 * would be. Static drawings: nothing moves (reduced motion costs nothing).
 */
@Composable
fun AvatarEditorScreen(
    start: AgentLook, onBack: () -> Unit, onDone: (AgentLook) -> Unit, modifier: Modifier = Modifier,
    /** 0.2.0 M1: the agent's name, edited on the same screen (null where the name is asked elsewhere, as in the creator). */
    name: String? = null, onName: (String) -> Unit = {},
) {
    val c = OutlawTheme.colors
    var lookText by rememberSaveable { mutableStateOf(encodeLook(start)) }
    val look = decodeLook(lookText)
    val set: (AgentLook) -> Unit = { lookText = encodeLook(it) }
    androidx.activity.compose.BackHandler(onBack = onBack)
    Column(modifier.fillMaxSize().background(c.background).statusBarsPadding().navigationBarsPadding().testTag(AVATAR_EDITOR_TAG)) {
        // 0.2.0 M1 « Personnaliser » (Dot): one screen — the big mascot on a soft gradient of its colour, ten colours,
        // faces, shapes, mascots, accessories, the name with a ring of its colour, and one emerald « Enregistrer ».
        SheetTopBar(
            title = stringResource(R.string.v020_customise_title),
            leading = { RoundGlyph(OutlawIcons.ChevronLeft, stringResource(R.string.f22c_back), onBack) },
            trailing = {},
        )
        val tint = Customise.colorOf(look)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Box(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).height(236.dp).clip(RoundedCornerShape(28.dp))
                    .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(tint.copy(alpha = 0.30f), tint.copy(alpha = 0.06f))))
                    .testTag(CUSTOMISE_PREVIEW_TAG),
                contentAlignment = Alignment.Center,
            ) { MorphingLookFigure(look, Customise.PREVIEW) }
            if (name != null) {
                androidx.compose.material3.OutlinedTextField(
                    value = name, onValueChange = { onName(it.take(40)) }, singleLine = true,
                    label = { Text(stringResource(R.string.v020_customise_name)) },
                    colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = tint, unfocusedBorderColor = tint.copy(alpha = 0.6f), focusedLabelColor = c.textSecondary, cursorColor = tint,
                    ),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).testTag(CUSTOMISE_NAME_TAG),
                )
            }
            // Ten colours (each AA with its own text colour), the mascot's own first on a mascot; a ring on the chosen one.
            val selected = AvatarEdits.selectedColor(look)
            val swatches: List<Pair<AgentHue?, androidx.compose.ui.graphics.Color>> =
                (if (look.mascot != null) listOf<Pair<AgentHue?, androidx.compose.ui.graphics.Color>>(null to look.mascot.palette().base) else emptyList()) +
                    AgentHue.entries.map { it to AgentColors.hue(it) }
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).testTag(CUSTOMISE_SWATCHES_TAG)) {
                swatches.chunked(if (swatches.size > 10) 6 else 5).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        row.forEach { (h, col) ->
                            Swatch(col, h?.let { hueName(it) } ?: stringResource(R.string.f22c_color_native), selected == h) { set(AvatarEdits.color(look, h)) }
                        }
                    }
                }
            }
            // OUTLAW 0.2.2 B3: a photo from the system photo picker, cropped to a centred square, shown in a circle.
            Section(stringResource(R.string.b3v_photo))
            PhotoPickRow(look) { path -> set(AvatarEdits.photo(look, path)) }
            // OUTLAW 0.2.2 B2 (Guest's screenshot): a full-colour emoji, picked here at creation and in « Modifier ».
            Section(stringResource(R.string.v022b2_emoji))
            Grid(com.jarves.mh.outlaw.agents.AgentEmoji.CURATED) { e ->
                Cell(e, selected = look.emoji == e, onClick = { set(AvatarEdits.emoji(look, e)) }) {
                    EmojiAvatar(e, 44.dp)
                }
            }
            Section(stringResource(R.string.f22c_faces))
            val face = look.face ?: AgentFace(FaceShape.SQUARE, FaceExpression.CALM, look.tint ?: AgentHue.INDIGO)
            Grid(FaceExpression.entries) { e ->
                Cell(expressionName(e), selected = look.face?.expression == e, onClick = { set(AvatarEdits.expression(look, e)) }) {
                    com.jarves.mh.ui.agents.FlatAvatar(face.copy(expression = e), 44.dp)
                }
            }
            Section(stringResource(R.string.f22c_shapes))
            Grid(FaceShape.entries) { s ->
                Cell(shapeName(s), selected = look.face?.shape == s, onClick = { set(AvatarEdits.shape(look, s)) }) {
                    com.jarves.mh.ui.agents.FlatAvatar(face.copy(shape = s), 44.dp)
                }
            }
            Section(stringResource(R.string.f22c_mascots))
            Grid(AgentMascot.entries) { m ->
                Cell(m.displayName, selected = look.mascot == m, onClick = { set(AvatarEdits.mascot(look, m)) }) {
                    AgentLookFigure(AgentLook(mascot = m), 44.dp, animate = false)
                }
            }
            Section(stringResource(R.string.f22c_accessories))
            OutfitRow(stringResource(R.string.f22c_hat), OutfitHat.entries, { look.outfit.hat == it }, { set(look.copy(outfit = look.outfit.copy(hat = it))) }, ::hatName) { look.copy(outfit = look.outfit.copy(hat = it)) }
            OutfitRow(stringResource(R.string.f22c_glasses), OutfitGlasses.entries, { look.outfit.glasses == it }, { set(look.copy(outfit = look.outfit.copy(glasses = it))) }, ::glassesName) { look.copy(outfit = look.outfit.copy(glasses = it)) }
            OutfitRow(stringResource(R.string.f22c_accessory), OutfitAccessory.entries, { look.outfit.accessory == it }, { set(look.copy(outfit = look.outfit.copy(accessory = it))) }, ::accessoryName) { look.copy(outfit = look.outfit.copy(accessory = it)) }
        }
        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            ApproveButton(stringResource(R.string.v020_customise_save), enabled = name == null || name.isNotBlank(), tag = AVATAR_EDITOR_DONE_TAG) { onDone(look) }
        }
    }
}

const val CUSTOMISE_PREVIEW_TAG = "v020-customise-preview"
const val CUSTOMISE_NAME_TAG = "v020-customise-name"
const val CUSTOMISE_SWATCHES_TAG = "v020-customise-swatches"

/** 0.2.0 M1: the colour the customise screen is tinted with, and its sizes. */
object Customise {
    val PREVIEW = 200.dp
    fun colorOf(look: AgentLook): androidx.compose.ui.graphics.Color =
        look.face?.color?.let { AgentColors.hue(it) } ?: look.tint?.let { AgentColors.hue(it) } ?: look.mascot?.palette()?.base ?: AgentColors.hue(AgentHue.INDIGO)
}

@Composable
private fun Section(title: String) {
    Text(
        title, style = ObsidianType.quiet, color = OutlawTheme.colors.textSecondary,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 6.dp).semantics { heading() },
    )
}

@Composable
private fun Swatch(color: androidx.compose.ui.graphics.Color, label: String, selected: Boolean, onClick: () -> Unit) {
    val c = OutlawTheme.colors
    Box(
        Modifier.size(MIN_TOUCH).clip(CircleShape).selectable(selected, role = Role.RadioButton, onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        if (selected) Box(Modifier.size(40.dp).border(BorderStroke(2.dp, c.textPrimary), CircleShape))
        Box(Modifier.size(32.dp).clip(CircleShape).background(color))
    }
}

@Composable
private fun <T> Grid(items: List<T>, cell: @Composable (T) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        items.chunked(5).forEach { row ->
            Row(Modifier.fillMaxWidth()) {
                row.forEach { Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { cell(it) } }
                repeat(5 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun Cell(label: String, selected: Boolean, onClick: () -> Unit, content: @Composable () -> Unit) {
    val c = OutlawTheme.colors
    Box(
        Modifier.padding(3.dp).size(60.dp).clip(RoundedCornerShape(16.dp))
            .background(if (selected) ObsidianFinesse.tonalFill() else androidx.compose.ui.graphics.Color.Transparent)
            .then(if (selected) Modifier.border(BorderStroke(1.5.dp, c.textPrimary), RoundedCornerShape(16.dp)) else Modifier)
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
private fun <T> OutfitRow(
    title: String, options: List<T>, isSelected: (T) -> Boolean, onPick: (T) -> Unit,
    name: @Composable (T) -> String, preview: (T) -> AgentLook,
) {
    val c = OutlawTheme.colors
    Text(title, style = ObsidianType.caption, color = c.textTertiary, modifier = Modifier.padding(start = 20.dp, top = 8.dp, bottom = 2.dp))
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
        options.forEach { o ->
            Cell(name(o), selected = isSelected(o), onClick = { onPick(o) }) { AgentLookFigure(preview(o), 46.dp, animate = false) }
        }
    }
}

@Composable
internal fun hueName(h: AgentHue): String = stringResource(
    when (h) {
        AgentHue.INDIGO -> R.string.f22c_hue_indigo
        AgentHue.BLUE -> R.string.f22c_hue_blue
        AgentHue.TEAL -> R.string.f22c_hue_teal
        AgentHue.EMERALD -> R.string.f22c_hue_emerald
        AgentHue.AMBER -> R.string.f22c_hue_amber
        AgentHue.CORAL -> R.string.f22c_hue_coral
        AgentHue.PINK -> R.string.f22c_hue_pink
        AgentHue.GRAPHITE -> R.string.f22c_hue_graphite
        AgentHue.VIOLET -> R.string.v020_hue_violet
        AgentHue.SKY -> R.string.v020_hue_sky
    },
)

@Composable
internal fun expressionName(e: FaceExpression): String = stringResource(
    when (e) {
        FaceExpression.CALM -> R.string.f22c_face_calm
        FaceExpression.FOCUSED -> R.string.f22c_face_focused
        FaceExpression.SKEPTICAL -> R.string.f22c_face_skeptical
        FaceExpression.DETERMINED -> R.string.f22c_face_determined
        FaceExpression.SURPRISED -> R.string.f22c_face_surprised
        FaceExpression.HAPPY -> R.string.f22c_face_happy
        FaceExpression.WINK -> R.string.f22c_face_wink
        FaceExpression.GRUMPY -> R.string.f22c_face_grumpy
        FaceExpression.SLEEPY -> R.string.f22c_face_sleepy
        FaceExpression.ANGRY -> R.string.f22c_face_angry
    },
)

@Composable
internal fun shapeName(s: FaceShape): String = stringResource(
    when (s) {
        FaceShape.SQUARE -> R.string.f22c_shape_square
        FaceShape.BUBBLE -> R.string.f22c_shape_bubble
        FaceShape.HEART -> R.string.f22c_shape_heart
        FaceShape.STAR -> R.string.f22c_shape_star
        FaceShape.CLOUD -> R.string.f22c_shape_cloud
        FaceShape.TRIANGLE -> R.string.f22c_shape_triangle
        FaceShape.DROP -> R.string.f22c_shape_drop
        FaceShape.GEAR -> R.string.f22c_shape_gear
        FaceShape.BELL -> R.string.f22c_shape_bell
        FaceShape.GHOST -> R.string.f22c_shape_ghost
    },
)

@Composable
internal fun hatName(h: OutfitHat): String = stringResource(
    when (h) {
        OutfitHat.NONE -> R.string.f22c_none
        OutfitHat.CAP -> R.string.f22c_hat_cap
        OutfitHat.BEANIE -> R.string.f22c_hat_beanie
        OutfitHat.TOP_HAT -> R.string.f22c_hat_top
        OutfitHat.CROWN -> R.string.f22c_hat_crown
        OutfitHat.PARTY -> R.string.f22c_hat_party
    },
)

@Composable
internal fun glassesName(g: OutfitGlasses): String = stringResource(
    when (g) {
        OutfitGlasses.NONE -> R.string.f22c_none
        OutfitGlasses.ROUND -> R.string.f22c_glasses_round
        OutfitGlasses.SQUARE -> R.string.f22c_glasses_square
        OutfitGlasses.SHADES -> R.string.f22c_glasses_shades
        OutfitGlasses.MONOCLE -> R.string.f22c_glasses_monocle
    },
)

@Composable
internal fun accessoryName(a: OutfitAccessory): String = stringResource(
    when (a) {
        OutfitAccessory.NONE -> R.string.f22c_none
        OutfitAccessory.SCARF -> R.string.f22c_acc_scarf
        OutfitAccessory.BOWTIE -> R.string.f22c_acc_bowtie
        OutfitAccessory.HEADPHONES -> R.string.f22c_acc_headphones
        OutfitAccessory.FLOWER -> R.string.f22c_acc_flower
        OutfitAccessory.ANTENNA -> R.string.f22c_acc_antenna
    },
)

/**
 * Guest 11:11Z: a shape / face / colour change morphs live on the preview (crossfade + a small scale-in), in the creator
 * and the avatar editor; instant under reduced motion.
 */
@Composable
internal fun MorphingLookFigure(look: AgentLook, size: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier) {
    val ms = com.jarves.mh.ui.agents.AgentMotion.expressionMs(com.jarves.mh.ui.motion.LocalReducedMotion.current)
    androidx.compose.animation.AnimatedContent(
        targetState = look,
        transitionSpec = {
            (androidx.compose.animation.fadeIn(com.jarves.mh.ui.motion.AgentSpecs.fade(ms)) +
                androidx.compose.animation.scaleIn(com.jarves.mh.ui.motion.AgentSpecs.fade(ms), initialScale = if (ms == 0) 1f else 0.92f)) togetherWith
                androidx.compose.animation.fadeOut(com.jarves.mh.ui.motion.AgentSpecs.fade(ms))
        },
        label = "look-preview",
        modifier = modifier,
    ) { shown -> AgentLookFigure(shown, size, animate = false) }
}

/**
 * OUTLAW 0.2.2 B3 — « Choisir une photo »: the system photo picker (images only), then the picture is cropped to its
 * centred square ([AgentPhoto.centreSquare]), scaled to at most [AgentPhoto.SIZE] px and kept in the app's own files.
 */
@Composable
internal fun PhotoPickRow(look: AgentLook, onPicked: (String) -> Unit) {
    val c = com.jarves.mh.ui.theme.OutlawTheme.colors
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val picker = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            val path = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { savePhoto(ctx, uri) }
            if (path != null) onPicked(path)
        }
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).heightIn(min = 56.dp)
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
            .clickable(role = androidx.compose.ui.semantics.Role.Button) {
                picker.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly))
            }
            .padding(horizontal = 12.dp, vertical = 6.dp).testTag(CUSTOMISE_PHOTO_TAG),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        val p = look.photo
        if (p != null) PhotoAvatar(p, 44.dp)
        else androidx.compose.foundation.layout.Box(
            Modifier.size(44.dp).clip(androidx.compose.foundation.shape.CircleShape).background(c.textPrimary.copy(alpha = 0.06f)),
            contentAlignment = androidx.compose.ui.Alignment.Center,
        ) { androidx.compose.material3.Icon(com.jarves.mh.ui.design.OutlawIcons.Camera, null, tint = c.textSecondary, modifier = Modifier.size(20.dp)) }
        androidx.compose.foundation.layout.Spacer(Modifier.width(12.dp))
        Text(stringResource(if (p != null) R.string.b3v_photo_change else R.string.b3v_photo_pick), color = c.accentText, style = com.jarves.mh.ui.obsidian.ObsidianType.row)
    }
}

const val CUSTOMISE_PHOTO_TAG = "b3-customise-photo"

/** Crops the picked picture to its centred square, at most [AgentPhoto.SIZE] px, as a JPEG in the app's files. */
internal fun savePhoto(ctx: android.content.Context, uri: android.net.Uri): String? = runCatching {
    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    ctx.contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, bounds) }
    var sample = 1
    while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= com.jarves.mh.outlaw.agents.AgentPhoto.SIZE) sample *= 2
    val bmp = ctx.contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }) } ?: return null
    val (x, y, side) = com.jarves.mh.outlaw.agents.AgentPhoto.centreSquare(bmp.width, bmp.height)
    val square = android.graphics.Bitmap.createBitmap(bmp, x, y, side, side)
    val out = if (side > com.jarves.mh.outlaw.agents.AgentPhoto.SIZE) android.graphics.Bitmap.createScaledBitmap(square, com.jarves.mh.outlaw.agents.AgentPhoto.SIZE, com.jarves.mh.outlaw.agents.AgentPhoto.SIZE, true) else square
    val f = com.jarves.mh.outlaw.agents.AgentPhoto.fileFor(ctx.filesDir, uri.lastPathSegment.orEmpty())
    f.outputStream().use { out.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, it) }
    f.absolutePath
}.getOrNull()
