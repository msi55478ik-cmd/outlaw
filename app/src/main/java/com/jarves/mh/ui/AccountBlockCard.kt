package com.jarves.mh.ui

import com.jarves.mh.ui.design.OutlawIcons
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.jarves.mh.ui.design.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.jarves.mh.R
import com.jarves.mh.harness.AgyAccountBlock
import com.jarves.mh.harness.AgyAccountErrors
import com.jarves.mh.ui.design.Radius
import com.jarves.mh.ui.design.Space
import com.jarves.mh.ui.design.foldedBehindShowAll
import com.jarves.mh.ui.theme.OutlawTheme

/**
 * FL5 (first real-phone result): Google refused the signed-in account ("not eligible for
 * Antigravity / Verify your account"). One card for the chat's stop card and the Agent screen:
 * - "Vérifier mon compte" opens agy's own link (else Google's account page, and the card says so);
 * - "Changer de compte" signs out and opens Google's sign-in, only on this explicit tap (0.1.2 rule);
 * - "J'ai vérifié, réessayer" stays secondary, and becomes the main action once the person comes
 *   back from the browser; "Copier le journal" copies agy's whole words with the link.
 * agy's words are shown whole: folded to 4 lines with "Afficher tout", selectable, links tappable.
 * 0.4.1 (critic 5 N-M1, N-M2): the lead and one line, the how-to folded under "Comment faire";
 * "Vérifier mon compte" opens only an allow-listed Google host, named under the button; the Gemini
 * key sits beside it, and leads once the same refusal came back ([AgyAccountBlock.repeated]).
 */
