package com.jarves.mh.ui.design

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class ByteSizeTest {
    private val fr = Locale.FRENCH
    private fun frSize(b: Long) = ByteSize.format(b, fr) { u ->
        when (u) { ByteSize.Unit.BYTES -> "%1\$s o"; ByteSize.Unit.KB -> "%1\$s ko"; ByteSize.Unit.MB -> "%1\$s Mo"; ByteSize.Unit.GB -> "%1\$s Go" }
    }

    @Test fun frenchUnitsAndDecimals() {
        assertEquals("74 Mo", frSize(73_519_889L)) // the Ubuntu 24.04 core: same number as the Linux upgrade card
        assertEquals("59 Mo", frSize(59_186_788L))
        assertEquals("570 Mo", frSize(569_652_007L))
        assertEquals("9,8 Mo", frSize(9_800_000L))
        assertEquals("1,5 Go", frSize(1_500_000_000L))
        assertEquals("320 ko", frSize(320_000L))
        assertEquals("12 o", frSize(12L))
        assertEquals("0 o", frSize(-5L))
        assertEquals("1 Mo", frSize(999_999L))
    }

    @Test fun englishDecimalPoint() {
        assertEquals("1.5 GB", ByteSize.format(1_500_000_000L, Locale.ENGLISH) { "%1\$s GB" })
    }
}
