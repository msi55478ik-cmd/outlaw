package com.jarves.mh.ui.approval

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.vault.SecretRequest
import com.jarves.mh.ui.design.OutlawButton
import com.jarves.mh.ui.design.TextButton
import com.jarves.mh.ui.theme.OutlawSpacing
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.theme.OutlawType

/** What the vault card can do: [save] gets the typed characters (the caller stores them and zero-fills the array). */
data class VaultCardActions(
    val save: (SecretRequest, CharArray) -> Unit,
    val cancel: (SecretRequest) -> Unit,
    val connect: (SecretRequest) -> Unit = {},
    /** SEC12 (RV-MCPX S-2): true only when [connect] really starts a sign-in for this request (an OAuth preset). */
    val canConnect: (SecretRequest) -> Boolean = { false },
    /**
     * F5 (AUDIT A P1 #30): [save] that says whether the value reached the vault. False = not stored (the Keystore refused):
     * the card says « Pas enregistrée, réessaie » and stays. Null = [save] is trusted (previews).
     */
    val trySave: ((SecretRequest, CharArray) -> Boolean)? = null,
)

/** SEC12 (RV-MCPX S-2): the OAuth preset an `oauth` request_secret card can sign in to, or null (no live button then). */
object VaultCardOAuth {
    fun presetFor(r: SecretRequest): com.jarves.mh.outlaw.tool.builtin.RemotePresets.Preset? {
        if (r.kind != SecretRequest.Kind.OAUTH) return null
        val oauth = com.jarves.mh.outlaw.tool.builtin.RemotePresets.all.filter { it.auth == com.jarves.mh.outlaw.tool.builtin.RemotePresets.AuthKind.OAUTH }
        val server = r.mcpServer?.trim()
        return if (server != null) oauth.firstOrNull { it.serverName == server || it.id.equals(server, ignoreCase = true) }
        else oauth.firstOrNull { it.id.equals(r.service.trim(), ignoreCase = true) }
    }
}

/**
 * MCPX-A6: the in-chat secure key card (`request_secret`), in the « Te demande » family. A password field (never shown in
 * clear), FLAG_SECURE while it is on screen (no screenshot, no recents thumbnail), and « Mettre au coffre » hands the
 * characters to the vault: the run only gets a handle back.
 */
@Composable
fun VaultCard(request: SecretRequest, actions: VaultCardActions, modifier: Modifier = Modifier, initialValue: String = "") {
    val c = OutlawTheme.colors
    SecureWindow()
    var value by remember(request.id) { mutableStateOf(initialValue) }
    var saveFailed by remember(request.id) { mutableStateOf(false) }
    // 0.2.2: once the key is in the vault the card folds to one line; only its last four characters stay, in memory.
    var savedLast4 by remember(request.id) { mutableStateOf<String?>(null) }
    if (savedLast4 != null) {
        SecureKeySavedLine(request.service, savedLast4, modifier.testTag("vault_card_" + request.kind.name.lowercase()), onEdit = { savedLast4 = null })
        return
    }
    // 0.2.2 (Guest « copie Meta Muse », « prend exemple sur muse et hark »): the compact secure-key card — the service and
    // why, one masked field with « Coller », the lock line, « Annuler » and one emerald « Enregistrer ».
    SecureKeyShell(
        service = request.service,
        why = request.purpose,
        host = request.host,
        from = request.projectName,
        modifier = modifier,
        tag = "vault_card_" + request.kind.name.lowercase(),
    ) {
        if (request.kind == SecretRequest.Kind.OAUTH && actions.canConnect(request)) {
            OutlawButton(
                stringResource(R.string.mcpx_vault_card_oauth, request.service),
                onClick = { actions.connect(request) },
                modifier = Modifier.fillMaxWidth().testTag("vault_card_connect"),
            )
        } else if (request.kind == SecretRequest.Kind.OAUTH) {
            // SEC12 (RV-MCPX S-2): no sign-in exists here for this service — say so instead of a button that does nothing.
            Text(
                stringResource(R.string.sec12_vault_card_oauth_unavailable, request.service),
                style = OutlawType.bodyMedium,
                color = c.textPrimary,
                modifier = Modifier.testTag("vault_card_oauth_unavailable"),
            )
        } else {
            SecureKeyInput(
                value = value,
                onValueChange = { value = it; saveFailed = false },
                placeholder = request.label.ifBlank { stringResource(R.string.mcpx_vault_card_field) },
                tag = "vault_card_field",
            )
            SecureLockLine()
        }
        if (saveFailed) {
            Text(
                stringResource(R.string.f5_vault_not_saved),
                style = OutlawType.bodySmall,
                color = c.danger,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag(VAULT_CARD_ERROR_TAG),
            )
        }
        SecureKeyActions(
            onCancel = { value = ""; actions.cancel(request) },
            onSave = if (request.kind == SecretRequest.Kind.OAUTH) null else ({
                val chars = value.toCharArray()
                val last4 = if (chars.size >= 8) String(chars, chars.size - 4, 4) else ""
                value = ""
                val stored = actions.trySave?.invoke(request, chars) ?: run { actions.save(request, chars); true }
                saveFailed = !stored
                if (stored) savedLast4 = last4
            }),
            saveEnabled = value.isNotBlank(),
            cancelTag = "vault_card_cancel",
            saveTag = "vault_card_save",
        )
    }
}

/** 0.2.0: the same FLAG_SECURE for the connector card's « Stockage sécurisé » sheet (ui.connect). */
@Composable
fun SecureWindowPublic() = SecureWindow()

