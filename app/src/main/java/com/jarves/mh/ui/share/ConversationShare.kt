package com.jarves.mh.ui.share

import android.content.Context
import android.content.Intent
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.core.content.FileProvider
import com.jarves.mh.R
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.OutlawRow
import com.jarves.mh.ui.design.SectionLabel
import com.jarves.mh.ui.design.Space
import com.jarves.mh.ui.theme.OutlawTheme
import java.io.File

/**
 * B4.4 gap #10: « Partager » a conversation from the chat's menu — readable text, Markdown or a PDF — through Android's
 * share sheet. The file is written under the app's cache (`conversation-export/`, shared by the FileProvider), replacing
 * the previous export; nothing leaves the phone until the person picks where it goes.
 */
object ConversationShare {
    private const val DIR = "conversation-export"

    /** Writes [lines] as [format] and returns the share intent (a chooser), or null when the file could not be written. */
    fun intent(context: Context, rawTitle: String, lines: List<ConversationExport.Line>, labels: ConversationExport.Labels, format: ConversationExport.Format, chooserTitle: String): Intent? = runCatching {
        // Code review NIT 14: the title goes out in the subject and the file name, masked like the messages.
        val title = com.jarves.mh.outlaw.context.SecretRedaction.redact(rawTitle).trim().ifEmpty { labels.untitled }
        // Code review NIT 15: one folder per export (an app still reading the previous one keeps its file); older than
        // an hour, gone.
        val now = System.currentTimeMillis()
        val root = File(context.cacheDir, DIR).apply { mkdirs() }
        prune(root, now)
        val dir = File(root, now.toString()).apply { mkdirs() }
        val file = File(dir, ConversationExport.fileName(title, format))
        when (format) {
            ConversationExport.Format.TEXT -> file.writeText(ConversationExport.text(title, lines, labels))
            ConversationExport.Format.MARKDOWN -> file.writeText(ConversationExport.markdown(title, lines, labels))
            ConversationExport.Format.PDF -> writePdf(file, title, lines, labels)
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = format.mime
            putExtra(Intent.EXTRA_SUBJECT, title)
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        Intent.createChooser(send, chooserTitle).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }.getOrNull()

    const val KEEP_MS = 60L * 60 * 1000

    /** Removes the export folders (and pre-4.4 loose files) older than [KEEP_MS]. */
    fun prune(root: File, now: Long) {
        root.listFiles()?.forEach { f -> if (now - f.lastModified() > KEEP_MS) f.deleteRecursively() }
    }

    /** A4 pages of the plain text (speaker lines in bold), paragraphs that run over a page split at a line. */
    private fun writePdf(file: File, title: String, lines: List<ConversationExport.Line>, labels: ConversationExport.Labels) {
        val width = 595
        val height = 842
        val margin = 48
        val body = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply { textSize = 11f; color = android.graphics.Color.BLACK }
        val bold = TextPaint(body).apply { isFakeBoldText = true }
        val head = TextPaint(bold).apply { textSize = 16f }
        val blocks = buildList {
            add(head to title.trim().ifEmpty { labels.untitled })
            for (l in lines) {
                add(bold to labels.speaker(l.author))
                add(body to ConversationExport.plain(l.text))
            }
        }
        val doc = PdfDocument()
        try {
            var pageNo = 1
            var page = doc.startPage(PdfDocument.PageInfo.Builder(width, height, pageNo).create())
            var y = margin.toFloat()
            for ((paint, text) in blocks) {
                val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, width - 2 * margin)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_LTR)
                    .build()
                var line = 0
                while (line < layout.lineCount) {
                    if (y + (layout.getLineBottom(line) - layout.getLineTop(line)) > height - margin) {
                        doc.finishPage(page)
                        pageNo++
                        page = doc.startPage(PdfDocument.PageInfo.Builder(width, height, pageNo).create())
                        y = margin.toFloat()
                    }
                    // Draw the lines that fit on this page.
                    val start = line
                    var used = 0f
                    while (line < layout.lineCount && y + used + (layout.getLineBottom(line) - layout.getLineTop(line)) <= height - margin) {
                        used += layout.getLineBottom(line) - layout.getLineTop(line); line++
                    }
                    val canvas = page.canvas
                    canvas.save()
                    canvas.translate(margin.toFloat(), y - layout.getLineTop(start))
                    canvas.clipRect(0f, layout.getLineTop(start).toFloat(), (width - 2 * margin).toFloat(), layout.getLineTop(start) + used)
                    layout.draw(canvas)
                    canvas.restore()
                    y += used
                }
                y += 8f
            }
            doc.finishPage(page)
            file.outputStream().use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
    }
}

/** The three formats, as rows of one sheet (48 dp rows, Lucide icons); picking one opens Android's share sheet. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationShareSheet(onDismiss: () -> Unit, onPick: (ConversationExport.Format) -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = OutlawTheme.colors.surfaceRaised,
    ) {
        Column(Modifier.navigationBarsPadding().padding(horizontal = Space.screen).padding(bottom = Space.s4)) {
            SectionLabel(stringResource(R.string.b44_share_title))
            OutlawRow(title = stringResource(R.string.b44_share_text), leadingIcon = OutlawIcons.FileText, onClick = { onPick(ConversationExport.Format.TEXT) })
            OutlawRow(title = stringResource(R.string.b44_share_markdown), leadingIcon = OutlawIcons.FileCode, onClick = { onPick(ConversationExport.Format.MARKDOWN) })
            OutlawRow(title = stringResource(R.string.b44_share_pdf), leadingIcon = OutlawIcons.File, onClick = { onPick(ConversationExport.Format.PDF) })
        }
    }
}
