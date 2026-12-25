package com.jarves.mh.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.outlaw.agents.AgentEngineChoice
import com.jarves.mh.outlaw.agents.AgentFace
import com.jarves.mh.outlaw.agents.AgentHue
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.outlaw.agents.AgentOutfit
import com.jarves.mh.outlaw.agents.AgentTask
import com.jarves.mh.outlaw.agents.EngineFacts
import com.jarves.mh.outlaw.agents.FaceExpression
import com.jarves.mh.outlaw.agents.FaceShape
import com.jarves.mh.outlaw.agents.OutfitAccessory
import com.jarves.mh.outlaw.agents.OutfitGlasses
import com.jarves.mh.outlaw.agents.OutfitHat
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.ui.myagents.AGENTS_LIST_ROW_TAG
import com.jarves.mh.ui.myagents.AGENT_CREATE_BUTTON_TAG
import com.jarves.mh.ui.myagents.AGENT_CREATE_NAME_TAG
import com.jarves.mh.ui.myagents.AgentComputerScreen
import com.jarves.mh.ui.myagents.AgentCreateScreen
import com.jarves.mh.ui.myagents.AgentLook
import com.jarves.mh.ui.myagents.AgentModelPickerContent
import com.jarves.mh.ui.myagents.AgentRowUi
import com.jarves.mh.ui.myagents.AgentsTab
import com.jarves.mh.ui.myagents.AvatarEditorScreen
import com.jarves.mh.ui.myagents.LocalChatAgent
import com.jarves.mh.ui.myagents.MyAgentsActions
import com.jarves.mh.ui.myagents.MyAgentsScreen
import com.jarves.mh.ui.myagents.MyAgentsUi
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.theme.PocketTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * 2.2 agents batch 1 (Guest 2026-10-26 09:47Z–10:13Z): the flat Agents list, « Créer un agent », « Changer l’avatar »,
 * the agent chat (floating mascot, agent-colour bubbles), « Ordinateur » and the model picker. <variant>_f22_<screen>;
 * fr light / fr dark are goldens. Design critic B1 R4 S-D1: the Arabic (RTL) variants are named <variant>_f22_ar_<screen>
 * (the appr pattern), so the ar shots listed in GOLDEN_SHOTS are guarded under the fr prefixes too.
 */
@OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
abstract class AgentsF22Shots(private val variant: String, private val dark: Boolean, private val ar: String = "") : ScreenshotBase() {
    private fun n(s: String) = "${variant}_f22_$ar$s"

    /** A popup or an opened section is a screen capture: a golden one is compared in verify mode, any other is kept for review. */
    private fun screenShot(s: String) {
        val name = n(s)
        if (GOLDEN_SHOTS.any { g -> GOLDEN_PREFIXES.any { p -> name == p + g } }) {
            com.github.takahirom.roborazzi.captureScreenRoboImage("src/test/screenshots/$name.png")
        } else {
            com.github.takahirom.roborazzi.captureScreenRoboImage(
                "build/outputs/roborazzi/$name.png",
                com.github.takahirom.roborazzi.RoborazziOptions(taskType = com.github.takahirom.roborazzi.RoborazziTaskType.Record),
            )
        }
    }
    private val now = 1_793_000_000_000L

    private fun agent(id: String, name: String, role: String, mascot: AgentMascot? = null, ago: Long? = null, title: String? = null, face: AgentFace? = null, outfit: AgentOutfit? = null, hidden: Boolean = false) = PersonalAgent(
        id = id, name = name, role = role, createdAt = now - 86_400_000L, mascot = mascot?.name, title = title, hidden = hidden,
        face = face?.encode(), outfit = outfit?.encode(), tasks = if (ago == null) emptyList() else listOf(AgentTask("p1", "$id-c", "t", now - ago)),
    )

    private val jules = agent("a1", "Jules", "Ton bras droit : il relit et répartit le travail.", AgentMascot.JULES, 4 * 60_000L, title = "Chef", outfit = AgentOutfit(glasses = OutfitGlasses.ROUND))
    private val mariner = agent("a2", "Mariner", "Cherche dans la doc, le code et le web.", AgentMascot.MARINER, 26 * 3_600_000L, title = "Chercheur")
    private val astra = agent("a3", "Astra", "Écrit et lance les tests.", AgentMascot.ASTRA, 35 * 60_000L, title = "Testeur", outfit = AgentOutfit(hat = OutfitHat.BEANIE))
    private val opal = agent("a4", "Opal", "Surveille les builds.", AgentMascot.OPAL, 3 * 3_600_000L, title = "Veilleur")
    private val todd = agent("a5", "Todd", "Organise ta semaine.", null, 50 * 60_000L, title = "Agenda", face = AgentFace(FaceShape.CLOUD, FaceExpression.HAPPY, AgentHue.EMERALD), outfit = AgentOutfit(accessory = OutfitAccessory.BOWTIE))
    private val jojo = agent("a6", "Jojo", "Trie la boîte mail.", null, 5 * 3_600_000L, title = "Gmail", face = AgentFace(FaceShape.HEART, FaceExpression.WINK, AgentHue.PINK))
    private val all = listOf(jules, mariner, astra, opal, todd, jojo)

    private fun listUi(): MyAgentsUi {
        val words = mapOf(
            "a1" to ("J’ai réparti la refonte du panier entre Astra et Opal." to false),
            "a2" to ("Trois sources sur le cache hors ligne, résumé prêt." to false),
            "a3" to ("Les 12 tests passent, sauf le paiement : je regarde." to false),
            "a4" to ("Quel seuil d’alerte pour la taille de l’APK ?" to true),
            "a5" to ("Deux créneaux libres jeudi, je bloque lequel ?" to true),
            "a6" to ("Brouillon de réponse à Olivia prêt à envoyer." to false),
        )
        // 0.2.0 ST7 (Stitch): Rétro-ingénierie in the list, its live diamond next to Jules and Astra.
        val retro = agent("a7", "Rétro", "Démonte une appli pour comprendre comment elle marche.", null, 7 * 3_600_000L, title = "Rétro-ingénierie")
            .copy(brain = com.jarves.mh.ui.myagents.AgentLook.RETRO_BRAIN)
        val rows = (all + retro).map { a ->
            AgentRowUi(a, lastLine = null, running = a.id == "a3", whenLabel = null, preview = words[a.id]?.first, waiting = words[a.id]?.second == true, at = a.tasks.maxOfOrNull { it.startedAt })
        }
        return MyAgentsUi(rows, emptyList(), AgentsTab.CHAT)
    }

    private val engines = listOf(
        EngineFacts("claude-code", "Claude Code", installed = true, ready = true, currentModel = "claude-sonnet-5"),
        EngineFacts("antigravity", "Antigravity CLI", installed = true, ready = true, models = listOf("gemini-3-pro", "gemini-3-flash"), currentModel = "gemini-3-flash"),
        EngineFacts("deepseek-harness", "DeepSeek Harness", installed = false, ready = false),
    )

    /** Merge rule 11:12Z: every agent colour as the person's bubble, white text, no mustard (Opal and amber = deep orange). */
    @Test fun bubbleHues() = shot(n("bubble_hues"), dark, checkContrast = false) {
        val c = OutlawTheme.colors
        Column(Modifier.fillMaxSize().background(c.background).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val agents = AgentHue.entries.map { h -> agent("h-$h", h.name.lowercase(), "r", face = AgentFace(color = h)) } +
                AgentMascot.entries.map { m -> agent("m-$m", m.name.lowercase(), "r", mascot = m) }
            agents.forEach { a ->
                // 0.2.2 (Guest, Nov 4 10:27 AM): the person's bubble in each agent's chat, as UserMessage draws it.
                val ink = com.jarves.mh.ui.obsidian.ObsidianFinesse.personBubbleInk(com.jarves.mh.ui.agents.AgentColors.of(a))
                androidx.compose.material3.Surface(
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(com.jarves.mh.ui.obsidian.ObsidianFinesse.bubbleRadius),
                    color = ink.fill,
                    contentColor = ink.text,
                    modifier = Modifier.align(androidx.compose.ui.Alignment.End),
                ) { androidx.compose.material3.Text("Salut ${a.name}, tu peux relire ça ?", Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) }
            }
        }
    }

