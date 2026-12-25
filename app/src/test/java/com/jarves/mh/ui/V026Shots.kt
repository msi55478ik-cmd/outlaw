package com.jarves.mh.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.jarves.mh.outlaw.agents.AgentCopies
import com.jarves.mh.outlaw.agents.AgentCopyStore
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.outlaw.team.TeamWork
import com.jarves.mh.ui.myagents.AGENT_COPY_DELETE_TAG
import com.jarves.mh.ui.myagents.AGENT_COPY_MERGE_TAG
import com.jarves.mh.ui.myagents.AgentCopyContent
import com.jarves.mh.ui.myagents.AgentCopyHub
import com.jarves.mh.ui.myagents.AgentCopyUi
import com.jarves.mh.ui.theme.OutlawTheme
import java.io.File
import java.nio.file.Files
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * 0.2.6 review shots (never goldens): <variant>_v026_[ar_]<screen> in build/outputs/roborazzi — item 1, each agent's copy of
 * the project (compare, merge on a yes, delete asks) and agents talking on a team ticket.
 */
@OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
abstract class V026Shots(private val variant: String, private val dark: Boolean, private val ar: String = "") : ScreenshotBase() {
    private fun n(s: String) = "${variant}_v026_$ar$s"
    private fun screen(s: String) = com.github.takahirom.roborazzi.captureScreenRoboImage(
        "build/outputs/roborazzi/${n(s)}.png",
        com.github.takahirom.roborazzi.RoborazziOptions(taskType = com.github.takahirom.roborazzi.RoborazziTaskType.Record),
    )

    private val t0 = 1_793_000_000_000L
    private val jules = PersonalAgent("jules", "Jules", "Développeur", hue = "INDIGO", mascot = AgentMascot.JULES.name, createdAt = t0)
    private val mia = PersonalAgent("mia", "Mia", "Rédactrice", hue = "CORAL")
    private val copy = AgentCopies.Copy("jules", "p1", ".outlaw/copies/jules", "outlaw/jules", t0)
    private val summary = AgentCopies.Summary(
        ahead = 2,
        changes = listOf(AgentCopies.Change("app/src/Login.kt", 42, 7), AgentCopies.Change("res/values/strings.xml", 6, 0), AgentCopies.Change("README.md", 3, 1)),
        uncommitted = 1,
    )

