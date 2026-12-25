package com.jarves.mh.outlaw.tool

import com.jarves.mh.outlaw.connect.ConnectorEnv
import com.jarves.mh.outlaw.connect.ConnectorStore
import com.jarves.mh.outlaw.connect.ConnectorTools
import com.jarves.mh.outlaw.connect.MailAccount
import com.jarves.mh.outlaw.connect.PhoneData
import com.jarves.mh.outlaw.connect.PhoneTools
import com.jarves.mh.outlaw.connect.SmtpSecurity
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.vault.InMemorySecretVault
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Gauntlet R2 (code MUST): the person's « Refuser » rules are run through [PermissionRules.denied] on the REAL tool specs
 * the app registers (the connectors' `mcp__connecteurs__*`, the phone's `mcp__telephone__*`) — not on rule texts.
 */
class HumanRulesRealTools020Test {
    @get:Rule val tmp = TemporaryFolder()

    private val ctx = ToolContext(runId = "r", projectId = "p", projectSlug = "p", hostWorkspace = File("/tmp"), guestWorkspace = "/w")

    private object NoPhone : PhoneData {
        override fun granted(permission: String) = false
        override suspend fun ask(permission: String) = false
        override fun events(fromMillis: Long, toMillis: Long, max: Int) = emptyList<PhoneData.Event>()
        override fun contacts(query: String, max: Int) = emptyList<PhoneData.Contact>()
        override fun openNewEvent(title: String, begin: Long, end: Long, location: String) = false
        override fun openNewContact(name: String, phone: String, email: String) = false
        override fun setAlarm(hour: Int, minute: Int, label: String) = false
    }

    private fun realSpecs(): List<ToolSpec> {
        val env = ConnectorEnv(InMemorySecretVault(), ConnectorStore(File(tmp.root, "state.json")))
        env.store.saveMailAccount(MailAccount("m1", "Perso", "me@example.com", "Me", "me@example.com", "imap.example.com", 993, "smtp.example.com", 465, SmtpSecurity.SSL, "vault:connect/mail.m1"))
        return (ConnectorTools.tools(env) + PhoneTools.tools(NoPhone)).map { it.spec }
    }

    private fun deniedNames(vararg rules: HumanRules.Rule): Set<String> {
        val rulesNow = PermissionRules.withPerson(PermissionRules.EMPTY, HumanRules.State(rules = rules.toList()))
        return realSpecs().filter { rulesNow.denied(it, ToolCall("c", it.name, "{}"), ctx) != null }.map { it.name }.toSet()
    }

    @Test fun refusingMailReadBlocksTheRealMailTools() {
        val d = deniedNames(HumanRules.Rule(HumanRules.Action.MAIL_READ, HumanRules.Decision.REFUSE))
        assertEquals(setOf("mcp__connecteurs__mail_list", "mcp__connecteurs__mail_read"), d)
    }

    @Test fun refusingMailWriteBlocksDraftAndFlag() {
        val d = deniedNames(HumanRules.Rule(HumanRules.Action.MAIL_WRITE, HumanRules.Decision.REFUSE))
        assertEquals(setOf("mcp__connecteurs__mail_draft", "mcp__connecteurs__mail_flag"), d)
    }

    @Test fun refusingTheCalendarBlocksThePhoneCalendarToo() {
        val d = deniedNames(HumanRules.Rule(HumanRules.Action.CALENDAR, HumanRules.Decision.REFUSE))
        val phoneCalendar = realSpecs().map { it.name }.filter { it.startsWith("mcp__telephone__calendar") }.toSet()
        assertEquals(2, phoneCalendar.size)
        assertEquals(phoneCalendar, d)
    }

    @Test fun everyConnectorNameARuleListsIsARealTool() {
        val env = ConnectorEnv(InMemorySecretVault(), ConnectorStore(File(tmp.root, "s2.json")))
        val real = (ConnectorTools.tools(env).map { it.spec.name } + realSpecs().map { it.name }).toSet() +
            // github / calendar connectors appear only once connected (a probe): their wire names, as ConnectB2Test pins them.
            setOf("mcp__connecteurs__github_get", "mcp__connecteurs__github_create_issue", "mcp__connecteurs__calendar_events")
        HumanRules.Action.entries.flatMap { it.tools }.filter { it.startsWith("mcp__") }.forEach { name -> assertNotNull(name, real.firstOrNull { it == name }) }
    }

    @Test fun noRuleBlocksNothing() {
        val rulesNow = PermissionRules.withPerson(PermissionRules.EMPTY, HumanRules.State(rules = emptyList()))
        realSpecs().forEach { assertNull(it.name, rulesNow.denied(it, ToolCall("c", it.name, "{}"), ctx)) }
    }
}
