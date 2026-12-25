package com.jarves.mh.data

import com.jarves.mh.harness.AgyMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProjectAgentSettingsTest {
    @Test
    fun roundTrip() {
        val settings = ProjectAgentSettings(
            model = "claude-sonnet-5",
            effort = "high",
            mode = AgyMode.PLAN,
            actMode = AgyMode.fromKey("auto")!!,
            verifyEnabled = false,
            verifyCommand = "npm test",
            autoReview = true,
        )
        assertEquals(settings, ProjectAgentSettings.decode(settings.encode()))
    }

    @Test
    fun blankOrBrokenIsNull() {
        assertNull(ProjectAgentSettings.decode(null))
        assertNull(ProjectAgentSettings.decode(""))
        assertNull(ProjectAgentSettings.decode("{not json"))
    }

    @Test
    fun legacyPlanFlag() {
        assertEquals(AgyMode.PLAN, ProjectAgentSettings.decode("""{"plan":true}""")!!.mode)
        assertEquals(AgyMode.AUTO, ProjectAgentSettings.decode("""{"plan":false}""")!!.mode)
        assertNull(ProjectAgentSettings.decode("""{"model":"x"}""")!!.mode)
    }

    @Test
    fun defaultsAndPlanNeverActMode() {
        val decoded = ProjectAgentSettings.decode("""{"model":"","actMode":"plan"}""")!!
        assertNull(decoded.model)
        assertNull(decoded.effort)
        assertEquals(AgyMode.AUTO, decoded.actMode)
        assertEquals(true, decoded.verifyEnabled)
        assertEquals("", decoded.verifyCommand)
        assertEquals(false, decoded.autoReview)
    }

    @Test
    fun writesTheKeysTheViewModelWrote() {
        val json = org.json.JSONObject(ProjectAgentSettings(model = "m", effort = "low").encode())
        assertEquals(
            setOf("model", "effort", "mode", "actMode", "verify", "verifyCmd", "autoReview"),
            json.keys().asSequence().toSet(),
        )
    }
}
