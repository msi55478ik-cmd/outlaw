package com.jarves.mh.ui.agy

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Critic R3 N1: saved /usage rows say how old they are, as a short label (« il y a 3 min »), in the 7 locales, with each
 * language's own plural forms and the number kept left-to-right inside an isolate (Arabic reads « منذ ٣ دقائق » right).
 * Rows under a minute old are current: no label.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class AgyReportAgeTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val min = 60_000L
    private val hour = 60 * min
    private val day = 24 * hour

    private fun res(tag: String): Resources =
        context.createConfigurationContext(Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag(tag)) }).resources

    private fun label(tag: String, ageMs: Long): String = agyReportAgeText(res(tag), ageMs)!!

    /** The number inside an LTR isolate (Western or Arabic-Indic digits), or no number at all (Arabic one/two). */
    private val isolatedNumber = Regex("\u2066[0-9\u0660-\u0669\u06F0-\u06F9]+\u2069")
    private val bareDigit = Regex("[0-9\u0660-\u0669\u06F0-\u06F9]")

    @Test fun theAgeIsInMinutesThenHoursThenDays() {
        assertNull("under a minute: current, no label", agyReportAge(59_999))
        assertEquals(AgyReportAge(AgyReportAge.Span.MINUTES, 1), agyReportAge(min))
        assertEquals(AgyReportAge(AgyReportAge.Span.MINUTES, 3), agyReportAge(3 * min + 59_000))
        assertEquals(AgyReportAge(AgyReportAge.Span.MINUTES, 59), agyReportAge(hour - 1))
        assertEquals(AgyReportAge(AgyReportAge.Span.HOURS, 1), agyReportAge(hour))
        assertEquals(AgyReportAge(AgyReportAge.Span.HOURS, 23), agyReportAge(day - 1))
        assertEquals(AgyReportAge(AgyReportAge.Span.DAYS, 2), agyReportAge(2 * day))
        assertNull("a clock that went back shows no label", agyReportAge(-5_000))
    }

    @Test fun frenchSaysIlYA() {
        assertEquals("il y a \u20663\u2069 min", label("fr", 3 * min))
        assertEquals("il y a \u20662\u2069 h", label("fr", 2 * hour))
        assertEquals("il y a \u20661\u2069 jour", label("fr", day))
        assertEquals("il y a \u20663\u2069 jours", label("fr", 3 * day))
    }

    @Test fun arabicUsesItsSixPluralFormsAndKeepsTheNumberLeftToRight() {
        assertEquals("منذ دقيقة", label("ar", min))
        assertEquals("منذ دقيقتين", label("ar", 2 * min))
        assertTrue(label("ar", 3 * min), "دقائق" in label("ar", 3 * min))
        assertTrue(label("ar", 11 * min), "دقيقة" in label("ar", 11 * min) && "دقائق" !in label("ar", 11 * min))
        assertEquals("منذ ساعتين", label("ar", 2 * hour))
        assertTrue(label("ar", 5 * hour), "ساعات" in label("ar", 5 * hour))
        assertTrue(label("ar", 4 * day), "أيام" in label("ar", 4 * day))
    }

    @Test fun russianDaysInflect() {
        assertTrue(label("ru", day), "день" in label("ru", day))
        assertTrue(label("ru", 3 * day), "дня" in label("ru", 3 * day))
        assertTrue(label("ru", 5 * day), "дней" in label("ru", 5 * day))
        assertTrue(label("ru", 21 * day), "день" in label("ru", 21 * day))
    }

    @Test fun everyLocaleIsShortIsolatesItsNumberAndHasNoDotOrStraightQuote() {
        for (tag in listOf("en", "fr", "es", "ar", "hi", "ru", "zh")) {
            for (age in listOf(min, 2 * min, 3 * min, 11 * min, 59 * min, hour, 2 * hour, 5 * hour, 23 * hour, day, 2 * day, 5 * day, 21 * day, 100 * day)) {
                val text = label(tag, age)
                assertTrue("$tag $age: $text", text.isNotBlank() && text.length <= 24)
                val withoutIsolated = isolatedNumber.replace(text, "")
                assertFalse("$tag $age: every digit sits in an LTR isolate: $text", bareDigit.containsMatchIn(withoutIsolated))
                assertFalse("$tag $age: $text", '·' in text || '\'' in text || '"' in text || text.endsWith("."))
            }
            assertNull(agyReportAgeText(res(tag), 30_000))
        }
        assertTrue("other locales are translated, not English", label("es", 3 * min) != label("en", 3 * min) && label("zh", 3 * min) != label("en", 3 * min))
    }
}
