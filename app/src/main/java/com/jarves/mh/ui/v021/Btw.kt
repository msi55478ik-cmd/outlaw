package com.jarves.mh.ui.v021

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.ui.theme.OutlawTheme

/** OUTLAW 0.2.1 /btw: the side question's prompt — read-only, short, and never a change to the project. */
object BtwPrompt {
    fun prompt(french: Boolean, question: String, transcript: String?): String = buildString {
        if (!transcript.isNullOrBlank()) {
            append(if (french) "Conversation en cours (pour contexte) :\n" else "Conversation so far (context):\n")
            append(transcript.trim()).append("\n\n")
        }
        append(
            if (french) "Question à côté (réponds court, en français, sans rien modifier ni lancer) : "
            else "Side question (answer briefly, change nothing and run nothing): ",
        )
        append(question.trim())
    }
}

/** Where a /btw stands in its sheet. */
sealed interface BtwState {
    val question: String
    /** Waiting for the running step to end, or the answer to come. */
    data class Asking(override val question: String, val waitingForStep: Boolean) : BtwState
    data class Answered(override val question: String, val answer: String) : BtwState
    data class NoAnswer(override val question: String) : BtwState
}

const val BTW_SHEET_TAG = "v021_btw_sheet"

/** The /btw sheet: the question, then the answer; it never enters the conversation. */
@Composable
fun BtwSheet(state: BtwState, onClose: () -> Unit) {
    com.jarves.mh.ui.design.ios.OutlawSheet(onDismiss = onClose) { BtwSheetContent(state, onClose) }
}

@Composable
fun BtwSheetContent(state: BtwState, onClose: () -> Unit) {
    val c = OutlawTheme.colors
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp).testTag(BTW_SHEET_TAG),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.v021_btw_title), style = MaterialTheme.typography.labelLarge, color = c.textSecondary)
        Text(state.question, style = MaterialTheme.typography.titleMedium.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Content), fontWeight = FontWeight.SemiBold, color = c.textPrimary)
        Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()).semantics { liveRegion = LiveRegionMode.Polite }) {
            when (state) {
                is BtwState.Asking -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = c.accent)
                    Text(
                        stringResource(if (state.waitingForStep) R.string.v021_btw_after_step else R.string.v021_btw_thinking),
                        style = MaterialTheme.typography.bodyMedium, color = c.textSecondary,
                    )
                }
                is BtwState.Answered -> SelectionContainer { Text(state.answer, style = MaterialTheme.typography.bodyLarge.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Content), color = c.textPrimary) }
                is BtwState.NoAnswer -> Text(stringResource(R.string.v021_btw_none), style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
            }
        }
        Text(stringResource(R.string.v021_btw_note), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
        TextButton(onClick = onClose, modifier = Modifier.align(Alignment.End).heightIn(min = 48.dp)) {
            Text(stringResource(R.string.v021_btw_close), color = c.accentText)
        }
    }
}
