package com.jarves.mh.ui

import com.jarves.mh.ui.design.OutlawIcons
import android.widget.Toast
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import com.jarves.mh.ui.design.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.jarves.mh.BuildConfig
import com.jarves.mh.R
import com.jarves.mh.runtime.AgentDiagnostics
import com.jarves.mh.runtime.redactDiagnostic
import com.jarves.mh.ui.design.Space
import com.jarves.mh.ui.theme.OutlawTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * R2-M4: every card that can fail (stop, stall, review, verify, queued send, interrupted run)
 * has "Copier le journal". The text is what support needs and nothing that unlocks the
 * account: the card's facts, then the tail of the agent log, all through [redactDiagnostic]
 * (the same redaction as the sign-in log).
 */
internal fun cardLogText(card: String, facts: List<Pair<String, String?>>, agentLog: String, version: String = BuildConfig.VERSION_NAME): String {
    val body = buildString {
        append("Outlaw ").append(version).append(" · ").append(card).append('\n')
        facts.forEach { (key, value) -> if (!value.isNullOrBlank()) append(key).append(": ").append(value.trim()).append('\n') }
        val tail = agentLog.takeLast(CARD_LOG_AGENT_TAIL).substringAfter('\n', agentLog.takeLast(CARD_LOG_AGENT_TAIL)).trim()
        if (tail.isNotEmpty()) append("--- agent log (tail) ---\n").append(tail).append('\n')
    }
    return redactDiagnostic(body)
}

internal const val CARD_LOG_AGENT_TAIL = 4_000

/** "Copier le journal": copies [cardLogText] for [card] with the facts [facts] reads at tap time. */
@Composable
internal fun CopyLogButton(card: String, facts: () -> List<Pair<String, String?>>, modifier: Modifier = Modifier, compact: Boolean = false) {
    @Suppress("DEPRECATION") // B0: LocalClipboard (suspend) migration is lane T/M work, not a mechanical bump
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val inPreview = LocalInspectionMode.current
    val copied = stringResource(R.string.fl2_log_copied)
    val scope = rememberCoroutineScope()
    val copy: () -> Unit = {
        // m9 (rc3): the facts are read at tap time; the journal file is read off the main thread.
        val tapFacts = facts()
        scope.launch {
            val log = if (inPreview) "" else withContext(Dispatchers.IO) { AgentDiagnostics.read(context) }
            clipboard.setText(AnnotatedString(cardLogText(card, tapFacts, log)))
            Toast.makeText(context, copied, Toast.LENGTH_SHORT).show()
        }
    }
    if (compact) {
        IconButton(onClick = copy, modifier = modifier) {
            Icon(OutlawIcons.Copy, stringResource(R.string.copy_log), Modifier.size(18.dp), tint = OutlawTheme.colors.textSecondary)
        }
        return
    }
    TextButton(onClick = copy, modifier = modifier.heightIn(min = 48.dp)) {
        Icon(OutlawIcons.Copy, null, Modifier.size(com.jarves.mh.ui.theme.OutlawSizes.iconCard), tint = OutlawTheme.colors.textSecondary)
        Spacer(Modifier.width(Space.s1))
        Text(stringResource(R.string.copy_log), color = OutlawTheme.colors.textSecondary, maxLines = 1, softWrap = false)
    }
}

/** Outlaw 0.1.1 final: the same « Copier le journal » as a function, for a long-press menu (no button drawn). */
@Composable
internal fun rememberCopyLog(card: String, facts: () -> List<Pair<String, String?>>): () -> Unit {
    @Suppress("DEPRECATION") // B0: LocalClipboard (suspend) migration is lane T/M work, not a mechanical bump
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val inPreview = LocalInspectionMode.current
    val copied = stringResource(R.string.fl2_log_copied)
    val scope = rememberCoroutineScope()
    return {
        val tapFacts = facts()
        scope.launch {
            val log = if (inPreview) "" else withContext(Dispatchers.IO) { AgentDiagnostics.read(context) }
            clipboard.setText(AnnotatedString(cardLogText(card, tapFacts, log)))
            Toast.makeText(context, copied, Toast.LENGTH_SHORT).show()
        }
    }
}
