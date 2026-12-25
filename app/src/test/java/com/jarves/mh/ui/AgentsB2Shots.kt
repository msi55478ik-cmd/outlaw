package com.jarves.mh.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.jarves.mh.outlaw.agents.AgentDelegation
import com.jarves.mh.outlaw.agents.AgentHue
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.outlaw.agents.AgentShape
import com.jarves.mh.outlaw.agents.AgentTask
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.ui.myagents.AGENT_DELEGATION_CARD_TAG
import com.jarves.mh.ui.myagents.AGENT_QUESTION_CARD_TAG
import com.jarves.mh.ui.myagents.AGENT_QUESTION_OPTION_TAG
import com.jarves.mh.ui.myagents.AGENT_TASK_CARD_TAG
import com.jarves.mh.ui.myagents.AgentCardHandler
import com.jarves.mh.ui.myagents.AgentRowUi
import com.jarves.mh.ui.myagents.AgentSettingsActions
import com.jarves.mh.ui.myagents.AgentSettingsScreen
import com.jarves.mh.ui.myagents.AgentsTab
import com.jarves.mh.ui.myagents.DelegateeState
import com.jarves.mh.ui.myagents.DelegateeUi
import com.jarves.mh.ui.myagents.LocalAgentCardHandler
import com.jarves.mh.ui.myagents.LocalChatAgent
import com.jarves.mh.ui.myagents.MyAgentsActions
import com.jarves.mh.ui.myagents.MyAgentsScreen
import com.jarves.mh.ui.myagents.MyAgentsUi
import com.jarves.mh.ui.theme.OutlawTheme
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * 2.0.0-beta2 agents B review shots (Guest 2026-10-25 08:54Z refs): v2b2_<theme>_<screen> under build/outputs/roborazzi
 * (review-only, never verified, not in GOLDEN_SHOTS).
 */
@OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
abstract class AgentsB2Shots(private val theme: String, private val dark: Boolean) : ScreenshotBase() {
    private fun n(name: String) = "v2b2_${theme}_$name"
    private val now = System.currentTimeMillis()

    private fun agent(id: String, m: AgentMascot?, name: String, role: String, ago: Long? = null, hidden: Boolean = false, title: String? = null, shape: AgentShape? = null, tint: AgentHue? = null) = PersonalAgent(
        id = id, name = name, role = role, createdAt = now - 86_400_000L, mascot = m?.name, hidden = hidden, title = title,
        shape = shape?.name, tint = tint?.name,
        tasks = if (ago == null) emptyList() else listOf(AgentTask("p1", "$id-c0", "t", now - ago)),
    )

    private val jules = agent("a1", AgentMascot.JULES, "Jules", "Relecteur · Ton bras droit : il relit, répartit le travail et te tient au courant.", 4 * 60_000L)
    private val mariner = agent("a2", AgentMascot.MARINER, "Mariner", "Chercheur · Cherche dans la doc, le code et le web.", 26 * 3_600_000L)
    private val astra = agent("a3", AgentMascot.ASTRA, "Astra", "Testeur · Écrit et lance les tests.", 35 * 60_000L)
    private val opal = agent("a4", AgentMascot.OPAL, "Opal", "Veilleur · Surveille les builds et les dépendances.", 3 * 3_600_000L)
    private val stitch = agent("a5", AgentMascot.STITCH, "Stitch", "Designer · Soigne l’interface.", null)
    private val whisk = agent("a6", AgentMascot.WHISK, "Whisk", "Docs · Écrit le README et les guides.", null, hidden = true)
    private val mail = agent("a7", null, "Courrier", "Trie la boîte mail et rédige les réponses.", 50 * 60_000L, title = "Gmail", shape = AgentShape.SQUIRCLE, tint = AgentHue.CORAL)
    private val all = listOf(jules, mariner, astra, opal, stitch, whisk, mail)

