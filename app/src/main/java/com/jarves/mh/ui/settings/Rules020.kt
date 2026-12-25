package com.jarves.mh.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.tool.HumanRules
import com.jarves.mh.outlaw.tool.HumanRules.Action
import com.jarves.mh.outlaw.tool.HumanRules.Computer
import com.jarves.mh.outlaw.tool.HumanRules.ComputerMode
import com.jarves.mh.outlaw.tool.HumanRules.Decision
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.ios.InsetGroupedRow
import com.jarves.mh.ui.design.ios.InsetGroupedSection
import com.jarves.mh.ui.theme.OutlawTheme

const val RULES_SECTION_TAG = "v020-rules"
const val RULES_ADD_TAG = "v020-rules-add"
const val RULES_COMPUTERS_TAG = "v020-rules-computers"

/** 0.2.0 AA1: « aller sur Internet », « lire mes mails »… — the end of « Quand il veut … ». */
@Composable
fun Action.rulePhrase(): String = stringResource(
    when (this) {
        Action.WEB -> R.string.v020_ra_web
        Action.MAIL_READ -> R.string.v020_ra_mail_read
        Action.MAIL_WRITE -> R.string.v020_ra_mail_write
        Action.CALENDAR -> R.string.v020_ra_calendar
        Action.EDIT_FILES -> R.string.v020_ra_edit
        Action.DELETE_FILES -> R.string.v020_ra_delete
        Action.RUN_COMMANDS -> R.string.v020_ra_run
        Action.PUBLISH -> R.string.v020_ra_publish
        Action.PHONE_APPS -> R.string.v020_ra_apps
        Action.NEW_AGENT -> R.string.v020_ra_agent
        Action.SEND_FILE -> R.string.v020_ra_send_file
    },
)

@Composable
fun Decision.ruleLabel(): String = stringResource(if (this == Decision.ASK) R.string.v020_rule_ask else R.string.v020_rule_refuse)

@Composable
private fun ComputerMode.modeLabel(): String = stringResource(if (this == ComputerMode.ASK) R.string.v020_cmode_ask else R.string.v020_cmode_never)

/** 0.2.0 Y4: the « Équipe » switch row. */
const val TEAM_TALK_TAG = "v020-team-talk"

/**
 * 0.2.0 AA1/AA3: « Règles » — one row per rule (« Quand il veut aller sur Internet · Refuser »); a tap opens the two
 * choices inline (Demander d’abord / Refuser) and « Supprimer la règle ». There is no « Autoriser ». Then « Par
 * ordinateur »: this phone and the online server, « Demander à chaque fois » or « Jamais ».
 */
@Composable
fun HumanRulesSections(
    state: HumanRules.State,
    onSet: (Action, Decision) -> Unit,
    onRemove: (Action) -> Unit,
    onComputer: (Computer, ComputerMode) -> Unit,
) {
    val c = OutlawTheme.colors
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    Column {
        InsetGroupedSection(header = stringResource(R.string.v020_rules_title), modifier = Modifier.testTag(RULES_SECTION_TAG)) {
            state.rules.forEach { r ->
                val isOpen = open == r.action.name
                InsetGroupedRow(
                    title = stringResource(R.string.v020_rules_when, r.action.rulePhrase()),
                    value = r.decision.ruleLabel(),
                    onClick = { open = if (isOpen) null else r.action.name },
                )
                if (isOpen) {
                    Decision.entries.forEach { d ->
                        InsetGroupedRow(
                            title = d.ruleLabel(),
                            modifier = Modifier.testTag("v020-rule-${r.action.name}-${d.name}"),
                            trailing = { if (r.decision == d) Icon(OutlawIcons.Check, null, tint = c.accent, modifier = Modifier.size(18.dp)) },
                            onClick = { onSet(r.action, d); open = null },
                        )
                    }
                    InsetGroupedRow(title = stringResource(R.string.v020_rules_remove), destructive = true, onClick = { onRemove(r.action); open = null })
                }
            }
            val free = Action.entries.filter { a -> state.rules.none { it.action == a } }
            if (state.rules.size < HumanRules.MAX_RULES && free.isNotEmpty()) {
                InsetGroupedRow(
                    title = stringResource(R.string.v020_rules_add),
                    modifier = Modifier.testTag(RULES_ADD_TAG),
                    leading = { Icon(OutlawIcons.Plus, null, tint = c.textSecondary, modifier = Modifier.size(18.dp)) },
                    divider = adding,
                    onClick = { adding = !adding },
                )
                if (adding) free.forEachIndexed { i, a ->
                    InsetGroupedRow(
                        title = stringResource(R.string.v020_rules_when, a.rulePhrase()),
                        modifier = Modifier.testTag("v020-rule-new-${a.name}"),
                        divider = i < free.lastIndex,
                        onClick = { onSet(a, Decision.ASK); adding = false; open = a.name },
                    )
                }
            }
        }
        InsetGroupedSection(header = stringResource(R.string.v020_rules_computers), modifier = Modifier.testTag(RULES_COMPUTERS_TAG)) {
            Computer.entries.forEachIndexed { i, k ->
                val mode = state.modeOf(k)
                val isOpen = open == k.name
                InsetGroupedRow(
                    title = stringResource(if (k == Computer.PHONE) R.string.v020_computer_phone else R.string.v020_computer_cloud),
                    value = mode.modeLabel(),
                    divider = isOpen || i < Computer.entries.lastIndex,
                    onClick = { open = if (isOpen) null else k.name },
                )
                if (isOpen) ComputerMode.entries.forEach { m ->
                    InsetGroupedRow(
                        title = m.modeLabel(),
                        modifier = Modifier.testTag("v020-computer-${k.name}-${m.name}"),
                        trailing = { if (mode == m) Icon(OutlawIcons.Check, null, tint = c.accent, modifier = Modifier.size(18.dp)) },
                        onClick = { onComputer(k, m); open = null },
                    )
                }
            }
        }
        // 0.2.0 Y4: « Les agents peuvent s’écrire entre eux » (on by default; off = no delegation is relayed).
        val ctx = androidx.compose.ui.platform.LocalContext.current
        var talk by androidx.compose.runtime.remember { mutableStateOf(com.jarves.mh.outlaw.agents.AgentTalk.enabled(ctx)) }
        InsetGroupedSection(header = stringResource(R.string.v020_team_section)) {
            InsetGroupedRow(
                title = stringResource(R.string.v020_team_talk),
                modifier = Modifier.testTag(TEAM_TALK_TAG),
                trailing = { com.jarves.mh.ui.design.ios.OutlawSwitch(checked = talk, onCheckedChange = null) },
                divider = false,
                onClick = { talk = !talk; com.jarves.mh.outlaw.agents.AgentTalk.set(ctx, talk) },
            )
        }
    }
}
