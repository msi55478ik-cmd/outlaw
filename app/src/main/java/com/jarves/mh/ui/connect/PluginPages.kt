package com.jarves.mh.ui.connect

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.connect.PluginGuide
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.ios.InsetGroupedRow
import com.jarves.mh.ui.design.ios.InsetGroupedSection
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.design.ios.LargeTitleScaffold
import com.jarves.mh.ui.engines.IosBackLink
import com.jarves.mh.ui.theme.OutlawTheme

/**
 * 0.2.2 B3 — a plugin's page (ChatGPT plugin page, Hark connector page): the logo, one line of what it does, then
 * « Exemples à essayer ». A tap on an example copies it, ready to paste in any agent's chat.
 */
@Composable
internal fun PluginSummary(text: String) {
    Text(
        text, style = IosType.subheadline, color = OutlawTheme.colors.textSecondary, textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 40.dp, vertical = 4.dp).testTag(PLUGIN_SUMMARY_TAG),
    )
}

internal fun LazyListScope.pluginExamples(examples: List<Int>) {
    if (examples.isEmpty()) return
    item(key = "examples") {
        val c = OutlawTheme.colors
        val clip = LocalClipboardManager.current
        var copied by remember { mutableStateOf(-1) }
        val texts = examples.map { stringResource(it) }
        Column {
            InsetGroupedSection(header = stringResource(R.string.b3p_examples), modifier = Modifier.testTag(PLUGIN_EXAMPLES_TAG)) {
                texts.forEachIndexed { i, t ->
                    InsetGroupedRow(
                        title = t,
                        trailing = {
                            Icon(
                                if (copied == i) OutlawIcons.Check else OutlawIcons.Copy, contentDescription = null,
                                tint = if (copied == i) c.accentText else c.textTertiary, modifier = Modifier.size(18.dp),
                            )
                        },
                        divider = i < texts.lastIndex,
                        onClick = { clip.setText(AnnotatedString(t)); copied = i },
                        modifier = Modifier.testTag("plugin_example_$i"),
                    )
                }
            }
            if (copied >= 0) Text(
                stringResource(R.string.b3p_copied), style = IosType.footnote, color = c.textSecondary,
                modifier = Modifier.padding(horizontal = 32.dp, vertical = 4.dp),
            )
        }
    }
}

/** Access is given once, here (Guest): the plugin's reads never ask again, a send or a change always asks. */
internal fun LazyListScope.pluginConsent(id: com.jarves.mh.outlaw.connect.ConnectorId) {
    item(key = "consent") {
        Text(
            stringResource(R.string.b3p_consent, connectorTitle(id)), style = IosType.footnote, color = OutlawTheme.colors.textSecondary,
            modifier = Modifier.padding(horizontal = 32.dp, vertical = 6.dp).testTag(PLUGIN_CONSENT_TAG),
        )
    }
}

/** A built-in plugin (web, weather, maps): nothing to connect — « Intégré · toujours actif » and its examples. */
@Composable
fun PluginBuiltinPage(b: PluginGuide.Builtin, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    LargeTitleScaffold(
        title = stringResource(b.title),
        navigation = { IosBackLink(stringResource(R.string.cb2_connectors_title), onBack = onBack) },
        grouped = true,
    ) {
        item(key = "hero") {
            Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                BuiltinTile(b, 64.dp)
                PluginSummary(stringResource(b.description))
            }
        }
        item(key = "state") {
            InsetGroupedSection {
                InsetGroupedRow(title = stringResource(R.string.b3p_builtin), divider = false)
            }
        }
        pluginExamples(PluginGuide.examples(b))
        item(key = "end") { Spacer(Modifier.height(24.dp)) }
    }
}

const val PLUGIN_EXAMPLES_TAG = "plugin_examples"
const val PLUGIN_CONSENT_TAG = "plugin_consent"
const val PLUGIN_SUMMARY_TAG = "plugin_summary"
