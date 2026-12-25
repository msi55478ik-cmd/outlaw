package com.jarves.mh.ui.share

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.text.style.BackgroundColorSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import androidx.core.content.FileProvider
import com.jarves.mh.ui.MarkdownBlock
import com.jarves.mh.ui.parseMarkdown
import com.jarves.mh.ui.v021.viewer.OutlawCharts
import java.io.File
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * OUTLAW 0.2.1 n°18: « Exporter en PDF » for ONE reply, in one tap — a clean A4 document that keeps what the reply is
 * made of: headings, lists, quotes, code in monospace on grey, tables as real grids, a chart's values as a table. The
 * conversation export (B4.4, [ConversationShare]) stays plain text; this one is laid out. Secrets are masked first, the
 * file goes to the app's cache (`conversation-export/`, shared by the FileProvider) and Android's share sheet opens.
 */
object ReplyPdf {
    sealed interface Item {
        data class Heading(val level: Int, val text: String) : Item
        data class Para(val text: String) : Item
        data class Bullet(val marker: String, val depth: Int, val text: String) : Item
        data class Quote(val text: String) : Item
        data class Code(val code: String) : Item
        /** [header] may be empty (a chart's values: two columns, no header row). */
        data class Table(val header: List<String>, val rows: List<List<String>>) : Item
        data object Rule : Item
    }

    /** A4 in PDF points. */
    const val PAGE_W = 595
    const val PAGE_H = 842
    private const val MARGIN = 48

    /** The reply as blocks to lay out; the agent's own cards (```outlaw-…``` fences) are not text and are left out. */
    fun items(markdown: String, locale: Locale = Locale.getDefault()): List<Item> = parseMarkdown(markdown).flatMap { b ->
        when (b) {
            is MarkdownBlock.Header -> listOf(Item.Heading(b.level, b.text))
            is MarkdownBlock.Paragraph -> listOf(Item.Para(b.text))
            is MarkdownBlock.BulletItem -> listOf(Item.Bullet("•", b.depth, b.text))
            is MarkdownBlock.NumberedItem -> listOf(Item.Bullet(b.number, 0, b.text))
            is MarkdownBlock.BlockQuote -> listOf(Item.Quote(b.text))
            is MarkdownBlock.Table -> listOf(Item.Table(b.header, b.rows))
            is MarkdownBlock.HorizontalRule -> listOf(Item.Rule)
            is MarkdownBlock.Images -> b.images.mapNotNull { it.alt.trim().takeIf { a -> a.isNotEmpty() } }.map { Item.Para(it) }
            is MarkdownBlock.CodeBlock -> {
                val lang = b.language.trim().lowercase()
                when {
                    lang == OutlawCharts.LANG -> OutlawCharts.parse(b.code)?.let { s ->
                        listOfNotNull(
                            s.title.takeIf { it.isNotEmpty() }?.let { Item.Para("**$it**") },
                            Item.Table(emptyList(), s.labels.zip(s.values).map { (l, v) -> listOf(l, OutlawCharts.format(v, s.unit, locale)) }),
                        )
                    } ?: emptyList()
                    lang.startsWith("outlaw-") -> emptyList()
                    else -> listOf(Item.Code(b.code.trimEnd('\n')))
                }
            }
        }
    }

    private val INLINE = Regex("""(`[^`\n]+`)|(\*\*[^*\n]+\*\*)|(__[^_\n]+__)|(\[[^\]\n]+]\([^)\s]+\))|(\*[^*\s][^*\n]*\*)""")