    private fun homeUi(): MyAgentsUi {
        val (rows, tasks) = com.jarves.mh.ui.myagents.agentRows(all, "p1" to "a3-c0")
        val words = mapOf(
            "a1" to ("J’ai réparti la refonte du panier entre Astra et Opal." to false),
            "a2" to ("Trois sources sur le cache hors ligne, résumé prêt." to false),
            "a3" to ("Les 12 tests passent, sauf le paiement : je regarde." to false),
            "a4" to ("Quel seuil d’alerte pour la taille de l’APK ?" to true),
            "a7" to ("Brouillon de réponse à Olivia prêt à envoyer." to true),
        )
        val group = com.jarves.mh.outlaw.agents.AgentGroup("g1", "Équipe boutique", listOf("a1", "a3", "a4"))
        return MyAgentsUi(
            rows.map { r: AgentRowUi -> words[r.agent.id]?.let { (p, w) -> r.copy(preview = p, waiting = w) } ?: r }, tasks, AgentsTab.CHAT,
            groups = listOf(com.jarves.mh.ui.myagents.AgentGroupRowUi(group, listOf(jules, astra, opal))),
        )
    }

    @Test fun agentsHome() {
        shot(n("agents_home"), dark, checkContrast = false) { MyAgentsScreen(homeUi(), MyAgentsActions()) }
        // 2.2 (Guest 09:50Z / 09:56Z): the flat list — six visible agents (Whisk is hidden) and the group, one row each.
        compose.onNodeWithTagExists(com.jarves.mh.ui.myagents.AGENTS_LIST_TAG)
        assertEquals(7, compose.onAllNodes(hasTestTag(com.jarves.mh.ui.myagents.AGENTS_LIST_ROW_TAG), useUnmergedTree = true).fetchSemanticsNodes().size)
        compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasTestTag(com.jarves.mh.ui.myagents.AGENTS_HIDDEN_ROW_TAG))
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/${n("agents_home_end")}.png", com.github.takahirom.roborazzi.RoborazziOptions(taskType = com.github.takahirom.roborazzi.RoborazziTaskType.Record))
    }

    @Composable
    private fun Chat(agent: PersonalAgent?, handler: AgentCardHandler = AgentCardHandler(), content: @Composable () -> Unit) {
        val c = OutlawTheme.colors
        CompositionLocalProvider(LocalChatAgent provides agent, LocalAgentCardHandler provides handler) {
            Column(
                Modifier.fillMaxSize().background(c.background).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) { content() }
        }
    }

    private val question = "Avant de lancer la refonte, il me faut un choix.\n\n```outlaw-question\n" +
        "{\"question\":\"Quel style pour la page panier ?\",\"options\":[\"Sobre, comme Réglages\",\"Coloré, avec les mascottes\",\"Compact, tout sur un écran\",\"Je te laisse choisir\"]}\n```"

    @Test fun agentsQuestion() {
        shot(n("agents_question"), dark, checkContrast = false) { Chat(jules) { MarkdownText(question) } }
        assertEquals(4, compose.onAllNodes(hasTestTag(AGENT_QUESTION_OPTION_TAG), useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test fun agentsQuestionAnswered() = shot(n("agents_question_answered"), dark, checkContrast = false) {
        Chat(jules) {
            com.jarves.mh.ui.myagents.AgentQuestionCard(
                com.jarves.mh.outlaw.agents.AgentQuestion("Quel style pour la page panier ?", listOf("Sobre, comme Réglages", "Coloré, avec les mascottes", "Compact, tout sur un écran", "Je te laisse choisir")),
                initialChoice = 1,
            )
        }
    }

    private val delegation = AgentDelegation(listOf("Astra", "Opal", "Mariner"), "Refonte du panier : Astra écrit les tests du paiement, Opal surveille la taille de l’APK, Mariner cherche comment les autres apps gèrent le hors ligne.")
    private fun delegates(sent: Boolean) = AgentCardHandler(delegates = { d ->
        if (!sent) d.to.map { name -> DelegateeUi(name, all.firstOrNull { it.name == name }, DelegateeState.NOT_SENT) }
        else listOf(
            DelegateeUi("Astra", astra, DelegateeState.REPLIED, "Les tests du paiement sont écrits : 2 échouent, je corrige.", "p1", "a3-c1"),
            DelegateeUi("Opal", opal, DelegateeState.SENT, null, "p1", "a4-c1"),
            DelegateeUi("Mariner", mariner, DelegateeState.REPLIED, "Trois apps comparées, résumé avec les sources.", "p1", "a2-c1"),
        )
    })

    @Test fun agentsDelegation() {
        val block = "Je répartis le travail.\n\n```outlaw-delegate\n{\"to\":[\"Astra\",\"Opal\",\"Mariner\"],\"message\":\"${delegation.message}\"}\n```"
        shot(n("agents_delegation"), dark, checkContrast = false) {
            Chat(jules, delegates(sent = false)) { MarkdownText(block) }
        }
        compose.onNodeWithTagExists(AGENT_DELEGATION_CARD_TAG)
    }

    @Test fun agentsDelegationSent() = shot(n("agents_delegation_sent"), dark, checkContrast = false) {
        Chat(jules, delegates(sent = true)) {
            com.jarves.mh.ui.myagents.AgentDelegationCard(delegation)
            com.jarves.mh.ui.design.ios.OutlawSheetSurface {
                com.jarves.mh.ui.myagents.DelegationSheetContent("Jules", delegation, delegates(true).delegates(delegation), onOpen = { _, _ -> })
            }
        }
    }

    @Test fun agentSettings() = shot(n("agent_settings"), dark, checkContrast = false) {
        AgentSettingsScreen(astra.copy(title = "Testeur"), AgentSettingsActions())
    }

    @Test fun agentSettingsEnd() {
        shot(n("agent_settings_tmp"), dark, checkContrast = false) { AgentSettingsScreen(astra.copy(title = "Testeur"), AgentSettingsActions()) }
        compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasTestTag(com.jarves.mh.ui.myagents.AGENT_SETTINGS_SAVE_TAG))
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/${n("agent_settings_end")}.png", com.github.takahirom.roborazzi.RoborazziOptions(taskType = com.github.takahirom.roborazzi.RoborazziTaskType.Record))
    }

    @Test fun agentsTaskCard() {
        val text = "C’est en route.\n\n```outlaw-task\n{\"title\":\"Tests du paiement\",\"status\":\"running\",\"detail\":\"12 tests écrits, 2 échouent encore sur le total TTC. Je corrige l’arrondi puis je relance.\"}\n```\n\n" +
            "```outlaw-task\n{\"title\":\"PR #42 : panier hors ligne\",\"status\":\"done\",\"detail\":\"3 fichiers, 140 lignes, relu par Jules.\",\"url\":\"https://github.com/example/shop/pull/42\"}\n```\n\n" +
            "| Fichier | Lignes |\n|---|---|\n| CartStore.kt | +96 |\n| CartScreen.kt | +44 |"
        shot(n("agents_taskcard"), dark, checkContrast = false) { Chat(astra) { MarkdownText(text) } }
        assertEquals(2, compose.onAllNodes(hasTestTag(AGENT_TASK_CARD_TAG), useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test fun agentsMoreCards() {
        val text = "```outlaw-payment\n{\"title\":\"Nom de domaine shop.com\",\"amount\":\"12,50\",\"currency\":\"€\",\"status\":\"paid\",\"to\":\"Registrar\"}\n```\n\n" +
            "```outlaw-metrics\n{\"title\":\"Boutique, cette semaine\",\"items\":[{\"label\":\"Visites\",\"value\":\"1 204\",\"delta\":\"+8 %\"},{\"label\":\"Commandes\",\"value\":\"37\",\"delta\":\"+3\"},{\"label\":\"Panier moyen\",\"value\":\"18 €\",\"delta\":\"-2 %\"}]}\n```\n\n" +
            "```outlaw-booking\n{\"title\":\"Table pour l’équipe\",\"place\":\"Chez Mason, centre-ville\",\"when\":\"Samedi 20 h\",\"people\":\"6\",\"status\":\"pending\"}\n```"
        shot(n("agents_cards_more"), dark, checkContrast = false) { Chat(opal) { MarkdownText(text) } }
    }

    @Test fun creator() {
        val (rows, tasks) = com.jarves.mh.ui.myagents.agentRows(all, null)
        shot(n("creator"), dark, checkContrast = false) { MyAgentsScreen(MyAgentsUi(rows, tasks, AgentsTab.CREATE), MyAgentsActions()) }
        compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasTestTag(com.jarves.mh.ui.myagents.AGENT_COLOUR_ROW_TAG))
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/${n("creator_look")}.png", com.github.takahirom.roborazzi.RoborazziOptions(taskType = com.github.takahirom.roborazzi.RoborazziTaskType.Record))
    }

    @Test fun shapesSheet() = shot(n("agents_shapes"), dark, checkContrast = false) {
        Chat(null) {
            val looks = AgentShape.entries.flatMap { s -> AgentHue.entries.take(4).map { h -> com.jarves.mh.ui.myagents.AgentLook(null, s, h) } } +
                AgentMascot.entries.map { m -> com.jarves.mh.ui.myagents.AgentLook(m, null, AgentHue.PINK) }
            looks.chunked(4).forEach { row ->
                androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { l -> com.jarves.mh.ui.myagents.AgentLookFigure(l, 72.dp) }
                }
            }
        }
    }


    @Test fun agentsGroup() = shot(n("agents_group"), dark, checkContrast = false) {
        com.jarves.mh.ui.myagents.AgentGroupScreen(
            com.jarves.mh.outlaw.agents.AgentGroup("g1", "Équipe boutique", listOf("a1", "a3", "a4")),
            all.filterNot { it.hidden },
            com.jarves.mh.ui.myagents.AgentGroupActions(onDelete = {}),
        )
    }

    @Test fun agentRoutines() {
        val routines = listOf(
            com.jarves.mh.ui.myagents.AgentRoutineUi("r1", "Revue du matin", com.jarves.mh.outlaw.run.ScheduleRepeat.WEEKDAYS, 8, 30, true, listOf(true, true, false, true)),
            com.jarves.mh.ui.myagents.AgentRoutineUi("r2", "Tests de nuit", com.jarves.mh.outlaw.run.ScheduleRepeat.DAILY, 23, 0, false, emptyList()),
        )
        shot(n("agents_routine_tmp"), dark, checkContrast = false) {
            com.jarves.mh.ui.myagents.AgentDetailScreen(
                com.jarves.mh.ui.myagents.AgentDetailUi(astra, "- Lancer les tests avant de conclure.", emptyList(), running = false, routines = routines),
                com.jarves.mh.ui.myagents.AgentDetailActions(onSettings = {}, routineActions = com.jarves.mh.ui.myagents.AgentRoutineActions(onAdd = { _, _, _, _, _, _ -> null })),
                // 0.2.0 D2: routines live on the page's « Programmé » tab.
                initialTab = com.jarves.mh.ui.myagents.AgentPageTab.SCHEDULED,
            )
        }
        // 0.2.5 agent page: the « Tâches planifiées » tab lists them as Bluey rows (Quotidien / Intervalle / Hebdomadaire).
        compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasTestTag(com.jarves.mh.ui.myagents.P25_ROUTINE_ROW_TAG))
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/${n("agents_routine")}.png", com.github.takahirom.roborazzi.RoborazziOptions(taskType = com.github.takahirom.roborazzi.RoborazziTaskType.Record))
    }

    @Test fun agentRoutineForm() = shot(n("agents_routine_form"), dark, checkContrast = false) {
        Chat(null) {
            com.jarves.mh.ui.design.ios.OutlawSheetSurface {
                com.jarves.mh.ui.myagents.AgentRoutineForm(onCreate = { _, _, _, _, _, _ -> null }, onCancel = {})
            }
        }
    }

    @Test fun agentDetailTop() = shot(n("agent_detail_b2"), dark, checkContrast = false) {
        com.jarves.mh.ui.myagents.AgentDetailScreen(
            com.jarves.mh.ui.myagents.AgentDetailUi(jules, "", emptyList(), running = false),
            com.jarves.mh.ui.myagents.AgentDetailActions(onSettings = {}),
        )
    }

    private fun androidx.compose.ui.test.junit4.ComposeTestRule.onNodeWithTagExists(tag: String) {
        assertEquals(1, onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().size)
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class AgentsB2ShotsLight : AgentsB2Shots("light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class AgentsB2ShotsDark : AgentsB2Shots("dark", true)
