package com.jarves.mh.ui.engines

import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.R
import java.util.Locale
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** DRFIX8 (DR-DRFIX6 M3): the real Arabic install caption, formatted by the app's resources, has no dot that reads as « ٠ ». */
@RunWith(AndroidJUnit4::class)
class UxAArabicPercentTest {
    private fun ar() = ApplicationProvider.getApplicationContext<android.content.Context>().let { ctx ->
        ctx.createConfigurationContext(Configuration(ctx.resources.configuration).apply { setLocale(Locale.forLanguageTag("ar")) })
    }

    @Test fun theArabicInstallCaptionReadsFortyTwoPercent() {
        val caption = ar().getString(R.string.engm_installing, 42)
        assertTrue(caption, caption.endsWith("٪"))
        assertFalse(caption, "·" in caption)
        assertFalse(caption, "%" in caption)
        assertTrue(caption, "٤٢" in caption || "42" in caption)
        assertFalse(caption, "٤٢٠" in caption || "420" in caption)
    }

    @Test fun theArabicSizeLinesKeepTheirNumbersApartFromTheSeparator() {
        val c = ar()
        for (s in listOf(c.getString(R.string.engm_size, 70, 170), c.getString(R.string.engm_not_installed, 70))) assertFalse(s, "·" in s)
    }
}
