package com.jarves.mh.ui.design

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** UXA DS-E #38 follow-up on the real resource-backed formatter (design/Sizes.kt ByteSize.format): « 1,8 Ko » in French. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [33], qualifiers = "fr")
class UxAKiloUnitTest {
    @Test fun filesSheetSizeUsesKo() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        assertEquals("1,8\u00A0Ko".replace("\u00A0", " "), ByteSize.format(ctx, 1_843L).replace("\u00A0", " ").replace("\u202F", " "))
    }
}