    /** Item 1: Jules's copy (branch, what changed, compared) above a team ticket where Jules hands over to Mia. */
    @Test fun copyAndTicket() = shot(n("copie"), dark, checkContrast = false) {
        agentChatShot {
            Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background).padding(top = 12.dp)) {
                AgentCopyContent(AgentCopyUi("Jules", copy, summary), startCompared = true)
                var b = TeamWork.create(TeamWork.Board(goal = "Lancer la v1"), "a", "Écran de connexion", "jules", t0)
                b = TeamWork.comment(b, "a", TeamWork.PERSON, "@Jules commence par l’écran, s’il te plaît.", t0 + 1)
                b = TeamWork.comment(b, "a", "jules", "Écran posé dans ma copie. @Mia tu peux relire les textes ?", t0 + 2)
                b = TeamWork.comment(b, "a", "mia", "Relu : deux fautes corrigées, c’est bon pour moi.", t0 + 3)
                com.jarves.mh.ui.myagents.TicketSheetContent(com.jarves.mh.ui.myagents.TeamWorkUi(b, listOf(jules, mia)), "a")
            }
        }
    }

    /** Item 1 (sheet review): the branch and folder are isolated in any language (no « outlaw/jules، » run-ons in Arabic). */
    @Test fun whereLineIsolatesTheCodeNames() {
        compose.setContent { ScreenshotFrame(dark, true) { AgentCopyContent(AgentCopyUi("Jules", copy, summary)) } }
        compose.waitForIdle()
        val texts = compose.onAllNodes(androidx.compose.ui.test.hasText("outlaw/jules", substring = true), useUnmergedTree = true)
            .fetchSemanticsNodes().flatMap { n -> n.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null }.orEmpty().map { it.text } }
        org.junit.Assert.assertTrue("isolated: $texts", texts.any { "\u2068outlaw/jules\u2069" in it && "\u2068.outlaw/copies/jules\u2069" in it })
    }

    /** Item 1: « Fusionner » always asks first (never « Toujours »). */
    @Test fun mergeAsks() {
        shot(n("fusion_base"), dark, checkContrast = false) {
            agentChatShot {
                Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background).padding(top = 12.dp)) {
                    AgentCopyContent(AgentCopyUi("Jules", copy, summary))
                }
            }
        }
        compose.onNode(hasTestTag(AGENT_COPY_MERGE_TAG), useUnmergedTree = true).performClick()
        compose.waitForIdle()
        screen("fusion")
    }

    /** Item 1: deleting an agent with a copy asks about the copy (off = kept). */
    @Test fun deleteAsksAboutTheCopy() {
        val was = AgentCopyHub.store
        AgentCopyHub.store = AgentCopyStore(File(Files.createTempDirectory("v026shot").toFile(), "copies.json")).also { it.put(copy) }
        try {
            shot(n("suppression_base"), dark, checkContrast = false) {
                CompositionLocalProvider(com.jarves.mh.ui.connect.LocalOpenConnectors provides { _ -> }) {
                    com.jarves.mh.ui.myagents.AgentDetailScreen(
                        com.jarves.mh.ui.myagents.AgentDetailUi(jules, "Préfère les PR courtes.", emptyList(), running = false),
                        com.jarves.mh.ui.myagents.AgentDetailActions(onSettings = {}, onDelete = {}, routineActions = com.jarves.mh.ui.myagents.AgentRoutineActions(onAdd = { _, _, _, _, _, _ -> null })),
                    )
                }
            }
            compose.onNode(hasTestTag(com.jarves.mh.ui.myagents.AGENT_PAGE_MORE_TAG), useUnmergedTree = true).performClick()
            compose.waitForIdle()
            compose.onNode(hasTestTag(com.jarves.mh.ui.myagents.AGENT_PAGE_DELETE_TAG), useUnmergedTree = true).performClick()
            compose.waitForIdle()
            compose.onNode(hasTestTag(AGENT_COPY_DELETE_TAG), useUnmergedTree = true).assertExists()
            screen("suppression")
        } finally { AgentCopyHub.store = was }
    }

    private val dashboard = """
        root = Card([header, filter, Stack([kpi1, kpi2], "row"), sales, table, note, ask])
        header = CardHeader("Ventes de la boutique", "Semaine choisie")
        ${'$'}week = "s1"
        filter = Select("week", [SelectItem("s1", "Semaine 1"), SelectItem("s2", "Semaine 2")], "Semaine", null, ${'$'}week)
        rows = [{w: "s1", day: "Lun", n: 12, r: 2, ok: "payé"}, {w: "s1", day: "Mar", n: 18, r: 1, ok: "payé"}, {w: "s1", day: "Mer", n: 9, r: 3, ok: "en attente"}, {w: "s1", day: "Jeu", n: 22, r: 0, ok: "payé"}, {w: "s2", day: "Lun", n: 30, r: 4, ok: "payé"}, {w: "s2", day: "Mar", n: 26, r: 2, ok: "en attente"}]
        shown = @Filter(rows, "w", "==", ${'$'}week)
        kpi1 = Card([TextContent("Commandes", "small"), TextContent("" + @Sum(shown.n), "large-heavy")], "sunk")
        kpi2 = Card([TextContent("Retours", "small"), TextContent("" + @Sum(shown.r), "large-heavy")], "sunk")
        sales = BarChart(shown.day, [Series("Commandes", shown.n), Series("Retours", shown.r)])
        table = Table([Col("Jour", shown.day), Col("Commandes", shown.n), Col("État", @Each(shown, "x", Tag(x.ok, null, "sm", x.ok == "payé" ? "success" : "warning")))])
        note = Callout("info", "À noter", ${'$'}week == "s1" ? "Jeudi est le meilleur jour de la semaine 1." : "Lundi est le meilleur jour de la semaine 2.")
        ask = Button("Analyser la semaine", Action([@ToAssistant("Analyse la semaine choisie")]))
    """.trimIndent()

    /** Item 2: an OpenUI dashboard in the thread (filter, KPIs, chart, table with tags, callout, button); tall enough for its button. */
    @Config(qualifiers = "+h1180dp")
    @Test fun openUiDashboard() = shot(n("tableau"), dark, checkContrast = false) {
        agentChatShot {
            Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background).padding(12.dp).verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                com.jarves.mh.ui.genui.OpenUiCard(program, streaming = false)
            }
        }
    }

    /** Item 2: picking « Semaine 2 » reads the program again with that week. */
    @Test fun openUiDashboardFiltered() {
        shot(n("tableau_base"), dark, checkContrast = false) {
            agentChatShot {
                Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background).padding(12.dp)) {
                    com.jarves.mh.ui.genui.OpenUiCard(program, streaming = false)
                }
            }
        }
        compose.onNode(hasTestTag(com.jarves.mh.ui.genui.A2UI_SELECT_TAG + "s2"), useUnmergedTree = true).performClick()
        compose.waitForIdle()
        compose.onNode(androidx.compose.ui.test.hasText("30"), useUnmergedTree = true).assertExists()
        // 0.2.6 polish (root): the sample note follows the week picked.
        if (ar.isEmpty()) compose.onNode(androidx.compose.ui.test.hasText("semaine 2", substring = true), useUnmergedTree = true).assertExists()
        screen("tableau_filtre")
    }

    /** Item 2: while the model is still writing, what has arrived is drawn (no data yet: header and filter). */
    @Test fun openUiDashboardStreaming() = shot(n("tableau_flux"), dark, checkContrast = false) {
        agentChatShot {
            Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background).padding(12.dp)) {
                com.jarves.mh.ui.genui.OpenUiCard(program.substring(0, program.indexOf("kpi1 =")), streaming = true)
            }
        }
    }

    /** Item 3: MausBot's « À traiter » answered from Outlaw (approval, question with choices or words, reply, done). */
    @Test fun mausBotAnswers() = shot(n("mausbot"), dark, checkContrast = false) {
        val v = com.jarves.mh.runtime.mausbot.MausBotInbox.parseView(com.jarves.mh.ui.engines.V026MausBotRows.BODY)
        Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background).padding(16.dp).verticalScroll(androidx.compose.foundation.rememberScrollState())) {
            com.jarves.mh.ui.engines.MausBotInboxList(com.jarves.mh.runtime.mausbot.MausBotInbox.needsYou(v.rows), onAnswer = { _, _ -> })
        }
    }

    /** Item 3: an answer that went, and one MausBot did not take (it can be tried again). */
    @Test fun mausBotAnswerOutcomes() = shot(n("mausbot_envoye"), dark, checkContrast = false) {
        val v = com.jarves.mh.runtime.mausbot.MausBotInbox.parseView(com.jarves.mh.ui.engines.V026MausBotRows.BODY)
        Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background).padding(16.dp)) {
            com.jarves.mh.ui.engines.MausBotInboxList(
                com.jarves.mh.runtime.mausbot.MausBotInbox.needsYou(v.rows), onAnswer = { _, _ -> },
                outcomes = mapOf("a1" to com.jarves.mh.runtime.mausbot.MausBotAnswers.Outcome.SENT, "q1" to com.jarves.mh.runtime.mausbot.MausBotAnswers.Outcome.REFUSED),
            )
        }
    }

    /** Item 3 (root): the notifications themselves, drawn from what Outlaw builds (title, words, the actions offered). */
    @Test fun mausBotNotifications() = shot(n("mausbot_notif"), dark, checkContrast = false) {
        val ctx = androidx.compose.ui.platform.LocalContext.current
        val v = com.jarves.mh.runtime.mausbot.MausBotInbox.parseView(com.jarves.mh.ui.engines.V026MausBotRows.BODY)
        Column(Modifier.fillMaxSize().background(if (dark) androidx.compose.ui.graphics.Color(0xFF101114) else androidx.compose.ui.graphics.Color(0xFFE9EBEF)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            v.rows.forEach { r -> NotificationFrame(com.jarves.mh.runtime.mausbot.MausBotInboxPoller.buildNotification(ctx, r)) }
        }
    }

    @Composable
    private fun NotificationFrame(n: android.app.Notification) {
        val c = OutlawTheme.colors
        val title = n.extras.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = n.extras.getCharSequence(android.app.Notification.EXTRA_TEXT)?.toString().orEmpty()
        val actions = (0 until androidx.core.app.NotificationCompat.getActionCount(n)).map { androidx.core.app.NotificationCompat.getAction(n, it)!! }
        Column(Modifier.fillMaxWidth().background(c.surfaceRaised, androidx.compose.foundation.shape.RoundedCornerShape(20.dp)).padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Outlaw · MausBot", style = MaterialTheme.typography.labelSmall, color = c.textSecondary)
            Text(title, style = MaterialTheme.typography.titleSmall, color = c.textPrimary)
            Text(text, style = MaterialTheme.typography.bodyMedium, color = c.textPrimary, maxLines = 2)
            if (actions.isNotEmpty()) androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(20.dp), modifier = Modifier.padding(top = 6.dp)) {
                actions.forEach { a ->
                    val typed = a.remoteInputs?.firstOrNull()
                    Text(a.title.toString() + if (typed?.choices?.isNotEmpty() == true) " (" + typed.choices!!.joinToString(" · ") + ")" else if (typed != null) " ✎" else "", style = MaterialTheme.typography.labelLarge, color = c.accent)
                }
            }
        }
    }

    private val dashboardAr = """
        root = Card([header, filter, Stack([kpi1, kpi2], "row"), sales, table, note, ask])
        header = CardHeader("مبيعات المتجر", "الأسبوع المختار")
        ${'$'}week = "s1"
        filter = Select("week", [SelectItem("s1", "الأسبوع 1"), SelectItem("s2", "الأسبوع 2")], "الأسبوع", null, ${'$'}week)
        rows = [{w: "s1", day: "الإثنين", n: 12, r: 2, ok: "مدفوع"}, {w: "s1", day: "الثلاثاء", n: 18, r: 1, ok: "مدفوع"}, {w: "s1", day: "الأربعاء", n: 9, r: 3, ok: "قيد الانتظار"}, {w: "s1", day: "الخميس", n: 22, r: 0, ok: "مدفوع"}, {w: "s2", day: "الإثنين", n: 30, r: 4, ok: "مدفوع"}, {w: "s2", day: "الثلاثاء", n: 26, r: 2, ok: "قيد الانتظار"}]
        shown = @Filter(rows, "w", "==", ${'$'}week)
        kpi1 = Card([TextContent("الطلبات", "small"), TextContent("" + @Sum(shown.n), "large-heavy")], "sunk")
        kpi2 = Card([TextContent("المرتجعات", "small"), TextContent("" + @Sum(shown.r), "large-heavy")], "sunk")
        sales = BarChart(shown.day, [Series("الطلبات", shown.n), Series("المرتجعات", shown.r)])
        table = Table([Col("اليوم", shown.day), Col("الطلبات", shown.n), Col("الحالة", @Each(shown, "x", Tag(x.ok, null, "sm", x.ok == "مدفوع" ? "success" : "warning")))])
        note = Callout("info", "ملاحظة", ${'$'}week == "s1" ? "الخميس أفضل يوم في الأسبوع 1." : "الإثنين أفضل يوم في الأسبوع 2.")
        ask = Button("حلّل الأسبوع", Action([@ToAssistant("حلّل الأسبوع المختار")]))
    """.trimIndent()
    private val program get() = if (ar.isNotEmpty()) dashboardAr else dashboard
}


@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V026ShotsFrLight : V026Shots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class V026ShotsFrDark : V026Shots("fr_dark", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-xhdpi")
class V026ShotsArLight : V026Shots("fr_light", false, "ar_")
