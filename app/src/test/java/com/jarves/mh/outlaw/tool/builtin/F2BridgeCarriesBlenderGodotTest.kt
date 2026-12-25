package com.jarves.mh.outlaw.tool.builtin

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.agent.RecordingExec
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * F2 item 4: the app's bridge (Outlaw's own MCP tools for Claude Code, agy and the ACP engines) carried only the
 * « Intégrés », never Blender or Godot. It now carries them under the native engine's own conditions: Blender when its
 * switch is on and a target is there (Outlaw's Linux, or the paired Blender app), Godot when Outlaw's Linux is there.
 * The tool-set ids (the engines' config signature) follow, so a config is rewritten when they appear.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class F2BridgeCarriesBlenderGodotTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private fun names(exec: com.jarves.mh.tools.impl.LinuxExec?) = BuiltinMcp.bridgeTools(context, exec).map { it.spec.name }

    @Test fun withOutlawsLinuxTheBridgeCarriesBlenderAndGodot() {
        val n = names(RecordingExec())
        assertTrue(n.toString(), "blender_scene_info" in n)
        assertTrue(n.toString(), "godot_project_info" in n && "godot_edit" in n)
        assertTrue("the « Intégrés » are still there", n.any { !it.startsWith("blender_") && !it.startsWith("godot_") })
        val ids = BuiltinMcp.bridgeToolIds(context, RecordingExec())
        assertTrue(ids.toString(), ids.any { it.startsWith("blender:") } && ids.any { it.startsWith("godot:") })
    }

    @Test fun withoutLinuxOrAPairedBlenderNeitherIsOffered() {
        val n = names(null)
        assertFalse(n.toString(), n.any { it.startsWith("blender_") || it.startsWith("godot_") })
        val ids = BuiltinMcp.bridgeToolIds(context, null)
        assertFalse(ids.toString(), ids.any { it.startsWith("blender:") || it.startsWith("godot:") })
    }

    @Test fun theSameBlenderAndGodotAsTheNativeEngine() {
        val exec = RecordingExec()
        val native = BuiltinMcp.forApp(context, exec, connectors = false).map { it.spec.name }.filter { it.startsWith("blender_") || it.startsWith("godot_") }.toSet()
        val bridge = names(exec).filter { it.startsWith("blender_") || it.startsWith("godot_") }.toSet()
        assertTrue(native.isNotEmpty())
        assertTrue("native $native, bridge $bridge", native == bridge)
    }
}
