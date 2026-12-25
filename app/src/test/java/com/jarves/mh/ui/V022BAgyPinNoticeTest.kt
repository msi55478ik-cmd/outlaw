package com.jarves.mh.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** OUTLAW 0.2.2 F: the pinned-version message is never shown on its own (mid-turn), only after the person's action. */
class V022BAgyPinNoticeTest {
    @Test fun neverWithoutTheirAction() {
        assertNull(AgyPinNotice.toast(restored = true, userAction = false))
        assertNull(AgyPinNotice.toast(restored = false, userAction = true))
        assertEquals(com.jarves.mh.R.string.hci_agy_auto_updated, AgyPinNotice.toast(restored = true, userAction = true))
    }

    @Test fun theStartUpRepairAsksForNoMessage() {
        val src = File("src/main/java/com/jarves/mh/ui/MainViewModel.kt").readText()
        val start = src.indexOf("private fun refreshAntigravityAtStartup()")
        val body = src.substring(start, src.indexOf("\n    }\n", start))
        assertFalse("the start-up repair must not toast directly", "toastMessage = if (restored) str(R.string.hci_agy_auto_updated)" in body)
        assert("AgyPinNotice.toast(restored, userAction = false)" in body)
    }

    @Test fun plainWordsInEveryLocale() {
        for (d in listOf("values", "values-fr", "values-es", "values-ar", "values-hi", "values-ru", "values-zh")) {
            val text = File("src/main/res/$d").listFiles().orEmpty().filter { it.name.endsWith(".xml") }.map { it.readText() }
                .firstNotNullOfOrNull { Regex("<string name=\"hci_agy_auto_updated\">([^<]*)</string>").find(it)?.groupValues?.get(1) }
            assertFalse("$d: $text", text == null || "CLI" in text || "fixée" in text)
        }
    }
}
