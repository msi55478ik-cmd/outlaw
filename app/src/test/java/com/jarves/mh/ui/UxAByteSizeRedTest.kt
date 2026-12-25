package com.jarves.mh.ui

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * UXA DS-E #38 red guard: in French the app printed English units with a useless « ,0 » (« 88,0 MB sur 212,0 MB » on the
 * first-run download). Calls the real formatFileSize used by every screen. RED on 3f049946.
 */
class UxAByteSizeRedTest {
    @Test
    fun frenchSizesUseFrenchUnits() {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.FRANCE)
            assertEquals("88\u202FMo", formatFileSize(88L * 1_048_576))
            assertEquals("7,4\u202FMo", formatFileSize(7_759_462L))
            assertEquals("12\u202FKo", formatFileSize(12L * 1_024))
        } finally {
            Locale.setDefault(before)
        }
    }
}