/** FLAG_SECURE on the activity window while composed (reference-counted); also used by the Coffre (SEC12). */
@Composable
internal fun SecureWindow() {
    val activity = LocalContext.current.findActivity()
    DisposableEffect(activity) {
        // RV-MCPX SHOULD-3 (MCPX-A4-g): reference-counted, so the first of two cards leaving keeps FLAG_SECURE for the other.
        if (activity != null) SecureCount.acquire(activity.window)
        onDispose { if (activity != null) SecureCount.release(activity.window) }
    }
}

private object SecureCount {
    private val held = java.util.WeakHashMap<android.view.Window, IntArray>()
    @Synchronized fun acquire(w: android.view.Window) {
        val n = held.getOrPut(w) { intArrayOf(0) }
        if (n[0]++ == 0) w.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
    @Synchronized fun release(w: android.view.Window) {
        val n = held[w] ?: return
        if (--n[0] <= 0) { held.remove(w); w.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
}

/**
 * MCPX-A4-e: the one set of card actions for every host (Poste, the mission chat). The card stores the value itself and
 * answers the run with a handle; a save failure (Keystore) keeps the request pending instead of crashing (RV SHOULD-4).
 * Also wires the « clé demandée » notification on the approvals channel, posted only while the app is in the background.
 */
@Composable
fun rememberAppVaultCardActions(): VaultCardActions {
    val ctx = LocalContext.current.applicationContext
    return remember(ctx) {
        com.jarves.mh.outlaw.vault.VaultCardBus.onNewRequest = { r -> VaultCardNotifier.post(ctx, r) }
        com.jarves.mh.outlaw.vault.VaultCardBus.onRequestDone = { r -> VaultCardNotifier.cancel(ctx, r) }
        // F5 (AUDIT A P1 #30): a refused save is said on the card (« Pas enregistrée, réessaie »), not only logged.
        val store: (SecretRequest, CharArray) -> Boolean = { r, v ->
            try {
                com.jarves.mh.outlaw.vault.VaultCardBus.storeAndComplete(com.jarves.mh.outlaw.vault.KeystoreSecretVault.forApp(ctx), r, v)
                true
            } catch (e: Exception) {
                android.util.Log.w("Outlaw", "vault save failed: " + e.javaClass.simpleName)
                false
            } finally {
                v.fill('\u0000')
            }
        }
        VaultCardActions(
            save = { r, v -> store(r, v) },
            trySave = store,
            cancel = { r -> com.jarves.mh.outlaw.vault.VaultCardBus.complete(r.id, com.jarves.mh.outlaw.vault.SecretRequestResult.Cancelled) },
            // SEC12 (RV-MCPX S-2): the same browser sign-in as Réglages › Outils › MCP; the card answers « connecté » once
            // the tokens are in the vault (a failed or abandoned sign-in leaves the card, « Annuler » still answers).
            canConnect = { r -> VaultCardOAuth.presetFor(r) != null },
            connect = { r ->
                VaultCardOAuth.presetFor(r)?.let { p ->
                    com.jarves.mh.outlaw.tool.mcp.oauth.McpOAuthAndroid.connect(ctx, p)
                    com.jarves.mh.outlaw.tool.mcp.oauth.McpOAuthAndroid.whenConnected(ctx, p.id) { h ->
                        com.jarves.mh.outlaw.vault.VaultCardBus.complete(r.id, com.jarves.mh.outlaw.vault.SecretRequestResult.OAuthConnected(h))
                    }
                }
            },
        )
    }
}

/** DR-MCPX MUST-2: the same channel and tap target as an approval (opens the asking project); never carries a value. */
object VaultCardNotifier {
    private fun idOf(r: SecretRequest) = 0x5A000000 or (r.id.hashCode() and 0xFFFFFF)

    /**
     * MCPX-A8-a (lint MissingPermission): the same explicit POST_NOTIFICATIONS check as AndroidRunNotifier / ApprovalNotifier,
     * in this method so lint sees it; denied on API 33+ -> nothing posted. [inForeground] is the seam for the foreground rule.
     */
    fun post(context: android.content.Context, r: SecretRequest, inForeground: () -> Boolean = ::appInForeground) {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return
        try {
            if (inForeground()) return
            val nm = androidx.core.app.NotificationManagerCompat.from(context)
            if (!nm.areNotificationsEnabled()) return
            com.jarves.mh.hooks.ApprovalNotifier.ensureChannel(context)
            val strings = com.jarves.mh.ui.AppStrings.context(context)
            val who = r.projectName?.takeIf { it.isNotBlank() } ?: "Outlaw"
            val n = androidx.core.app.NotificationCompat.Builder(context, com.jarves.mh.hooks.ApprovalNotifier.CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(strings.getString(R.string.mcpx_vault_notif_title, who))
                .setContentText(strings.getString(R.string.mcpx_vault_notif_text, r.service))
                .setContentIntent(com.jarves.mh.runtime.ChatRunNotice.openChatIntent(context, r.projectId, null))
                .setAutoCancel(true)
                .build()
            nm.notify(idOf(r), n)
        } catch (e: Exception) {
            android.util.Log.w("Outlaw", "vault notification failed: " + e.javaClass.simpleName)
        }
    }

    private fun appInForeground(): Boolean {
        val me = android.app.ActivityManager.RunningAppProcessInfo()
        android.app.ActivityManager.getMyMemoryState(me)
        return me.importance <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }

    fun cancel(context: android.content.Context, r: SecretRequest) {
        runCatching { androidx.core.app.NotificationManagerCompat.from(context).cancel(idOf(r)) }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** F5: the card's « Pas enregistrée, réessaie » line (tests). */
const val VAULT_CARD_ERROR_TAG = "vault_card_error"