@Composable
internal fun AccountBlockCard(
    block: AgyAccountBlock,
    onSwitchAccount: (() -> Unit)?,
    onRetry: (() -> Unit)?,
    modifier: Modifier = Modifier,
    logCard: String = "account_block",
    /** FL6: "Utiliser une clé API Gemini à la place" (opens the key field); null hides it. */
    onUseKey: (() -> Unit)? = null,
    /** Above the composer: title, one line and the actions only (agy's words stay in the journal). */
    compact: Boolean = false,
    /** Review shots: "Comment faire" already open. */
    startHowOpen: Boolean = false,
) {
    val colors = OutlawTheme.colors
    val context = LocalContext.current
    var openedVerify by rememberSaveable(block.raw) { mutableStateOf(false) }
    var backFromBrowser by rememberSaveable(block.raw) { mutableStateOf(false) }
    var howOpen by rememberSaveable(block.raw) { mutableStateOf(startHowOpen) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { if (openedVerify) backFromBrowser = true }
    val verifyWorded = remember(block.raw) { AgyAccountErrors.mentionsVerification(block.raw) }
    // N-M2: once the same refusal came back, the Gemini key is the way out and leads.
    val keyLeads = block.repeated && onUseKey != null && !backFromBrowser
    Surface(
        shape = Radius.shapeM,
        color = colors.warning.copy(alpha = 0.08f),
        border = BorderStroke(1.dp, colors.warning.copy(alpha = 0.40f)),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(Space.s3), verticalArrangement = Arrangement.spacedBy(Space.s2)) {
            Row(verticalAlignment = Alignment.Top) {
                Icon(Icons.Outlined.VerifiedUser, null, Modifier.padding(top = 2.dp).size(20.dp), tint = colors.warning)
                Spacer(Modifier.width(Space.s2))
                Text(
                    stringResource(if (verifyWorded) R.string.fl5_block_title_verify else R.string.fl5_block_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.textPrimary,
                    modifier = Modifier.semantics { heading() },
                )
            }
            // N-M2: the lead and one line; the how-to, Google's QR/SMS hints and agy's words fold under "Comment faire".
            if (!compact) Text(stringResource(R.string.fl5_block_body), style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
            if (onUseKey != null && block.repeated) {
                Text(
                    stringResource(R.string.fl8_lead_repeated),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (compact) colors.textSecondary else colors.textPrimary,
                )
            } else if (compact) {
                Text(stringResource(R.string.fl5_block_body), style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
            }
            if (!compact) {
                com.jarves.mh.ui.design.DetailsToggle(
                    label = stringResource(R.string.fl8_how),
                    expanded = howOpen,
                    stateOpen = stringResource(R.string.d7_state_expanded),
                    stateClosed = stringResource(R.string.d7_state_collapsed),
                    onToggle = { howOpen = !howOpen },
                )
                if (howOpen) {
                    Text(stringResource(R.string.fl5_block_how), style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                    Text(stringResource(R.string.fl5_block_more), style = MaterialTheme.typography.bodySmall, color = colors.textTertiary)
                    if (block.url == null) {
                        Text(stringResource(R.string.fl5_block_no_link), style = MaterialTheme.typography.bodySmall, color = colors.textTertiary)
                    }
                    // Outlaw 0.1.1 final, item 12: the engine's own words are never drawn — « Copier le journal » carries them.
                }
            }
            val verify: () -> Unit = {
                openedVerify = true
                com.jarves.mh.harness.AgyVerifyReturn.markOpened()
                // N-M1: block.target is always an allow-listed Google link (else Google's account page).
                openInBrowser(context, block.target)
            }
            Column(verticalArrangement = Arrangement.spacedBy(Space.s1)) {
                com.jarves.mh.ui.design.AdaptiveActionRow(spacing = Space.s2) {
                    when {
                        backFromBrowser && onRetry != null -> {
                            com.jarves.mh.ui.design.PrimaryButton(stringResource(R.string.fl5_block_retry_checked), onClick = onRetry, icon = OutlawIcons.RefreshCw)
                            if (onUseKey != null) {
                                com.jarves.mh.ui.design.SecondaryButton(stringResource(R.string.fl8_use_key), onClick = onUseKey, icon = Icons.Outlined.Key)
                            } else {
                                com.jarves.mh.ui.design.SecondaryButton(stringResource(R.string.fl5_block_verify), onClick = verify, icon = Icons.AutoMirrored.Outlined.OpenInNew)
                            }
                        }
                        keyLeads -> {
                            com.jarves.mh.ui.design.PrimaryButton(stringResource(R.string.fl8_use_key), onClick = onUseKey, icon = Icons.Outlined.Key)
                            com.jarves.mh.ui.design.SecondaryButton(stringResource(R.string.fl5_block_verify), onClick = verify, icon = Icons.AutoMirrored.Outlined.OpenInNew)
                        }
                        else -> {
                            com.jarves.mh.ui.design.PrimaryButton(stringResource(R.string.fl5_block_verify), onClick = verify, icon = Icons.AutoMirrored.Outlined.OpenInNew)
                            if (onUseKey != null) {
                                com.jarves.mh.ui.design.SecondaryButton(stringResource(R.string.fl8_use_key), onClick = onUseKey, icon = Icons.Outlined.Key)
                            } else if (onSwitchAccount != null) {
                                com.jarves.mh.ui.design.SecondaryButton(stringResource(R.string.fl5_block_switch), onClick = onSwitchAccount)
                            }
                        }
                    }
                }
                // N-M1: say where "Vérifier mon compte" goes before the tap.
                Text(
                    stringResource(R.string.fl8_opens_on, block.host),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textTertiary,
                    modifier = Modifier.padding(horizontal = Space.s1),
                )
                com.jarves.mh.ui.design.AdaptiveActionRow(spacing = 0.dp, stretchStacked = false) {
                    val switchInMain = !backFromBrowser && !keyLeads && onUseKey == null
                    if (backFromBrowser && onRetry != null && onUseKey != null) {
                        TextButton(onClick = verify, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(stringResource(R.string.fl5_block_verify), color = colors.textSecondary, maxLines = 1)
                        }
                    }
                    if (onSwitchAccount != null && !switchInMain) {
                        TextButton(onClick = onSwitchAccount, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(stringResource(R.string.fl5_block_switch), color = colors.textSecondary, maxLines = 1)
                        }
                    }
                    if (onRetry != null && !backFromBrowser) {
                        TextButton(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(stringResource(R.string.fl5_block_retry_checked), color = colors.textSecondary, maxLines = 1)
                        }
                    }
                    CopyLogButton(logCard, {
                        listOf("reason" to "ACCOUNT_NOT_ELIGIBLE", "link" to block.target, "raw" to block.raw)
                    })
                }
            }
        }
    }
}

/** Opens [url] in the browser (ACTION_VIEW); a phone without one gets the link copied instead. */
internal fun openInBrowser(context: android.content.Context, url: String) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
        clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("url", url))
        android.widget.Toast.makeText(context, context.getString(R.string.fl5_link_copied), android.widget.Toast.LENGTH_LONG).show()
    }
}

/**
 * agy's text with its Google links tappable (LinkAnnotation), the rest plain. 0.4.1 N-M1: agy's
 * words can carry what a prompt-injected repo printed, so a link to any other host (or http, or a
 * userinfo trick) stays plain, selectable text ([AgyAccountErrors.isAllowed]).
 */
internal fun linkified(text: String, linkColor: androidx.compose.ui.graphics.Color): AnnotatedString = buildAnnotatedString {
    val style = TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline))
    var i = 0
    for (m in LINK.findAll(text)) {
        val url = m.value.trimEnd { it in ".,;:!?)]'\"" }
        append(text.substring(i, m.range.first))
        if (AgyAccountErrors.isAllowed(url)) withLink(LinkAnnotation.Url(url, style)) { append(url) } else append(url)
        i = m.range.first + url.length
    }
    append(text.substring(i))
}

