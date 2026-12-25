package com.jarves.mh.runtime.acp

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** beta-4 F3 (Gemini critic S5, root steer): the sentence the person reads, as Android produces it, per locale. */
@RunWith(AndroidJUnit4::class)
class GeminiTurnTextsLocaleTest {
    private fun say(error: AcpProviderError): String =
        ApplicationProvider.getApplicationContext<Context>().getString(AcpTurnTexts.providerErrorRes(error), "Gemini CLI")

    @Test @Config(sdk = [35], qualifiers = "fr")
    fun french() {
        assertEquals("Gemini CLI\u00a0: clé refusée. Remplace-la dans Moteurs.", say(AcpProviderError.KEY_REFUSED))
        assertEquals("Gemini CLI\u00a0: limite atteinte pour cette clé.", say(AcpProviderError.QUOTA))
    }

    @Test @Config(sdk = [35], qualifiers = "en")
    fun english() {
        assertEquals("Gemini CLI: the key was refused. Replace it in Engines.", say(AcpProviderError.KEY_REFUSED))
        assertEquals("Gemini CLI: limit reached for this key.", say(AcpProviderError.QUOTA))
    }

    @Test @Config(sdk = [35], qualifiers = "ar")
    fun arabic() {
        assertEquals("Gemini CLI: تم رفض المفتاح. استبدله في المحركات.", say(AcpProviderError.KEY_REFUSED))
    }
}
