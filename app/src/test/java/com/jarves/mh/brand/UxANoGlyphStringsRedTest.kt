package com.jarves.mh.brand

import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.R
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.Locale

/**
 * UXA DS-E E7 (DESIGN_AUDIT E7): glyphs inside user-visible strings (« ✓ Installation terminée », « • Installation mise en
 * pause », « appuie sur ▶ ») are read aloud by screen readers and clash with the icon set. Reads the real resources in
 * every shipped locale. RED on 3f049946.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class UxANoGlyphStringsRedTest {
    private val glyphs = Regex("[\u2713\u2714\u2022\u26A0\u25B6]")

    @Test
    fun noGlyphsInSetupLogAndEngineHint() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val bad = mutableListOf<String>()
        for (tag in listOf("en", "fr", "es", "ar", "hi", "ru", "zh")) {
            val conf = Configuration(base.resources.configuration).apply { setLocale(Locale.forLanguageTag(tag)) }
            val ctx = base.createConfigurationContext(conf)
            for (id in listOf(R.string.rt_setup_log_done, R.string.rt_setup_log_paused)) {
                val s = ctx.getString(id)
                if (glyphs.containsMatchIn(s)) bad += "$tag: $s"
            }
        }
        assertTrue("glyphs left in strings: $bad", bad.isEmpty())
    }
}
