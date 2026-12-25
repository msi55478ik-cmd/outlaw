package com.jarves.mh.ui.glass

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** UXA A4 (UX_CHAT #6, glass part) through the real reasonLabel mapping: the JANK group reads in plain French. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [33], qualifiers = "fr")
class UxAGlassReasonPlainTest {
    @Test fun jankGroupReadsPlain() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        assertEquals("Pour garder l\u2019appli fluide", ctx.getString(reasonLabel(GlassReasonGroup.JANK)))
    }
}