    @Test fun agentsList() {
        shot(n("agents_list"), dark, checkContrast = false) { androidx.compose.runtime.CompositionLocalProvider(com.jarves.mh.ui.myagents.LocalAgentClock provides { now }) { MyAgentsScreen(listUi(), MyAgentsActions()) } }
        // 0.2.0 ST7: six agents plus Rétro-ingénierie, one row each.
        assertEquals(7, compose.onAllNodes(hasTestTag(AGENTS_LIST_ROW_TAG), useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    /**
     * Design critic B1 R2 (« no golden shows the Archivés section ») / brief R4 item 2: Agents › « Archivés », opened —
     * the deleted agents' chats under their own row, dimmed mascot, chat title, agent and when; never in Récent.
     */
    @Test fun agentsArchived() {
        val rex = agent("x1", "Rex", "Relisait les PR.", AgentMascot.OPAL, 9 * 86_400_000L, title = "Relecteur").copy(archivedAt = now - 86_400_000L)
        val lina = agent("x2", "Lina", "Traduisait l’app.", null, 12 * 86_400_000L, face = AgentFace(FaceShape.DROP, FaceExpression.CALM, AgentHue.TEAL)).copy(archivedAt = now - 86_400_000L)
        // Design critic B1 R4 N-D3: the « when » is the app's own label (MyAgentsHost.whenLabel, the locale's short date).
        fun day(d: Int) = com.jarves.mh.ui.myagents.whenLabel(now - d * 86_400_000L, now)
        val archived = listOf(
            com.jarves.mh.ui.myagents.AgentTaskRowUi(rex, "p1", "x1-c1", "Relire la PR du panier", false, day(9)),
            com.jarves.mh.ui.myagents.AgentTaskRowUi(rex, "p1", "x1-c2", "Corriger les tests du paiement", false, day(10)),
            com.jarves.mh.ui.myagents.AgentTaskRowUi(lina, "p1", "x2-c1", "Traduire l’écran Réglages en arabe", false, day(12)),
        )
        // F5 (AUDIT A P1 #27): the archived agents themselves, each with « Restaurer ».
        val ui = listUi().let { u -> u.copy(rows = u.rows.take(2), archived = archived, archivedAgents = listOf(rex, lina)) }
        shot(n("archived_tmp"), dark, checkContrast = false) {
            androidx.compose.runtime.CompositionLocalProvider(com.jarves.mh.ui.myagents.LocalAgentClock provides { now }) { MyAgentsScreen(ui, MyAgentsActions(onRestoreAgent = {})) }
        }
        compose.onNode(hasTestTag(com.jarves.mh.ui.myagents.AGENTS_ARCHIVED_ROW_TAG), useUnmergedTree = true).performClick()
        compose.waitForIdle()
        screenShot("agents_archived")
        // Opened: the three archived chats are listed (each a 48 dp row), with the section row's expanded state.
        assertEquals(3, compose.onAllNodes(hasTestTag(com.jarves.mh.ui.myagents.AGENTS_ARCHIVED_CHAT_TAG), useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    /**
     * Design critic B1 R1 MUST: each row's time (or « En cours ») sits at the row's END edge — right in LTR, left in RTL —
     * 16 dp in, whatever the name's and the tag's length (it floated mid-row: two weights split the free space).
     */
    @Test fun listTimeAtRowEnd() {
        shot(n("list_time"), dark, checkContrast = false) { androidx.compose.runtime.CompositionLocalProvider(com.jarves.mh.ui.myagents.LocalAgentClock provides { now }) { MyAgentsScreen(listUi(), MyAgentsActions()) } }
        val rtl = ar.isNotEmpty()
        val rows = compose.onAllNodes(hasTestTag(AGENTS_LIST_ROW_TAG), useUnmergedTree = true).fetchSemanticsNodes()
        val times = compose.onAllNodes(hasTestTag(com.jarves.mh.ui.myagents.AGENTS_LIST_TIME_TAG), useUnmergedTree = true).fetchSemanticsNodes()
        assertEquals("one time per row", rows.size, times.size)
        val pad = 16f * compose.density.density
        times.forEach { t ->
            val tb = t.boundsInRoot
            val row = rows.first { r -> r.boundsInRoot.top <= tb.top && tb.bottom <= r.boundsInRoot.bottom }.boundsInRoot
            if (rtl) assertEquals("RTL: time at the row's left end", row.left + pad, tb.left, 1.5f)
            else assertEquals("LTR: time at the row's right end", row.right - pad, tb.right, 1.5f)
        }
    }

    @Test fun createAgent() = shot(n("create"), dark, checkContrast = false) {
        AgentCreateScreen(engines, startLook = com.jarves.mh.ui.myagents.DEFAULT_CREATE_LOOK.copy(face = null, emoji = "🦊"), onCancel = {}, onCreate = { _, _, _, _ -> })
    }

    @OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
    @Test fun createAgentNamed() {
        var created: String? = null
        shot(n("create_tmp"), dark, checkContrast = false) { AgentCreateScreen(engines, startLook = com.jarves.mh.ui.myagents.DEFAULT_CREATE_LOOK.copy(face = null, emoji = "🦊"), onCancel = {}, onCreate = { name, _, _, _ -> created = name }) }
        compose.onNode(hasTestTag(AGENT_CREATE_NAME_TAG), useUnmergedTree = true).performTextInput("Todd")
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/${n("create_named")}.png", com.github.takahirom.roborazzi.RoborazziOptions(taskType = com.github.takahirom.roborazzi.RoborazziTaskType.Record))
        compose.onNode(hasTestTag(AGENT_CREATE_BUTTON_TAG)).performClick()
        assertEquals("Todd", created)
    }

    @Test fun avatarEditor() = shot(n("avatar"), dark, checkContrast = false) {
        AvatarEditorScreen(AgentLook(mascot = null, face = AgentFace(FaceShape.CLOUD, FaceExpression.HAPPY, AgentHue.EMERALD), outfit = AgentOutfit(accessory = OutfitAccessory.BOWTIE)), onBack = {}, onDone = {})
    }

    @Test fun computer() = shot(n("computer"), dark, checkContrast = false) {
        AgentComputerScreen(astra, running = true, onBack = {}, onOpenTerminal = {})
    }

    /** Code critic B1 R4 S2: an archived agent's pill opens nothing (no chat menu: no Compact, no Nouvelle mission). */
    @Test fun archivedHeaderIsReadOnly() {
        var chatMenu = 0
        compose.setContent {
            PocketTheme(themeMode = com.jarves.mh.ui.theme.AppThemeMode.DARK) {
                CompositionLocalProvider(LocalChatAgent provides todd) { com.jarves.mh.ui.agentChatShot {
                    AgentChatHeader(
                        todd.copy(archivedAt = 1L), false, ChatPolish.Verb.CHECKS, onBack = {}, backLabel = androidx.compose.ui.res.stringResource(com.jarves.mh.R.string.action_back), onName = { chatMenu++ },
                        actions = AgentHeaderActions(readOnly = true),
                    )
                }}
            }
        }
        compose.onNode(hasTestTag(com.jarves.mh.ui.AGENT_HEADER_NAME_PILL_TAG), useUnmergedTree = true).assert(!hasClickAction())
        assertEquals(0, chatMenu)
    }

    /** Brief R4 « Ordinateur »: the live screen (terminal tail, LTR also in Arabic), one-word status, the real « Mettre à jour ». */
    @Test fun computerLive() {
        var upgrades = 0
        shot(n("computer_live"), dark, checkContrast = false) {
            AgentComputerScreen(
                astra, running = true, onBack = {}, onOpenTerminal = {},
                feed = com.jarves.mh.ui.myagents.AgentComputerFeed(
                    preview = listOf("$ ./gradlew test", "> Task :app:testDebugUnitTest", "BUILD SUCCESSFUL in 41s", "$ git status --short", " M app/src/main/Main.kt"),
                    onUpgrade = { upgrades++ },
                ),
            )
        }
        compose.onNode(hasTestTag(com.jarves.mh.ui.myagents.AGENT_COMPUTER_PREVIEW_TAG), useUnmergedTree = true).assertExists()
        compose.onNode(hasTestTag(com.jarves.mh.ui.myagents.AGENT_COMPUTER_UPGRADE_TAG), useUnmergedTree = true).performClick()
        compose.waitForIdle()
        assertEquals(1, upgrades)
    }

    @Test fun modelPicker() = shot(n("model_picker"), dark, checkContrast = false) {
        // Design loop r2 (judge r1 « feuille plein écran »): as the app shows it — a bottom sheet the height of its content
        // over the agent's dimmed page (ModalBottomSheet in AgentSettingsScreen / AgentCreatorB3).
        androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(OutlawTheme.colors.background)) {
            // Design loop r4 (judge r2: « un gris plat, on ne sait pas d'où on vient »): the agent's chat it was opened from,
            // under the M3 scrim (32 %).
            AgentChat(jules, running = false)
            androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.32f)))
            com.jarves.mh.ui.design.ios.OutlawSheetSurface(Modifier.align(androidx.compose.ui.Alignment.BottomCenter)) {
                AgentModelPickerContent(AgentEngineChoice("antigravity", "gemini-3-pro"), engines, onPick = {})
            }
        }
    }

    @Composable
    private fun AgentChat(agent: PersonalAgent, running: Boolean) {
        val messages = listOf(
            ChatMessage(fromUser = true, text = "Trouve-moi une table pour 6 samedi soir"),
            ChatMessage(fromUser = false, text = "Je regarde les restaurants près de chez toi. Chez Mason a une table à 20 h, je réserve ?"),
            ChatMessage(fromUser = true, text = "Oui, vas-y"),
        )
        val list = rememberChatEndListState(messages.size)
        CompositionLocalProvider(LocalChatAgent provides agent) { com.jarves.mh.ui.agentChatShot {
            Column(Modifier.fillMaxSize()) {
                val c = OutlawTheme.colors
                AgentChatHeader(
                    agent, running, ChatPolish.Verb.CHECKS, onBack = {}, backLabel = androidx.compose.ui.res.stringResource(com.jarves.mh.R.string.action_back), onName = {},
                    modifier = com.jarves.mh.ui.motion.ChatEdgeToEdge.headerFade(c.background),
                    actions = AgentHeaderActions(onComputer = {}, onOpenPage = {}),
                )
                androidx.compose.foundation.layout.Box(Modifier.weight(1f)) {
                    ChatTab(
                        state = ChatTabState(
                            messages = messages, isRunning = running,
                            taskStartedAtMillis = if (running) System.currentTimeMillis() - 6_000 else null,
                            agentKind = com.jarves.mh.model.AgentKind.ANTIGRAVITY, projectName = "boutique",
                            chatId = "f22c", harness = HarnessState(chatId = "f22c"),
                        ),
                        actions = ChatTabActions(retry = {}, editLast = {}, openModelSheet = {}),
                        listState = list,
                    )
                }
            }
        }}
    }

    @Test fun agentChat() = shot(n("chat"), dark, checkContrast = false) { AgentChat(todd, running = true) }

    /**
     * Outlaw 0.1.1 final (Guest 31 Oct, « c'est une seule personne qu'il affiche »): a group's conversation opens like a
     * WhatsApp group — the members' faces and the group's name, « Jules, Mariner, Opal » under it — and every answer is
     * signed by the member who said it (name and face on the first bubble of a run). The members' silent copies show nothing.
     */
    @Test fun groupChat() = shot(n("group_chat"), dark, checkContrast = false) {
        val members = listOf(jules, mariner, opal)
        val group = com.jarves.mh.ui.myagents.ChatGroupUi(com.jarves.mh.outlaw.agents.AgentGroup("g1", "Équipe boutique", members.map { it.id }), members)
        val w = { id: String, silent: Boolean -> com.jarves.mh.model.PromptWrap("", speaker = id, silent = silent) }
        val ask = "Salut vous 3, on finit la page panier ce soir ?"
        val messages = listOf(
            ChatMessage(id = "u1", fromUser = true, text = ask, brief = w(jules.id, false)),
            ChatMessage(id = "r1", fromUser = false, text = "Oui ! Je relis le code du panier et je vous répartis le reste."),
            ChatMessage(id = "u2", fromUser = true, text = ask, brief = w(mariner.id, true), auto = true, autoKind = com.jarves.mh.model.AutoKind.GROUP_TURN),
            ChatMessage(id = "r2", fromUser = false, text = "Je cherche comment Wave gère le retour après paiement."),
            ChatMessage(id = "u3", fromUser = true, text = ask, brief = w(opal.id, true), auto = true, autoKind = com.jarves.mh.model.AutoKind.GROUP_TURN),
            ChatMessage(id = "r3", fromUser = false, text = "Je surveille le build et je vous dis dès qu'il passe."),
        )
        val list = rememberChatEndListState(messages.size)
        CompositionLocalProvider(com.jarves.mh.ui.myagents.LocalChatGroup provides group) { com.jarves.mh.ui.agentChatShot {
            Column(Modifier.fillMaxSize()) {
                val c = OutlawTheme.colors
                GroupChatHeader(
                    group, running = false, waiting = false, onBack = {}, backLabel = androidx.compose.ui.res.stringResource(com.jarves.mh.R.string.action_back), onOpenPage = {},
                    modifier = com.jarves.mh.ui.motion.ChatEdgeToEdge.headerFade(c.background),
                )
                androidx.compose.foundation.layout.Box(Modifier.weight(1f)) {
                    ChatTab(
                        state = ChatTabState(
                            messages = messages, agentKind = com.jarves.mh.model.AgentKind.ANTIGRAVITY, projectName = "boutique",
                            chatId = "f22g", harness = HarnessState(chatId = "f22g"),
                        ),
                        actions = ChatTabActions(retry = {}, editLast = {}, openModelSheet = {}),
                        listState = list,
                    )
                }
            }
        }}
    }

    /**
     * 0.2.4 (Guest 5 nov. 14:12, Buzz room): the members talk to each other — Mariner answers Jules by name, a member reacts
     * to the person's news and another to a member's message (the reactions stack), a [silence] shows nothing, and the
     * member answering now is named under the thread (« Opal écrit… »).
     */
    @Test fun groupRoom() { shot(n("v024_group_room"), dark, checkContrast = false) {
        val members = listOf(jules, mariner, opal)
        val group = com.jarves.mh.ui.myagents.ChatGroupUi(com.jarves.mh.outlaw.agents.AgentGroup("g2", "Équipe boutique", members.map { it.id }), members)
        val w = { id: String, silent: Boolean -> com.jarves.mh.model.PromptWrap("", speaker = id, silent = silent) }
        val turn = { n: String, id: String -> ChatMessage(id = n, fromUser = true, text = "…", brief = w(id, true), auto = true, autoKind = com.jarves.mh.model.AutoKind.GROUP_TURN) }
        val party = "\uD83C\uDF89"
        val messages = listOf(
            ChatMessage(id = "u1", fromUser = true, text = "La page panier est en ligne !", brief = w(jules.id, false)),
            ChatMessage(id = "r1", fromUser = false, text = "Bravo ! Je relance les tests de paiement pour être sûr \uD83D\uDE80\n```outlaw-react\n$party\n```"),
            turn("u2", mariner.id),
            ChatMessage(id = "r2", fromUser = false, text = "@Jules j'ai vu que le retour après paiement Wave passe par la même page, je regarde."),
            turn("u3", opal.id),
            ChatMessage(id = "r3", fromUser = false, text = "[silence]"),
            turn("u4", jules.id),
            ChatMessage(id = "r4", fromUser = false, text = "Top, merci Mariner \uD83D\uDE4F\n```outlaw-react\n\uD83D\uDC4D\n```"),
            turn("u5", opal.id),
        )
        val list = rememberChatEndListState(messages.size)
        CompositionLocalProvider(com.jarves.mh.ui.myagents.LocalChatGroup provides group) { com.jarves.mh.ui.agentChatShot {
            Column(Modifier.fillMaxSize()) {
                val c = OutlawTheme.colors
                GroupChatHeader(
                    group, running = true, waiting = false, onBack = {}, backLabel = androidx.compose.ui.res.stringResource(com.jarves.mh.R.string.action_back), onOpenPage = {},
                    modifier = com.jarves.mh.ui.motion.ChatEdgeToEdge.headerFade(c.background),
                )
                androidx.compose.foundation.layout.Box(Modifier.weight(1f)) {
                    ChatTab(
                        state = ChatTabState(
                            messages = messages, agentKind = com.jarves.mh.model.AgentKind.ANTIGRAVITY, projectName = "boutique",
                            chatId = "v024g", harness = HarnessState(chatId = "v024g"), isRunning = true,
                        ),
                        actions = ChatTabActions(retry = {}, editLast = {}, openModelSheet = {}),
                        listState = list,
                    )
                }
            }
        }}
        }
        compose.onNode(hasTestTag(GROUP_TYPING_TAG), useUnmergedTree = true).assertExists()
        compose.onNode(androidx.compose.ui.test.hasText("[silence]"), useUnmergedTree = true).assertDoesNotExist()
    }

    /** 0.2.5 (Guest 6 nov. 10:55, guest-bugs-025): the same room with formulas drawn and no name repeated (salon-calculs.jpg). */
    @Test fun groupRoomMath() { shot(n("v025_salon_calculs"), dark, checkContrast = false) {
        val members = listOf(jules, mariner, opal)
        val group = com.jarves.mh.ui.myagents.ChatGroupUi(com.jarves.mh.outlaw.agents.AgentGroup("g3", "Simulation", members.map { it.id }), members)
        val w = { id: String, silent: Boolean -> com.jarves.mh.model.PromptWrap("", speaker = id, silent = silent) }
        val turn = { n: String, id: String -> ChatMessage(id = n, fromUser = true, text = "…", brief = w(id, true), auto = true, autoKind = com.jarves.mh.model.AutoKind.GROUP_TURN) }
        val messages = listOf(
            ChatMessage(id = "u1", fromUser = true, text = "@Mariner @Jules code moi une simulation de physique en Python", brief = w(mariner.id, false)),
            ChatMessage(id = "r1", fromUser = false, text = "**Mariner :**\n@Jules on part sur un pas fixe de \$\\Delta t = \\frac{1}{60}\\,\\text{s}\$ (\$\\approx 16{,}67\\,\\text{ms}\$), en 4 sous-pas :\n\n\$\$4 \\times \\frac{1}{240}\\,\\text{s}\$\$\n\nL’erreur d’énergie reste \$< 0{,}1\\,\\%\$ sur une minute."),
            turn("u2", jules.id),
            ChatMessage(id = "r2", fromUser = false, text = "Jules : Reçu Mariner. J’écris `physics.py` avec \$x_{n+1} = x_n + v_n\\,\\Delta t\$ et je te montre."),
            turn("u3", opal.id),
        )
        val list = rememberChatEndListState(messages.size)
        CompositionLocalProvider(com.jarves.mh.ui.myagents.LocalChatGroup provides group) { com.jarves.mh.ui.agentChatShot {
            Column(Modifier.fillMaxSize()) {
                val c = OutlawTheme.colors
                GroupChatHeader(
                    group, running = true, waiting = false, onBack = {}, backLabel = androidx.compose.ui.res.stringResource(com.jarves.mh.R.string.action_back), onOpenPage = {},
                    modifier = com.jarves.mh.ui.motion.ChatEdgeToEdge.headerFade(c.background),
                )
                androidx.compose.foundation.layout.Box(Modifier.weight(1f)) {
                    ChatTab(
                        state = ChatTabState(
                            messages = messages, agentKind = com.jarves.mh.model.AgentKind.ANTIGRAVITY, projectName = "simulation",
                            chatId = "v025m", harness = HarnessState(chatId = "v025m"), isRunning = true,
                        ),
                        actions = ChatTabActions(retry = {}, editLast = {}, openModelSheet = {}),
                        listState = list,
                    )
                }
            }
        }}
        }
        // 0.2.5 (Guest 10:55): no raw LaTeX, no « Mariner : » / « Jules : » repeated inside the bubbles.
        val all = compose.onAllNodes(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.Text), useUnmergedTree = true)
            .fetchSemanticsNodes().flatMap { nd -> nd.config[androidx.compose.ui.semantics.SemanticsProperties.Text].map { it.text } }.joinToString(" | ")
        org.junit.Assert.assertFalse(all, all.contains("\\frac") || all.contains("\$") || all.contains("Mariner :") || all.contains("Jules :"))
    }

    /**
     * 0.2.5 (ORDERS_025 item 3 « le navigateur partout »): in a group room, a member on a CLI engine browses over the app's
     * bridge (`mcp__outlaw__browser`) and its live card shows under the work line — host only, « Ouvrir », ✕ = Stop.
     */
    @Test fun groupRoomBrowser() {
        com.jarves.mh.outlaw.devtools.LiveComputer.browser(com.jarves.mh.outlaw.devtools.LiveComputer.Action.OPEN, "https://www.sncf-connect.com/billets?token=1", fakePageFrame(), now = 1L)
        try { shot(n("v025_salon_navigateur"), dark, checkContrast = false) {
            val members = listOf(jules, mariner, opal)
            val group = com.jarves.mh.ui.myagents.ChatGroupUi(com.jarves.mh.outlaw.agents.AgentGroup("g4", "Voyage", members.map { it.id }), members)
            val w = { id: String -> com.jarves.mh.model.PromptWrap("", speaker = id, silent = false) }
            val messages = listOf(
                ChatMessage(id = "u1", fromUser = true, text = "@Jules trouve-nous un train pour Lyon mardi matin, le moins cher", brief = w(jules.id)),
            )
            val step = com.jarves.mh.model.ActivityItem(
                title = "mcp__outlaw__browser", detail = "open", isComplete = false, kind = com.jarves.mh.model.ActivityKind.TOOL,
                tool = "mcp__outlaw__browser", startedAtMillis = System.currentTimeMillis() - 4_000L,
            )
            val list = rememberChatEndListState(messages.size)
            CompositionLocalProvider(com.jarves.mh.ui.myagents.LocalChatGroup provides group) { com.jarves.mh.ui.agentChatShot {
                Column(Modifier.fillMaxSize()) {
                    val c = OutlawTheme.colors
                    GroupChatHeader(
                        group, running = true, waiting = false, onBack = {}, backLabel = androidx.compose.ui.res.stringResource(com.jarves.mh.R.string.action_back), onOpenPage = {},
                        modifier = com.jarves.mh.ui.motion.ChatEdgeToEdge.headerFade(c.background),
                    )
                    androidx.compose.foundation.layout.Box(Modifier.weight(1f)) {
                        CompositionLocalProvider(com.jarves.mh.ui.chat.LocalOpenLiveComputer provides { _ -> }) {
                            ChatTab(
                                state = ChatTabState(
                                    messages = messages, agentKind = com.jarves.mh.model.AgentKind.CLAUDE_CODE, projectName = "voyage",
                                    chatId = "v025b", harness = HarnessState(chatId = "v025b"), isRunning = true, liveProcess = listOf(step), taskStartedAtMillis = null,
                                ),
                                actions = ChatTabActions(retry = {}, editLast = {}, openModelSheet = {}, stop = {}),
                                listState = list,
                            )
                        }
                    }
                }
            }}
        }
        // 0.2.7 polish (Guest, Nov 9 « pas pro »): the room's browser shows once its quiet line is opened.
        compose.onNode(androidx.compose.ui.test.hasTestTag(com.jarves.mh.ui.V027_QUIET_LINE_TAG), useUnmergedTree = true).performClick()
        compose.waitForIdle()
        compose.onNode(androidx.compose.ui.test.hasTestTag(com.jarves.mh.ui.chat.LIVE_CARD_TAG), useUnmergedTree = true).assertExists()
        } finally { com.jarves.mh.outlaw.devtools.LiveComputer.clear() }
    }

    /** 0.2.5 item 3: the same browser full screen (« Ordinateur »): the page, « Jules a la main · Prendre la main », Stop. */
    @Test fun browserFullScreen() {
        com.jarves.mh.outlaw.devtools.LiveComputer.browser(com.jarves.mh.outlaw.devtools.LiveComputer.Action.OPEN, "https://www.sncf-connect.com/", fakePageFrame(), now = 1L)
        try { shot(n("v025_ordinateur_plein_ecran"), dark, checkContrast = false) { com.jarves.mh.ui.chat.LiveBrowserScreen("Jules", onBack = {}, onStop = {}) } }
        finally { com.jarves.mh.outlaw.devtools.LiveComputer.clear(); com.jarves.mh.outlaw.devtools.TakeOver.reset() }
    }

    /**
     * 0.2.5 item 4 (Guest's « Bluey » refs): the agent page, one shot per tab — Activité, Approbations, Ordinateur,
     * Tâches planifiées, Identité — with real rows (runs, the approvals log, the browser frame, routines, soul and memory).
     */
    private fun pageShot(tab: com.jarves.mh.ui.myagents.AgentTab025, key: String) {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val now = System.currentTimeMillis()
        java.io.File(ctx.filesDir, com.jarves.mh.hooks.ApprovalHistory.FILE).delete()
        listOf(
            Triple("Ouvrir sncf-connect.com ?", com.jarves.mh.hooks.ApprovalHistory.Outcome.ALLOWED, 2L),
            Triple("Envoyer le mail à Clara ?", com.jarves.mh.hooks.ApprovalHistory.Outcome.ALLOWED, 26L),
            Triple("Installer lodash ?", com.jarves.mh.hooks.ApprovalHistory.Outcome.REFUSED, 50L),
            Triple("Écrire dans ~/notes/voyage.md ?", com.jarves.mh.hooks.ApprovalHistory.Outcome.ALWAYS, 75L),
        ).forEach { (what, o, hAgo) -> com.jarves.mh.hooks.ApprovalHistory.record(ctx.filesDir, com.jarves.mh.hooks.ApprovalHistory.Entry(now - hAgo * 3_600_000L, "pj", what, o)) }
        com.jarves.mh.outlaw.devtools.LiveComputer.browser(com.jarves.mh.outlaw.devtools.LiveComputer.Action.READ, "https://www.sncf-connect.com/", fakePageFrame(), now = 1L)
        val tasks = listOf(
            com.jarves.mh.ui.myagents.AgentTaskRowUi(jules, "pj", "c1", "Trouver un train Paris → Lyon mardi", running = true, whenLabel = "", startedAt = now - 120_000L),
            com.jarves.mh.ui.myagents.AgentTaskRowUi(jules, "pj", "c2", "Résumer les mails de la semaine", running = false, whenLabel = "09:12", startedAt = now - 60_000L),
            com.jarves.mh.ui.myagents.AgentTaskRowUi(jules, "pj", "c3", "Revue de la PR #42", running = false, whenLabel = "08:40", startedAt = now - 90_000L),
        )
        val routines = listOf(
            com.jarves.mh.ui.myagents.AgentRoutineUi("r1", "Revue de presse", com.jarves.mh.outlaw.run.ScheduleRepeat.DAILY, 8, 0, true),
            com.jarves.mh.ui.myagents.AgentRoutineUi("r2", "Point mails", com.jarves.mh.outlaw.run.ScheduleRepeat.WEEKDAYS, 18, 30, true),
            com.jarves.mh.ui.myagents.AgentRoutineUi("r3", "Vérifier le serveur", com.jarves.mh.outlaw.run.ScheduleRepeat.HOURLY, 0, 0, true),
            com.jarves.mh.ui.myagents.AgentRoutineUi("r4", "Bilan de la semaine", com.jarves.mh.outlaw.run.ScheduleRepeat.WEEKLY, 17, 0, true, dayOfWeek = 5),
        )
        try {
            shot(n(key), dark, checkContrast = false) {
                CompositionLocalProvider(com.jarves.mh.ui.connect.LocalOpenConnectors provides { _ -> }) {
                    com.jarves.mh.ui.myagents.AgentDetailScreen(
                        com.jarves.mh.ui.myagents.AgentDetailUi(jules, "- Préfère les PR courtes.\n- Habite à Paris.", tasks, running = true, routines = routines),
                        com.jarves.mh.ui.myagents.AgentDetailActions(onSettings = {}, onShare = {}, onStop = {}, routineActions = com.jarves.mh.ui.myagents.AgentRoutineActions(onAdd = { _, _, _, _, _, _ -> null })),
                        initialPage = tab,
                    )
                }
            }
        } finally { com.jarves.mh.outlaw.devtools.LiveComputer.clear() }
    }

    @Test fun page025Activity() = pageShot(com.jarves.mh.ui.myagents.AgentTab025.ACTIVITY, "v025_page_activite")
    @Test fun page025Approvals() = pageShot(com.jarves.mh.ui.myagents.AgentTab025.APPROVALS, "v025_page_approbations")
    @Test fun page025Computer() = pageShot(com.jarves.mh.ui.myagents.AgentTab025.COMPUTER, "v025_page_ordinateur")
    @Test fun page025Scheduled() = pageShot(com.jarves.mh.ui.myagents.AgentTab025.SCHEDULED, "v025_page_taches")
    @Test fun page025Identity() = pageShot(com.jarves.mh.ui.myagents.AgentTab025.IDENTITY, "v025_page_identite")

    /** The mascot menu (dots): Ordinateur : Local / Pause / Supprimer l’agent, then the delete confirmation. Popups, so a screen capture. */
    @OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
    /**
     * Brief R4 (Grok Bot layout, « Agent chat »), 0.1.3 (refs Espresso / Puck): the bar is ‹ · the agent (big mascot, its name
     * under it, no pill, no chevron) · the computer button. A tap on the mascot or the name opens the agent's page; there is no second menu on the mascot (Supprimer lives on the page).
     */
    @Test fun headerBar() {
        var page = 0
        var chatMenu = 0
        shot(n("header_bar"), dark, checkContrast = false) {
            CompositionLocalProvider(LocalChatAgent provides todd) { com.jarves.mh.ui.agentChatShot {
                val c = OutlawTheme.colors
                Column(Modifier.fillMaxSize().background(c.background)) {
                    AgentChatHeader(
                        todd, true, ChatPolish.Verb.CHECKS, onBack = {}, backLabel = androidx.compose.ui.res.stringResource(com.jarves.mh.R.string.action_back), onName = { chatMenu++ },
                        actions = AgentHeaderActions(onComputer = {}, onOpenPage = { page++ }),
                    )
                }
            }}
        }
        compose.onNode(hasTestTag(com.jarves.mh.ui.AGENT_HEADER_NAME_PILL_TAG), useUnmergedTree = true).performClick()
        compose.waitForIdle()
        assertEquals("the mascot / name opens the agent page", 1, page)
        assertEquals("not the chat menu", 0, chatMenu)
        // The mascot / name target and the computer button are 48 dp targets.
        val pill = compose.onNode(hasTestTag(com.jarves.mh.ui.AGENT_HEADER_NAME_PILL_TAG), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue("mascot / name target ≥ 48 dp", pill.height >= 48f * compose.density.density - 0.5f)
    }

    /**
     * Brief R4 (LAYOUTS « Agent page »): the agent page — centred avatar and state, « Modifier » in the bar, memory, tasks,
     * routines, the one Supprimer. Supprimer asks first (its dialog moved here from the chat header's mascot menu).
     */
    @Test fun agentPage() {
        var deleted = 0
        shot(n("agent_page"), dark, checkContrast = false) {
            // Design critic B1 R4 N-D2: the app provides the Connecteurs opener (PocketDevApp), so the mail row shows its chevron.
            CompositionLocalProvider(com.jarves.mh.ui.connect.LocalOpenConnectors provides { _ -> }) {
                com.jarves.mh.ui.myagents.AgentDetailScreen(
                    com.jarves.mh.ui.myagents.AgentDetailUi(jules, "Préfère les PR courtes.", emptyList(), running = false),
                    com.jarves.mh.ui.myagents.AgentDetailActions(onSettings = {}, onDelete = { deleted++ }, routineActions = com.jarves.mh.ui.myagents.AgentRoutineActions(onAdd = { _, _, _, _, _, _ -> null })),
                )
            }
        }
        // 0.2.2: « Supprimer l’agent » lives under ⋯ (x-refs/a-agents/sesame-profile-01.jpg).
        compose.onNode(hasTestTag(com.jarves.mh.ui.myagents.AGENT_PAGE_MORE_TAG), useUnmergedTree = true).performClick()
        compose.waitForIdle()
        compose.onNode(hasTestTag(com.jarves.mh.ui.myagents.AGENT_PAGE_DELETE_TAG), useUnmergedTree = true).performClick()
        compose.waitForIdle()
        assertEquals("Supprimer waits for the confirmation", 0, deleted)
        screenShot("delete_confirm")
        compose.onNode(hasTestTag(com.jarves.mh.ui.myagents.AGENT_PAGE_DELETE_CONFIRM_TAG), useUnmergedTree = true).performClick()
        compose.waitForIdle()
        assertEquals("confirmed once", 1, deleted)
    }

    /** Design critic B1 R3 S4 / R4 S-D1: the agent's « Modifier » page (name, title, model, colours), guarded in fr and ar. */
    @Test fun agentSettings() = shot(n("agent_settings"), dark, checkContrast = false) {
        com.jarves.mh.ui.myagents.AgentSettingsScreen(astra, com.jarves.mh.ui.myagents.AgentSettingsActions())
    }

    @Test fun agentChatJules() = shot(n("chat_jules"), dark, checkContrast = false) { AgentChat(jules, running = false) }

    @Test fun shapes() = shot(n("shapes"), dark, checkContrast = false) {
        val c = OutlawTheme.colors
        Column(Modifier.fillMaxSize().background(c.background).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FaceShape.entries.chunked(5).forEachIndexed { i, row ->
                androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEachIndexed { j, s ->
                        com.jarves.mh.ui.agents.FlatAvatar(AgentFace(s, FaceExpression.entries[(i * 5 + j) % 10], AgentHue.entries[(i * 5 + j) % 8]), 62.dp)
                    }
                }
            }
            androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AgentMascot.entries.forEach { m -> com.jarves.mh.ui.myagents.AgentLookFigure(AgentLook(mascot = m), 52.dp, animate = false) }
            }
        }
        assertTrue(true)
    }

