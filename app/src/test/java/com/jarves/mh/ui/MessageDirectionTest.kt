package com.jarves.mh.ui

import androidx.compose.ui.unit.LayoutDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Minor 1 (Arabic): a Markdown block takes the direction of its first strong character. */
class MessageDirectionTest {
    @Test fun latinBlockIsLtr() {
        assertEquals(LayoutDirection.Ltr, firstStrongDirection("Ajoute un mode sombre au site."))
        assertEquals(LayoutDirection.Ltr, firstStrongDirection("**1.** `app/page.tsx` : fait"))
    }

    @Test fun arabicBlockIsRtl() {
        assertEquals(LayoutDirection.Rtl, firstStrongDirection("أضف وضعًا داكنًا إلى `app/page.tsx`."))
        assertEquals(LayoutDirection.Rtl, firstStrongDirection("שלום"))
    }

    @Test fun neutralTextKeepsTheUiDirection() {
        assertNull(firstStrongDirection("42 + 1 = 43 ✓"))
        assertNull(firstStrongDirection(""))
    }
}
