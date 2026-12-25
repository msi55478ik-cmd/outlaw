package com.jarves.mh.ui.connect

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.connect.ConnectorEnv
import com.jarves.mh.outlaw.connect.ConnectorId
import com.jarves.mh.outlaw.connect.CoffreKeys
import com.jarves.mh.outlaw.connect.KeyDetector
import com.jarves.mh.ui.design.TextButton
import com.jarves.mh.ui.design.ios.ContinuousCornerShape
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.theme.OutlawTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch

/**
 * The agent asks for a connection with an « Associer » card (Guest's ref), never by asking for a key in the chat:
 * the brand tile, « Associer GitHub », why, and the button that opens Connecteurs on that connector's secure page.
 */
@Composable
fun ConnectorAssociateCard(
    id: ConnectorId,
    why: String,
    modifier: Modifier = Modifier,
    access: com.jarves.mh.outlaw.connect.AgentConnectBrief.Access = com.jarves.mh.outlaw.connect.AgentConnectBrief.Access.NEW,
) {
    val expired = access == com.jarves.mh.outlaw.connect.AgentConnectBrief.Access.EXPIRED
    val missing = access == com.jarves.mh.outlaw.connect.AgentConnectBrief.Access.MISSING_RIGHT
    val c = OutlawTheme.colors
    val open = LocalOpenConnectors.current
    Column(
        modifier
            .fillMaxWidth()
            .clip(ContinuousCornerShape(20.dp))
            .background(if (c.isDark) Color(0xFF1C1C21) else Color.White)
            .border(0.5.dp, c.border, ContinuousCornerShape(20.dp))
            .padding(16.dp)
            .testTag("associate_card_" + id.slot),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ConnectorTile(id, 34.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(if (expired) R.string.v020_conn_expired else if (missing) R.string.v020_conn_missing else R.string.cb2_associate_kicker),
                    style = IosType.footnote, color = if (expired || missing) c.danger else c.textSecondary,
                )
                Text(stringResource(R.string.cb2_associate_title, connectorTitle(id)), style = IosType.headline, color = c.textPrimary)
            }
        }
        if (why.isNotBlank()) Text(why, style = IosType.callout.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Content), color = c.textPrimary)
        // 0.2.0 V5: a missing right is said plainly — reconnecting alone will not give it.
        if (missing) Text(stringResource(R.string.v020_conn_missing_note, connectorTitle(id)), style = IosType.footnote, color = c.textSecondary, modifier = Modifier.testTag(CONNECT_MISSING_NOTE_TAG))
        CapsuleButton(
            stringResource(if (expired) R.string.v020_conn_reconnect else if (missing) R.string.v020_conn_open else R.string.cb2_associate_button),
            { open?.invoke(id) }, Modifier.fillMaxWidth().testTag("associate_button"), enabled = open != null,
        )
    }
}

const val CONNECT_MISSING_NOTE_TAG = "v020-connect-missing"
const val CONNECTORS_NEEDED_TAG = "v020-connectors-needed"

/** 0.2.0 V1: one card listing every connector the agent needs — one row each, « Associer » opens that one. */
@Composable
fun ConnectorsNeededCard(reqs: List<com.jarves.mh.outlaw.connect.AgentConnectBrief.Request>, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    val open = LocalOpenConnectors.current
    Column(
        modifier.fillMaxWidth().clip(ContinuousCornerShape(20.dp)).background(if (c.isDark) Color(0xFF1C1C21) else Color.White)
            .border(0.5.dp, c.border, ContinuousCornerShape(20.dp)).padding(16.dp).testTag(CONNECTORS_NEEDED_TAG),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(stringResource(R.string.v020_conn_needed, reqs.size), style = IosType.headline, color = c.textPrimary)
        reqs.firstOrNull()?.why?.takeIf { it.isNotBlank() }?.let { Text(it, style = IosType.callout.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Content), color = c.textPrimary) }
        reqs.forEach { r ->
            val id = r.id ?: return@forEach
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                ConnectorTile(id, 30.dp)
                Spacer(Modifier.width(10.dp))
                Text(connectorTitle(id), style = IosType.body, color = c.textPrimary, modifier = Modifier.weight(1f))
                androidx.compose.material3.TextButton(onClick = { open?.invoke(id) }, enabled = open != null, modifier = Modifier.sizeIn(minHeight = 48.dp)) {
                    Text(stringResource(R.string.cb2_associate_button), color = c.accent)
                }
            }
        }
    }
}

