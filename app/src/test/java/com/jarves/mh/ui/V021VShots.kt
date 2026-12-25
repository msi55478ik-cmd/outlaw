package com.jarves.mh.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color as AColor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.jarves.mh.ui.share.ReplyPdf
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.v021.V021Fences
import com.jarves.mh.ui.v021.viewer.ChartViewerScreen
import com.jarves.mh.ui.v021.viewer.ImageCommentScreen
import com.jarves.mh.ui.v021.viewer.LocalResultViewer
import com.jarves.mh.ui.v021.viewer.OutlawCharts
import com.jarves.mh.ui.v021.viewer.PdfPages
import com.jarves.mh.ui.v021.viewer.PdfViewerScreen
import com.jarves.mh.ui.v021.viewer.ReplyViewerScreen
import com.jarves.mh.ui.v021.viewer.ResultViewerState
import com.jarves.mh.ui.v021.viewer.WebPageState
import com.jarves.mh.ui.v021.viewer.WebViewerScreen
import org.junit.Test
import org.robolectric.annotation.Config

/** OUTLAW 0.2.1, lane V goldens (fr light + fr dark prefixes; the Arabic RTL variants under the fr_dark prefix). */
internal val V021V_GOLDEN_SHOTS = listOf("reply_viewer", "pdf_reader", "web_viewer", "image_viewer", "image_comment", "chart_cards", "chart_viewer")
    .flatMap { listOf("_v021v_$it", "_v021v_ar_$it") }.toSet()

internal fun ScreenshotBase.v021vGolden(name: String) {
    if (V021V_GOLDEN_SHOTS.any { s -> GOLDEN_PREFIXES.any { p -> name == p + s } }) compose.onRoot().captureRoboImage("src/test/screenshots/$name.png")
}

/** A reply's PDF as the reader shows it: the pages drawn by the real export (ReplyPdf), in memory. */
internal class ExportedPages(markdown: String, title: String) : PdfPages {
    private val pages: List<Bitmap> = mutableListOf<Bitmap>().also { out ->
        ReplyPdf.draw(title, ReplyPdf.items(markdown), object : ReplyPdf.PageSink {
            override fun start(number: Int): Canvas {
                val b = Bitmap.createBitmap(ReplyPdf.PAGE_W * 2, ReplyPdf.PAGE_H * 2, Bitmap.Config.ARGB_8888)
                b.eraseColor(AColor.WHITE)
                out += b
                return Canvas(b).apply { scale(2f, 2f) }
            }
            override fun finish(number: Int) = Unit
        })
    }
    override val count: Int get() = pages.size
    override fun aspect(index: Int): Float = ReplyPdf.PAGE_H.toFloat() / ReplyPdf.PAGE_W
    override fun render(index: Int, widthPx: Int): ImageBitmap? = Bitmap.createScaledBitmap(pages[index], widthPx, (widthPx * aspect(index)).toInt(), true).asImageBitmap()
    override val drawsInstantly: Boolean get() = true
    override fun close() = Unit
}

internal val V021V_SAMPLE_REPLY_AR = """
## تشغيل أسرع

نقلتُ تحميل الخطوط خارج الخيط الرئيسي. **النتيجة**: يفتح التطبيق في `0.9 ث` بدلًا من 1.6 ث.

1. الخطوط تُحمَّل في الخلفية
2. صورة البداية أصغر بالنصف
- لم يتغيّر شيء على الشاشة

| الملف | قبل | بعد |
|---|---:|---:|
| MainActivity.kt | 1.6 ث | 0.9 ث |
| Fonts.kt | 420 مللي ث | 40 مللي ث |

```bash
./gradlew test
```

> جُرِّب على هذا الجهاز فقط.
""".trimIndent()

abstract class V021VShots(private val variant: String, private val dark: Boolean, private val tag: String = "") : ScreenshotBase() {
    private fun n(s: String) = "${variant}_v021v_$tag$s"
    private val ar get() = tag == "ar_"
    private fun golden(name: String, content: @Composable () -> Unit) { shot(name, dark, checkContrast = false, content = content); v021vGolden(name) }

    private val reply get() = if (ar) V021V_SAMPLE_REPLY_AR else V021V_SAMPLE_REPLY

    private fun pageBitmap(): ImageBitmap = BitmapFactory.decodeFile(fakePageFrame().path).asImageBitmap()

    private fun week() = OutlawCharts.parse(
        if (ar) """{"type":"bar","title":"مبيعات الأسبوع","labels":["الاثنين","الثلاثاء","الأربعاء","الخميس","الجمعة"],"values":[120,180,95,210,160],"unit":"€"}"""
        else """{"type":"bar","title":"Ventes de la semaine","labels":["Lun","Mar","Mer","Jeu","Ven"],"values":[120,180,95,210,160],"unit":"€"}""",
    )!!

