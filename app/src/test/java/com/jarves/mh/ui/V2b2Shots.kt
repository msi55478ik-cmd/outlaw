package com.jarves.mh.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.runtime.Composable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.clip
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import com.github.takahirom.roborazzi.captureRoboImage
import androidx.compose.ui.unit.dp
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.ui.agents.MASCOT_TAG
import com.jarves.mh.ui.agents.MascotMood
import com.jarves.mh.ui.agents.MascotPose
import com.jarves.mh.ui.agents.MascotsSheet
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.theme.OutlawTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * 2.0.0-beta2 review shots (Guest 2026-10-25: « Utilise ces mascotte », « Tu n'as pas changé ce écran de démarrage »):
 * v2b2_<theme>_<screen> under build/outputs/roborazzi (review-only, never verified).
 */
@OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
abstract class V2b2Shots(private val theme: String, private val dark: Boolean) : ScreenshotBase() {
    private fun n(name: String) = "v2b2_${theme}_$name"

    private fun setup(progress: Float, message: String) = AppUiState(
        startupStage = StartupStage.INSTALLING,
        startupProgress = progress,
        startupMessage = message,
    )

    @Test fun workspaceSetup() {
        shot(n("workspace_setup"), dark, checkContrast = false) { StartupLoadingScreen(state = setup(0.42f, "Préparation de Linux…")) }
        assertEquals(6, compose.onAllNodes(hasTestTag(MASCOT_TAG), useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test fun workspaceSetupChecking() =
        shot(n("workspace_setup_checking"), dark, checkContrast = false) { StartupLoadingScreen(state = setup(0f, "Vérification de l’appareil…")) }

    @Test fun mascotsSheet() = shot(n("mascots_sheet"), dark, checkContrast = false) { MascotsSheet(96.dp) }

    /** The moods side by side, frozen at a representative pose each (the live motion is in the preview video). */
    @Test fun mascotsMoods() = shot(n("mascots_moods"), dark, checkContrast = false) {
        val c = OutlawTheme.colors
        val poses = listOf(
            "Repos" to MascotPose.REST,
            "Regarde" to MascotPose(eyeX = 0.9f, eyeY = -0.4f),
            "Cligne" to MascotPose(eyeOpen = 0.1f),
            "Travaille" to MascotPose(eyeY = 0.6f, eyeOpen = 0.78f, lift = 0.04f, shadow = 0.87f),
            "Fini" to MascotPose(squint = 1f, lift = 0.08f, shadow = 0.75f),
            "Erreur" to MascotPose(sad = 1f, eyeY = 0.7f, sy = 0.95f, sx = 1.035f),
            "Tape" to MascotPose(squint = 1f, sx = 1.11f, sy = 0.89f),
        )
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            AgentMascot.entries.forEach { m ->
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                    poses.forEach { (_, p) -> com.jarves.mh.ui.agents.StaticMascot(m, p, 46.dp) }
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(poses.joinToString("  ·  ") { it.first }, style = IosType.footnote, color = c.textSecondary)
        }
    }


    // ---- Drawer (Guest 08:17Z « Retravaille ça la barre latérale … vrais logo », 08:20Z « enlève l'onglet Hermes »).
    private val now = 1_792_920_600_000L
    private fun row(id: String, title: String, project: String?, age: ChatAge, engine: String, minutesAgo: Long, tone: com.jarves.mh.ui.poste.RowTone = com.jarves.mh.ui.poste.RowTone.Neutral) =
        com.jarves.mh.ui.poste.PosteRow(
            missionId = id, projectId = "p1", title = title, status = com.jarves.mh.ui.poste.RowStatus.Stopped, tone = tone, age = age,
            projectName = project, engine = engine, updatedAt = now - minutesAgo * 60_000L,
        )

    @Test fun drawer() {
        shot(n("drawer"), dark, checkContrast = false) {
            com.jarves.mh.ui.obsidian.ObsidianDrawerContent(
                com.jarves.mh.ui.obsidian.DrawerUi(
                    groups = listOf(
                        com.jarves.mh.ui.poste.RecentGroup(null, listOf(row("m0", "Panier hors ligne", "boutique-abidjan", ChatAge.TODAY, "Claude Code", 50).copy(pinned = true))),
                        com.jarves.mh.ui.poste.RecentGroup(ChatAge.TODAY, listOf(
                            row("m1", "Salut", "ttf", ChatAge.TODAY, "Antigravity", 5, com.jarves.mh.ui.poste.RowTone.Running),
                            row("m2", "Écran de démarrage", "outlaw-web", ChatAge.TODAY, "Outlaw", 95),
                        )),
                        com.jarves.mh.ui.poste.RecentGroup(ChatAge.YESTERDAY, listOf(row("m3", "Tests du formulaire", "ttf", ChatAge.YESTERDAY, "DeepSeek", 60 * 26))),
                    ),
                    proposals = 2,
                    linuxReady = true,
                    engineLogo = com.jarves.mh.ui.engines.BrandLogo.ANTIGRAVITY,
                    agentCount = 6,
                    now = now,
                ),
                com.jarves.mh.ui.obsidian.DrawerActions(onDeleteSession = { _, _ -> true }, onPinSession = { _, _, _ -> }),
            )
        }
        // 0.2.3 (Guest 12:14, x-refs/guest-1214): « Studio » left the drawer — Moteurs is the one destination tile left.
        assertEquals(1, compose.onAllNodes(hasTestTag(com.jarves.mh.ui.obsidian.BENTO_TILE_TAG), useUnmergedTree = true).fetchSemanticsNodes().size)
        // Owner spec change (2.2 « plus pro », approved by Guest; aa7fd278 « no mascots » in the drawer, FinesseV22ProTest):
        // the drawer's Agents row is a plain row with no mascot faces. The 2.0.0-beta2 pin was 6; the rendered tree must now hold none.
        assertEquals(0, compose.onAllNodes(hasTestTag(MASCOT_TAG), useUnmergedTree = true).fetchSemanticsNodes().size)
        // No Hermes tile left in the drawer.
        assertEquals(0, compose.onAllNodes(androidx.compose.ui.test.hasText("Hermes", substring = true), useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    // ---- Agents with the mascots.
    private fun agent(id: String, m: AgentMascot?, name: String, role: String, vararg tasks: String) = com.jarves.mh.outlaw.agents.PersonalAgent(
        id = id, name = name, role = role, createdAt = now - 86_400_000L, mascot = m?.name,
        tasks = tasks.mapIndexed { i, t -> com.jarves.mh.outlaw.agents.AgentTask("p1", "$id-c$i", t, now - (i + 1) * 3_600_000L) },
    )
    private val agents = listOf(
        agent("a1", AgentMascot.JULES, "Jules", "Relecteur · Relit chaque changement, trouve les bugs et les modifs risquées.", "Relire le panier hors ligne"),
        agent("a2", AgentMascot.MARINER, "Mariner", "Chercheur · Cherche dans la doc, le code et le web, résume avec les sources."),
        agent("a3", AgentMascot.ASTRA, "Astra", "Testeur · Écrit et lance les tests, dit ce qui échoue et pourquoi.", "Tests du formulaire d’inscription"),
        agent("a4", AgentMascot.OPAL, "Opal", "Veilleur · Surveille les builds et les dépendances."),
        agent("a5", AgentMascot.STITCH, "Stitch", "Designer · Soigne l’interface : maquettes, couleurs, espacements."),
        agent("a6", AgentMascot.WHISK, "Whisk", "Docs · Écrit et tient à jour le README et les guides."),
        agent("a7", null, "Courrier", "Rédige les emails aux clients, ne les envoie jamais sans accord.", "Réponse à Awa sur la livraison"),
    )
    private fun ui(tab: com.jarves.mh.ui.myagents.AgentsTab): com.jarves.mh.ui.myagents.MyAgentsUi {
        val (rows, tasks) = com.jarves.mh.ui.myagents.agentRows(agents, "p1" to "a3-c0")
        return com.jarves.mh.ui.myagents.MyAgentsUi(rows, tasks, tab)
    }

    @Test fun agentsList() {
        shot(n("agents_list"), dark, checkContrast = false) { com.jarves.mh.ui.myagents.MyAgentsScreen(ui(com.jarves.mh.ui.myagents.AgentsTab.CHAT), com.jarves.mh.ui.myagents.MyAgentsActions()) }
        // 2.2 (Guest 2026-10-26 09:56Z, Manus list): every agent is one flat row (7). 0.1.1 (Guest's Stitch review): no featured
        // strip repeating the first rows any more, so the 6 mascots are drawn once each, in their rows: exactly 6 mascot nodes.
        assertEquals(7, compose.onAllNodes(hasTestTag(com.jarves.mh.ui.myagents.AGENTS_LIST_ROW_TAG), useUnmergedTree = true).fetchSemanticsNodes().size)
        assertTrue(compose.onAllNodes(hasTestTag(MASCOT_TAG), useUnmergedTree = true).fetchSemanticsNodes().size == 6)
    }

    @Test fun agentsTasks() = shot(n("agents_tasks"), dark, checkContrast = false) {
        com.jarves.mh.ui.myagents.MyAgentsScreen(ui(com.jarves.mh.ui.myagents.AgentsTab.TASKS), com.jarves.mh.ui.myagents.MyAgentsActions())
    }

    @Test fun creatorPicker() {
        shot(n("creator_picker"), dark, checkContrast = false) { com.jarves.mh.ui.myagents.MyAgentsScreen(ui(com.jarves.mh.ui.myagents.AgentsTab.CREATE), com.jarves.mh.ui.myagents.MyAgentsActions()) }
        compose.onAllNodes(androidx.compose.ui.test.hasScrollToNodeAction()).onFirst().performScrollToNode(hasTestTag(com.jarves.mh.ui.myagents.MASCOT_PICKER_TAG))
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/${n("creator_picker_mascots")}.png", com.github.takahirom.roborazzi.RoborazziOptions(taskType = com.github.takahirom.roborazzi.RoborazziTaskType.Record))
    }

    @Test fun agentDetail() {
        val a = agents[2]
        shot(n("agent_detail"), dark, checkContrast = false) {
            com.jarves.mh.ui.myagents.AgentDetailScreen(
                com.jarves.mh.ui.myagents.AgentDetailUi(a, "- Le panier hors ligne utilise IndexedDB.\n- Lancer npm test avant de conclure.", ui(com.jarves.mh.ui.myagents.AgentsTab.TASKS).tasks.filter { it.agent.id == a.id }, running = true),
                com.jarves.mh.ui.myagents.AgentDetailActions(),
            )
        }
    }

    // ---- Réglages (Guest 08:21Z « refait celle des paramètres, elle ne fait pas pro, et change le logo partout »).
    @Composable private fun settings(page: String? = null) = SettingsScreen(
        state = readyState(dark),
        onSaveProvider = { _, _ -> },
        onDiscoverModels = { _, _ -> error("unused") },
        onValidateProvider = { _, _, _ -> error("unused") },
        onSetThemeMode = {},
        onPing = {},
        onClearTerminal = {},
        getSavedApiKey = { "" },
        getSavedApiKeys = { emptyList() },
        onAddApiKey = { _, _, _ -> emptyList() },
        onActivateApiKey = { _, _ -> emptyList() },
        onRemoveApiKey = { _, _ -> emptyList() },
        onOpenMemorySkills = {},
        onBack = {},
        initialPage = page,
    )

    @Test fun settingsMain() {
        shot(n("settings_main"), dark, checkContrast = false) { settings() }
        // Outlaw 0.1.1 final (Guest): no Outlaw logo at the top of Réglages.
        compose.onNodeWithText("Outlaw").assertDoesNotExist()
    }

    @Test fun settingsAppearance() {
        shot(n("settings_appearance_tmp"), dark, checkContrast = false) { settings() }
        compose.onAllNodes(androidx.compose.ui.test.hasScrollToNodeAction()).onFirst().performScrollToNode(hasTestTag(com.jarves.mh.ui.settings.TEXT_SIZE_SLIDER_TAG))
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/${n("settings_appearance")}.png", com.github.takahirom.roborazzi.RoborazziOptions(taskType = com.github.takahirom.roborazzi.RoborazziTaskType.Record))
    }

    @Test fun settingsAbout() = shot(n("settings_about"), dark, checkContrast = false) { settings("ABOUT") }

    @Test fun settingsLinux() = shot(n("settings_linux"), dark, checkContrast = false) { settings("LINUX") }

    // ---- Start-up: system splash (SIMULATED — the Android 12+ splash is drawn by the system, not by Compose; this
    // reproduces its theme colours, the 160 dp icon and the #0A0A0C plate) and first-run onboarding with the mascots.
    @Test fun splash() = shot(n("splash"), dark, checkContrast = false) {
        androidx.compose.foundation.layout.Box(
            androidx.compose.ui.Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color(if (dark) 0xFF0A0A0C else 0xFFFAF9F6)),
            contentAlignment = androidx.compose.ui.Alignment.Center,
        ) {
            androidx.compose.foundation.layout.Box(
                androidx.compose.ui.Modifier.size(160.dp).clip(androidx.compose.foundation.shape.CircleShape).background(androidx.compose.ui.graphics.Color(0xFF0A0A0C)),
                contentAlignment = androidx.compose.ui.Alignment.Center,
            ) {
                androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(com.jarves.mh.R.drawable.ic_launcher_foreground), null, androidx.compose.ui.Modifier.size(240.dp))
            }
        }
    }

    private val onbRows get() = com.jarves.mh.ui.engines.buildEngineRows(com.jarves.mh.ui.engines.EngineInputs(AppUiState())).filter { it.id.agent != null }

    @Test fun onboardingWelcome() {
        shot(n("onboarding_welcome_tmp"), dark, checkContrast = false) { com.jarves.mh.ui.firstrun.FirstRunLanguageStep("fr", {}, {}) }
        assertEquals(6, compose.onAllNodes(hasTestTag(MASCOT_TAG), useUnmergedTree = true).fetchSemanticsNodes().size)
        // The parade enters one by one (250 ms + 90 ms each, then a spring): let it land before the review shot.
        compose.mainClock.advanceTimeBy(2_500)
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/${n("onboarding_welcome")}.png", com.github.takahirom.roborazzi.RoborazziOptions(taskType = com.github.takahirom.roborazzi.RoborazziTaskType.Record))
    }

    @Test fun onboardingEngine() = shot(n("onboarding_engine"), dark, checkContrast = false) {
        com.jarves.mh.ui.firstrun.FirstRunEngineStep(onbRows, com.jarves.mh.ui.engines.EngineId.OUTLAW, {}, {})
    }

    @Test fun onboardingRuntime() = shot(n("onboarding_runtime"), dark, checkContrast = false) {
        com.jarves.mh.ui.firstrun.FirstRunRuntimeStep(com.jarves.mh.ui.firstrun.RuntimeDownloadUi(com.jarves.mh.ui.firstrun.DownloadPhase.DOWNLOADING, 88 * 1_048_576L, 212 * 1_048_576L, 0.1f), 212 * 1_048_576L, {})
    }

    // ---- An agent's action card in its chat: its mascot asks.
    @Test fun actionCard() = shot(n("action_card"), dark, checkContrast = false) {
        androidx.compose.runtime.CompositionLocalProvider(com.jarves.mh.ui.myagents.LocalChatAgent provides agents[6].copy(mascot = AgentMascot.WHISK.name, name = "Whisk")) {
            androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.fillMaxSize().padding(16.dp), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(16.dp)) {
                com.jarves.mh.ui.myagents.AgentActionCard(
                    com.jarves.mh.outlaw.agents.AgentAction("email", "Réponse à Awa", "Bonjour Awa,\n\nTa commande part demain matin, livraison à Cocody avant 13 h.\n\nBonne journée !", "awa@exemple.ci", "Envoyer", "Modifier"),
                )
                com.jarves.mh.ui.myagents.AgentActionCard(
                    com.jarves.mh.outlaw.agents.AgentAction("calendar", "Point avec Koffi", "Jeudi 14 h – 14 h 30, en visio.", null, "Ajouter", null),
                    initial = 1,
                )
            }
        }
    }

    // ---- beta2 gauntlet M1: an e-mail card's states — sending, failed with « Réessayer », sent (never « Envoyé » on a failure).
    @Test fun actionCardMailStates() = shot(n("action_card_mail_states"), dark, checkContrast = false) {
        // The first card's mail is still sending in the app's scope (the card joins it); the others are idle.
        val host = object : com.jarves.mh.ui.connect.MailCardHost {
            override suspend fun memory(action: com.jarves.mh.outlaw.agents.AgentAction) =
                if (action.title == "Réponse à Awa") com.jarves.mh.ui.connect.MailCardMemory.SENDING else com.jarves.mh.ui.connect.MailCardMemory.NONE
            override suspend fun send(action: com.jarves.mh.outlaw.agents.AgentAction): com.jarves.mh.ui.connect.MailSendResult = kotlinx.coroutines.awaitCancellation()
            override suspend fun decline(action: com.jarves.mh.outlaw.agents.AgentAction) = Unit
        }
        val mail = com.jarves.mh.outlaw.agents.AgentAction("email", "Réponse à Awa", "Bonjour Awa, ta commande part demain matin.", "awa@exemple.ci", null, null, draft = "n1")
        androidx.compose.runtime.CompositionLocalProvider(
            com.jarves.mh.ui.myagents.LocalChatAgent provides agents[6].copy(mascot = AgentMascot.WHISK.name, name = "Whisk"),
            com.jarves.mh.ui.connect.LocalMailCardHost provides host,
        ) {
            androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.fillMaxSize().padding(16.dp), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)) {
                com.jarves.mh.ui.myagents.AgentActionCard(mail, initial = 3)
                // v21: the failed line is a plain sentence in the person's language (the raw SMTP text sits behind « Détails »).
                com.jarves.mh.ui.myagents.AgentActionCard(mail.copy(title = "Relance Koffi"), initial = 4, initialError = androidx.compose.ui.res.stringResource(com.jarves.mh.R.string.cb2_mail_fail_network))
                com.jarves.mh.ui.myagents.AgentActionCard(mail.copy(title = "Devis 42"), initial = 1)
            }
        }
    }

    @Suppress("unused") private val moods = MascotMood.entries
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V2b2ShotsLight : V2b2Shots("light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class V2b2ShotsDark : V2b2Shots("dark", true)
