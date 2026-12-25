package com.jarves.mh.outlaw.run

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** C10: what was set aside and whether the latest save worked are kept, not swallowed. */
class RobC10ScheduleSaveStateTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun anUnknownSchemaIsSetAsideTooAndRecorded() {
        val file = File(tmp.root, "schedules.json")
        file.writeText("{\"schema\":9,\"schedules\":[]}")
        val store = ScheduleStore(file)
        assertTrue(store.load().isEmpty())
        assertNotNull(store.setAside)
        assertFalse(file.exists())
    }

    @Test fun aFailedSaveIsKeptNotSwallowed() {
        val blocker = File(tmp.root, "notadir").apply { writeText("x") }
        val store = ScheduleStore(File(blocker, "schedules.json")) // parent is a file: every write fails
        store.save(emptyList())
        assertTrue(store.saveFailed.value)
        val good = ScheduleStore(File(tmp.root, "ok/schedules.json"))
        good.save(emptyList())
        assertFalse(good.saveFailed.value)
        assertTrue(good.load().isEmpty())
    }
}
