package com.jarves.mh.outlaw.tool

import com.jarves.mh.ui.LICENCES
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** IH25 (RV-IH24 NIT): every optional engine named in THIRD_PARTY_NOTICES is also on the in-app « Licences » screen. */
class Ih25LicencesListTest {
    private val notices = listOf(File("src/main/assets/licenses/THIRD_PARTY_NOTICES.txt"), File("app/src/main/assets/licenses/THIRD_PARTY_NOTICES.txt"))
        .first { it.exists() }.readText()

    @Test fun theOptionalEnginesAreListedWithTheirLicence() {
        val names = LICENCES.toMap()
        for (engine in listOf("Codync", "Rakazo", "OpenMausBot (MausBot)")) {
            assertTrue("$engine missing from THIRD_PARTY_NOTICES", notices.contains(engine.substringBefore(" (")))
            assertEquals("$engine on the Licences screen", "Apache-2.0", names[engine])
        }
    }

    /** IH26 (DR-IH25 NIT-2): the engines appear in the order of the « Moteurs » screen: MausBot, Codync, Rakazo. */
    @Test fun theEnginesFollowTheMoteursScreenOrder() {
        val order = LICENCES.map { it.first }
        val engines = order.filter { it in setOf("OpenMausBot (MausBot)", "Codync", "Rakazo") }
        assertEquals(listOf("OpenMausBot (MausBot)", "Codync", "Rakazo"), engines)
        assertEquals("the three engines sit together", 2, order.indexOf("Rakazo") - order.indexOf("OpenMausBot (MausBot)"))
    }
}
