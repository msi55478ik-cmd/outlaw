
package com.jarves.mh.ui.connect

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.connect.ConnectorCheck
import com.jarves.mh.outlaw.connect.ConnectorEnv
import com.jarves.mh.outlaw.connect.CustomConnector
import com.jarves.mh.outlaw.connect.CustomConnectorClient
import com.jarves.mh.outlaw.connect.CustomConnectors
import com.jarves.mh.ui.design.ios.ContinuousCornerShape
import com.jarves.mh.ui.design.ios.InsetGroupedRow
import com.jarves.mh.ui.design.ios.InsetGroupedSection
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.design.ios.LargeTitleScaffold
import com.jarves.mh.ui.engines.IosBackLink
import com.jarves.mh.ui.theme.OutlawTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The neutral tile of a custom connector (no brand: a key on graphite). */
@Composable
fun CustomConnectorTile(size: Dp = 29.dp) {
    val c = OutlawTheme.colors
    val shape = ContinuousCornerShape(size * 0.24f)
    Box(
        Modifier.size(size).background(Color(0xFF3A3A3C), shape).let { if (c.isDark) it.border(0.5.dp, c.borderStrong, shape) else it },
        contentAlignment = Alignment.Center,
    ) { Icon(Icons.Outlined.Key, contentDescription = null, tint = Color.White, modifier = Modifier.size(size * 0.6f)) }
}

/** What the person typed in the secure form (the key goes straight to the vault; this object is dropped after). */
class CustomForm(val base: String, val name: String, val header: String, val prefix: String, val key: String)

/** The secure form: address (fixed when an agent named the domain), optional name, the key, and the header it rides in. */
@Composable
fun CustomConnectForm(prefill: String, locked: Boolean, busy: Boolean, onSubmit: (CustomForm) -> Unit) {
    val c = OutlawTheme.colors
    var base by rememberSaveable { mutableStateOf(prefill) }
    var name by rememberSaveable { mutableStateOf("") }
    var header by rememberSaveable { mutableStateOf(CustomConnector.DEFAULT_HEADER) }
    var prefix by rememberSaveable { mutableStateOf(CustomConnector.DEFAULT_PREFIX) }
    var key by remember { mutableStateOf("") }
    var advanced by rememberSaveable { mutableStateOf(false) }
    val valid = CustomConnectors.normalizeBase(base) != null && key.isNotBlank() && CustomConnectors.validHeader(header.trim().ifEmpty { CustomConnector.DEFAULT_HEADER })
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (locked) Text(CustomConnectors.normalizeBase(base) ?: base, style = IosType.body, color = c.textPrimary)
        else PlainField(base, { base = it.trim() }, stringResource(R.string.cb2_custom_url), keyboard = KeyboardType.Uri, tag = "custom_url")
        if (!locked) PlainField(name, { name = it }, stringResource(R.string.cb2_custom_name), tag = "custom_name")
        SecureKeyField(key, { key = it }, stringResource(R.string.cb2_field_api_key), tag = "custom_key")
        if (advanced) {
            PlainField(header, { header = it.trim() }, stringResource(R.string.cb2_field_mcp_header), tag = "custom_header")
            PlainField(prefix, { prefix = it }, stringResource(R.string.cb2_field_mcp_prefix), tag = "custom_prefix")
        } else {
            Text(
                stringResource(R.string.cb2_custom_header_line, header, prefix.trim().ifEmpty { "—" }),
                style = IosType.footnote, color = c.textSecondary,
                modifier = Modifier.clip(ContinuousCornerShape(8.dp)).padding(vertical = 2.dp),
            )
            CapsuleButton(stringResource(R.string.cb2_custom_advanced), { advanced = true }, filled = false)
        }
        CapsuleButton(
            stringResource(R.string.cb2_custom_save),
            { val f = CustomForm(base, name, header, prefix, key); key = ""; onSubmit(f) },
            Modifier.fillMaxWidth().testTag("custom_save"),
            enabled = valid && !busy,
        )
    }
}

/** Saves [f] in the Coffre and tests it once; the result in plain words. Blocking: call on IO. */
fun saveCustom(env: ConnectorEnv, f: CustomForm, lockedDomain: String? = null): CheckMessage {
    val base = lockedDomain ?: f.base
    return when (val s = env.custom.save(base, f.key.toCharArray(), f.name, f.header, f.prefix)) {
        is CustomConnectorClient.Saved.Invalid -> CheckMessage(false, s.field)
        is CustomConnectorClient.Saved.Ok -> when (val r = env.custom.check(s.connector)) {
            is ConnectorCheck.Ok -> CheckMessage(true, r.account + " · " + r.detail)
            is ConnectorCheck.Failed -> CheckMessage(false, r.reason)
        }
    }
}

