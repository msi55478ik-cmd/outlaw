package com.jarves.mh.outlaw.connect

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.outlaw.agents.AgentTask
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.runtime.LiveWorkNotice
import com.jarves.mh.tools.ApprovalKind
import com.jarves.mh.ui.voice.AssistEntry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** OUTLAW 0.2.0 lot AC: the live « Jules travaille… » notification, Outlaw as the phone's assistant, the phone's calendar/contacts/alarms. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class Phone020Test {
    private val manifest = File("src/main/AndroidManifest.xml").readText()
    private val ctx = ToolContext(runId = "r", projectId = "p", projectSlug = "p", hostWorkspace = File("/tmp"), guestWorkspace = "/w")

    private class Fake(var granted: Boolean = false, var answer: Boolean = false) : PhoneData {
        var asks = 0; var reads = 0; val opened = mutableListOf<String>()
        override fun granted(permission: String) = granted
        override suspend fun ask(permission: String): Boolean { asks++; if (answer) granted = true; return answer }
        override fun events(fromMillis: Long, toMillis: Long, max: Int): List<PhoneData.Event> { reads++; return listOf(PhoneData.Event("Dentiste", fromMillis + 3_600_000L, fromMillis + 7_200_000L, "Cocody")) }
        override fun contacts(query: String, max: Int): List<PhoneData.Contact> { reads++; return listOf(PhoneData.Contact("Awa Koné", listOf("+225 07 00 00 00"), emptyList())) }
        override fun openNewEvent(title: String, begin: Long, end: Long, location: String): Boolean { opened += "event:$title"; return true }
        override fun openNewContact(name: String, phone: String, email: String): Boolean { opened += "contact:$name"; return true }
        override fun setAlarm(hour: Int, minute: Int, label: String): Boolean { opened += "alarm:$hour:$minute"; return true }
    }

    // ---- AC1 ----
    @Test fun theLiveNotificationSaysWhoWorksAndAsksForALiveUpdateOnlyOnAndroid16() {
        assertEquals("Jules travaille…", LiveWorkNotice.title("Jules", "%1\$s travaille…", "Outlaw"))
        assertEquals("Outlaw", LiveWorkNotice.title(" ", "%1\$s travaille…", "Outlaw"))
        assertNull("older phones keep the normal ongoing notification", LiveWorkNotice.extras(35, "3/5"))
        val b = LiveWorkNotice.extras(36, "3/5")!!
        assertTrue(b.getBoolean(LiveWorkNotice.EXTRA_REQUEST_PROMOTED_ONGOING))
        assertEquals("3/5", b.getString(LiveWorkNotice.EXTRA_SHORT_CRITICAL_TEXT))
        assertEquals("3/5", LiveWorkNotice.chip(3, 5)); assertEquals("2", LiveWorkNotice.chip(2, null)); assertNull(LiveWorkNotice.chip(null, 4))
        val service = File("src/main/java/com/jarves/mh/runtime/RuntimeExecutionService.kt").readText()
        assertTrue(service.contains("LiveWorkNotice.extras(") && service.contains("R.string.v020_live_working") && service.contains("rt_exec_stop_task"))
        assertTrue(File("src/main/java/com/jarves/mh/ui/BackgroundRuns.kt").readText().contains("ChatRunNotice.agentName ="))
        assertTrue(manifest.contains("android.permission.POST_PROMOTED_NOTIFICATIONS"))
        for (d in listOf("values", "values-fr", "values-es", "values-ar", "values-hi", "values-ru", "values-zh")) {
            val s = File("src/main/res/$d/strings_v020t.xml").readText()
            assertTrue(d, Regex("""name="v020_live_working">[^<]*%1\${'$'}s""").containsMatchIn(s) && s.contains("name=\"v020_assist_row\""))
        }
    }

    // ---- AC2 ----
    @Test fun thePhonesAssistantOpensTheMainAgentsLatestChatInACallOnce() {
        val jules = PersonalAgent("a1", "Jules", "", createdAt = 5L, mascot = AgentMascot.JULES.name,
            tasks = listOf(AgentTask("p", "c-old", "t", 1L), AgentTask("p", "c-new", "t", 5L), AgentTask("p", "c-relay", "t", 9L, origin = "k")))
        val todd = PersonalAgent("a2", "Todd", "", createdAt = 0L, tasks = listOf(AgentTask("p", "t1", "t", 20L)))
        assertEquals(AssistEntry.Target("a1", "p", "c-new"), AssistEntry.target(listOf(todd, jules)))
        assertNull("no chat yet: Outlaw just opens", AssistEntry.target(listOf(PersonalAgent("a3", "X", ""))))
        AssistEntry.arm("a1")
        assertFalse(AssistEntry.consume("a2"))
        assertTrue(AssistEntry.consume("a1"))
        assertFalse("the call starts once", AssistEntry.consume("a1"))
        // Gauntlet R1: another app cannot start the call — only the token Outlaw's assistant entry just minted, once.
        assertFalse(AssistEntry.accept(null)); assertFalse(AssistEntry.accept("forged"))
        val t = AssistEntry.newToken()
        assertTrue(AssistEntry.accept(t)); assertFalse(AssistEntry.accept(t))
        assertTrue(File("src/main/java/com/jarves/mh/AssistActivity.kt").readText().contains("intent?.action == Intent.ACTION_ASSIST && holdsAssistantRole()"))
        assertTrue(File("src/main/java/com/jarves/mh/AssistActivity.kt").readText().contains("RoleManager.ROLE_ASSISTANT"))
        assertTrue(File("src/main/java/com/jarves/mh/MainActivity.kt").readText().contains("AssistEntry.accept("))
        // Gauntlet R1 (audit item 7): the Ubuntu is not paused while a routine runs or is due.
        val runs = File("src/main/java/com/jarves/mh/ui/BackgroundRuns.kt").readText()
        assertTrue(runs.contains("hasOpenRun()") && runs.contains("scheduleDueInMs ="))
        // Gauntlet R2: the phone's own screen opens only while Outlaw is on screen (Android blocks it silently otherwise).
        // Gauntlet R3: « on screen » is the activity's STARTED state, not merely its existence.
        assertTrue(File("src/main/java/com/jarves/mh/outlaw/connect/PhoneTools.kt").readText().contains("PhonePermissions.onScreen() && runCatching { context.startActivity"))
        assertTrue(File("src/main/java/com/jarves/mh/MainActivity.kt").readText().contains("PhonePermissions.onScreen = { lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) }"))
        assertTrue(com.jarves.mh.outlaw.connect.PhonePermissions.onScreen() == false)
        val assist = manifest.substringAfter("android:name=\".AssistActivity\"").substringBefore("</activity>")
        assertTrue(assist.contains("android.intent.action.ASSIST"))
        assertTrue(File("src/main/java/com/jarves/mh/ui/ChatScreen.kt").readText().contains("AssistEntry.consume("))
    }

    // ---- AC3 ----
    @Test fun everyPhoneCallAsksOnItsCardAndIsNeverRemembered() = runBlocking {
        val tools = PhoneTools.tools(Fake())
        assertEquals(listOf("calendar_read", "calendar_add", "contacts_find", "contact_add", "alarm_set").map { "mcp__telephone__$it" }, tools.map { it.spec.name })
        for (t in tools) {
            assertEquals(t.spec.name, ToolAccess.NETWORK, t.spec.access)
            val p = t.preview(ToolCall("c", t.spec.name, """{"title":"Dentiste","start":"2026-11-05T14:30","query":"Awa","name":"Awa","hour":7,"minute":30}"""), ctx)
            assertFalse(t.spec.name, p.canAlwaysAllow)
            assertEquals(ApprovalKind.OTHER, p.kind)
            assertFalse(p.summary.contains("mcp__"))
        }
    }

    @Test fun aReadAsksThePermissionOnlyWhenItRunsAndARefusalReadsNothing() = runBlocking {
        val f = Fake(granted = false, answer = false)
        val tools = PhoneTools.tools(f, now = { 1_800_000_000_000L })
        assertEquals("listing the tools asks nothing", 0, f.asks)
        val read = tools.first { it.spec.name.endsWith("calendar_read") }
        val no = read.run(ToolCall("c", read.spec.name, "{}"), ctx)
        assertTrue(no.isError); assertEquals(1, f.asks); assertEquals(0, f.reads)
        f.answer = true
        val yes = read.run(ToolCall("c", read.spec.name, """{"days":3}"""), ctx)
        assertFalse(yes.isError); assertTrue(yes.content.contains("Dentiste")); assertEquals(2, f.asks)
        val again = tools.first { it.spec.name.endsWith("contacts_find") }.run(ToolCall("c", "x", """{"query":"Awa"}"""), ctx)
        assertTrue(again.content.contains("Awa Koné")); assertEquals("already allowed: not asked again", 2, f.asks)
    }

    @Test fun writesOpenTheSystemScreensAndTheAlarmIsTheClockApps() = runBlocking {
        val f = Fake()
        val tools = PhoneTools.tools(f)
        fun tool(n: String) = tools.first { it.spec.name.endsWith(n) }
        assertFalse(tool("contact_add").run(ToolCall("c", "x", """{"name":"Awa Koné","phone":"+225"}"""), ctx).isError)
        assertFalse(tool("calendar_add").run(ToolCall("c", "x", """{"title":"Dentiste","start":"2026-11-05T14:30"}"""), ctx).isError)
        assertTrue(tool("calendar_add").run(ToolCall("c", "x", """{"title":"Dentiste","start":"demain"}"""), ctx).isError)
        assertFalse(tool("alarm_set").run(ToolCall("c", "x", """{"hour":7,"minute":30,"label":"Sport"}"""), ctx).isError)
        assertTrue(tool("alarm_set").run(ToolCall("c", "x", """{"hour":25,"minute":0}"""), ctx).isError)
        assertEquals(listOf("contact:Awa Koné", "event:Dentiste", "alarm:7:30"), f.opened)
        assertEquals("writes need no permission", 0, f.asks)
        for (p in listOf("WRITE_CALENDAR", "WRITE_CONTACTS", "SCHEDULE_EXACT_ALARM", "USE_EXACT_ALARM", "QUERY_ALL_PACKAGES")) assertFalse(p, manifest.contains(p))
        assertTrue(manifest.contains("android.permission.READ_CALENDAR") && manifest.contains("android.permission.READ_CONTACTS") && manifest.contains("com.android.alarm.permission.SET_ALARM"))
        val main = File("src/main/java/com/jarves/mh/MainActivity.kt").readText()
        assertTrue("asked from the open screen only", main.contains("PhonePermissions.asker = ") && main.contains("Lifecycle.State.STARTED"))
    }

    // Gauntlet R1 (code MUST 2): even at the « Libre » level, a phone call waits for its card, and is never remembered.
    @Test fun thePhoneAsksAtEveryLevelLibreIncluded() {
        val ctx = com.jarves.mh.hooks.ApprovalPolicy.Context(slug = "p")
        for (tool in PhoneTools.tools(Fake()).map { it.spec.name }) for (level in com.jarves.mh.hooks.ApprovalLevel.entries) {
            val d = com.jarves.mh.hooks.ApprovalPolicy.decide(level, tool, org.json.JSONObject(), ctx)
            assertEquals("$tool at $level", com.jarves.mh.hooks.PolicyVerdict.ASK, d.verdict)
            assertFalse(d.canAlways)
        }
    }
}
