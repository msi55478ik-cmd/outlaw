package com.jarves.mh.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.jarves.mh.ui.design.ios.ContinuousCornerShape
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.theme.OutlawTheme

const val BOT_EFFORT_SLIDER_TAG = "bot_effort_slider"
const val BOT_MODE_TILE_TAG = "bot_mode_tile_"

/**
 * OUTLAW 0.2.3 — Hermes Bot Mode, the agent's model sheet (x-refs/hermes-mobile-sheet.jpg « Model Settings »,
 * AGENT_SCREENS_023 #25; hermes-agent MIT, layout only): in an agent's chat the effort is a stepped track from the least
 * to the most (Hermes' THINKING Min…Ultra), the fill follows the choice on a spring; every stop is a 48 dp target.
 */
@Composable
internal fun BotEffortSlider(stops: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    val at = stops.indexOfFirst { it.first == selected }.coerceAtLeast(0)
    val target = if (stops.size <= 1) 1f else at / (stops.size - 1).toFloat()
    val fill by animateFloatAsState(target, com.jarves.mh.ui.motion.outlawSpring(com.jarves.mh.ui.motion.OutlawSprings.select), label = "effort")
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag(BOT_EFFORT_SLIDER_TAG)) {
        BoxWithConstraints(Modifier.fillMaxWidth().height(48.dp), contentAlignment = Alignment.CenterStart) {
            val knob = 28.dp
            val track = maxWidth - knob
            Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(c.textPrimary.copy(alpha = 0.08f)))
            Box(Modifier.width(knob / 2 + track * fill).height(6.dp).clip(CircleShape).background(c.accent))
            stops.indices.forEach { i ->
                val x = if (stops.size <= 1) 0.dp else track * (i / (stops.size - 1).toFloat())
                Box(Modifier.offset(x = x + knob / 2 - 2.dp).size(4.dp).clip(CircleShape).background(if (i <= at) c.onAccent.copy(alpha = 0.7f) else c.textTertiary))
            }
            Box(
                Modifier.offset(x = track * fill).size(knob).clip(CircleShape)
                    .background(c.surface).border(0.5.dp, c.border, CircleShape),
            )
            Row(Modifier.fillMaxWidth().fillMaxHeight()) {
                stops.forEach { (id, label) ->
                    Box(
                        Modifier.weight(1f).fillMaxHeight()
                            .selectable(selected = id == selected, role = Role.RadioButton) { onSelect(id) }
                            .semantics { contentDescription = label }
                            .testTag("agy_effort_$id"),
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth()) {
            stops.forEachIndexed { i, (id, label) ->
                Text(
                    label, style = IosType.caption1.copy(fontWeight = if (id == selected) FontWeight.W600 else FontWeight.Normal),
                    color = if (id == selected) c.textPrimary else c.textSecondary, maxLines = 1,
                    textAlign = when (i) { 0 -> TextAlign.Start; stops.lastIndex -> TextAlign.End; else -> TextAlign.Center },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/**
 * The three mode tiles of the Hermes sheet (Thinking / Fast / Approve tiles → Plan / Demander / Auto): icon, title,
 * the one-line meaning; the chosen tile takes a thin ink ring (an accent border or fill is a state colour only: UxAAmberStateOnlyRedTest).
 */
@Composable
internal fun <T> BotModeTiles(items: List<Triple<T, String, ImageVector>>, selected: T, subtitle: @Composable (T) -> String, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    Row(modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEach { (id, title, icon) ->
            val on = id == selected
            Column(
                Modifier.weight(1f).heightIn(min = 96.dp)
                    .clip(ContinuousCornerShape(16.dp))
                    .background(com.jarves.mh.ui.design.ios.IosColors.groupedCellElevated(c))
                    .border(if (on) 1.5.dp else 0.5.dp, if (on) c.textPrimary else c.border, ContinuousCornerShape(16.dp))
                    .selectable(selected = on, role = Role.RadioButton) { onSelect(id) }
                    .padding(12.dp)
                    .testTag(BOT_MODE_TILE_TAG + id.toString()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(icon, null, tint = if (on) c.textPrimary else c.textSecondary, modifier = Modifier.size(20.dp))
                Text(title, style = IosType.subheadline.copy(fontWeight = FontWeight.W600), color = c.textPrimary, maxLines = 1)
                Text(subtitle(id), style = IosType.caption1, color = c.textSecondary, maxLines = 3)
            }
        }
    }
}
