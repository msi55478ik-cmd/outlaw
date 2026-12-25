package com.jarves.mh.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * FIX128 (RV-ARCHH SHOULD-7): PRoot is GPL-2.0-or-later (third_party/proot/src/cli/cli.c: « or (at your option) any
 * later version »); a GPL-2.0-only PRoot could not take the LGPL-3.0 talloc linked into it. The shipped notices (root
 * file and assets copy), the Licences screen list and the « Code source » line say so in every locale. Reads the real
 * shipped files and the real [LICENCES] list. Red on c0cf1dec: they said « GPL-2.0 ».
 */
class Fix128ProotLicenceWordingTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "THIRD_PARTY_NOTICES").isFile }
    private val asset = File(root, "app/src/main/assets/licenses/THIRD_PARTY_NOTICES.txt")
    private val prootGplOnly = Regex("""PRoot[^\n]{0,60}?GPL-2\.0(?!-or-later|\.txt)""")

    @Test
    fun noticesAndLicencesListSayGpl2OrLater() {
        val proot = File(root, "third_party/proot/src/cli/cli.c")
        if (proot.isFile) assertTrue("PRoot's own header grants any later version", proot.readText().contains("any later version"))
        for (f in listOf(File(root, "THIRD_PARTY_NOTICES"), asset)) {
            val text = f.readText()
            assertFalse("${f.name}: ${prootGplOnly.find(text)?.value}", prootGplOnly.containsMatchIn(text))
            assertTrue(f.name, text.contains("PRoot — https://github.com/termux/proot — GPL-2.0-or-later"))
        }
        assertEquals("GPL-2.0-or-later", LICENCES.toMap()["PRoot"])
    }

    /**
     * beta-4 F3 (AUDIT B #2, e29554aa): the « Code source » row and its line are gone (its zip was never published, a
     * 404). PRoot's licence is still named in the Licences dialog (LICENCES, the test above). No locale may keep a source
     * line that says something else. PRoot's source offer at release stays open in the lane's MERGE_LOG.
     */
    @Test
    fun noLocaleKeepsAStaleSourceLine() {
        val res = File(root, "app/src/main/res")
        val files = res.listFiles { d -> d.name.startsWith("values") }!!.mapNotNull { File(it, "strings_d04.xml").takeIf(File::isFile) }
        assertTrue("7 locales: ${files.size}", files.size >= 7)
        for (f in files) assertFalse("${f.parentFile?.name} still has d6_st_source_desc", f.readText().contains("name=\"d6_st_source_desc\""))
    }
}
