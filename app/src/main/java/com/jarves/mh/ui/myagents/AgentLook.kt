package com.jarves.mh.ui.myagents

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.agents.AgentHue
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.outlaw.agents.AgentShape
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.ui.agents.ClayFigure
import com.jarves.mh.ui.agents.Mascot
import com.jarves.mh.ui.agents.clayPalette
import com.jarves.mh.ui.agents.palette
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.ios.ContinuousCornerShape
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.theme.OutlawTheme
import kotlin.random.Random

const val AGENT_SHAPE_ROW_TAG = "ab2-shape-row"
const val AGENT_COLOUR_ROW_TAG = "ab2-colour-row"

/**
 * 2.0.0-beta2 agents B: how an agent looks. One of the six mascots or a simple clay shape, and a colour: null keeps a
 * mascot's own colours (a shape always has one).
 */
data class AgentLook(
    val mascot: AgentMascot? = AgentMascot.JULES,
    val shape: AgentShape? = null,
    val tint: AgentHue? = null,
    /** 2.2: the hat, glasses and accessory on the mascot (Guest 09:47Z / 09:50Z). */
    val outfit: com.jarves.mh.outlaw.agents.AgentOutfit = com.jarves.mh.outlaw.agents.AgentOutfit(),
    /** 2.2: a shape-and-face avatar (Guest 09:56Z); when set it replaces the mascot or shape above. */
    val face: com.jarves.mh.outlaw.agents.AgentFace? = null,
    /** 0.2.0 audit A2: the ready-made Rétro-ingénierie agent's own flat shape (a soft diamond), offered by no picker. */
    val retro: Boolean = false,
    /** OUTLAW 0.2.2 B2: a full-colour emoji avatar; when set it replaces the face, mascot or shape (never tinted). */
    val emoji: String? = null,
    /** OUTLAW 0.2.2 B3: a photo avatar (an app-private square picture), drawn in a circle; wins over everything else. */
    val photo: String? = null,
) {
    companion object {
        fun of(agent: PersonalAgent): AgentLook {
            val look = AgentLook(
                mascot = AgentMascot.of(agent.mascot),
                shape = AgentShape.of(agent.shape),
                tint = agent.tint?.let { t -> AgentHue.entries.firstOrNull { it.name == t } },
                outfit = agent.outfitLook,
                face = agent.faceLook,
                emoji = agent.emoji?.takeIf { com.jarves.mh.outlaw.agents.AgentEmoji.isEmoji(it) },
                photo = agent.photo?.takeIf { com.jarves.mh.outlaw.agents.AgentPhoto.isPhoto(it) },
            )
            // 0.1.1 (Guest's Stitch review: « fini le rond gris 01 10 »): the ready-made Rétro-ingénierie agent is a character
            // like the six others until the person gives it a look of their own. 0.2.0 audit A2 (one shape per agent): its
            // own soft diamond in graphite — no longer Astra's pill.
            return if (look.photo == null && look.emoji == null && look.mascot == null && look.shape == null && look.face == null && agent.brain == RETRO_BRAIN) RETRO_LOOK else look
        }

        /** The ready-made Rétro-ingénierie agent's Cerveau (READY_MADE_SPECS) and its 3D look. */
        const val RETRO_BRAIN = "retro-ingenierie-autorisee"
        val RETRO_LOOK = AgentLook(null, null, AgentHue.GRAPHITE, retro = true)

        /** « Surprise »: any mascot or shape, any colour (a mascot keeps its own colours one time in three). */
        fun surprise(random: Random = Random.Default): AgentLook {
            val i = random.nextInt(AgentMascot.entries.size + AgentShape.entries.size)
            val hue = AgentHue.CLASSIC[random.nextInt(AgentHue.CLASSIC.size)]
            return if (i < AgentMascot.entries.size) AgentLook(AgentMascot.entries[i], null, if (random.nextInt(3) == 0) null else hue)
            else AgentLook(null, AgentShape.entries[i - AgentMascot.entries.size], hue)
        }
    }
}

