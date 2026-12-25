package com.jarves.mh.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.RiskLevel
import com.jarves.mh.model.ToolRequest
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.ui.myagents.LocalChatAgent
import com.jarves.mh.ui.theme.OutlawTheme
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * 0.2.3 review shots (Light + Dark + Arabic RTL, populated): the agent chat's new generative-UI cards (Grok Bot onboarding
 * choice rows and table, sources, a returned file), the equal-weight approval card and the drawer without Studio. Each
 * PNG goes to build/outputs/roborazzi/ and through the separate evaluator pass (AGENT_SCREENS_023.md lists the references).
 */
abstract class V023Shots(private val variant: String, private val dark: Boolean, private val tag: String = "") : ScreenshotBase() {
    private fun n(s: String) = "${variant}_v023_$tag$s"
    private val scout = PersonalAgent(id = "a1", name = "Scout", role = "", mascot = AgentMascot.JULES.name)

    @Composable
    private fun AgentChat(messages: List<ChatMessage>) {
        val list = rememberChatEndListState(messages.size)
        CompositionLocalProvider(
            LocalChatAgent provides scout,
            // In a real agent chat the cards answer and book; the review shot shows their buttons the same way.
            com.jarves.mh.ui.myagents.LocalAgentCardHandler provides com.jarves.mh.ui.myagents.AgentCardHandler(),
            com.jarves.mh.ui.myagents.LocalAgentRoutineOffers provides object : com.jarves.mh.ui.myagents.AgentRoutineOffers {
                override fun create(offer: com.jarves.mh.outlaw.agents.AgentRoutineOffer) = true
                override fun created(offer: com.jarves.mh.outlaw.agents.AgentRoutineOffer) = false
            },
        ) { agentChatShot {
            Column(Modifier.fillMaxSize()) {
                val c = OutlawTheme.colors
                AgentChatHeader(
                    scout, false, ChatPolish.Verb.CHECKS, onBack = {}, backLabel = androidx.compose.ui.res.stringResource(com.jarves.mh.R.string.action_back), onName = {},
                    modifier = com.jarves.mh.ui.motion.ChatEdgeToEdge.headerFade(c.background),
                    actions = AgentHeaderActions(onComputer = {}, onOpenPage = {}),
                )
                Box(Modifier.weight(1f)) {
                    ChatTab(
                        state = ChatTabState(
                            messages = messages, isRunning = false,
                            agentKind = com.jarves.mh.model.AgentKind.ANTIGRAVITY, projectName = "scout",
                            chatId = "v023", harness = HarnessState(chatId = "v023"),
                        ),
                        actions = ChatTabActions(retry = {}, editLast = {}, openModelSheet = {}),
                        listState = list,
                    )
                }
            }
        } }
    }

    @Test fun agentOnboarding() = shot(n("agent_onboarding"), dark, checkContrast = false) {
        AgentChat(listOf(
            ChatMessage(fromUser = false, text = "Salut ! Je suis Scout, j’ai mon propre ordinateur."),
            ChatMessage(fromUser = false, text = "Tu as déjà utilisé lequel ?\n```outlaw-question\n{\"question\":\"Quels assistants as-tu déjà utilisés ?\",\"options\":[\"ChatGPT\",\"Claude\",\"Gemini\",\"Aucun\"],\"multi\":true}\n```"),
            ChatMessage(fromUser = true, text = "ChatGPT, Claude"),
            ChatMessage(fromUser = false, text = "Voilà où je suis différent :\n```outlaw-table\n{\"columns\":[\"Besoin\",\"ChatGPT\",\"Scout\"],\"rows\":[[\"Agit seul\",\"Non\",\"Oui\"],[\"Son ordinateur\",\"Non\",\"Oui\"],[\"Routines\",\"Limité\",\"Oui\"]]}\n```"),
        ))
    }

    @Test fun agentSourcesFile() = shot(n("agent_sources_file"), dark, checkContrast = false) {
        AgentChat(listOf(
            ChatMessage(fromUser = true, text = "Compare les offres d’électricité"),
            ChatMessage(fromUser = false, text = "La moins chère te fait gagner 14 € par mois.\n```outlaw-sources\n{\"items\":[{\"title\":\"Comparateur officiel des offres\",\"url\":\"https://www.energie-info.fr/comparateur\"},{\"title\":\"Grille tarifaire 2026\",\"url\":\"https://particulier.edf.fr/tarifs\"}]}\n```\n```outlaw-file\n{\"name\":\"comparatif-electricite.pdf\",\"size\":\"240 Ko\"}\n```"),
        ))
    }