    @Test fun replyViewer() = golden(n("reply_viewer")) {
        ReplyViewerScreen(reply, onClose = {}, onShare = {}, onExportPdf = {})
    }

    @Test fun pdfReader() {
        val pages = ExportedPages(reply + "\n\n" + (1..34).joinToString("\n\n") { if (ar) "فقرة $it: جملة طويلة بما يكفي لملء السطر والانتقال إلى التالي." else "Paragraphe $it : une phrase assez longue pour remplir la ligne et passer à la suivante." }, if (ar) "تشغيل أسرع" else "Plus rapide au démarrage")
        golden(n("pdf_reader")) {
            PdfViewerScreen(if (ar) "تشغيل-أسرع.pdf" else "plus-rapide-au-demarrage.pdf", pages, onClose = {}, onShare = {}, onOpenWith = {})
        }
    }

    @Test fun webViewer() {
        val page = pageBitmap()
        val state = WebPageState("https://www.sncf-connect.com/app/trains/paris-lyon").apply {
            title = if (ar) "قطارات باريس ← ليون" else "Trains Paris → Lyon"; progress = 1f; canGoBack = true
        }
        golden(n("web_viewer")) {
            WebViewerScreen(state, onClose = {}, onShare = {}, onOpenOutside = {}, onCite = {}) { m ->
                Image(page, null, contentScale = ContentScale.FillWidth, alignment = androidx.compose.ui.Alignment.TopCenter, modifier = m.background(androidx.compose.ui.graphics.Color.White))
            }
        }
    }

    /** The thread's lightbox (a dialog in the app, drawn here as its content): « Commenter » joins Enregistrer / Partager. */
    @Test fun imageViewer() {
        val file = fakePageFrame()
        val bmp = BitmapFactory.decodeFile(file.path).asImageBitmap()
        golden(n("image_viewer")) {
            androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black)) {
                Image(bmp, "capture-accueil.png", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                com.jarves.mh.ui.obsidian.LightboxActions(file, Modifier.align(androidx.compose.ui.Alignment.BottomCenter), onComment = {})
            }
        }
    }

    @Test fun imageComment() {
        val bmp = pageBitmap()
        golden(n("image_comment")) {
            ImageCommentScreen(
                bmp, "capture-accueil.png", onCancel = {}, onAdd = {},
                initialFrame = Rect(0.05f, 0.12f, 0.55f, 0.3f),
                initialNote = if (ar) "يجب أن يكون السعر بخط عريض" else "Le prix devrait être en gras",
            )
        }
    }

    @Test fun chartCards() {
        val line = if (ar) """{"type":"line","title":"الزوار هذا الشهر","labels":["1","8","15","22","29"],"values":[340,420,390,510,580]}"""
        else """{"type":"line","title":"Visites ce mois-ci","labels":["1","8","15","22","29"],"values":[340,420,390,510,580]}"""
        val pie = if (ar) """{"type":"pie","title":"أين يذهب الوقت","labels":["البناء","الاختبارات","التثبيت"],"values":[62,28,10],"unit":"ث"}"""
        else """{"type":"pie","title":"Où passe le temps","labels":["Compilation","Tests","Installation"],"values":[62,28,10],"unit":"s"}"""
        val bar = if (ar) """{"type":"bar","title":"مبيعات الأسبوع","labels":["الاثنين","الثلاثاء","الأربعاء","الخميس","الجمعة"],"values":[120,180,95,210,160],"unit":"€"}"""
        else """{"type":"bar","title":"Ventes de la semaine","labels":["Lun","Mar","Mer","Jeu","Ven"],"values":[120,180,95,210,160],"unit":"€"}"""
        golden(n("chart_cards")) {
            CompositionLocalProvider(LocalResultViewer provides ResultViewerState()) {
                Column(
                    Modifier.fillMaxSize().background(OutlawTheme.colors.background).verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    MarkdownText(if (ar) "هذا ملخص الأسبوع:" else "Voici la semaine en un coup d’œil :", color = OutlawTheme.colors.textPrimary)
                    V021Fences.Render("outlaw-chart", bar, "m#0")
                    V021Fences.Render("outlaw-chart", line, "m#1")
                    V021Fences.Render("outlaw-chart", pie, "m#2")
                }
            }
        }
    }

    @Test fun chartViewer() {
        val spec = week()
        golden(n("chart_viewer")) { ChartViewerScreen(spec, onClose = {}) }
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V021VShotsFrLight : V021VShots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class V021VShotsFrDark : V021VShots("fr_dark", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class V021VShotsArDark : V021VShots("fr_dark", true, "ar_")
