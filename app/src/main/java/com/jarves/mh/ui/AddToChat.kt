package com.jarves.mh.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import com.jarves.mh.R
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.theme.OutlawTheme

/**
 * 0.2.2 B3 (Grok): selecting words in a message shows a small floating pill — « Copier » and « Ajouter au chat ». The
 * second puts the selection above the composer as a quote (the same « ↪ extrait » as swipe-to-reply). Null = the pill
 * shows « Copier » only (read-only chats).
 */
val LocalAddToChat = staticCompositionLocalOf<((String) -> Unit)?> { null }

/** The selection toolbar's state (pure, for tests): what the person selected is read through the copy action. */
class AddToChatToolbar : TextToolbar {
    var rect by mutableStateOf<Rect?>(null)
        private set
    var copy: (() -> Unit)? = null
        private set

    override val status: TextToolbarStatus get() = if (rect != null) TextToolbarStatus.Shown else TextToolbarStatus.Hidden

    override fun showMenu(rect: Rect, onCopyRequested: (() -> Unit)?, onPasteRequested: (() -> Unit)?, onCutRequested: (() -> Unit)?, onSelectAllRequested: (() -> Unit)?) {
        copy = onCopyRequested
        this.rect = if (onCopyRequested != null) rect else null
    }

    override fun hide() { rect = null; copy = null }

    /**
     * The selected text, read by copying it, then the clipboard put back as it was (the person's clipboard is theirs);
     * null when nothing was selected.
     */
    fun takeSelection(read: () -> String?, write: (String?) -> Unit): String? {
        val c = copy ?: return null
        val before = read()
        c()
        val picked = read()
        write(before)
        return picked?.trim()?.takeIf { it.isNotEmpty() }
    }
}

@Composable
fun AddToChatSelection(content: @Composable () -> Unit) {
    val toolbar = remember { AddToChatToolbar() }
    val add = LocalAddToChat.current
    val clip = LocalClipboardManager.current
    CompositionLocalProvider(LocalTextToolbar provides toolbar) { SelectionContainer { content() } }
    val r = toolbar.rect ?: return
    val c = OutlawTheme.colors
    val lift = with(LocalDensity.current) { 56.dp.roundToPx() }
    Popup(offset = IntOffset(r.left.toInt(), (r.top.toInt() - lift).coerceAtLeast(0)), onDismissRequest = { toolbar.hide() }) {
        Row(
            Modifier.shadow(6.dp, RoundedCornerShape(24.dp)).clip(RoundedCornerShape(24.dp)).background(c.surface).padding(horizontal = 4.dp).testTag(ADD_TO_CHAT_PILL_TAG),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = { toolbar.copy?.invoke(); toolbar.hide() }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.b3s_copy), color = c.textPrimary)
            }
            if (add != null) TextButton(
                onClick = {
                    toolbar.takeSelection(read = { clip.getText()?.text }, write = { prev -> if (prev != null) clip.setText(AnnotatedString(prev)) })?.let(add)
                    toolbar.hide()
                },
                modifier = Modifier.heightIn(min = 48.dp).testTag(ADD_TO_CHAT_TAG),
            ) {
                Icon(OutlawIcons.Plus, null, tint = c.textSecondary, modifier = Modifier.size(16.dp))
                Text(stringResource(R.string.b3s_add), color = c.accentText, modifier = Modifier.padding(start = 6.dp))
            }
        }
    }
}

const val ADD_TO_CHAT_PILL_TAG = "b3-add-to-chat-pill"
const val ADD_TO_CHAT_TAG = "b3-add-to-chat"