/** The look as drawn: the live mascot in its own colours, else the static clay figure in the chosen colour. */
@Composable
fun AgentLookFigure(look: AgentLook, size: Dp, modifier: Modifier = Modifier, animate: Boolean = true, seed: Int? = null) {
    // OUTLAW 0.2.2 B2: an emoji avatar draws itself, full colour, on its neutral tile.
    if (look.photo != null) { PhotoAvatar(look.photo, size, modifier); return }
    if (look.emoji != null) { EmojiAvatar(look.emoji, size, modifier); return }
    val m = look.mascot
    val f = look.face
    when {
        f != null -> com.jarves.mh.ui.agents.FlatAvatar(f, size, modifier, outfit = look.outfit)
        // 0.2.0 ST7 (Stitch): the diamond lives like the others — the animated mascot draws it (floats, leans, blinks;
        // still under reduced motion), Astra lending only her calm motion.
        look.retro -> Mascot(
            AgentMascot.ASTRA, size, modifier, animate = animate, seed = seed, outfit = look.outfit, blinkWhenReduced = false,
            retroColor = (look.tint ?: AgentHue.GRAPHITE).clayPalette().base,
        )
        m != null && look.tint == null -> Mascot(m, size, modifier, animate = animate, seed = seed, contentDescription = m.displayName, outfit = look.outfit)
        m != null -> ClayFigure(look.tint!!.clayPalette(), size, modifier, mascot = m, contentDescription = m.displayName, outfit = look.outfit)
        else -> ClayFigure((look.tint ?: AgentHue.INDIGO).clayPalette(), size, modifier, shape = look.shape ?: AgentShape.CIRCLE, outfit = look.outfit)
    }
}

@Composable
fun AgentHue.label(): String = stringResource(
    when (this) {
        AgentHue.INDIGO -> R.string.ab2_hue_indigo
        AgentHue.BLUE -> R.string.ab2_hue_blue
        AgentHue.TEAL -> R.string.ab2_hue_teal
        AgentHue.EMERALD -> R.string.ab2_hue_emerald
        AgentHue.AMBER -> R.string.ab2_hue_amber
        AgentHue.CORAL -> R.string.ab2_hue_coral
        AgentHue.PINK -> R.string.ab2_hue_pink
        AgentHue.GRAPHITE -> R.string.ab2_hue_graphite
        AgentHue.VIOLET -> R.string.v020_hue_violet
        AgentHue.SKY -> R.string.v020_hue_sky
    },
)

@Composable
fun AgentShape.label(): String = stringResource(
    when (this) {
        AgentShape.CIRCLE -> R.string.ab2_shape_circle
        AgentShape.ROUNDED -> R.string.ab2_shape_rounded
        AgentShape.SQUIRCLE -> R.string.ab2_shape_squircle
    },
)

/**
 * The shape row (six mascots then three shapes, scrolling sideways) and the colour row (« Couleurs d’origine » for a
 * mascot, then the eight colours), each a set of radio buttons; « Surprise » draws one at random.
 */
