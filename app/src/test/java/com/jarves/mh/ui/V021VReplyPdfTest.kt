package com.jarves.mh.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.text.Spanned
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.share.ReplyPdf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.Locale

/** OUTLAW 0.2.1 n°18 « Exporter en PDF »: one reply laid out — headings, lists, code on grey, real tables, a chart's values. */
@RunWith(AndroidJUnit4::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V021VReplyPdfTest {
    private val reply = V021V_SAMPLE_REPLY + "\n\n```outlaw-connect\n{\"id\":\"github\",\"why\":\"pour ouvrir la PR\"}\n```"

    /** Pages as bitmaps (the same drawing a PdfDocument page receives). */
    class BitmapPages : ReplyPdf.PageSink {
        val pages = mutableListOf<Bitmap>()
        override fun start(number: Int): Canvas {
            val b = Bitmap.createBitmap(ReplyPdf.PAGE_W, ReplyPdf.PAGE_H, Bitmap.Config.ARGB_8888)
            b.eraseColor(Color.WHITE)
            pages += b
            return Canvas(b)
        }
        override fun finish(number: Int) = Unit
    }

    @Test fun theReplyKeepsItsStructure() {
        val items = ReplyPdf.items(reply, Locale.FRANCE)
        assertTrue(items.first() is ReplyPdf.Item.Heading)
        val table = items.filterIsInstance<ReplyPdf.Item.Table>()
        assertEquals(2, table.size)
        assertEquals(listOf("Fichier", "Avant", "Après"), table[0].header)
        assertEquals(3, table[0].rows.size)
        // The chart's values become a two-column table, the agent's other cards are not text.
        assertEquals(listOf(listOf("Avant", "1,6\u00A0s"), listOf("Après", "0,9\u00A0s")), table[1].rows)
        assertTrue(table[1].header.isEmpty())
        assertTrue(items.any { it is ReplyPdf.Item.Code && it.code.contains("./gradlew test") })
        assertTrue(items.filterIsInstance<ReplyPdf.Item.Bullet>().any { it.marker == "1." })
        assertTrue(items.none { it is ReplyPdf.Item.Para && it.text.contains("outlaw-connect") })
        assertTrue(items.none { it is ReplyPdf.Item.Code && it.code.contains("\"id\"") })
    }

    @Test fun inlineMarksBecomeStylesNotCharacters() {
        val s = ReplyPdf.inline("Lance **vite** le `build` puis lis [la doc](https://d.ci/x).") as Spanned
        assertEquals("Lance vite le build puis lis la doc (https://d.ci/x).", s.toString())
        assertTrue(s.getSpans(0, s.length, StyleSpan::class.java).isNotEmpty())
        assertTrue(s.getSpans(0, s.length, TypefaceSpan::class.java).any { it.family == "monospace" })
    }

    @Test fun theTitleIsTheFirstHeadingOrTheFirstWords() {
        assertEquals("Plus rapide au démarrage", ReplyPdf.titleOf(reply, "Réponse"))
        assertEquals("C’est fait.", ReplyPdf.titleOf("C’est fait. Les trois fichiers sont à jour.", "Réponse"))
        assertEquals("Réponse", ReplyPdf.titleOf("```kotlin\nval x = 1\n```", "Réponse"))
    }

    @Test fun aLongReplyRunsOverSeveralPagesAndEveryPageIsDrawn() {
        val long = reply + "\n\n" + (1..60).joinToString("\n\n") { "Paragraphe $it : une phrase assez longue pour remplir la ligne et passer à la suivante sans effort." }
        val sink = BitmapPages()
        val count = ReplyPdf.draw("Plus rapide au démarrage", ReplyPdf.items(long), sink)
        assertTrue("pages=$count", count >= 3)
        assertEquals(count, sink.pages.size)
        for (p in sink.pages) {
            var ink = 0
            for (y in 60 until ReplyPdf.PAGE_H - 60 step 6) for (x in 48 until ReplyPdf.PAGE_W - 48 step 6) if (p.getPixel(x, y) != Color.WHITE) ink++
            assertTrue("blank page", ink > 50)
        }
    }

    @Test fun theTitleIsNotRepeatedByTheFirstHeading() {
        val sink = BitmapPages()
        ReplyPdf.draw("Plus rapide au démarrage", ReplyPdf.items(reply), sink)
        val withTitleTwice = BitmapPages()
        ReplyPdf.draw("Un autre titre", ReplyPdf.items(reply), withTitleTwice)
        fun inkRows(b: Bitmap) = (48 until 400).count { yy -> (48 until ReplyPdf.PAGE_W - 48 step 3).any { xx -> b.getPixel(xx, yy) != Color.WHITE } }
        assertTrue(inkRows(sink.pages[0]) < inkRows(withTitleTwice.pages[0]))
    }

    @Test fun aShortReplyIsOnePage() {
        val sink = BitmapPages()
        assertEquals(1, ReplyPdf.draw("Réponse", ReplyPdf.items("C’est fait."), sink))
    }
}

/** A reply as an agent writes one (heading, list, code, table, a chart): shared by the tests and the goldens. */
internal val V021V_SAMPLE_REPLY = """
## Plus rapide au démarrage

J’ai déplacé le chargement des polices hors du fil principal. **Résultat** : l’app s’ouvre en `0,9 s` au lieu de 1,6 s.

1. Polices chargées en arrière-plan
2. Image d’accueil réduite de moitié
- Rien n’a changé pour toi à l’écran

| Fichier | Avant | Après |
|---|---:|---:|
| MainActivity.kt | 1,6 s | 0,9 s |
| Fonts.kt | 420 ms | 40 ms |
| splash.webp | 310 Ko | 150 Ko |

```bash
./gradlew test
```

```outlaw-chart
{"type":"bar","title":"Temps de démarrage","labels":["Avant","Après"],"values":[1.6,0.9],"unit":"s"}
```

> Testé sur cette machine seulement.
""".trimIndent()