    /** Inline Markdown as styled text: **gras**, *italique*, `code` (monospace on grey), [lien](adresse) → « lien (adresse) ». */
    fun inline(text: String): CharSequence {
        val out = SpannableStringBuilder()
        var last = 0
        for (m in INLINE.findAll(text)) {
            out.append(text, last, m.range.first)
            val s = m.value
            val start = out.length
            when {
                s.startsWith("`") -> {
                    out.append(s, 1, s.length - 1)
                    out.setSpan(TypefaceSpan("monospace"), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    out.setSpan(BackgroundColorSpan(CODE_BG), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                s.startsWith("**") || s.startsWith("__") -> {
                    out.append(s, 2, s.length - 2)
                    out.setSpan(StyleSpan(Typeface.BOLD), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                s.startsWith("[") -> {
                    val label = s.substring(1, s.indexOf("]("))
                    val url = s.substring(s.indexOf("](") + 2, s.length - 1)
                    out.append(label)
                    if (label.trim() != url.trim()) out.append(" (").append(url).append(")")
                }
                else -> {
                    out.append(s, 1, s.length - 1)
                    out.setSpan(StyleSpan(Typeface.ITALIC), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
            last = m.range.last + 1
        }
        out.append(text, last, text.length)
        return out
    }

    /** The document's title: the reply's first heading, else its first words (60 characters at most), else [fallback]. */
    fun titleOf(markdown: String, fallback: String): String {
        val blocks = items(markdown)
        blocks.firstNotNullOfOrNull { (it as? Item.Heading)?.text }?.let { return plain(it).take(60).trim() }
        val first = blocks.firstNotNullOfOrNull { (it as? Item.Para)?.text } ?: return fallback
        val p = plain(first).trim()
        if (p.isEmpty()) return fallback
        val sentence = p.split(Regex("(?<=[.!?…:])\\s")).first().trim().trimEnd(':', ' ', '\u202F')
        return if (sentence.length <= 60) sentence else sentence.take(59).substringBeforeLast(' ').ifEmpty { sentence.take(59) } + "…"
    }

    private fun plain(s: String): String = inline(s).toString()

    /** Where the pages go: a PDF document in the app, bitmaps in the tests (so the layout itself is checked). */
    interface PageSink {
        fun start(number: Int): Canvas
        fun finish(number: Int)
    }

    private const val CODE_BG = 0xFFF1F3F5.toInt()
    private const val RULE = 0xFFDDE1E6.toInt()
    private const val TEXT = 0xFF111418.toInt()
    private const val MUTED = 0xFF5B6470.toInt()

    /** Lays [items] out under [title] on A4 pages; returns how many pages were used. */
    fun draw(title: String, items: List<Item>, sink: PageSink): Int = Flow(sink).run {
        heading(title, 17f, after = 6f)
        rule(after = 12f)
        // The title is often the reply's own first heading: not twice.
        val content = items.dropWhile { it is Item.Heading && plain(it.text).trim() == title.trim() }
        for (it in content) when (it) {
            is Item.Heading -> heading(it.text, when (it.level) { 1 -> 16f; 2 -> 14f; else -> 12.5f }, before = 6f, after = 4f)
            is Item.Para -> text(inline(it.text), body, after = 7f)
            is Item.Bullet -> bullet(it)
            is Item.Quote -> quote(it.text)
            is Item.Code -> code(it.code)
            is Item.Table -> table(it)
            Item.Rule -> rule(before = 4f, after = 10f)
        }
        end()
    }

    private class Flow(private val sink: PageSink) {
        val width = (PAGE_W - 2 * MARGIN).toFloat()
        val bottom = (PAGE_H - MARGIN).toFloat()
        var pageNo = 1
        var canvas: Canvas = sink.start(pageNo)
        var y = MARGIN.toFloat()
        val body = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply { textSize = 10.5f; color = TEXT }
        val muted = TextPaint(body).apply { color = MUTED; textSkewX = -0.15f }
        val mono = TextPaint(body).apply { typeface = Typeface.MONOSPACE; textSize = 9f }
        val bold = TextPaint(body).apply { typeface = Typeface.DEFAULT_BOLD }
        val fill = Paint().apply { color = CODE_BG; style = Paint.Style.FILL }
        val line = Paint().apply { color = RULE; strokeWidth = 0.7f; style = Paint.Style.STROKE }
        val footer = TextPaint(body).apply { textSize = 8.5f; color = MUTED; textAlign = Paint.Align.CENTER }

        fun newPage() {
            pageFooter()
            sink.finish(pageNo)
            pageNo++
            canvas = sink.start(pageNo)
            y = MARGIN.toFloat()
        }

        fun pageFooter() { canvas.drawText(pageNo.toString(), PAGE_W / 2f, PAGE_H - MARGIN / 2f, footer) }

        fun end(): Int { pageFooter(); sink.finish(pageNo); return pageNo }

        fun layout(text: CharSequence, paint: TextPaint, w: Float): StaticLayout =
            StaticLayout.Builder.obtain(text, 0, text.length, paint, max(1, w.toInt()))
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_LTR)
                .setIncludePad(false)
                .build()

        /** Draws [l] at [x], splitting it at a line when the page ends; [background] paints behind each piece, [bar] beside it. */
        fun place(l: StaticLayout, x: Float, pad: Float = 0f, background: Paint? = null, bar: Paint? = null, barRight: Boolean = false) {
            var lineIx = 0
            while (lineIx < l.lineCount) {
                val h0 = (l.getLineBottom(lineIx) - l.getLineTop(lineIx)).toFloat()
                if (y + h0 + 2 * pad > bottom) newPage()
                val start = lineIx
                var used = 0f
                while (lineIx < l.lineCount) {
                    val h = (l.getLineBottom(lineIx) - l.getLineTop(lineIx)).toFloat()
                    if (y + used + h + 2 * pad > bottom && lineIx > start) break
                    used += h; lineIx++
                }
                background?.let { canvas.drawRoundRect(x - pad, y, x + l.width + pad, y + used + 2 * pad, 4f, 4f, it) }
                bar?.let { if (barRight) canvas.drawRect(x + l.width + 8f, y, x + l.width + 10f, y + used + 2 * pad, it) else canvas.drawRect(x - 10f, y, x - 8f, y + used + 2 * pad, it) }
                canvas.save()
                canvas.translate(x, y + pad - l.getLineTop(start))
                canvas.clipRect(0f, l.getLineTop(start).toFloat(), l.width.toFloat(), l.getLineTop(start) + used)
                l.draw(canvas)
                canvas.restore()
                y += used + 2 * pad
            }
        }

        fun text(t: CharSequence, paint: TextPaint, x: Float = MARGIN.toFloat(), w: Float = width, after: Float = 0f) {
            if (t.isEmpty()) return
            place(layout(t, paint, w), x)
            y += after
        }

        fun heading(t: String, size: Float, before: Float = 0f, after: Float = 0f) {
            val p = TextPaint(bold).apply { textSize = size }
            val l = layout(inline(t), p, width)
            // A heading never sits alone at the foot of a page.
            if (y + before + l.height + body.textSize * 2.5f > bottom) newPage() else y += before
            place(l, MARGIN.toFloat())
            y += after
        }

        fun rule(before: Float = 0f, after: Float = 0f) {
            y += before
            if (y + 1 > bottom) newPage()
            canvas.drawLine(MARGIN.toFloat(), y, MARGIN + width, y, line)
            y += after
        }

        /** Arabic, Hebrew…: markers, quote bars and table columns go to the right. */
        fun rtl(t: CharSequence): Boolean = t.isNotEmpty() && TextDirectionHeuristics.FIRSTSTRONG_LTR.isRtl(t, 0, t.length)

        fun bullet(b: Item.Bullet) {
            val indent = 14f * b.depth
            val markerW = max(14f, body.measureText(b.marker) + 6f)
            val text = inline(b.text)
            val r = rtl(text)
            val l = layout(text, body, width - indent - markerW)
            if (y + (l.getLineBottom(0) - l.getLineTop(0)) > bottom) newPage()
            val baseline = y - l.getLineTop(0) + l.getLineBaseline(0)
            if (r) {
                canvas.drawText(b.marker, MARGIN + width - indent - body.measureText(b.marker), baseline, body)
                place(l, MARGIN.toFloat())
            } else {
                canvas.drawText(b.marker, MARGIN + indent, baseline, body)
                place(l, MARGIN + indent + markerW)
            }
            y += 4f
        }

        fun quote(t: String) {
            val barPaint = Paint().apply { color = RULE; style = Paint.Style.FILL }
            val text = inline(t)
            val r = rtl(text)
            place(layout(text, muted, width - 14f), if (r) MARGIN.toFloat() else MARGIN + 14f, pad = 2f, bar = barPaint, barRight = r)
            y += 7f
        }

        fun code(c: String) {
            val pad = 8f
            place(layout(c, mono, width - 2 * pad), MARGIN + pad, pad = pad, background = fill)
            y += 9f
        }

        fun table(t: Item.Table) {
            val cols = max(t.header.size, t.rows.maxOfOrNull { it.size } ?: 0)
            if (cols == 0) return
            val cellPad = 5f
            fun cells(r: List<String>) = List(cols) { r.getOrElse(it) { "" } }
            val all = (if (t.header.isEmpty()) emptyList() else listOf(t.header)) + t.rows
            // Natural widths (longest cell, capped), then scaled to the page's width.
            val natural = FloatArray(cols) { k -> min(width * 0.6f, all.maxOf { r -> bold.measureText(plain(r.getOrElse(k) { "" })) } + 2 * cellPad + 2f).coerceAtLeast(28f) }
            val scale = width / natural.sum()
            val w = FloatArray(cols) { natural[it] * scale }
            // An Arabic table reads from the right: its first column is drawn at the right edge.
            val rightToLeft = rtl((t.header.firstOrNull() ?: t.rows.firstOrNull()?.firstOrNull()).orEmpty())
            val starts = FloatArray(cols).also { s ->
                var acc = 0f
                for (k in 0 until cols) { s[k] = if (rightToLeft) MARGIN + width - acc - w[k] else MARGIN + acc; acc += w[k] }
            }
            fun row(r: List<String>, header: Boolean) {
                val paint = if (header) bold else body
                val ls = cells(r).mapIndexed { k, s -> layout(inline(s), paint, w[k] - 2 * cellPad) }
                val h = ls.maxOf { it.height }.toFloat() + 2 * cellPad
                if (y + h > bottom) newPage()
                if (header) canvas.drawRect(MARGIN.toFloat(), y, MARGIN + width, y + h, fill)
                ls.forEachIndexed { k, l ->
                    canvas.save(); canvas.translate(starts[k] + cellPad, y + cellPad); l.draw(canvas); canvas.restore()
                }
                canvas.drawLine(MARGIN.toFloat(), y + h, MARGIN + width, y + h, line)
                y += h
            }
            if (y + 1 > bottom) newPage()
            canvas.drawLine(MARGIN.toFloat(), y, MARGIN + width, y, line)
            if (t.header.isNotEmpty()) row(t.header, header = true)
            t.rows.forEach { row(it, header = false) }
            y += 10f
        }
    }

    /** The real document: [PdfDocument] pages. */
    fun write(file: File, title: String, markdown: String): Int {
        val doc = PdfDocument()
        try {
            var page: PdfDocument.Page? = null
            val pages = draw(title, items(markdown), object : PageSink {
                override fun start(number: Int): Canvas = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, number).create()).also { page = it }.canvas
                override fun finish(number: Int) { page?.let { doc.finishPage(it) }; page = null }
            })
            file.outputStream().use { doc.writeTo(it) }
            return pages
        } finally {
            doc.close()
        }
    }

    private const val DIR = "conversation-export"

    /** One tap: writes the reply's PDF (secrets masked) and returns Android's share sheet for it, or null on failure. */
    fun shareIntent(context: Context, markdown: String, fallbackTitle: String, chooserTitle: String): Intent? = runCatching {
        val clean = com.jarves.mh.outlaw.context.SecretRedaction.redact(markdown)
        val title = titleOf(clean, fallbackTitle)
        val now = System.currentTimeMillis()
        val root = File(context.cacheDir, DIR).apply { mkdirs() }
        ConversationShare.prune(root, now)
        val dir = File(root, now.toString()).apply { mkdirs() }
        val file = File(dir, ConversationExport.fileName(title, ConversationExport.Format.PDF))
        write(file, title, clean)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = ConversationExport.Format.PDF.mime
            putExtra(Intent.EXTRA_SUBJECT, title)
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        Intent.createChooser(send, chooserTitle).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }.getOrNull()
}