@Composable
fun AgentLookPicker(look: AgentLook, onChange: (AgentLook) -> Unit, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    Column(modifier.fillMaxWidth().padding(vertical = 12.dp).testTag(MASCOT_PICKER_TAG), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.ab2_look_shape), style = IosType.footnote.copy(fontWeight = FontWeight.W600), color = c.textSecondary, modifier = Modifier.weight(1f))
            Row(
                Modifier.heightIn(min = 32.dp).clip(CircleShape).background(c.textPrimary.copy(alpha = 0.06f))
                    .clickable(role = Role.Button) { onChange(AgentLook.surprise()) }.padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(OutlawIcons.RefreshCw, null, tint = c.textPrimary, modifier = Modifier.size(14.dp))
                Box(Modifier.size(6.dp))
                Text(stringResource(R.string.ab2_look_surprise), style = IosType.footnote.copy(fontWeight = FontWeight.W600), color = c.textPrimary)
            }
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp).testTag(AGENT_SHAPE_ROW_TAG),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AgentMascot.entries.forEach { m ->
                val sel = look.mascot == m
                ShapeTile(sel, m.displayName, if (sel) m.palette().base else c.textPrimary, { onChange(look.copy(mascot = m, shape = null)) }) {
                    AgentLookFigure(AgentLook(m, null, look.tint.takeIf { sel || look.mascot == null }), 40.dp, animate = false, seed = m.ordinal)
                }
            }
            AgentShape.entries.forEach { s ->
                val sel = look.mascot == null && look.shape == s
                val label = s.label()
                ShapeTile(sel, label, (look.tint ?: AgentHue.INDIGO).clayPalette().base, { onChange(AgentLook(null, s, look.tint ?: AgentHue.INDIGO)) }) {
                    AgentLookFigure(AgentLook(null, s, look.tint ?: AgentHue.INDIGO), 40.dp, animate = false)
                }
            }
        }
        Text(stringResource(R.string.ab2_look_colour), style = IosType.footnote.copy(fontWeight = FontWeight.W600), color = c.textSecondary, modifier = Modifier.padding(horizontal = 16.dp))
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp).testTag(AGENT_COLOUR_ROW_TAG),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val m = look.mascot
            if (m != null) {
                val sel = look.tint == null
                val pal = m.palette()
                Swatch(sel, stringResource(R.string.ab2_look_original), Brush.sweepGradient(listOf(pal.light, pal.base, pal.deep, pal.light))) { onChange(look.copy(tint = null)) }
            }
            AgentHue.entries.forEach { h ->
                val pal = h.clayPalette()
                Swatch(look.tint == h, h.label(), Brush.linearGradient(listOf(pal.light, pal.deep))) { onChange(look.copy(tint = h)) }
            }
        }
    }
}

@Composable
private fun ShapeTile(selected: Boolean, label: String, ring: Color, onClick: () -> Unit, content: @Composable () -> Unit) {
    val c = OutlawTheme.colors
    Box(
        Modifier
            .size(56.dp)
            .clip(ContinuousCornerShape(16.dp))
            .background(c.textPrimary.copy(alpha = if (selected) 0.09f else 0.035f))
            .then(if (selected) Modifier.border(2.dp, ring, ContinuousCornerShape(16.dp)) else Modifier)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .semantics { this.selected = selected; contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
private fun Swatch(selected: Boolean, label: String, brush: Brush, onClick: () -> Unit) {
    val c = OutlawTheme.colors
    Box(
        Modifier
            .size(44.dp)
            .clip(CircleShape)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .semantics { this.selected = selected; contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(34.dp).clip(CircleShape)
                .then(if (selected) Modifier.border(2.5.dp, c.textPrimary, CircleShape) else Modifier)
                .padding(if (selected) 4.dp else 0.dp)
                .clip(CircleShape)
                .background(brush),
        )
    }
}

/** OUTLAW 0.2.2 B3: the agent's photo in a circle (Coil 3 reads the app-private file; a soft tile while it loads). */
@Composable
fun PhotoAvatar(path: String, size: Dp, modifier: Modifier = Modifier, running: Boolean = false, contentDescription: String? = null) {
    val c = com.jarves.mh.ui.theme.OutlawTheme.colors
    androidx.compose.foundation.layout.Box(modifier.size(size)) {
        coil3.compose.AsyncImage(
            model = java.io.File(path), contentDescription = contentDescription,
            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
            modifier = Modifier.size(size).clip(androidx.compose.foundation.shape.CircleShape)
                .background(c.textPrimary.copy(alpha = 0.06f)).testTag(PHOTO_AVATAR_TAG),
        )
        if (running) RunningDot(size * 0.26f, Modifier.align(androidx.compose.ui.Alignment.BottomEnd))
    }
}

const val PHOTO_AVATAR_TAG = "b3-photo-avatar"
