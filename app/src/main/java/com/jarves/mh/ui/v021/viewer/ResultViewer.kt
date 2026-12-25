package com.jarves.mh.ui.v021.viewer

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.jarves.mh.R
import com.jarves.mh.ui.MarkdownText
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.theme.OutlawTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

const val V021V_REPLY_VIEWER_TAG = "v021v_reply_viewer"
const val V021V_EXPORT_PDF_TAG = "v021v_export_pdf"

/** n°18: a whole reply full screen — the same rendering as in the thread, wider margins, « Partager » and « Exporter en PDF ». */
@Composable
fun ReplyViewerScreen(markdown: String, onClose: () -> Unit, onShare: () -> Unit, onExportPdf: () -> Unit) {
    val c = OutlawTheme.colors
    Column(Modifier.fillMaxSize().background(c.background).testTag(V021V_REPLY_VIEWER_TAG)) {
        ViewerTopBar(stringResource(R.string.v021v_reply_title), onClose) {
            ViewerIconButton(OutlawIcons.Share, stringResource(R.string.v021v_share), onShare)
            ExportPdfButton(onExportPdf)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.border))
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp)) {
            MarkdownText(markdown, color = c.textPrimary)
            Spacer(Modifier.height(32.dp))
        }
    }
}

/** « Exporter en PDF »: the one emerald action of the screen, a compact capsule (48 dp to touch). */
@Composable
internal fun ExportPdfButton(onClick: () -> Unit) {
    val c = OutlawTheme.colors
    val label = stringResource(R.string.v021v_export_pdf)
    Box(Modifier.heightIn(min = 48.dp).clickable(onClickLabel = label, role = Role.Button, onClick = onClick).testTag(V021V_EXPORT_PDF_TAG), contentAlignment = Alignment.Center) {
        Row(
            Modifier.padding(horizontal = 4.dp).clip(RoundedCornerShape(50)).background(c.accent).padding(start = 10.dp, end = 12.dp, top = 7.dp, bottom = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(ViewerIcons.FileDown, null, Modifier.size(16.dp), tint = c.onAccent)
            Spacer(Modifier.width(6.dp))
            Text(label, style = TextStyle(fontSize = 13.5.sp, lineHeight = 18.sp, fontWeight = FontWeight.W600), color = c.onAccent, maxLines = 1)
        }
    }
}

/** n°24 full screen. */
@Composable
fun ChartViewerScreen(spec: ChartSpec, onClose: () -> Unit) {
    val c = OutlawTheme.colors
    Column(Modifier.fillMaxSize().background(c.background)) {
        ViewerTopBar(spec.title.ifEmpty { chartTypeLabel(spec.type) }, onClose)
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.border))
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
            ChartViewerBody(spec)
        }
    }
}

const val V021V_PDF_UNREADABLE_TAG = "v021v_pdf_unreadable"

/**
 * n°18: the PDF reader screen; [pages] null = the file could not be read here (then « Ouvrir avec une autre app »),
 * [loading] = still opening it (nothing shown under the bar yet).
 */
@Composable
fun PdfViewerScreen(name: String, pages: PdfPages?, onClose: () -> Unit, onShare: () -> Unit, onOpenWith: () -> Unit, loading: Boolean = false) {
    val c = OutlawTheme.colors
    Column(Modifier.fillMaxSize().background(c.background)) {
        ViewerTopBar(name, onClose) {
            ViewerIconButton(OutlawIcons.Share, stringResource(R.string.v021v_share), onShare)
            ViewerIconButton(OutlawIcons.ExternalLink, stringResource(R.string.v021v_open_with), onOpenWith)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.border))
        if (loading) {
            Spacer(Modifier.weight(1f))
        } else if (pages != null && pages.count > 0) {
            PdfReaderBody(pages, Modifier.weight(1f))
        } else {
            Column(Modifier.weight(1f).fillMaxWidth().padding(32.dp).testTag(V021V_PDF_UNREADABLE_TAG), horizontalAlignment = Alignment.CenterHorizontally) {
                Spacer(Modifier.weight(1f))
                Icon(OutlawIcons.FileText, null, Modifier.size(40.dp), tint = c.textTertiary)
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.v021v_pdf_unreadable), style = TextStyle(fontSize = 15.sp, lineHeight = 20.sp), color = c.textSecondary)
                Spacer(Modifier.height(16.dp))
                val label = stringResource(R.string.v021v_open_with)
                Box(
                    Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(50)).border(1.dp, c.borderStrong, RoundedCornerShape(50))
                        .clickable(role = Role.Button, onClick = onOpenWith).padding(horizontal = 18.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(label, style = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.W600), color = c.accentText) }
                Spacer(Modifier.weight(1.4f))
            }
        }
    }
}

@Composable
private fun PdfViewer(content: ViewerContent.Pdf, onClose: () -> Unit) {
    val context = LocalContext.current
    // Loading: the outer null; opened: Result.success(pages or null when Android cannot read it).
    val opened by produceState<Result<PdfPages?>?>(null, content.file) {
        value = Result.success(withContext(Dispatchers.IO) { RendererPdfPages.open(content.file) })
    }
    val pages = opened?.getOrNull()
    DisposableEffect(pages) { onDispose { pages?.close() } }
    PdfViewerScreen(
        content.name,
        pages,
        onClose,
        loading = opened == null,
        onShare = { com.jarves.mh.ui.obsidian.MediaShare.share(context, content.file) },
        onOpenWith = { com.jarves.mh.ui.obsidian.MediaShare.open(context, content.file) },
    )
}

/** The full-screen viewer of a conversation (one at a time), over everything; Back closes it. */
@Composable
fun ResultViewerDialog(content: ViewerContent, onClose: () -> Unit) {
    if (content is ViewerContent.Web) {
        WebViewerDialog(content.url, onClose)
        return
    }
    val context = LocalContext.current
    val shareTitle = stringResource(R.string.v021v_share)
    val export = rememberReplyPdfExport()
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        when (content) {
            is ViewerContent.Reply -> ReplyViewerScreen(
                content.markdown,
                onClose = onClose,
                onShare = { shareText(context, com.jarves.mh.outlaw.context.SecretRedaction.redact(com.jarves.mh.ui.CopyText.forClipboard(content.markdown)), shareTitle) },
                onExportPdf = { export(content.markdown) },
            )
            is ViewerContent.Pdf -> PdfViewer(content, onClose)
            is ViewerContent.Chart -> ChartViewerScreen(content.spec, onClose)
            is ViewerContent.Web -> Unit
        }
    }
}

/**
 * n°18 « Exporter en PDF », one tap: writes the reply's PDF off the main thread, then opens Android's share sheet; a
 * short message when it could not be written.
 */
@Composable
fun rememberReplyPdfExport(): (String) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val fallback = stringResource(R.string.v021v_pdf_title)
    val chooser = stringResource(R.string.v021v_export_pdf)
    val failed = stringResource(R.string.v021v_export_failed)
    return remember(context, scope, fallback, chooser, failed) {
        { markdown: String ->
            scope.launch {
                val intent = withContext(Dispatchers.Default) { com.jarves.mh.ui.share.ReplyPdf.shareIntent(context, markdown, fallback, chooser) }
                val started = intent != null && runCatching { context.startActivity(intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
                if (!started) Toast.makeText(context, failed, Toast.LENGTH_SHORT).show()
            }
        }
    }
}
