package com.jarves.mh.ui.v021

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.hooks.ApprovalChoice
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.theme.OutlawTheme

/**
 * OUTLAW 0.2.1 (Guest 2026-11-02 « on doit avoir l'impression d'utiliser antigravity »): Antigravity's « Always proceed »
 * shown the Outlaw way — a small emerald chip above the composer whenever the conversation's project runs in « Auto »
 * (or « Libre »), so the person always sees that actions run without a card, and one tap turns it off (back to
 * « Prudent »). What Auto still asks for is the policy's ([com.jarves.mh.hooks.ApprovalPolicy]): new hosts, deletes
 * outside the project, secrets, payments (always, in every level), sending, phone data, outside paths, push.
 */
data class AutoModeState(val choice: ApprovalChoice, val choose: (ApprovalChoice) -> Unit) {
    fun turnOff() = choose(ApprovalChoice.PRUDENT)
}

/** The levels the composer's shield offers (« Libre » stays in Réglages, behind its warning). */
val SHIELD_CHOICES: List<ApprovalChoice> = listOf(ApprovalChoice.PRUDENT, ApprovalChoice.AUTO, ApprovalChoice.PLAN)

const val SHIELD_CHIP_TAG = "v021_shield_chip"

/** Provided by the app around the workspace; null (tests, previews) draws nothing. */
val LocalAutoMode = staticCompositionLocalOf<AutoModeState?> { null }

const val AUTO_MODE_CHIP_TAG = "v021_auto_chip"

/** True when [choice] lets actions run without a card, the chip's whole condition. */
fun autoChipShown(choice: ApprovalChoice?): Boolean = choice == ApprovalChoice.AUTO || choice == ApprovalChoice.LIBRE

@Composable
fun AutoModeChip(state: AutoModeState?, modifier: Modifier = Modifier) {
    if (state == null) return
    val c = OutlawTheme.colors
    if (!autoChipShown(state.choice)) {
        ShieldChip(state, modifier)
        return
    }
    val label = stringResource(if (state.choice == ApprovalChoice.LIBRE) R.string.appr_level_libre else R.string.appr_level_auto)
    val a11y = stringResource(R.string.v021_auto_chip_a11y, label)
    Surface(
        onClick = { state.turnOff() },
        shape = RoundedCornerShape(50),
        color = c.accentContainer,
        contentColor = c.accentText,
        modifier = modifier
            .heightIn(min = 48.dp)
            .padding(vertical = 6.dp)
            .testTag(AUTO_MODE_CHIP_TAG)
            .semantics(mergeDescendants = true) { contentDescription = a11y; role = Role.Button },
    ) {
        Row(
            Modifier.padding(start = 12.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(OutlawIcons.Zap, contentDescription = null, modifier = Modifier.size(16.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Icon(OutlawIcons.Close, contentDescription = null, modifier = Modifier.size(14.dp))
        }
    }
}

/** Prudent or Plan: a quiet shield chip; its menu turns Auto on (opt-in) or switches to Plan. */
@Composable
private fun ShieldChip(state: AutoModeState, modifier: Modifier) {
    val c = OutlawTheme.colors
    var open by remember { mutableStateOf(false) }
    val label = choiceLabel(state.choice)
    val a11y = stringResource(R.string.v021_shield_a11y, label)
    Box(modifier) {
        Surface(
            onClick = { open = true },
            shape = RoundedCornerShape(50),
            color = androidx.compose.ui.graphics.Color.Transparent,
            contentColor = c.textSecondary,
            border = androidx.compose.foundation.BorderStroke(1.dp, c.border),
            modifier = Modifier
                .heightIn(min = 48.dp)
                .padding(vertical = 6.dp)
                .testTag(SHIELD_CHIP_TAG)
                .semantics(mergeDescendants = true) { contentDescription = a11y; role = Role.Button },
        ) {
            Row(
                Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                // 0.2.7 polish (Guest « pas pro, tu montres des mécanismes »): the shield alone — no « Prudent » word above
                // the composer; the level is in its menu and in TalkBack's label.
                Icon(OutlawIcons.Shield, contentDescription = null, modifier = Modifier.size(16.dp))
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            SHIELD_CHOICES.forEach { choice ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(choiceLabel(choice), color = if (choice == state.choice) c.accentText else c.textPrimary, fontWeight = FontWeight.SemiBold)
                            Text(stringResource(choiceHint(choice)), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
                        }
                    },
                    onClick = { open = false; if (choice != state.choice) state.choose(choice) },
                    modifier = Modifier.heightIn(min = 56.dp),
                )
            }
        }
    }
}

@Composable
private fun choiceLabel(choice: ApprovalChoice): String = stringResource(
    when (choice) {
        ApprovalChoice.PRUDENT -> R.string.appr_level_prudent
        ApprovalChoice.AUTO -> R.string.appr_level_auto
        ApprovalChoice.LIBRE -> R.string.appr_level_libre
        ApprovalChoice.PLAN -> R.string.v021_level_plan
    },
)

private fun choiceHint(choice: ApprovalChoice): Int = when (choice) {
    ApprovalChoice.PRUDENT -> R.string.v021_hint_prudent
    ApprovalChoice.AUTO -> R.string.v021_hint_auto
    ApprovalChoice.LIBRE -> R.string.v021_hint_auto
    ApprovalChoice.PLAN -> R.string.v021_hint_plan
}
