package com.jarves.mh.ui.v021.plugins

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.ui.connect.CapsuleButton
import com.jarves.mh.ui.connect.RemoteTile
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.ios.ContinuousCornerShape
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.theme.OutlawTheme
import kotlinx.coroutines.launch
import org.json.JSONObject

/** OUTLAW 0.2.1 n°7: the agent's ```outlaw-plugin {"id":…,"why":…} block — a plugin it would need, proposed in the thread. */
data class PluginProposal(val id: String, val why: String) {
    companion object {
        const val LANG = "outlaw-plugin"

        fun parse(code: String): PluginProposal? = runCatching {
            val o = JSONObject(code.trim())
            val id = o.getString("id").trim().lowercase()
            val why = o.optString("why").trim().replace(Regex("\\s+"), " ").take(240)
            PluginProposal(id, why).takeIf { id in PluginCatalog.KNOWN_IDS && why.isNotEmpty() }
        }.getOrNull()
    }
}

const val PROPOSAL_ADD_TAG = "v021p-proposal-add"
const val PROPOSAL_LATER_TAG = "v021p-proposal-later"

private val cardShape = ContinuousCornerShape(16.dp)

@Composable
internal fun CardFrame(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val c = OutlawTheme.colors
    Column(
        modifier.fillMaxWidth().padding(vertical = 6.dp)
            .background(c.surfaceRaised, cardShape).border(0.5.dp, c.border, cardShape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) { content() }
}

/**
 * « <Plugin> aiderait pour ça »: its logo, the agent's reason, « Pas maintenant » and the emerald « Ajouter ». Adding is
 * the same path as the catalogue (switched on, sign-in in the browser) and only ever on the person's tap. Tapping the
 * card opens the plugin's page when the chat can.
 */
@Composable
fun PluginProposalCard(proposal: PluginProposal, scope: String?, host: V021PluginHost?) {
    val c = OutlawTheme.colors
    val plugin = host?.let { PluginCatalog.byId(it.plugins, proposal.id) }
    val name = plugin?.name ?: PluginCatalog.KNOWN_IDS[proposal.id] ?: return
    var later by rememberSaveable(scope, proposal.id) { mutableStateOf(false) }
    val status = if (plugin != null && host != null) host.status(plugin.id) else PluginStatus.AVAILABLE
    if (later && !status.added) {
        Text(
            stringResource(R.string.v021p_propose_later, name), style = IosType.footnote, color = c.textSecondary,
            modifier = Modifier.padding(vertical = 6.dp),
        )
        return
    }
    val spoken = stringResource(R.string.v021p_propose_a11y, name, proposal.why)
    // Without the app's navigation, the page opens over the chat (back closes it).
    var sheet by rememberSaveable(scope, proposal.id) { mutableStateOf(false) }
    if (sheet && plugin != null) PluginSheet(plugin.id) { sheet = false }
    CardFrame {
        Row(
            Modifier.fillMaxWidth()
                .let { m ->
                    val o = host?.open
                    when {
                        plugin == null -> m
                        o != null -> m.clickable(role = Role.Button) { o(plugin) }
                        else -> m.clickable(role = Role.Button) { sheet = true }
                    }
                }
                .semantics(mergeDescendants = true) { contentDescription = spoken },
            verticalAlignment = Alignment.Top,
        ) {
            RemoteTile(plugin?.preset ?: proposal.id, name, 36.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.v021p_propose_title, name), style = IosType.body.copy(fontWeight = FontWeight.W600), color = c.textPrimary)
                Text(proposal.why, style = IosType.subheadline.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Content), color = c.textSecondary, maxLines = 4, overflow = TextOverflow.Ellipsis)
            }
        }
        if (plugin != null && host != null) {
            Spacer(Modifier.size(10.dp))
            if (status.added) {
                Row(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically) {
                    Icon(OutlawIcons.CheckCircle, null, tint = c.accentText, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (status == PluginStatus.ACTIVE || status == PluginStatus.DISABLED) stringResource(R.string.v021p_propose_added, name) else statusWord(status),
                        style = IosType.subheadline, color = c.textSecondary,
                    )
                }
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    CapsuleButton(stringResource(R.string.v021p_not_now), { later = true }, Modifier.testTag(PROPOSAL_LATER_TAG), filled = false, singleLine = true)
                    CapsuleButton(stringResource(R.string.v021p_add), { host.add(plugin) }, Modifier.testTag(PROPOSAL_ADD_TAG), singleLine = true)
                }
            }
        }
    }
}
