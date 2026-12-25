package com.jarves.mh.ui.v021.viewer

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import com.jarves.mh.R

/**
 * OUTLAW 0.2.1, lane V — ONE wrapper around a conversation gives it Antigravity's results panel on a phone:
 *  - web links tapped in the thread open in the built-in browser (n°19; other addresses keep the system's behaviour),
 *  - PDFs open in the reader, charts and images full screen (n°18, n°24),
 *  - « Commenter » on an image and « Citer » in the browser put a quote in the composer through [onQuote] (n°23) —
 *    nothing is sent and the agent is not stopped. Pass null when the screen has no composer.
 *
 * The parent wires it in ChatScreen around the conversation (list + composer).
 */
@Composable
fun V021ViewerHost(onQuote: ComposerQuote?, content: @Composable () -> Unit) {
    val state = remember { ResultViewerState() }
    val system = LocalUriHandler.current
    val handler = remember(system, state) { ViewerUriHandler(system) { url -> state.open(ViewerContent.Web(url)) } }
    CompositionLocalProvider(
        LocalResultViewer provides state,
        LocalComposerQuote provides onQuote,
        LocalUriHandler provides handler,
    ) {
        content()
        state.current?.let { ResultViewerDialog(it, onClose = state::close) }
    }
}

/**
 * n°18: the two entries of an agent reply's long-press menu — « Plein écran » (only inside [V021ViewerHost]) and
 * « Exporter en PDF » (one tap: the PDF, then the share sheet). [onDone] closes the menu.
 */
@Composable
fun ReplyResultMenuItems(markdown: String, onDone: () -> Unit) {
    val viewer = LocalResultViewer.current
    val export = rememberReplyPdfExport()
    if (viewer != null) {
        com.jarves.mh.ui.design.ios.IosContextMenuItem(
            stringResource(R.string.v021v_full_screen), ViewerIcons.Maximize,
            onClick = { onDone(); viewer.open(ViewerContent.Reply(markdown)) },
            divider = true,
        )
    }
    com.jarves.mh.ui.design.ios.IosContextMenuItem(
        stringResource(R.string.v021v_export_pdf), ViewerIcons.FileDown,
        onClick = { onDone(); export(markdown) },
        divider = true,
    )
}
