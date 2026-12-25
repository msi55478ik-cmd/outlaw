package com.jarves.mh.ui.engines

import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.R
import com.jarves.mh.ui.*

import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.selection.selectable
import com.jarves.mh.ui.design.TypeScale
import com.jarves.mh.ui.design.Radius
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import com.jarves.mh.ui.design.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import com.jarves.mh.ui.design.TextButton
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarves.mh.ui.design.Space
import com.jarves.mh.ui.theme.OutlawTheme
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.material.icons.outlined.AccountCircle
import com.jarves.mh.runtime.AntigravityAuthStatus
import com.jarves.mh.ui.theme.PocketOrange

/**
 * Modern Antigravity Configuration Bento Card.
 */
@Composable
internal fun AntigravityEngineSection(
    state: AppUiState,
    code: String,
    onCode: (String) -> Unit,
    onStartLogin: () -> Unit,
    onSubmitCode: () -> Unit,
    onLogout: () -> Unit,
    onRefreshModels: () -> Unit,
    onOpenModelSheet: () -> Unit,
    onSetEffort: (String) -> Unit,
    onTest: () -> Unit,
    onSwitchAccount: (() -> Unit)? = null,
    onSkipAccountCheck: (() -> Unit)? = null,
    keyActions: AgyKeyActions = AgyKeyActions(),
    /** S1 « Moteurs »: the 403 card is drawn above the whole section (first thing the person sees), not under the test. */
    accountBlockOnTop: Boolean = false,
) {
    @Suppress("DEPRECATION") // B0: LocalClipboard (suspend) migration is lane T/M work, not a mechanical bump
    val clipboard = LocalClipboardManager.current
    val auth = state.antigravityAuth
    // FL6: agy runs on the Gemini key: the key row stands where the Google account row was.
    val keyActive = state.agyKey.active

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = Radius.shapeM,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (!keyActive) {
                Text(stringResource(R.string.st_google_account), style = MaterialTheme.typography.titleSmall, color = OutlawTheme.colors.textPrimary)
                // Google Account Row. Large text (minor 5): "Déconnecter" moves under the email so the
                // address and "Connecté avec Google" keep the full width instead of truncating beside it.
                val stackAccount = LocalDensity.current.fontScale >= 1.3f
                val signedIn = auth.status == AntigravityAuthStatus.SIGNED_IN
                val disconnect: @Composable (Modifier) -> Unit = { m ->
                    Box(
                        modifier = m
                            .heightIn(min = 48.dp)
                            .clip(Radius.shapeS)
                            .clickable(role = Role.Button) { onLogout() }
                            .padding(horizontal = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            stringResource(R.string.st_disconnect),
                            fontSize = TypeScale.caption,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Column(Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Outlined.AccountCircle, null, Modifier.size(24.dp), tint = OutlawTheme.colors.textSecondary)
                        Spacer(Modifier.width(Space.s3))
                        Column(Modifier.weight(1f)) {
                            val email = auth.accountEmail
                            Text(
                                email ?: if (signedIn) stringResource(R.string.st_connected) else stringResource(R.string.st_not_signed_in),
                                fontWeight = FontWeight.SemiBold,
                                fontSize = TypeScale.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = if (stackAccount) 2 else 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                if (signedIn) stringResource(R.string.st_connected_with_google) else stringResource(R.string.st_required_for_antigravity),
                                fontSize = TypeScale.caption,
                                color = OutlawTheme.colors.textSecondary,
                            )
                        }
                        if (signedIn && !stackAccount) disconnect(Modifier)
                    }
                    // Aligned with the text column (24 dp icon + gap), minus the button's own inset.
                    if (signedIn && stackAccount) disconnect(Modifier.padding(start = 24.dp + Space.s3 - 8.dp))
                }

                // Authentication actions if not signed in
                if (auth.status != AntigravityAuthStatus.SIGNED_IN && !auth.message.isNullOrBlank()) {
                    Text(
                        auth.message,
                        fontSize = TypeScale.labelMedium,
                        color = if (auth.status == AntigravityAuthStatus.ERROR) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                when (auth.status) {
                    AntigravityAuthStatus.STARTING, AntigravityAuthStatus.COMPLETING -> {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    AntigravityAuthStatus.AWAITING_CODE -> {
                        auth.authorizationUrl?.let { url ->
                            OutlinedButton(
                                onClick = { clipboard.setText(AnnotatedString(url)) },
                                modifier = Modifier.fillMaxWidth(),
                                shape = Radius.shapeM,
                            ) {
                                Text(stringResource(R.string.st_copy_google_signin_url))
                            }
                        }
                        OutlinedTextField(
                            value = code,
                            onValueChange = onCode,
                            label = { Text(stringResource(R.string.st_one_time_auth_code)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            shape = Radius.shapeM,
                        )
                        Button(
                            onClick = onSubmitCode,
                            enabled = code.isNotBlank(),
                            modifier = Modifier.fillMaxWidth(),
                            shape = Radius.shapeM,
                        ) {
                            Text(stringResource(R.string.st_complete_signin))
                        }
                    }
                    AntigravityAuthStatus.SIGNED_OUT, AntigravityAuthStatus.ERROR -> {
                        Button(
                            onClick = onStartLogin,
                            modifier = Modifier.fillMaxWidth(),
                            shape = Radius.shapeM,
                        ) {
                            Text(if (auth.status == AntigravityAuthStatus.ERROR) stringResource(R.string.st_reconnect_google) else stringResource(R.string.agent_google_signin))
                        }
                    }
                    AntigravityAuthStatus.SIGNED_IN -> {}
                }
                // FL6: the Gemini key, a collapsed fallback under the Google sign-in (never the default);
                // hidden while a Google sign-in is in progress.
                if (auth.status == AntigravityAuthStatus.SIGNED_OUT || auth.status == AntigravityAuthStatus.ERROR ||
                    auth.status == AntigravityAuthStatus.SIGNED_IN
                ) {
                    GeminiKeySection(state.agyKey, keyActions)
                }
                var diagnosticsOpen by remember { mutableStateOf(false) }
                if (auth.status != AntigravityAuthStatus.SIGNED_IN || diagnosticsOpen) {
                    Text(
                        stringResource(R.string.hci_diag_open),
                        fontSize = TypeScale.labelMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .heightIn(min = 48.dp) // FL6 a11y: 48 dp target
                            .clickable { diagnosticsOpen = true }
                            .padding(vertical = 14.dp),
                    )
                }
                if (diagnosticsOpen) AgentDiagnosticsDialog(onDismiss = { diagnosticsOpen = false })
            } else {
                GeminiKeySection(state.agyKey, keyActions)
            }
            // v22-ag « Ordinateur cloud »: Google's Antigravity agent in a Google-hosted VM (Gemini API key; preview).
            com.jarves.mh.ui.agy.AgyCloudSection(Modifier.padding(top = 12.dp), keyState = state.agyKey, projectKey = state.activeProject?.id, onAddKey = { keyActions.onExpand(true) })

            if (auth.status == AntigravityAuthStatus.SIGNED_IN || keyActive) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

                // Active Intelligence Model Tile
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            stringResource(R.string.st_active_intelligence_model),
                            fontSize = TypeScale.caption,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clickable(enabled = !state.antigravityModelsLoading) { onRefreshModels() }
                                .sizeIn(minWidth = 48.dp, minHeight = 48.dp) // D8 a11y: 48 dp target
                                .padding(start = 6.dp, top = 2.dp, bottom = 2.dp),
                        ) {
                            if (state.antigravityModelsLoading) {
                                CircularProgressIndicator(Modifier.size(11.dp), strokeWidth = 1.4.dp)
                                Spacer(Modifier.width(4.dp))
                            }
                            Text(
                                stringResource(R.string.st_sync),
                                fontSize = TypeScale.caption,
                                color = PocketOrange,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        shape = Radius.shapeS,
                        color = OutlawTheme.colors.surfaceRaised,
                        border = BorderStroke(1.dp, OutlawTheme.colors.border),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenModelSheet() }
                            .testTag("engine_model_row_agy"),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {

                            Column(Modifier.weight(1f)) {
                                val currentModel = state.antigravityModel.ifBlank { stringResource(R.string.st_select_model_placeholder) }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        if (state.antigravityModel.isBlank()) currentModel else ModelNames.parse(currentModel).label,
                                        modifier = Modifier.weight(1f),
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = TypeScale.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                // 0.2.2 n°3 (Guest's screenshot): no raw model id (« gemini-3.8-flash-low ») under its name.
                            }
                            Spacer(Modifier.width(6.dp))
                            Icon(
                                Icons.Outlined.KeyboardArrowDown,
                                contentDescription = stringResource(R.string.st_choose_model),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                // Minor 6: the same effort rule as the model sheet (only the steps this model has).
                val efforts = remember(state.antigravityModels, state.antigravityModel) {
                    effortsFor(state.antigravityModels, state.antigravityModel)
                }
                if (efforts.size > 1) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

                // Effort: the model sheet's labels and words (M13); only Max is captioned as the deepest.
                if (efforts.size > 1) Column(modifier = Modifier.fillMaxWidth()) {
                    val c = OutlawTheme.colors
                    Text(
                        stringResource(R.string.chat_effort),
                        style = MaterialTheme.typography.titleSmall,
                        color = c.textPrimary,
                    )
                    Spacer(Modifier.height(Space.s2))
                    com.jarves.mh.ui.design.EqualChipRow(spacing = Space.s2, modifier = Modifier.fillMaxWidth()) {
                        efforts.forEach { effort ->
                            val isSelected = state.antigravityEffort == effort
                            Surface(
                                shape = Radius.shapeS,
                                color = if (isSelected) c.surfaceRaised else Color.Transparent,
                                border = BorderStroke(1.dp, if (isSelected) c.textTertiary else c.border),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .selectable(selected = isSelected, role = androidx.compose.ui.semantics.Role.RadioButton) { onSetEffort(effort) },
                            ) {
                                Box(Modifier.padding(horizontal = Space.s3, vertical = Space.s2), contentAlignment = Alignment.Center) {
                                    Text(
                                        agyEffortLabelRes(effort)?.let { stringResource(it) }.orEmpty(),
                                        maxLines = 1,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (isSelected) c.textPrimary else c.textSecondary,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (auth.status == AntigravityAuthStatus.SIGNED_IN || keyActive) {
                OutlinedButton(
                    onClick = onTest,
                    enabled = state.apiPingStatus != ApiPingStatus.PINGING,
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = Radius.shapeS,
                    border = BorderStroke(1.dp, OutlawTheme.colors.border),
                ) {
                    if (state.apiPingStatus == ApiPingStatus.PINGING) {
                        CircularProgressIndicator(Modifier.size(15.dp), strokeWidth = 1.8.dp, color = PocketOrange)
                        Spacer(Modifier.width(8.dp))
                    } else {
                        Icon(OutlawIcons.RefreshCw, null, Modifier.size(16.dp), tint = PocketOrange)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(
                        if (state.apiPingStatus == ApiPingStatus.PINGING) stringResource(R.string.st_testing_connection) else stringResource(R.string.agent_test_connection),
                        color = PocketOrange,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                if (state.antigravityAccountChecking) {
                    // FL5: one tiny real turn after the sign-in; skippable, never signs out.
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 1.6.dp, color = PocketOrange)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.fl5_account_check), fontSize = TypeScale.caption, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                        if (onSkipAccountCheck != null) {
                            TextButton(onClick = onSkipAccountCheck, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.fl5_account_check_skip)) }
                        }
                    }
                }
                val accountBlock = state.antigravityAccountBlock
                val blockShown = accountBlock != null && !keyActive && state.apiPingStatus != ApiPingStatus.PINGING
                if (accountBlock != null && blockShown && !accountBlockOnTop) {
                    // FL5: Google refused the account: the same card as the chat, agy's words whole.
                    AccountBlockCard(
                        accountBlock,
                        onSwitchAccount = onSwitchAccount,
                        onRetry = onTest,
                        logCard = "agent_account_block",
                        onUseKey = { keyActions.onExpand(true) },
                    )
                } else if (!blockShown) state.apiPingMessage?.takeIf { state.apiPingStatus != ApiPingStatus.IDLE }?.let { message ->
                    Row(verticalAlignment = Alignment.Top) {
                        Icon(
                            if (state.apiPingStatus == ApiPingStatus.FAILED) Icons.Outlined.Warning else Icons.Outlined.CheckCircle,
                            contentDescription = null,
                            tint = if (state.apiPingStatus == ApiPingStatus.FAILED) MaterialTheme.colorScheme.error else Color(0xFF2E9D72),
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(Modifier.width(7.dp))
                        // FL5: agy's words are never cut: folded to 4 lines, "Afficher tout", selectable, links tappable.
                        AgyErrorText(
                            message,
                            style = androidx.compose.material3.LocalTextStyle.current.copy(fontSize = TypeScale.caption, lineHeight = 14.sp),
                            color = if (state.apiPingStatus == ApiPingStatus.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            boxed = false,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

        }
    }
}

@Composable
internal fun AntigravityModelsEmptyState(
    loading: Boolean,
    error: String?,
    signedIn: Boolean,
    onRetry: () -> Unit,
    onSignIn: (() -> Unit)? = null,
) {
    val c = OutlawTheme.colors
    if (loading) {
        // M7: skeleton rows, not a lone spinner.
        Column(Modifier.fillMaxWidth().padding(vertical = Space.s3)) {
            Text(
                stringResource(R.string.hci_models_loading),
                style = MaterialTheme.typography.bodyMedium,
                color = c.textSecondary,
                modifier = Modifier.padding(horizontal = Space.screen, vertical = Space.s2),
            )
            com.jarves.mh.ui.design.SkeletonRows(count = 5)
        }
        return
    }
    Box(Modifier.fillMaxWidth().padding(Space.s5), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Space.s3)) {
            Text(
                error ?: stringResource(if (signedIn) R.string.hci_models_not_loaded else R.string.hci_antigravity_sign_in_for_models),
                style = MaterialTheme.typography.bodyLarge,
                color = c.textSecondary,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            if (!signedIn && onSignIn != null) {
                com.jarves.mh.ui.design.PrimaryButton(text = stringResource(R.string.agent_google_signin), onClick = onSignIn)
            } else {
                com.jarves.mh.ui.design.SecondaryButton(
                    text = stringResource(R.string.hci_models_retry),
                    onClick = onRetry,
                    icon = OutlawIcons.RefreshCw,
                )
            }
        }
    }
}
