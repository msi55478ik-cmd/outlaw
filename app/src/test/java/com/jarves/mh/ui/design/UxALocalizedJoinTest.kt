package com.jarves.mh.ui.design

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.R
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** DRFIX12 (RV-DRFIX10 MUST 1): the one join separator resource and the localized percent the code-built captions use. */
@RunWith(AndroidJUnit4::class)
class UxALocalizedJoinTest {
    private fun sep() = ApplicationProvider.getApplicationContext<Context>().getString(R.string.ui_join_sep)

    @Config(qualifiers = "ar")
    @Test fun arabicSeparatorIsAnEmDash() = assertEquals(" \u2014 ", sep())

    @Config(qualifiers = "fr")
    @Test fun frenchSeparatorIsAMiddleDot() = assertEquals(" \u00b7 ", sep())

    @Test fun percentUsesTheLocaleDigitsAndSign() {
        val ar = localizedPercent(42, Locale.forLanguageTag("ar"))
        assertTrue(ar, ar.contains("\u0664\u0662") && ar.contains("\u066a"))
        val fr = localizedPercent(42, Locale.FRANCE)
        assertTrue(fr, fr.startsWith("42") && (fr.contains("\u202f%") || fr.contains("\u00a0%")))
        assertEquals("42%", localizedPercent(42, Locale.US))
    }

    @Test fun arabicCaptionIsPercentDashBytes() {
        val s = progressCaption(88f / 212f, "88 MB", " \u2014 ", Locale.forLanguageTag("ar"))
        assertTrue(s, s.contains("\u066a") && s.endsWith(" \u2014 88 MB") && !s.contains("\u00b7"))
    }
}
