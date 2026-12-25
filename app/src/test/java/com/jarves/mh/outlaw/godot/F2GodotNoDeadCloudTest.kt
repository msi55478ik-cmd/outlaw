package com.jarves.mh.outlaw.godot

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.agent.RecordingExec
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * F2 / audit C #27 (P1): godot_export advertised a « cloud » target, but the app never wires a cloud adapter (null), so
 * the agent could offer an export that always ends in « aucun espace cloud n’est connecté ». The app's tool no longer
 * has the target; a connected cloud (tests, a later adapter) still gets it.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class F2GodotNoDeadCloudTest {
    @Test fun theAppsExportToolOffersNoCloud() {
        val tools = GodotTools.forApp(ApplicationProvider.getApplicationContext(), RecordingExec())
        val export = tools.first { it.spec.name == GodotTools.EXPORT }
        assertFalse(export.spec.parametersSchema, export.spec.parametersSchema.contains("cloud"))
        assertFalse(export.spec.description, export.spec.description.contains("cloud"))
    }

    @Test fun anUnconnectedCloudExporterIsNotOffered() {
        val tool = GodotExportTool(mapOf("local" to NoExport, "cloud" to CloudGodotExporter(null, null)))
        assertFalse(tool.spec.parametersSchema.contains("cloud"))
    }

    private object NoExport : GodotExporter {
        override val id = "local"
        override suspend fun export(platform: GodotPlatform, context: com.jarves.mh.outlaw.tool.ToolContext, debug: Boolean, approvedId: String?): GodotExportResult =
            GodotExportResult.Failed("unused", "unused")
    }

    @Test fun theDescriptionSaysItRunsOnThePhone() {
        val tool = GodotExportTool(mapOf("local" to NoExport))
        assertTrue(tool.spec.description.contains("on the phone"))
    }
}