    @Test fun agentDraftRoutine() = shot(n("agent_draft_routine"), dark, checkContrast = false) {
        AgentChat(listOf(
            ChatMessage(fromUser = true, text = "Réponds à Marie pour le devis"),
            ChatMessage(fromUser = false, text = "Voilà le brouillon :\n```outlaw-draft\n{\"to\":\"marie@exemple.fr\",\"subject\":\"Votre devis\",\"body\":\"Bonjour Marie,\\nMerci pour votre message. Le devis est en pièce jointe, valable 30 jours.\\nBonne journée\"}\n```"),
            ChatMessage(fromUser = false, text = "Je peux faire ça chaque matin :\n```outlaw-routine\n{\"title\":\"Résumé des mails\",\"prompt\":\"Résume mes nouveaux mails et prépare les réponses\",\"repeat\":\"weekdays\",\"hour\":8,\"minute\":30}\n```"),
        ))
    }

    @Test fun botModeSheet() = shot(n("bot_mode_sheet"), dark, checkContrast = false) {
        CompositionLocalProvider(LocalChatAgent provides scout) {
            Column(Modifier.padding(vertical = 16.dp)) {
                ModelSheetContent(
                    ModelSheetState(listOf("gemini-4-argon-low", "gemini-4-argon-medium", "gemini-4-argon-high"), "gemini-4-argon-medium", "medium", com.jarves.mh.harness.AgyMode.REVIEW, loading = false, error = null),
                    onSelectModel = {}, onSelectEffort = {}, onSetMode = {}, onRefresh = {},
                )
                com.jarves.mh.ui.myagents.PhoneControlRow()
            }
        }
    }

    @Test fun approvalCard() = shot(n("approval_card"), dark, checkContrast = false) {
        Column(Modifier.padding(16.dp)) {
            CompositionLocalProvider(LocalChatAgent provides scout) {
                ApprovalCard(ToolRequest(sessionId = "s", toolName = "Bash", explanation = "", commandPreview = "npm install", risk = RiskLevel.REVIEW), onApproval = {}, onMyself = {})
            }
        }
    }

    @Test fun team() = shot(n("team"), dark, checkContrast = false) {
        fun a(id: String, name: String, m: AgentMascot, created: Long) = PersonalAgent(id = id, name = name, role = "", mascot = m.name, createdAt = created)
        val rows = listOf(
            com.jarves.mh.ui.myagents.AgentRowUi(a("1", "Jules", AgentMascot.JULES, 1), null, running = false, whenLabel = "09:12"),
            com.jarves.mh.ui.myagents.AgentRowUi(a("2", "Astra", AgentMascot.ASTRA, 2), null, running = true, whenLabel = "09:40", step = com.jarves.mh.ui.v022.LiveStatus.Step.SEARCHES),
            com.jarves.mh.ui.myagents.AgentRowUi(a("3", "Opal", AgentMascot.OPAL, 3), null, running = false, whenLabel = "09:31", preview = "Voici les trois logos, lequel préfères-tu ?", waiting = true),
            com.jarves.mh.ui.myagents.AgentRowUi(a("4", "Mariner", AgentMascot.MARINER, 4), null, running = false, whenLabel = "Hier"),
            com.jarves.mh.ui.myagents.AgentRowUi(a("5", "Stitch", AgentMascot.STITCH, 5), null, running = true, whenLabel = "09:41", step = com.jarves.mh.ui.v022.LiveStatus.Step.EDITS),
        )
        com.jarves.mh.ui.myagents.TeamScreen(com.jarves.mh.ui.myagents.TeamBoard.of(rows), onBack = {}, onOpenAgent = {}, onOpenRoom = {})
    }

    @Test fun drawer() = shot(n("drawer"), dark, checkContrast = false) {
        com.jarves.mh.ui.obsidian.DrawerBento(com.jarves.mh.ui.obsidian.DrawerUi(agentCount = 3), com.jarves.mh.ui.obsidian.DrawerActions(), Modifier.padding(16.dp))
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V023ShotsFrLight : V023Shots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class V023ShotsFrDark : V023Shots("fr_dark", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class V023ShotsArDark : V023Shots("fr_dark", true, "ar_")
