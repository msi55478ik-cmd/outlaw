package com.jarves.mh.outlaw.ux

import com.jarves.mh.outlaw.core.RunEnd
import com.jarves.mh.outlaw.core.UsageTotals
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** PB1-3 (RV-H8 SHOULD 6): the engine's own words come from the locale's strings, not French literals. */
class PB1EngineTextsTest {
    @After fun reset() { EngineTexts.current = EngineTexts() }

    private val english = EngineTexts(
        locale = java.util.Locale.US,
        meter = "%1${'$'}s tokens · %2${'$'}.1f MB · ${'$'}%3${'$'}.2f",
        meterCache = "cache %1${'$'}d",
        endDone = "Done",
        diskFree = "%1${'$'}.1f GB free",
    )

    @Test fun meterLineFollowsTheLocaleTexts() {
        val m = BudgetMeter(usage = UsageTotals(inputTokens = 12_000, outputTokens = 300, cachedInputTokens = 5), bytes = 1_048_576L / 2, costMicros = 30_000)
        assertEquals("12,3 k jetons · 0,5 Mo · 0,03 ${'$'} · cache 5", m.line())
        EngineTexts.current = english
        val en = m.line()
        assertEquals("12.3 k tokens · 0.5 MB · ${'$'}0.03 · cache 5", en)
        assertFalse("jetons" in en || "Mo" in en)
    }

    @Test fun endLabelsAndBrokenTranslationsNeverCrash() {
        EngineTexts.current = english
        assertEquals("Done", OutlawUx.defaultLabel(RunEnd.DONE))
        assertEquals("x %1${'$'}d y", EngineTexts(diskFree = "x %1${'$'}d y").let { it.fmt(it.diskFree, 1.5) })
    }

    @Test fun everyLocaleDefinesEveryEngineStringWithTheSamePlaceholders() {
        val res = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }
        val base = strings(File(res, "values/strings_pb1.xml"))
        assertTrue(base.size >= 20)
        val locales = listOf("fr", "es", "ar", "hi", "ru", "zh")
        for (l in locales) {
            val s = strings(File(res, "values-$l/strings_pb1.xml"))
            assertEquals("keys of $l", base.keys, s.keys)
            for ((k, v) in base) assertEquals("placeholders of $k in $l", holders(v), holders(s.getValue(k)))
        }
    }

    private fun strings(f: File): Map<String, String> =
        Regex("""<string name="([^"]+)">(.*?)</string>""").findAll(f.readText()).associate { it.groupValues[1] to it.groupValues[2] }

    private fun holders(v: String): Set<String> = Regex("""%\d\${'$'}[.\d]*[sdf]""").findAll(v).map { it.value }.toSet()
}
