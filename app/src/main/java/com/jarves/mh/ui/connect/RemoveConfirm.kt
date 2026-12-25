package com.jarves.mh.ui.connect

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.theme.OutlawType

/**
 * F2 (audit B #13, P1): « Déconnecter » (a key, a mailbox, an MCP server) and « Supprimer » (a custom connector) erased
 * the secret on one tap; only the Coffre asked first. One question now, in the Coffre's own shape
 * ([com.jarves.mh.ui.settings.VaultRemoveConfirm]), naming the service, with the button's own verb.
 */
class RemoveAsk(val name: String, val kind: Kind, val run: () -> Unit) {
    enum class Kind { KEY, MAIL, MCP, CUSTOM }
}

const val REMOVE_CONFIRM_TAG = "connector_remove_confirm"
const val REMOVE_CONFIRM_OK_TAG = "connector_remove_ok"
const val REMOVE_CONFIRM_CANCEL_TAG = "connector_remove_cancel"

@Composable
fun RemoveConfirmDialog(ask: RemoveAsk, onConfirm: () -> Unit, onCancel: () -> Unit) {
    val c = OutlawTheme.colors
    val delete = ask.kind == RemoveAsk.Kind.CUSTOM
    androidx.compose.ui.window.Dialog(onDismissRequest = onCancel) {
        Column(
            Modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(OutlawTheme.radius.lg))
                .background(c.surfaceRaised)
                .padding(20.dp)
                .testTag(REMOVE_CONFIRM_TAG),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(if (delete) R.string.f2_confirm_delete_title else R.string.f2_confirm_disconnect_title, ask.name), style = OutlawType.titleMedium, color = c.textPrimary)
            Text(
                stringResource(
                    when (ask.kind) {
                        RemoveAsk.Kind.MAIL -> R.string.f2_confirm_mail_body
                        RemoveAsk.Kind.MCP -> R.string.f2_confirm_mcp_body
                        RemoveAsk.Kind.KEY, RemoveAsk.Kind.CUSTOM -> R.string.f2_confirm_key_body
                    },
                ),
                style = OutlawType.bodyMedium,
                color = c.textSecondary,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onCancel, modifier = Modifier.testTag(REMOVE_CONFIRM_CANCEL_TAG)) { Text(stringResource(R.string.mcpx_vault_card_cancel), color = c.textPrimary) }
                TextButton(onClick = onConfirm, modifier = Modifier.testTag(REMOVE_CONFIRM_OK_TAG)) {
                    Text(stringResource(if (delete) R.string.cb2_vault_delete else R.string.cb2_disconnect), color = c.danger)
                }
            }
        }
    }
}
