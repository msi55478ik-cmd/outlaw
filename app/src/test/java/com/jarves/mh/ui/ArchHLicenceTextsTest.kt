package com.jarves.mh.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ARCH-H ARCH-6 (item 25, MUST): talloc is LGPL-3.0, and the LGPL-3.0 is a set of additional permissions on
 * top of the GPL-3.0, so both full texts must ship in the APK and be named on the « Licences » screen.
 */
class ArchHLicenceTextsTest {
    private val assets = listOf(File("src/main/assets/licenses"), File("app/src/main/assets/licenses")).first { it.isDirectory }

    @Test
    fun theFullGplAndLgplTextsShipAsAssets() {
        val gpl = File(assets, "gpl-3.0.txt").readText()
        assertTrue(gpl.contains("GNU GENERAL PUBLIC LICENSE") && gpl.contains("Version 3, 29 June 2007"))
        assertTrue("the whole text, not a pointer", gpl.contains("END OF TERMS AND CONDITIONS") && gpl.length > 30_000)
        val lgpl = File(assets, "lgpl-3.0.txt").readText()
        assertTrue(lgpl.contains("GNU LESSER GENERAL PUBLIC LICENSE") && lgpl.contains("Version 3, 29 June 2007"))
        assertTrue("the whole text, not a pointer", lgpl.contains("Revised Versions of the GNU Lesser General Public License") && lgpl.length > 6_000)
        val talloc = File(assets, "talloc-LGPL-3.0-or-later.txt").readText()
        assertTrue("talloc's notice points at the bundled texts", talloc.contains("lgpl-3.0.txt") && talloc.contains("gpl-3.0.txt"))
    }

    @Test
    fun theLicencesScreenNamesEveryBundledText() {
        val texts = LICENCE_TEXTS.toMap()
        assertEquals("gpl-3.0.txt", texts["GPL-3.0"])
        assertEquals("lgpl-3.0.txt", texts["LGPL-3.0"])
        assertEquals("proot-GPL-2.0.txt", texts["GPL-2.0"])
        for ((name, file) in LICENCE_TEXTS) assertTrue("$name -> $file is in the APK", File(assets, file).isFile)
        assertEquals("talloc", "LGPL-3.0", LICENCES.toMap()["talloc"])
    }
}