/** Connecteurs › « Connecteur personnalisé »: the linked services and the secure form for a new one. */
@Composable
fun CustomConnectorPage(
    connectors: List<CustomConnector>,
    busy: Boolean,
    message: CheckMessage?,
    onSave: (CustomForm) -> Unit,
    onTest: (CustomConnector) -> Unit,
    onRemove: (CustomConnector) -> Unit,
    onBack: () -> Unit,
    /** v22-mcp: the address typed in Connecteurs › « Ajouter une URL ». */
    prefill: String = "",
) {
    val c = OutlawTheme.colors
    BackHandler(onBack = onBack)
    // F2 (audit B #13): « Supprimer » erases the key; it asks first, naming the connector.
    var asking by remember { mutableStateOf<RemoveAsk?>(null) }
    asking?.let { a -> RemoveConfirmDialog(a, onConfirm = { asking = null; a.run() }, onCancel = { asking = null }) }
    LargeTitleScaffold(
        title = stringResource(R.string.cb2_custom_title),
        navigation = { IosBackLink(stringResource(R.string.cb2_connectors_title), onBack = onBack) },
        grouped = true,
    ) {
        item(key = "hero") {
            Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CustomConnectorTile(64.dp)
            }
        }
        if (message != null) item(key = "msg") { StatusLine(message) }
        if (connectors.isNotEmpty()) item(key = "list") {
            InsetGroupedSection(header = stringResource(R.string.cb2_custom_list)) {
                connectors.forEachIndexed { i, x ->
                    InsetGroupedRow(
                        title = x.name,
                        leading = { CustomConnectorTile() },
                        below = {
                            // The address is data, not a state: it goes under the name (full width), so the row's end
                            // stays free and the two capsules keep their natural width (beta2 design M1).
                            Text(
                                com.jarves.mh.ui.design.joinParts(x.baseUrl.removePrefix("https://"), x.header),
                                style = IosType.footnote, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            // beta2 gauntlet design M1: the two capsules wrap to a second line instead of squeezing
                            // « Supprimer » into « Sup pri… »; each label stays on one line at its natural width.
                            CapsulePair(Modifier.padding(top = 8.dp)) {
                                CapsuleButton(stringResource(R.string.cb2_test), { onTest(x) }, Modifier.testTag("custom_test_" + x.slug), filled = false, enabled = !busy, singleLine = true)
                                CapsuleButton(stringResource(R.string.cb2_vault_delete), { asking = RemoveAsk(x.name, RemoveAsk.Kind.CUSTOM) { onRemove(x) } }, Modifier.testTag("custom_delete_" + x.slug), filled = false, danger = true, enabled = !busy, singleLine = true)
                            }
                        },
                        divider = i < connectors.lastIndex,
                        modifier = Modifier.testTag("custom_row_" + x.slug),
                    )
                }
            }
        }
        item(key = "form") {
            InsetGroupedSection(header = stringResource(R.string.cb2_custom_new)) {
                CustomConnectForm(prefill = prefill, locked = false, busy = busy, onSubmit = onSave)
            }
        }
        item(key = "end") { Spacer(Modifier.height(24.dp)) }
    }
}

/**
 * Capsules side by side at their natural width when they all fit, else one under the other — never squeezed
 * (FlowRow measures a child into the space left on the line, which shrank « Supprimer » to a sliver).
 */
@Composable
internal fun CapsulePair(modifier: Modifier = Modifier, gap: androidx.compose.ui.unit.Dp = 8.dp, content: @Composable () -> Unit) {
    androidx.compose.ui.layout.Layout(content, modifier) { measurables, constraints ->
        val gapPx = gap.roundToPx()
        val natural = measurables.map { it.maxIntrinsicWidth(constraints.maxHeight) }
        val fits = natural.sum() + gapPx * (natural.size - 1).coerceAtLeast(0) <= constraints.maxWidth
        val placeables = measurables.mapIndexed { i, m ->
            val w = natural[i].coerceAtMost(constraints.maxWidth)
            m.measure(androidx.compose.ui.unit.Constraints(minWidth = w, maxWidth = w))
        }
        val width = if (fits) placeables.sumOf { it.width } + gapPx * (placeables.size - 1).coerceAtLeast(0) else placeables.maxOfOrNull { it.width } ?: 0
        val height = if (fits) placeables.maxOfOrNull { it.height } ?: 0 else placeables.sumOf { it.height } + gapPx * (placeables.size - 1).coerceAtLeast(0)
        layout(width.coerceIn(constraints.minWidth, constraints.maxWidth), height.coerceIn(constraints.minHeight, constraints.maxHeight)) {
            var x = 0; var y = 0
            placeables.forEach { p ->
                if (fits) { p.placeRelative(x, (height - p.height) / 2); x += p.width + gapPx }
                else { p.placeRelative(0, y); y += p.height + gapPx }
            }
        }
    }
}

