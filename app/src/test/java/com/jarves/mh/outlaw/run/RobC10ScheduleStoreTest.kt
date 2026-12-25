package com.jarves.mh.outlaw.run

import com.jarves.mh.hooks.ProjectApprovalMode
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** C10 (whole-app audit): an unreadable routines file is set aside, never wiped by the next save; a failed save is kept. */
class RobC10ScheduleStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private val zone = ZoneId.of("Africa/Abidjan")
    private val now = ZonedDateTime.of(2026, 10, 25, 6, 0, 0, 0, zone).toInstant().toEpochMilli()

    private fun schedules(file: File) = Schedules(ScheduleStore(file), { }, { ProjectApprovalMode.DEMANDER }, {}, { now }, { zone })

    @Test fun aTornRoutinesFileSurvivesTheNextSave() {
        val file = File(tmp.root, "schedules.json")
        val torn = "{\"schema\":1,\"schedules\":[{\"id\":\"a\",\"projectId\":\"p\",\"title\":\"Rapport du ma"
        file.writeText(torn)
        val s = schedules(file)
        assertTrue(s.list.value.isEmpty())
        s.add("p", "c", "", "nouvelle routine", ProjectApprovalMode.DEMANDER, 7, 0, ScheduleRepeat.DAILY)
        val aside = tmp.root.listFiles()!!.filter { it.name.startsWith("schedules.json.corrupt-") }
        assertEquals(1, aside.size)
        assertEquals(torn, aside.single().readText())
        assertEquals(1, ScheduleStore(file).load().size)
    }
}