private val LINK = Regex("https?://[A-Za-z0-9\\-._~:/?#\\[\\]@!$&'()*+,;=%]+")

/**
 * FL5: an agent's error text, never cut: folded to [collapsedLines] lines with "Afficher tout" /
 * "Réduire" only when it is longer, selectable, links tappable. Always left-to-right (agy's words).
 */
@Composable
internal fun AgyErrorText(
    text: String,
    modifier: Modifier = Modifier,
    collapsedLines: Int = 4,
    style: TextStyle = MaterialTheme.typography.bodySmall,
    color: androidx.compose.ui.graphics.Color = OutlawTheme.colors.textSecondary,
    boxed: Boolean = true,
    startExpanded: Boolean = false,
    links: Boolean = true,
) {
    val colors = OutlawTheme.colors
    var expanded by rememberSaveable(text) { mutableStateOf(startExpanded) }
    var overflows by remember(text) { mutableStateOf(false) }
    val annotated = remember(text, colors.textPrimary, links) { if (links) linkified(text, colors.textPrimary) else AnnotatedString(text) }
    Column(modifier.fillMaxWidth()) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            SelectionContainer {
                Text(
                    annotated,
                    style = style,
                    color = color,
                    maxLines = if (expanded) Int.MAX_VALUE else collapsedLines,
                    overflow = TextOverflow.Ellipsis,
                    onTextLayout = { r: TextLayoutResult -> if (!expanded) overflows = r.hasVisualOverflow },
                    modifier = Modifier
                        .fillMaxWidth()
                        // I5: the fold has its "Afficher tout" right below, so FD4's truncation audit lets it pass.
                        .then(if (!expanded && overflows) Modifier.foldedBehindShowAll() else Modifier)
                        .then(if (boxed) Modifier.clip(Radius.shapeS).background(colors.surface).padding(Space.s2) else Modifier),
                )
            }
        }
        if (overflows || expanded) {
            TextButton(onClick = { expanded = !expanded }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(if (expanded) R.string.fl5_show_less else R.string.fl5_show_all), color = colors.textPrimary)
            }
        }
    }
}
