package com.jarves.mh.ui.myagents

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.outlaw.tool.AgentScope
import com.jarves.mh.outlaw.tool.AgentScopes
import com.jarves.mh.ui.design.OutlawTextField
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.design.ios.OutlawSwitch
import com.jarves.mh.ui.theme.OutlawTheme

const val AGENT_SCOPE_TAG = "v025-agent-scope"

/**
 * 0.2.5 item 10a (Omarchy: confinement) on the agent page, Ordinateur tab: the agent's scope — its project folder and the
 * sites it may reach without asking; anything else is asked, even in Auto. [projectId] is the agent's latest project.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AgentScopeSection(
    projectId: String?,
    folder: String?,
    initial: AgentScope? = null,
    onChange: (AgentScope) -> Unit = { s -> projectId?.let { AgentScopes.store?.set(it, s) } },
) {
    val c = OutlawTheme.colors
    var scope by remember(projectId) { mutableStateOf(initial ?: projectId?.let { AgentScopes.store?.get(it) } ?: AgentScope()) }
    var draft by rememberSaveable(projectId) { mutableStateOf("") }
    fun update(s: AgentScope) { scope = s; onChange(s) }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).background(c.surfaceRaised, RoundedCornerShape(16.dp)).padding(16.dp).testTag(AGENT_SCOPE_TAG),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(stringResource(R.string.v025_scope_title), style = IosType.headline, color = c.textPrimary)
        if (projectId == null) {
            Text(stringResource(R.string.v025_scope_no_project), style = IosType.footnote, color = c.textSecondary)
            return@Column
        }
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.v025_scope_confined), style = IosType.body, color = c.textPrimary, modifier = Modifier.weight(1f))
            OutlawSwitch(checked = scope.confined, onCheckedChange = { update(scope.copy(confined = it)) }, modifier = Modifier.testTag("v025-scope-confined"), contentDescription = stringResource(R.string.v025_scope_confined))
        }
        folder?.let { Text(stringResource(R.string.v025_scope_folder, it), style = IosType.callout, color = c.textPrimary) }
        Text(stringResource(R.string.v025_scope_hosts), style = IosType.footnote.copy(fontWeight = FontWeight.W600), color = c.textSecondary)
        if (scope.hosts.isEmpty()) Text(stringResource(R.string.v025_scope_none), style = IosType.callout, color = c.textSecondary)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            scope.hosts.forEach { h ->
                Text(
                    "$h  ✕", style = IosType.subheadline, color = c.textPrimary,
                    modifier = Modifier.heightIn(min = 40.dp).background(c.background, RoundedCornerShape(20.dp))
                        .clickable(role = Role.Button) { update(scope.copy(hosts = scope.hosts - h)) }.padding(horizontal = 14.dp, vertical = 10.dp),
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlawTextField(draft, { draft = it }, placeholder = stringResource(R.string.v025_scope_host_hint), filled = true, modifier = Modifier.weight(1f).testTag("v025-scope-host"))
            val host = hostOf(draft)
            Text(
                stringResource(R.string.v025_scope_add), style = IosType.callout.copy(fontWeight = FontWeight.W600),
                color = if (host != null) com.jarves.mh.ui.theme.Spatial.accent(c.isDark) else c.textTertiary,
                modifier = Modifier.heightIn(min = 48.dp).clickable(enabled = host != null, role = Role.Button) {
                    host?.let { if (it !in scope.hosts) update(scope.copy(hosts = scope.hosts + it)) }; draft = ""
                }.padding(horizontal = 8.dp, vertical = 14.dp),
            )
        }
        Text(stringResource(R.string.v025_scope_else), style = IosType.footnote, color = c.textSecondary)
    }
}

/** « https://GitHub.com/x » → « github.com »; null when it is not a host. */
fun hostOf(text: String): String? {
    val t = text.trim().lowercase().removePrefix("https://").removePrefix("http://").removePrefix("*.").substringBefore('/').substringBefore(':')
    return t.takeIf { Regex("^[a-z0-9-]+(\\.[a-z0-9-]+)+$").matches(it) }
}

/** The agent's latest project (its scope is that project's). */
fun latestProjectOf(agent: PersonalAgent): String? = agent.tasks.maxByOrNull { it.startedAt }?.projectId