@Composable
internal fun StatusLine(m: CheckMessage) {
    val c = OutlawTheme.colors
    Text(
        stringResource(if (m.ok) R.string.cb2_test_ok else R.string.cb2_test_failed).let { head ->
            if (m.text.isNotBlank()) com.jarves.mh.ui.design.joinParts(head, m.text) else head
        },
        style = IosType.footnote,
        color = if (m.ok) okGreen(c.isDark) else c.danger,
        modifier = Modifier.padding(horizontal = 32.dp, vertical = 4.dp).testTag("custom_status"),
    )
}

/**
 * The in-chat secure card for ANY service (```outlaw-connect {"connector":"custom","domain":"api.example.com"}```):
 * « Associer api.example.com », why, then — on « Associer » — the secure form right in the card (address fixed to the
 * domain the agent named). The key goes to the Coffre, never into the transcript; FLAG_SECURE while the form is open.
 */
@Composable
fun CustomAssociateCard(domain: String, why: String, modifier: Modifier = Modifier, preview: CheckMessage? = null, expandedPreview: Boolean = false) {
    val c = OutlawTheme.colors
    val context = LocalContext.current
    val base = remember(domain) { CustomConnectors.normalizeBase(domain) }
    val env = remember { if (preview == null && !expandedPreview) runCatching { ConnectorEnv.forApp(context) }.getOrNull() else null }
    val scope = rememberCoroutineScope()
    var expanded by rememberSaveable(domain) { mutableStateOf(expandedPreview) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf(preview) }
    LaunchedEffect(domain) {
        val e = env ?: return@LaunchedEffect
        if (base != null && result == null) {
            val linked = withContext(Dispatchers.IO) { e.custom.store.all().firstOrNull { it.baseUrl == base }?.takeIf { e.custom.hasKey(it) } }
            if (linked != null) result = CheckMessage(true, linked.host)
        }
    }
    if (expanded && result?.ok != true && env != null) com.jarves.mh.ui.approval.SecureWindow()
    Column(
        modifier
            .fillMaxWidth()
            .clip(ContinuousCornerShape(20.dp))
            .background(if (c.isDark) Color(0xFF1C1C21) else Color.White)
            .border(0.5.dp, c.border, ContinuousCornerShape(20.dp))
            .padding(top = 16.dp, start = 16.dp, end = 16.dp, bottom = if (expanded && result?.ok != true) 0.dp else 16.dp)
            .testTag("associate_card_custom"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CustomConnectorTile(34.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.cb2_associate_kicker), style = IosType.footnote, color = c.textSecondary)
                Text(stringResource(R.string.cb2_associate_title, base?.removePrefix("https://") ?: domain), style = IosType.headline, color = c.textPrimary)
            }
        }
        if (why.isNotBlank()) Text(why, style = IosType.callout.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Content), color = c.textPrimary)
        val r = result
        when {
            base == null -> Text(stringResource(R.string.cb2_custom_bad_domain), style = IosType.footnote, color = c.danger)
            r?.ok == true -> Text(stringResource(R.string.cb2_custom_linked), style = IosType.footnote.copy(), color = okGreen(c.isDark), modifier = Modifier.testTag("associate_done"))
            !expanded -> {
                CapsuleButton(stringResource(R.string.cb2_associate_button), { expanded = true }, Modifier.fillMaxWidth().testTag("associate_button"))
            }
            else -> {
                if (r != null) Text(com.jarves.mh.ui.design.joinParts(stringResource(R.string.cb2_test_failed), r.text), style = IosType.footnote, color = c.danger)
                Box(Modifier.fillMaxWidth().padding(horizontal = 0.dp)) {
                    CustomConnectForm(prefill = base, locked = true, busy = busy) { f ->
                        val e = env ?: return@CustomConnectForm
                        busy = true
                        scope.launch {
                            result = withContext(Dispatchers.IO) { runCatching { saveCustom(e, f, lockedDomain = base) }.getOrElse { CheckMessage(false, com.jarves.mh.outlaw.vault.VaultMask.scrub(it.message.orEmpty()).take(160)) } }
                            busy = false
                        }
                    }
                }
            }
        }
    }
}
