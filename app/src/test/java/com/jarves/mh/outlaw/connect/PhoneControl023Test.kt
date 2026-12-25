package com.jarves.mh.outlaw.connect

import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.tool.ToolContext
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 0.2.3 (9) — « Contrôle du téléphone » (Phone Harness port): every action asks, never « Toujours », no password ever read or typed. */
class PhoneControl023Test {
    private val ctx = ToolContext("r", "p", "p", File(System.getProperty("java.io.tmpdir")), "/w")

    private class Fake(var on: Boolean = true) : PhoneScreen {
        val did = mutableListOf<String>()
        val snap = PhoneScreen.Snapshot("Messages", listOf(
            PhoneScreen.Node(0, "Awa Koné", clickable = true, editable = false, scrollable = false),
            PhoneScreen.Node(1, "Message", clickable = true, editable = true, scrollable = false),
            PhoneScreen.Node(2, "hunter2", clickable = false, editable = true, scrollable = false, password = true),
            PhoneScreen.Node(3, "", clickable = false, editable = false, scrollable = true),
        ))
        override fun enabled() = on
        override fun read() = snap.also { did += "read" }
        override fun tap(id: Int) = true.also { did += "tap:$id" }
        override fun type(id: Int, text: String) = true.also { did += "type:$id:$text" }
        override fun scroll(direction: PhoneScreen.Direction) = true.also { did += "scroll:$direction" }
        override fun nav(to: PhoneScreen.Nav) = true.also { did += "nav:$to" }
    }

    @Test fun everyActionIsATelephoneToolThatAsksAndIsNeverRemembered() = runBlocking {
        val tools = PhoneControl.tools(Fake())
        assertEquals(listOf("screen_read", "tap", "type", "scroll", "navigate").map { "mcp__telephone__$it" }, tools.map { it.spec.name })
        for (t in tools) {
            assertEquals(ToolAccess.NETWORK, t.spec.access)
            val p = t.preview(ToolCall("c", t.spec.name, """{"id":1,"text":"Bonjour","direction":"down","to":"back"}"""), ctx)
            assertFalse(t.spec.name, p.canAlwaysAllow)
            assertFalse(p.summary.contains("mcp__"))
        }
        // The approval policy reads the « telephone » server as phone data (PROTECTED: asks at every level).
        val policy = File("src/main/java/com/jarves/mh/hooks/ApprovalPolicy.kt").takeIf { it.exists() } ?: File("app/src/main/java/com/jarves/mh/hooks/ApprovalPolicy.kt")
        assertTrue(policy.readText().contains("PhoneTools.SERVER + \"__\")) return ActionKind.PHONE_DATA"))
    }

    @Test fun aPasswordFieldIsNeverShownNorTypedInto() = runBlocking {
        val f = Fake()
        val tools = PhoneControl.tools(f)
        fun tool(n: String) = tools.first { it.spec.name.endsWith("__$n") }
        val read = tool("screen_read").run(ToolCall("c", "x", "{}"), ctx)
        assertFalse(read.isError)
        assertFalse(read.content.contains("hunter2"))
        assertTrue(read.content.contains("[0] Awa Koné · tap"))
        assertTrue(read.content.contains("[1] Message · tap,type"))
        assertTrue(tool("type").run(ToolCall("c", "x", """{"id":2,"text":"x"}"""), ctx).isError)
        assertFalse(tool("type").run(ToolCall("c", "x", """{"id":1,"text":"Bonjour"}"""), ctx).isError)
        assertEquals(listOf("read", "type:1:Bonjour"), f.did)
    }

    @Test fun offMeansNothingRunsAndTheEngineIsToldWhere() = runBlocking {
        val f = Fake(on = false)
        for (t in PhoneControl.tools(f)) {
            val o = t.run(ToolCall("c", t.spec.name, """{"id":0,"text":"a","direction":"up","to":"home"}"""), ctx)
            assertTrue(o.isError)
        }
        assertEquals(emptyList<String>(), f.did)
    }

    @Test fun theServiceIsDeclaredBehindTheSystemPermissionAndTheAppRegistersTheTools() {
        val root = if (File("src/main").isDirectory) File("src/main") else File("app/src/main")
        val manifest = File(root, "AndroidManifest.xml").readText()
        val svc = manifest.substringAfter("android:name=\".outlaw.connect.PhoneControlService\"").substringBefore("</service>")
        assertTrue(svc.contains("android.permission.BIND_ACCESSIBILITY_SERVICE"))
        assertTrue(File(root, "res/xml/phone_control_service.xml").readText().contains("canRetrieveWindowContent=\"true\""))
        assertTrue(File(root, "java/com/jarves/mh/outlaw/connect/PhoneTools.kt").readText().contains("PhoneControl.tools(DevicePhoneScreen("))
    }
}
