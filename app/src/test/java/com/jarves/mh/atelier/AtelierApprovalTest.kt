package com.jarves.mh.atelier

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The invariant « Demander never auto-approves », for the Atelier: every write is a DESTRUCTIVE call shown on the card
 * (never « Toujours autoriser »), asks in Demander AND Auto, is refused in Plan, and nothing is applied without a yes.
 */
class AtelierApprovalTest {
    private fun set(content: String) = JSONObject().put("op", "set").put("path", "theme.json").put("content", content).put("summary", "Accent bleu").toString()

    @Test fun nativeToolWritesAreDestructiveAndNeverAlwaysAllowed() = runBlocking {
        val ops = AtelierTestKit.ops()
        val tool = OutlawConfigTool(ops)
        val write = ToolCall("c1", AtelierOps.TOOL_NAME, set(AtelierTestKit.BLUE_THEME))
        assertEquals(ToolAccess.DESTRUCTIVE, tool.accessFor(write))
        val preview = tool.preview(write, com.jarves.mh.outlaw.tool.ToolContext("r", "p", "p", java.io.File("."), "/workspace/p"))
        assertFalse("never « Toujours autoriser »", preview.canAlwaysAllow)
        assertTrue("the card shows the diff", preview.diffPreview.orEmpty().contains("3B82F6"))
        assertEquals(ToolAccess.READ, tool.accessFor(ToolCall("c2", AtelierOps.TOOL_NAME, """{"op":"get","path":"theme.json"}""")))
    }

    @Test fun anInvalidNativeWriteGetsNoCardAndIsNeverApplied() = runBlocking {
        val store = AtelierTestKit.store()
        val tool = OutlawConfigTool(AtelierTestKit.ops(store))
        val bad = ToolCall("c3", AtelierOps.TOOL_NAME, set("""{"typography":{"scale":7}}"""))
        assertEquals(ToolAccess.READ, tool.accessFor(bad))
        val out = tool.run(bad, com.jarves.mh.outlaw.tool.ToolContext("r", "p", "p", java.io.File("."), "/workspace/p"))
        assertTrue(out.isError)
        assertTrue(out.content, out.content.contains("typography.scale"))
        assertTrue(store.state.value.tokens.isDefault)
    }

    @Test fun guestWriteAppliesOnlyAfterTheCardSaysYes() = runBlocking {
        val store = AtelierTestKit.store()
        val no = AtelierTestKit.deny()
        val r1 = AtelierTestKit.bridge(AtelierTestKit.ops(store), no).handle("proj__c1", set(AtelierTestKit.BLUE_THEME))
        assertEquals(1, no.asks.size)
        assertFalse(no.asks.single().preview.canAlwaysAllow)
        assertTrue(r1, r1.startsWith("refused"))
        assertTrue("refused = nothing applied", store.state.value.tokens.isDefault)

        val yes = AtelierTestKit.allow()
        val r2 = AtelierTestKit.bridge(AtelierTestKit.ops(store), yes).handle("proj__c2", set(AtelierTestKit.BLUE_THEME))
        assertTrue(r2, r2.startsWith("appliqué"))
        assertEquals(0xFF3B82F6L, store.state.value.tokens.darkColors["accent"])
    }

    @Test fun autoStillAsksAndPlanRefusesWithoutAsking() = runBlocking {
        val store = AtelierTestKit.store()
        val auto = AtelierTestKit.deny()
        AtelierTestKit.bridge(AtelierTestKit.ops(store), auto, ProjectApprovalMode.AUTO).handle("proj__c1", set(AtelierTestKit.BLUE_THEME))
        assertEquals("« Auto » asks for an Atelier write too", 1, auto.asks.size)

        val plan = AtelierTestKit.allow()
        val r = AtelierTestKit.bridge(AtelierTestKit.ops(store), plan, ProjectApprovalMode.PLAN).handle("proj__c2", set(AtelierTestKit.BLUE_THEME))
        assertEquals("« Plan » refuses before any card", 0, plan.asks.size)
        assertTrue(r, r.startsWith("refused"))
        assertTrue(store.state.value.tokens.isDefault)
    }

    @Test fun readsNeverAskAndInvalidWritesNeverReachTheCard() = runBlocking {
        val port = AtelierTestKit.allow()
        val b = AtelierTestKit.bridge(AtelierTestKit.ops(), port)
        assertTrue(b.handle("proj__c1", """{"op":"list"}""").contains("theme.json"))
        val r = b.handle("proj__c2", set("""{"colors":{"dark":{"accent":"rouge"}}}"""))
        assertTrue(r, r.startsWith("refusé"))
        assertEquals(0, port.asks.size)
        assertTrue(b.handle("proj__c3", """{"op":"set","path":"../../root/.gemini/settings.json","content":"{}"}""").startsWith("refusé"))
        assertEquals(0, port.asks.size)
    }

    @Test fun undoWithoutANumberUndoesTheLastChangeAfterAYes() = runBlocking {
        val store = AtelierTestKit.store()
        val port = AtelierTestKit.allow()
        val b = AtelierTestKit.bridge(AtelierTestKit.ops(store), port)
        b.handle("proj__c1", set(AtelierTestKit.BLUE_THEME))
        val r = b.handle("proj__c2", """{"op":"undo"}""")
        assertTrue(r, r.startsWith("appliqué"))
        assertEquals(2, port.asks.size)
        assertTrue(store.state.value.tokens.isDefault)
    }
}