/**
 * A message about to leave the composer with a key in it: the person chooses « Mettre dans le Coffre » (each key goes
 * to `vault:keys/<domain>`, the message leaves with the mask instead), « Envoyer sans la clé » (masked, nothing
 * stored) or « Annuler » (nothing sent; the text stays theirs). A message with no key passes straight through.
 */
class KeyPasteGuard(private val sendNow: (String) -> Unit) {
    var pending by mutableStateOf<String?>(null)
        private set

    /**
     * beta2 gauntlet (code S8): the text « Annuler » handed back. The composer clears itself the moment it calls
     * [send]; it takes this back ([takeReturned]) so the message is not lost.
     */
    var returned by mutableStateOf<String?>(null)
        private set

    fun takeReturned(): String? = returned.also { returned = null }

    fun send(text: String) {
        if (KeyDetector.containsKey(text)) pending = text else sendNow(text)
    }

    /**
     * v21 (beta2 R2 code S8): « Mettre dans le Coffre » stores every key FIRST (off the main thread) and sends the masked
     * message only once all of them are in the Coffre. If a store fails, nothing is sent: the person is told
     * ([onStoreFailed]) and gets the text back like « Annuler », so the key is never in neither place. Keys stored before
     * a failing one stay in the Coffre (critic R1 S5): storing them is exactly what the person asked for, each provider's
     * slot takes the pasted key as « Mettre dans le Coffre » always did, and nothing leaves the phone.
     */
    @OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class) // the store must finish even if the dialog's screen leaves
    internal fun resolve(store: Boolean, env: ConnectorEnv?, onStoreFailed: () -> Unit = {}, io: kotlin.coroutines.CoroutineContext = Dispatchers.IO) {
        val text = pending ?: return
        pending = null
        if (!store) { sendNow(KeyDetector.redact(text)); return }
        val found = KeyDetector.find(text)
        GlobalScope.launch(Dispatchers.Main.immediate) {
            val ok = env != null && kotlinx.coroutines.withContext(io) {
                found.all { f -> runCatching { env.vault.store(CoffreKeys.NS, f.kind.domain, f.kind.domain, f.value.toCharArray(), f.kind.domain) }.isSuccess }
            }
            if (ok) sendNow(KeyDetector.redact(text)) else { returned = text; onStoreFailed() }
        }
    }

    internal fun cancel() { returned = pending; pending = null }
}

/**
 * The guard of the chat composer, so the composer can take back a message the person kept with « Annuler ».
 * v21 (beta2 R2 code S9): the app's guard lives in the ViewModel (memory only, never saved state or disk), so a rotation
 * while the dialog is open keeps the message.
 */
val LocalKeyPasteGuard = androidx.compose.runtime.staticCompositionLocalOf<KeyPasteGuard?> { null }

@Composable
fun rememberKeyPasteGuard(sendNow: (String) -> Unit): KeyPasteGuard = remember(sendNow) { KeyPasteGuard(sendNow) }

@Composable
fun KeyPasteGuardDialog(guard: KeyPasteGuard) {
    val text = guard.pending ?: return
    val c = OutlawTheme.colors
    val context = LocalContext.current
    val domains = remember(text) { KeyDetector.find(text).map { it.kind.domain }.distinct() }
    AlertDialog(
        onDismissRequest = { guard.cancel() },
        title = { Text(stringResource(R.string.cb2_paste_guard_title)) },
        text = { Text(stringResource(R.string.cb2_paste_guard_body, domains.joinToString(", "))) },
        confirmButton = {
            val failed = stringResource(R.string.cb2_paste_guard_store_failed)
            TextButton(
                onClick = {
                    val app = context.applicationContext // the store can outlive this dialog's Activity (critic R1 N2)
                    guard.resolve(true, runCatching { ConnectorEnv.forApp(context) }.getOrNull(), onStoreFailed = {
                        android.widget.Toast.makeText(app, failed, android.widget.Toast.LENGTH_LONG).show()
                    })
                },
                modifier = Modifier.testTag("paste_guard_store"),
            ) {
                Text(stringResource(R.string.cb2_paste_guard_store), color = c.accentText)
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { guard.cancel() }, modifier = Modifier.testTag("paste_guard_cancel")) { Text(stringResource(R.string.cb2_cancel), color = c.textPrimary) }
                TextButton(onClick = { guard.resolve(false, null) }, modifier = Modifier.testTag("paste_guard_redact")) { Text(stringResource(R.string.cb2_paste_guard_redact), color = c.textPrimary) }
            }
        },
        containerColor = c.surfaceRaised,
        titleContentColor = c.textPrimary,
        textContentColor = c.textSecondary,
    )
}