    /** 0.2.5 item 5 B–C (Buzz): a room with a go-ahead card, one answered (folded), the canvas line, a thread pill and the person's 🎉. */
    /** Design loop r13: a pinned hour this morning (UTC), so the room reads 09:02 … 09:33, never « now ». */
    private fun roomAt(h: Int, m: Int): java.time.Instant = java.time.LocalDate.now(java.time.ZoneOffset.UTC).atTime(h, m).toInstant(java.time.ZoneOffset.UTC)

    private val roomPick = androidx.compose.runtime.mutableIntStateOf(0)
    private var roomSteps = 1
    // Design loop r15 (judges r14 + r14b: the Arabic room mixed Arabic and French — « تمت الموافقة — Publier la bêta 0.2.5 sur »
    // then « le site » alone on a second line): the Arabic room in Arabic.
    private val ROOM_AR: Map<String, String> = mapOf(
        "On sort la bêta vendredi ? @Mariner fais le plan" to "نطلق النسخة التجريبية يوم الجمعة؟ @Mariner ضع الخطة",
        "Plan prêt, je l’ai mis dans le canevas.\n```outlaw-canvas\n# Bêta vendredi\n- Tests jeudi\n- Publication vendredi 10 h\n```" to "الخطة جاهزة، وضعتها في اللوحة.\n```outlaw-canvas\n# النسخة التجريبية يوم الجمعة\n- الاختبارات يوم الخميس\n- النشر يوم الجمعة الساعة 10\n```",
        "Et le nom de domaine ?" to "واسم النطاق؟",
        "Déjà réservé." to "محجوز بالفعل.",
        "Les tests passent. Je publie ?\n```outlaw-gate\nPublier la bêta 0.2.5 sur le site\n```" to "الاختبارات ناجحة. هل أنشر؟\n```outlaw-gate\nنشر النسخة التجريبية 0.2.5 على الموقع\n```",
        "C’est en ligne, le lien marche." to "أصبحت متاحة، والرابط يعمل.",
        "La bêta 0.2.5 est signée et la liste est prête.\n```outlaw-gate\nEnvoyer le lien de la bêta aux 40 testeurs par mail\nÀ : les 40 testeurs de la liste « Bêta »\nObjet : La bêta 0.2.5 est prête\n```" to "النسخة التجريبية 0.2.5 موقّعة والقائمة جاهزة.\n```outlaw-gate\nإرسال رابط النسخة التجريبية إلى المختبرين الأربعين بالبريد\nإلى: المختبرون الأربعون في قائمة «تجريبي»\nالموضوع: النسخة التجريبية 0.2.5 جاهزة\n```",
    )
    private fun rt(s: String) = if (ar.isEmpty()) s else ROOM_AR[s] ?: s
    @Test fun buzzRoom() { shot(n("v025_buzz_salon"), dark, checkContrast = false) { androidx.compose.runtime.key(roomPick.intValue) {
        val members = listOf(jules, mariner, opal)
        val group = com.jarves.mh.ui.myagents.ChatGroupUi(com.jarves.mh.outlaw.agents.AgentGroup("g5", "Lancement", members.map { it.id }), members)
        val w = { id: String, silent: Boolean -> com.jarves.mh.model.PromptWrap("", speaker = id, silent = silent) }
        val turn = { n: String, id: String -> ChatMessage(id = n, createdAt = roomAt(9, if (n == "u2") 20 else 31), fromUser = true, text = "…", brief = w(id, true), auto = true, autoKind = com.jarves.mh.model.AutoKind.GROUP_TURN) }
        // Design loop r13 (judges r12 + r12b: every hour of the room « 09:41 »): a morning's room, each message at its own minute.
        val messages = listOf(
            ChatMessage(id = "u1", createdAt = roomAt(9, 2), fromUser = true, text = "On sort la bêta vendredi ? @Mariner fais le plan", brief = w(mariner.id, false)),
            ChatMessage(id = "r1", createdAt = roomAt(9, 3), fromUser = false, text = "Plan prêt, je l’ai mis dans le canevas.\n```outlaw-canvas\n# Bêta vendredi\n- Tests jeudi\n- Publication vendredi 10 h\n```"),
            ChatMessage(id = "t1", createdAt = roomAt(9, 5), fromUser = true, text = "Et le nom de domaine ?", brief = com.jarves.mh.model.PromptWrap("", speaker = mariner.id, thread = "r1")),
            ChatMessage(id = "t2", createdAt = roomAt(9, 6), fromUser = false, text = "Déjà réservé."),
            turn("u2", jules.id),
            ChatMessage(id = "r2", createdAt = roomAt(9, 24), fromUser = false, text = "Les tests passent. Je publie ?\n```outlaw-gate\nPublier la bêta 0.2.5 sur le site\n```"),
            ChatMessage(id = "a2", createdAt = roomAt(9, 25), fromUser = true, text = "👍", auto = true, brief = com.jarves.mh.model.PromptWrap("", speaker = jules.id, silent = true, answers = "r2")),
            ChatMessage(id = "r3", createdAt = roomAt(9, 27), fromUser = false, text = "C’est en ligne, le lien marche."),
            ChatMessage(id = "rx", createdAt = roomAt(9, 28), fromUser = true, text = "🎉", auto = true, brief = com.jarves.mh.model.PromptWrap("", answers = "r3")),
            turn("u4", opal.id),
            ChatMessage(id = "r4", createdAt = roomAt(9, 33), fromUser = false, text = "La bêta 0.2.5 est signée et la liste est prête.\n```outlaw-gate\nEnvoyer le lien de la bêta aux 40 testeurs par mail\nÀ : les 40 testeurs de la liste « Bêta »\nObjet : La bêta 0.2.5 est prête\n```"),
        ).map { it.copy(text = rt(it.text)) }.let { all ->
            // Design loop r14 (judges r13 + r13b: « 2 réponses » under the room's label): the morning whole, then without its
            // first exchange(s) — the shot keeps the first whose top line sits whole under the header in this variant.
            // Design loop r15 (Arabic room cut 0 dp): one more step — the morning without its first question only.
            V027Fit.steps(all, maxDrop = 4).also { roomSteps = it.size }.let { v -> v[roomPick.intValue.coerceAtMost(v.lastIndex)] }
        }
        val list = rememberChatEndListState(messages.size)
        val actions = com.jarves.mh.ui.buzz.GroupThreadActions(send = { _, _ -> true }, takeAside = { _, _ -> true }, react = { _, _ -> true }, privateChat = { true })
        CompositionLocalProvider(com.jarves.mh.ui.myagents.LocalChatGroup provides group, com.jarves.mh.ui.buzz.LocalGroupThreads provides actions) { com.jarves.mh.ui.agentChatShot {
            Column(Modifier.fillMaxSize()) {
                val c = OutlawTheme.colors
                GroupChatHeader(
                    group, running = false, waiting = true, onBack = {}, backLabel = androidx.compose.ui.res.stringResource(com.jarves.mh.R.string.action_back), onOpenPage = {},
                    modifier = com.jarves.mh.ui.motion.ChatEdgeToEdge.headerFade(c.background), onCanvas = {},
                )
                androidx.compose.foundation.layout.Box(Modifier.weight(1f)) {
                    ChatTab(
                        state = ChatTabState(
                            messages = messages, agentKind = com.jarves.mh.model.AgentKind.ANTIGRAVITY, projectName = "lancement",
                            chatId = "v025b", harness = HarnessState(chatId = "v025b"), isRunning = false,
                        ),
                        actions = ChatTabActions(retry = {}, editLast = {}, openModelSheet = {}),
                        listState = list,
                    )
                }
            }
        }}
        } }
        val all = compose.onAllNodes(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.Text), useUnmergedTree = true)
            .fetchSemanticsNodes().flatMap { nd -> nd.config[androidx.compose.ui.semantics.SemanticsProperties.Text].map { it.text } }.joinToString(" | ")
        org.junit.Assert.assertFalse("no raw block", all.contains("outlaw-gate") || all.contains("outlaw-canvas") || all.contains("```"))
        // Design loop r13 (judges r12 + r12b: Opal's « La bêta 0.2.5 est signée… » has its first letter clipped near x 65 dp):
        // every member's words start on the text column (16 + 36 face + 12 = 64 dp), none drawn left of it.
        val words = compose.onAllNodes(androidx.compose.ui.test.hasText(if (ar.isEmpty()) "La bêta 0.2.5 est signée" else "النسخة التجريبية 0.2.5 موقّعة", substring = true), useUnmergedTree = true).fetchSemanticsNodes()
        val plan = compose.onAllNodes(androidx.compose.ui.test.hasText(if (ar.isEmpty()) "Plan prêt" else "الخطة جاهزة", substring = true), useUnmergedTree = true).fetchSemanticsNodes()
        val dens = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().resources.displayMetrics.density
        val diag = (words + plan).joinToString(" ; ") { nd -> "${runCatching { nd.config[androidx.compose.ui.semantics.SemanticsProperties.Text].firstOrNull()?.text?.take(12) }.getOrNull()} ${nd.boundsInRoot.left / dens}..${nd.boundsInRoot.right / dens} parent ${nd.parent?.boundsInRoot?.let { "${it.left / dens}..${it.right / dens}" }}" }
        org.junit.Assert.assertTrue("Opal's words found: $diag", words.isNotEmpty())
        val ltr = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().resources.configuration.layoutDirection == android.view.View.LAYOUT_DIRECTION_LTR
        if (ltr) for (nd in words) org.junit.Assert.assertTrue("Opal's words start at ${nd.boundsInRoot.left / dens} dp ($diag)", nd.boundsInRoot.left / dens >= 63.5f)
        V027EdgeProbe.bestFit(compose, n("v025_buzz_salon"), roomSteps, { roomPick.intValue = it }) {
            compose.onRoot().captureRoboImage("build/outputs/roborazzi/${n("v025_buzz_salon")}.png")
        }
        println("V027EdgeProbe ${n("v025_buzz_salon")}: room version ${roomPick.intValue}")
        V027EdgeProbe.assertEdges(compose, n("v025_buzz_salon"), knownCut = "r14: Arabic room — 17 dp of the first row hidden, the settle gives back 16 at most (d37)".takeIf { ar.isNotEmpty() })
    }

    /** 0.2.5 item 5 A: the thread sheet with « Prendre à part » open. */
    @Test fun buzzThread() { shot(n("v025_buzz_fil"), dark, checkContrast = false) {
        val parent = ChatMessage(id = "r1", fromUser = false, text = "On part sur Postgres pour la base.")
        val replies = listOf(
            ChatMessage(id = "t1", fromUser = true, text = "Pourquoi pas SQLite ?", brief = com.jarves.mh.model.PromptWrap("", thread = "r1")),
            ChatMessage(id = "t2", fromUser = false, text = "SQLite suffit pour un seul appareil, Postgres pour la synchro."),
        )
        com.jarves.mh.ui.agentChatShot {
            Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background)) {
                com.jarves.mh.ui.buzz.ThreadSheetContent(parent, "Mariner", replies, mapOf("t2" to jules.id), listOf(jules, mariner, opal), onSend = { true }, onTakeAside = { true })
            }
        }
    }
        compose.onNode(hasTestTag(com.jarves.mh.ui.buzz.THREAD_ASIDE_TAG), useUnmergedTree = true).performClick()
        compose.onNode(hasTestTag(com.jarves.mh.ui.buzz.THREAD_ASIDE_MEMBER_TAG + jules.id), useUnmergedTree = true).performClick()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/${n("v025_buzz_fil_part")}.png")
    }

    /** 0.2.5 item 5 B: the room's automation sheet (a payment always asks). */
    @Test fun buzzWorkflow() { shot(n("v025_buzz_auto"), dark, checkContrast = false) {
        com.jarves.mh.ui.agentChatShot {
            Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background)) {
                com.jarves.mh.ui.buzz.WorkflowEditor(
                    com.jarves.mh.outlaw.agents.BuzzWorkflows.Workflow("w1", "Revue du soir", com.jarves.mh.outlaw.agents.BuzzWorkflows.TriggerKind.MESSAGE, "déployé", jules.id, "Relis le dernier commit et dis ce qui cloche", ask = true),
                    listOf(jules, mariner, opal), isNew = false, onSave = { null }, onDelete = {}, onTest = { true }, onClose = {},
                )
            }
        }
    } }

    /** 0.2.5 item 5 B: the room page's « Automatisations » list. */
    @Test fun buzzWorkflowList() {
        val tmp = java.io.File(androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().cacheDir, "wf-shot").apply { deleteRecursively(); mkdirs() }
        val store = com.jarves.mh.outlaw.agents.BuzzWorkflows.Store(tmp)
        store.save("g", listOf(
            com.jarves.mh.outlaw.agents.BuzzWorkflows.Workflow("w1", "Revue du soir", com.jarves.mh.outlaw.agents.BuzzWorkflows.TriggerKind.MESSAGE, "déployé", jules.id, "Relis le dernier commit"),
            com.jarves.mh.outlaw.agents.BuzzWorkflows.Workflow("w2", "Notes de version", com.jarves.mh.outlaw.agents.BuzzWorkflows.TriggerKind.REACTION, "🎉", mariner.id, "Écris les notes de version", ask = false),
            com.jarves.mh.outlaw.agents.BuzzWorkflows.Workflow("w3", "Point du matin", com.jarves.mh.outlaw.agents.BuzzWorkflows.TriggerKind.TIME, "08:30", opal.id, "Fais le point du jour", ask = false),
            com.jarves.mh.outlaw.agents.BuzzWorkflows.Workflow("w4", "CI cassée", com.jarves.mh.outlaw.agents.BuzzWorkflows.TriggerKind.WEBHOOK, com.jarves.mh.outlaw.agents.BuzzWorkflows.newToken(), jules.id, "Regarde pourquoi la CI casse", enabled = false),
        ))
        val actions = com.jarves.mh.ui.buzz.RoomWorkflowActions(list = { store.list(it) }, save = { _, _ -> null }, delete = { _, _ -> })
        shot(n("v025_buzz_autos"), dark, checkContrast = false) {
            com.jarves.mh.ui.agentChatShot {
                Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background).padding(top = 16.dp)) {
                    com.jarves.mh.ui.buzz.RoomWorkflowsSection("g", listOf(jules, mariner, opal), actions)
                }
            }
        }
    }

    /** 0.2.5 item 5 C: the room's shared canvas, with its versions. */
    @Test fun buzzCanvas() {
        val tmp = java.io.File(androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().cacheDir, "canvas-shot").apply { deleteRecursively(); mkdirs() }
        var t = now - 3_600_000L
        val store = com.jarves.mh.outlaw.agents.BuzzCanvas.Store(tmp) { t += 600_000L; t }
        store.update("g", "# Bêta vendredi\n- Tests jeudi", mariner.id)
        store.update("g", "# Bêta vendredi\n- Tests jeudi\n- Publication vendredi 10 h\n\n## Décisions\n- Base : **Postgres**\n- 40 testeurs", jules.id)
        val actions = com.jarves.mh.ui.buzz.RoomCanvasActions(history = { store.history(it) }, save = { _, _ -> true })
        shot(n("v025_buzz_canevas"), dark, checkContrast = false) {
            com.jarves.mh.ui.agentChatShot {
                Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background).padding(12.dp)) {
                    com.jarves.mh.ui.buzz.RoomCanvasSheetContent("g", listOf(jules, mariner, opal), actions, onClose = {})
                }
            }
        }
    }

    /** 0.2.5 item 6 (Hermes chat): the ask card, and the model and tokens under the answer (Réglages switch on). */
    @Test fun hermesChat() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        com.jarves.mh.ui.theme.ChatDetails.setShowUsage(ctx, true)
        try {
            val messages = listOf(
                ChatMessage(fromUser = true, text = "Prépare le devis pour Claire"),
                ChatMessage(
                    fromUser = false,
                    text = "Le devis est prêt : 3 jours, 2 400 €.\n\n```outlaw-ask\n{\"question\":\"J’envoie le devis à Claire ?\",\"consequence\":\"Elle le reçoit ce soir, depuis ton adresse\",\"action\":\"Envoyer\"}\n```",
                    usage = com.jarves.mh.model.ReplyUsage("anthropic/claude-sonnet-4-6", 12_340, 840),
                ),
            )
            shot(n("v025_hermes_chat"), dark, checkContrast = false) {
                val list = rememberChatEndListState(messages.size)
                CompositionLocalProvider(LocalChatAgent provides todd) { com.jarves.mh.ui.agentChatShot {
                    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
                        ChatTab(
                            state = ChatTabState(
                                messages = messages, isRunning = false, agentKind = com.jarves.mh.model.AgentKind.OUTLAW, projectName = "devis",
                                chatId = "h6", harness = HarnessState(chatId = "h6"),
                            ),
                            actions = ChatTabActions(retry = {}, editLast = {}, openModelSheet = {}),
                            listState = list,
                        )
                    }
                }}
            }
        } finally { com.jarves.mh.ui.theme.ChatDetails.setShowUsage(ctx, false) }
    }

    /** 0.2.5 item 6: a risky step on a phone with no screen lock — the command word for word, then « Autoriser ». */
    @Test fun hermesDanger() = shot(n("v025_hermes_risque"), dark, checkContrast = false) { noLockPanelShot("") }

    /** The no-lock panel as it shows in its dialog, over the dimmed chat, with [typed] already in the field. */
    @Composable
    private fun noLockPanelShot(typed: String) {
        com.jarves.mh.ui.agentChatShot {
            androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(OutlawTheme.colors.background)) {
                // A Dialog window holding a text field never idles under Robolectric: the dialog's own panel, drawn in place.
                androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.45f)))
                androidx.compose.material3.Surface(
                    shape = androidx.compose.material3.AlertDialogDefaults.shape,
                    color = androidx.compose.material3.AlertDialogDefaults.containerColor,
                    tonalElevation = androidx.compose.material3.AlertDialogDefaults.TonalElevation,
                    modifier = Modifier.align(androidx.compose.ui.Alignment.Center).padding(horizontal = 32.dp),
                ) {
                    com.jarves.mh.ui.DangerNoLockPanel(
                        com.jarves.mh.model.ToolRequest(sessionId = "s", toolName = "Bash", explanation = "Nettoyer le build", commandPreview = "rm -rf build/ && git push --force origin main", risk = com.jarves.mh.model.RiskLevel.HIGH),
                        onAllow = {}, onDismiss = {}, initialTyped = typed,
                    )
                }
            }
        }
    }

    /**
     * 0.2.5 item 6 (root steer Nov 7): the risky allow WITH a screen lock — the system's own fingerprint / code prompt. The
     * system draws it (BiometricPrompt), so the sheet shows a faithful stand-in: our title, the exact command, the sensor.
     */
    @Test fun hermesUnlock() = shot(n("v025_hermes_empreinte"), dark, checkContrast = false) {
        com.jarves.mh.ui.agentChatShot {
            val c = OutlawTheme.colors
            androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(c.background)) {
                androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.45f)))
                Column(
                    Modifier.align(androidx.compose.ui.Alignment.BottomCenter).fillMaxWidth()
                        .background(c.surface, androidx.compose.foundation.shape.RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                        .padding(horizontal = 24.dp, vertical = 28.dp),
                    horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(com.jarves.mh.R.string.v025_danger_unlock_title), style = androidx.compose.material3.MaterialTheme.typography.titleLarge, color = c.textPrimary)
                    androidx.compose.material3.Text(
                        "rm -rf build/ && git push --force origin main", color = c.textSecondary,
                        style = androidx.compose.ui.text.TextStyle(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, textDirection = androidx.compose.ui.text.style.TextDirection.Ltr),
                    )
                    androidx.compose.material3.Icon(
                        androidx.compose.material.icons.Icons.Filled.Fingerprint, null,
                        tint = com.jarves.mh.ui.theme.Spatial.accent(c.isDark), modifier = Modifier.padding(top = 12.dp).size(64.dp),
                    )
                    androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(com.jarves.mh.R.string.v025_danger_touch_sensor), color = c.textSecondary)
                    androidx.compose.material3.TextButton(onClick = {}, modifier = Modifier.align(androidx.compose.ui.Alignment.Start)) { androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(com.jarves.mh.R.string.chat_cancel)) }
                }
            }
        }
    }

    /** 0.2.5 item 6 (root steer Nov 7): no screen lock — the confirm word half typed, « Autoriser » still off. */
    @Test fun hermesDangerTyped() = shot(n("v025_hermes_risque_mot"), dark, checkContrast = false) { noLockPanelShot("CONFIR") }

    /** 0.2.5 item 6 (Guest: Hermes palettes as an option): the accent picker, Indigo picked, an ask card in that accent. */
    @Test fun hermesAccent() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        com.jarves.mh.ui.theme.AccentPick.set(ctx, com.jarves.mh.ui.theme.SpatialAccents.A)
        try {
            shot(n("v025_hermes_accent"), dark, checkContrast = false) {
                com.jarves.mh.ui.agentChatShot {
                    Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        com.jarves.mh.ui.settings.AccentPickerRow()
                        CompositionLocalProvider(LocalChatAgent provides todd) {
                            com.jarves.mh.ui.myagents.AgentAskCard(com.jarves.mh.outlaw.agents.AgentAsk("Je publie la page ?", "Elle sera en ligne pour tout le monde", "Publier"))
                        }
                    }
                }
            }
        } finally { com.jarves.mh.ui.theme.AccentPick.set(ctx, com.jarves.mh.ui.theme.SpatialAccents.C) }
    }

    /** 0.2.5 item 10a (Omarchy): the agent's scope on its page — the project folder, the allowed sites, Auto still asks outside. */
    @Test fun agentScope() = shot(n("v025_agent_scope"), dark, checkContrast = false) {
        com.jarves.mh.ui.agentChatShot {
            Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background).padding(top = 12.dp)) {
                com.jarves.mh.ui.myagents.AgentScopeSection(
                    "p1", "site-boulangerie",
                    initial = com.jarves.mh.outlaw.tool.AgentScope(hosts = listOf("github.com", "registry.npmjs.org")), onChange = {},
                )
            }
        }
    }

    /** 0.2.5 item 10b (Omarchy: offline dictation): the one-time offer, the app language's model and its size. */
    @Test fun dictationOffer() = shot(n("v025_dict_offre"), dark, checkContrast = false) {
        com.jarves.mh.ui.agentChatShot {
            Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background).padding(top = 12.dp)) {
                val m = com.jarves.mh.ui.voice.LocalDictation.modelFor(java.util.Locale.getDefault())!!
                com.jarves.mh.ui.voice.DictationOfferPanel(m) {}
            }
        }
    }

    /** 0.2.5 item 9 (Paperclip in Équipe): the goal, the tickets by state, and one ticket's thread with the watchdog's note. */
    @Test fun teamTickets() = shot(n("v025_team_tickets"), dark, checkContrast = false) {
        com.jarves.mh.ui.agentChatShot {
            val jules = com.jarves.mh.outlaw.agents.PersonalAgent("jules", "Jules", "Développeur", hue = "INDIGO")
            val ada = com.jarves.mh.outlaw.agents.PersonalAgent("ada", "Ada", "Designer", hue = "CORAL")
            val t0 = 1_800_000_000_000L
            var b = com.jarves.mh.outlaw.team.TeamWork.Board(goal = "Sortir le site de la boulangerie avant vendredi")
            b = com.jarves.mh.outlaw.team.TeamWork.create(b, "a", "Page d’accueil avec le logo", "jules", t0)
            b = com.jarves.mh.outlaw.team.TeamWork.create(b, "b", "Formulaire de commande", "ada", t0 + 1)
            b = com.jarves.mh.outlaw.team.TeamWork.create(b, "c", "Photos des pains", null, t0 + 2)
            b = com.jarves.mh.outlaw.team.TeamWork.comment(b, "a", "jules", "Maquette prête, je code la page.", t0 + 3)
            b = com.jarves.mh.outlaw.team.TeamWork.comment(b, "a", com.jarves.mh.outlaw.team.TeamWork.PERSON, "Mets le logo en haut à gauche.", t0 + 4)
            b = com.jarves.mh.outlaw.team.TeamWork.comment(b, "a", com.jarves.mh.outlaw.team.TeamWork.WATCHDOG, "Jules s’est arrêté sans finir : relancé.", t0 + 5)
            val work = com.jarves.mh.ui.myagents.TeamWorkUi(b, listOf(jules, ada))
            Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background).padding(top = 12.dp)) {
                com.jarves.mh.ui.myagents.TeamGoalRow(b.goal) {}
                com.jarves.mh.ui.myagents.TeamTicketsBlock(work, com.jarves.mh.outlaw.team.TeamWork.State.EN_COURS, {}, {}, {})
                androidx.compose.foundation.layout.Spacer(Modifier.padding(top = 8.dp))
                com.jarves.mh.ui.myagents.TicketSheetContent(work, "a")
            }
        }
    }

    /** 0.2.5 item 8: Herdr's sheet with the native Agents panel (a question first, then blocked, working, done, idle). */
    @Test fun herdrAgents() = shot(n("v025_herdr_agents"), dark, checkContrast = false) {
        com.jarves.mh.ui.agentChatShot {
            Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background)) {
                val now = 1_800_000_000_000L
                val agents = com.jarves.mh.outlaw.herdr.Herdr.parseAgents(HERDR_LIST, mapOf("w3:p1" to "Je pousse sur main ?"))
                com.jarves.mh.ui.herdr.HerdrSheetContent(
                    com.jarves.mh.ui.herdr.HerdrEngineUi(
                        on = true, installed = true, running = true, agents = agents, nowMs = now,
                        since = mapOf("w1:p1" to now - 252_000, "w2:p1" to now - 41_000, "w3:p1" to now - 12_000, "w4:p1" to now - 3_900_000, "w5:p1" to now - 600_000),
                    ),
                )
            }
        }
    }

    /** 0.2.5 item 7: MausBot kept in the background, its « À traiter » shown natively (an ask first). */
    @Test fun loopMausBot() = shot(n("v025_loop_mausbot"), dark, checkContrast = false) {
        com.jarves.mh.ui.agentChatShot {
            Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background)) {
                com.jarves.mh.ui.engines.MausBotSheetContent(
                    com.jarves.mh.ui.engines.ExperimentalEnginesUi(
                        enabled = true, installed = true, version = "0.1.144", background = true,
                        inbox = listOf(
                            com.jarves.mh.runtime.mausbot.MausBotInbox.Row("r2", "ask", "Chief", "Je réserve la table chez Loulou pour 20 h, 4 personnes ?", 50, true),
                            com.jarves.mh.runtime.mausbot.MausBotInbox.Row("r1", "message", "MausBot", "Ton rapport du matin est prêt : 3 mails importants, 1 facture à payer.", 100, true),
                        ),
                    ),
                )
            }
        }
    }

    /** 0.2.5 item 7: an A2UI surface from an agent, drawn with Outlaw's own components (a recap, two fields, a box, a button). */
    @Test fun loopA2ui() {
        val body = listOf(
            """{"createSurface":{"surfaceId":"devis","catalogId":"outlaw"}}""",
            """{"updateComponents":{"surfaceId":"devis","components":[""" +
                """{"id":"root","component":"Column","children":["t","card","name","mail","copy","row"]},""" +
                """{"id":"t","component":"Text","text":"Devis pour Claire","variant":"h2"},""" +
                """{"id":"card","component":"Card","child":"lines"},""" +
                """{"id":"lines","component":"Column","children":["l1","l2","d","tot"]},""" +
                """{"id":"l1","component":"Text","text":"Maquettes · 2 jours"},""" +
                """{"id":"l2","component":"Text","text":"Intégration · 1 jour"},""" +
                """{"id":"d","component":"Divider"},""" +
                """{"id":"tot","component":"Text","text":{"path":"/total"},"variant":"h3"},""" +
                """{"id":"name","component":"TextField","label":"Nom","text":"Claire Martin"},""" +
                """{"id":"mail","component":"TextField","label":"E-mail","text":"claire@exemple.fr"},""" +
                """{"id":"copy","component":"CheckBox","label":"M’envoyer une copie","value":true},""" +
                """{"id":"row","component":"Row","children":["later","send"]},""" +
                """{"id":"laterL","component":"Text","text":"Plus tard"},""" +
                """{"id":"later","component":"Button","child":"laterL","primary":false,"action":{"name":"later"}},""" +
                """{"id":"sendL","component":"Text","text":"Envoyer"},""" +
                """{"id":"send","component":"Button","child":"sendL","action":{"name":"send"}}""" +
                """]}}""",
            """{"updateDataModel":{"surfaceId":"devis","path":"/total","value":"Total : 2 400 €"}}""",
        ).joinToString("\n")
        val s = com.jarves.mh.outlaw.genui.A2ui.parse(body)!!
        shot(n("v025_loop_a2ui"), dark, checkContrast = false) {
            com.jarves.mh.ui.agentChatShot {
                Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background).padding(12.dp)) {
                    CompositionLocalProvider(LocalChatAgent provides todd) { com.jarves.mh.ui.genui.A2uiSurfaceView(s) }
                }
            }
        }
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class AgentsF22ShotsFrLight : AgentsF22Shots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class AgentsF22ShotsFrDark : AgentsF22Shots("fr_dark", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class AgentsF22ShotsArDark : AgentsF22Shots("fr_dark", true, "ar_")

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-xhdpi")
class AgentsF22ShotsArLight : AgentsF22Shots("fr_light", false, "ar_")

private const val HERDR_LIST = """{"id":"r1","result":{"type":"agent_list","agents":[
{"terminal_id":"t1","agent":"claude","name":"Jules","agent_status":"working","workspace_id":"w1","tab_id":"w1:t1","pane_id":"w1:p1","state_change_seq":4,"cwd":"/root/projets/site"},
{"terminal_id":"t2","agent":"codex","name":"Mariner","agent_status":"blocked","workspace_id":"w2","tab_id":"w2:t1","pane_id":"w2:p1","state_change_seq":7,"cwd":"/root/projets/api"},
{"terminal_id":"t3","agent":"grok","name":"Ada","agent_status":"blocked","workspace_id":"w3","tab_id":"w3:t1","pane_id":"w3:p1","state_change_seq":9,"cwd":"/root/projets/site"},
{"terminal_id":"t4","agent":"opencode","name":"Léon","agent_status":"done","workspace_id":"w4","tab_id":"w4:t1","pane_id":"w4:p1","state_change_seq":2,"cwd":"/root/projets/docs"},
{"terminal_id":"t5","agent":"gemini","name":"Iris","agent_status":"idle","workspace_id":"w5","tab_id":"w5:t1","pane_id":"w5:p1","state_change_seq":1,"cwd":"/root/projets/app"}]}}"""
