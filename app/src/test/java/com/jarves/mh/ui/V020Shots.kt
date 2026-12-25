package com.jarves.mh.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.outlaw.agents.AgentTask
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.outlaw.remote.RemoteStep
import com.jarves.mh.outlaw.remote.StepStatus
import com.jarves.mh.outlaw.vault.SecretRequest
import com.jarves.mh.ui.myagents.AgentConnectorUi
import com.jarves.mh.ui.myagents.AgentDetailActions
import com.jarves.mh.ui.myagents.AgentDetailScreen
import com.jarves.mh.ui.myagents.AgentDetailUi
import com.jarves.mh.ui.myagents.AgentPageTab
import com.jarves.mh.ui.myagents.AgentTaskRowUi
import com.jarves.mh.ui.myagents.LocalChatAgent
import com.jarves.mh.ui.theme.OutlawTheme
import org.junit.Test
import org.robolectric.annotation.Config
import java.time.Instant

/** 0.2.0 goldens (fr light + fr dark prefixes, and the Arabic RTL variants under the fr_dark prefix). */
internal val V020_GOLDEN_SHOTS = setOf(
    "_v020_agent_chat", "_v020_connector_card", "_v020_connector_sheet", "_v020_agent_activity", "_v020_agent_permissions",
    "_v020_ar_agent_chat", "_v020_ar_connector_card", "_v020_ar_connector_sheet", "_v020_ar_agent_activity", "_v020_ar_agent_permissions",
    // Builder #2: Éclore (guided creation, an agent's proposal), « Ne fait jamais » on the page, « Voir les changements ».
    "_v020_hatch", "_v020_hatch_proposal", "_v020_agent_never", "_v020_approval_changes",
    "_v020_ar_hatch", "_v020_ar_hatch_proposal", "_v020_ar_agent_never", "_v020_ar_approval_changes",
    // Audit A3: an agent's emoji reaction on the person's bubble.
    "_v020_agent_reaction", "_v020_ar_agent_reaction",
    // Builder #3, lot H: the live computer card (browser, terminal) and the take-over view.
    "_v020_live_browser", "_v020_live_terminal", "_v020_live_take",
    "_v020_ar_live_browser", "_v020_ar_live_terminal", "_v020_ar_live_take",
    // Lot I1: keys found in the Ubuntu, in the Coffre.
    "_v020_keys_found", "_v020_ar_keys_found",
    // Lot I2: « Suggérés » first in Connecteurs.
    "_v020_connectors_suggested", "_v020_ar_connectors_suggested",
    // Lot J1: « Prochaine fois demain à 08:00 » under a routine.
    "_v020_routine_next", "_v020_ar_routine_next",
    // Builder #4, lot K: « Connecter un serveur » (the checklist mid-way) and « Créer pour moi » (the price first).
    "_v020_server", "_v020_server_price", "_v020_ar_server", "_v020_ar_server_price",
    // Lot L + E2: the purchase card (to pay, paid) and the test card in the Coffre.
    "_v020_pay", "_v020_test_card", "_v020_ar_pay", "_v020_ar_test_card", "_v020_agent_budget", "_v020_ar_agent_budget",
    // Lot M1: « Personnaliser » (200 dp mascot on its colour, ten colours, the name, « Enregistrer »).
    "_v020_customise", "_v020_ar_customise",
    // Lot N: pinned agents at the top (once), unread dot, two lines of last words.
    "_v020_agents_pinned", "_v020_ar_agents_pinned",
    // Lot O: the relay between agents and « Jules a retenu : … ».
    "_v020_teamwork", "_v020_ar_teamwork",
    // Lot P: a table with « Copier le tableau », the file cards by type.
    "_v020_chat_polish", "_v020_ar_chat_polish",
    // Lot Q: multiple choice, steps (1/3), a pre-filled form.
    "_v020_questions", "_v020_ar_questions",
    // Lot V: several connectors on one card, « Reconnecter », a missing right.
    "_v020_connect", "_v020_ar_connect",
    // Lot S: one proposal with what the agent saw.
    "_v020_idea", "_v020_ar_idea",
    // Lot U: the sign-in card (saved login, a code from the mail) and the Coffre's four parts.
    // Lot R: the call screen and the pill.
    "_v020_call", "_v020_ar_call", "_v020_call_settings", "_v020_ar_call_settings",
    // Lot X: routines (Tester maintenant · Pause / Reprendre, the mail trigger) and an agent's own wake-up line.
    "_v020_routines", "_v020_ar_routines",
    // Lot AA: « Règles » (ask / refuse, per computer) and the agent's proposed rule.
    "_v020_rules", "_v020_ar_rules", "_v020_rule_card", "_v020_ar_rule_card",
    // Lot AB: the phone almost full (5 biggest files) and the computer's actions / « ne répond pas ».
    "_v020_disk", "_v020_ar_disk", "_v020_computer", "_v020_ar_computer",
    // Lot T: the agent page's « Objectifs » (Suivi / Objectifs, dated states, « Voir 8 de plus »).
    "_v020_goals", "_v020_ar_goals",
    // Lot Y: the agent proposes a new look (before → after, Non / Oui).
    "_v020_look_card", "_v020_ar_look_card",
    // Lot AD: the Mémoire tab's extras (import, tidy, shared facts, Bibliothèque with « Épinglés »).
    "_v020_memory", "_v020_ar_memory",
    // Lot AE: « Dépenses du mois » (a bar per agent, the month's ceiling, report, erase).
    "_v020_spending", "_v020_ar_spending",
    // Gauntlet R2: Réglages › À propos › « Compte » (report a problem, erase everything).
    "_v020_account", "_v020_ar_account",
    // 0.2.0 ST5 (Stitch): Réglages scrolled to « Apparence », the thumbnails crisp above the search.
    "_v020_st5_settings", "_v020_ar_st5_settings",
    // Lot W (test mode): products side by side, an order followed, the subscriptions.
    "_v020_shop", "_v020_ar_shop",
    "_v020_login", "_v020_ar_login", "_v020_vault_logins", "_v020_ar_vault_logins", "_v020_vault_addresses", "_v020_ar_vault_addresses",
)

/** A fake web page as the browser's frame (a wireframe drawn in code: bar, title, rows, a green button). */
internal fun fakePageFrame(): java.io.File {
    val w = 1080; val h = 1500
    val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
    val cv = android.graphics.Canvas(bmp)
    val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    cv.drawColor(android.graphics.Color.WHITE)
    p.color = 0xFF0B3D91.toInt(); cv.drawRect(0f, 0f, w.toFloat(), 150f, p)
    p.color = android.graphics.Color.WHITE; p.textSize = 54f; cv.drawText("Trains · Paris → Lyon", 48f, 98f, p)
    p.color = 0xFF111111.toInt(); p.textSize = 60f; cv.drawText("Mardi 4 novembre", 48f, 270f, p)
    for (i in 0 until 4) {
        val top = 330f + i * 220f
        p.color = 0xFFF1F3F6.toInt(); cv.drawRoundRect(40f, top, w - 40f, top + 190f, 28f, 28f, p)
        p.color = 0xFF222222.toInt(); p.textSize = 48f; cv.drawText(listOf("07:04 → 09:01", "08:04 → 10:00", "09:04 → 11:02", "10:04 → 12:00")[i], 80f, top + 85f, p)
        p.color = 0xFF555555.toInt(); p.textSize = 38f; cv.drawText(listOf("29 €", "35 €", "42 €", "29 €")[i], 80f, top + 150f, p)
        p.color = 0xFF0E9F6E.toInt(); cv.drawRoundRect(w - 330f, top + 55f, w - 80f, top + 135f, 40f, 40f, p)
        // 0.2.5: a real label on each button (the sheet must not look broken).
        p.color = android.graphics.Color.WHITE; p.textSize = 40f; p.textAlign = android.graphics.Paint.Align.CENTER
        cv.drawText("Choisir", w - 205f, top + 109f, p); p.textAlign = android.graphics.Paint.Align.LEFT
    }
    val out = java.io.File.createTempFile("live-frame", ".jpg")
    out.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, it) }
    return out
}

internal fun ScreenshotBase.v020Golden(name: String) {
    if (System.getenv("OUTLAW_SPATIAL") != null) return
    if (V020_GOLDEN_SHOTS.any { s -> GOLDEN_PREFIXES.any { p -> name == p + s } }) compose.onRoot().captureRoboImage("src/test/screenshots/$name.png")
}

abstract class V020Shots(private val variant: String, private val dark: Boolean, private val tag: String = "") : ScreenshotBase() {
    private fun n(s: String) = "${variant}_v020_$tag$s"
    private fun golden(name: String, content: @Composable () -> Unit) { shot(name, dark, checkContrast = false, content = content); v020Golden(name) }

    private val now = 1_793_000_000_000L
    private val jules = PersonalAgent(id = "a1", name = "Jules", role = "Ton bras droit", createdAt = now - 86_400_000L, mascot = AgentMascot.JULES.name, tasks = listOf(AgentTask("p1", "a1-c", "t", now - 130_000L)))
    private val nvidia = SecretRequest("NVIDIA", "", "générer des images", SecretRequest.Kind.API_KEY, "user", "nvidia", host = "integrate.api.nvidia.com")

    @Composable
    private fun AgentChat(messages: List<ChatMessage> = listOf(
            ChatMessage(fromUser = true, text = "Écris-moi la commande pour compresser mes photos"),
            ChatMessage(fromUser = false, text = "Voilà, ça réduit chaque photo du dossier sans toucher aux originaux :\n\n```bash\nmkdir -p petites\nfor f in *.jpg; do convert \"${'$'}f\" -resize 50% \"petites/${'$'}f\"; done\n```"),
            ChatMessage(fromUser = true, text = "Parfait, merci"),
        ),
    ) {
        val list = rememberChatEndListState(messages.size)
        CompositionLocalProvider(LocalChatAgent provides jules) { com.jarves.mh.ui.agentChatShot {
            Column(Modifier.fillMaxSize()) {
                val c = OutlawTheme.colors
                AgentChatHeader(
                    jules, false, ChatPolish.Verb.CHECKS, onBack = {}, backLabel = androidx.compose.ui.res.stringResource(com.jarves.mh.R.string.action_back), onName = {},
                    modifier = com.jarves.mh.ui.motion.ChatEdgeToEdge.headerFade(c.background),
                    actions = AgentHeaderActions(onComputer = {}, onOpenPage = {}),
                )
                Box(Modifier.weight(1f)) {
                    ChatTab(
                        state = ChatTabState(
                            messages = messages, isRunning = false,
                            agentKind = com.jarves.mh.model.AgentKind.ANTIGRAVITY, projectName = "photos",
                            chatId = "v020c", harness = HarnessState(chatId = "v020c"),
                        ),
                        actions = ChatTabActions(retry = {}, editLast = {}, openModelSheet = {}),
                        listState = list,
                    )
                }
            }
        }}
    }

    @Test fun agentChat() = golden(n("agent_chat")) { AgentChat() }

    @Test fun agentReaction() = golden(n("agent_reaction")) {
        AgentChat(
            listOf(
                ChatMessage(fromUser = true, text = "Tu peux trier mes mails de la semaine ?"),
                ChatMessage(fromUser = false, text = "C’est fait : 12 mails rangés, 3 à lire en priorité.\n```outlaw-react\n\uD83D\uDC4D\n```"),
                ChatMessage(fromUser = true, text = "Génial, merci"),
                ChatMessage(fromUser = false, text = "Avec plaisir.\n```outlaw-react\n\u2764\uFE0F\n```"),
            ),
        )
    }

    @Test fun connectorCard() = golden(n("connector_card")) {
        CompositionLocalProvider(LocalChatAgent provides jules) {
            Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                com.jarves.mh.ui.connect.ConnectorKeyCard(nvidia, associated = false, onAssociate = {})
                com.jarves.mh.ui.connect.ConnectorKeyCard(nvidia, associated = true, onAssociate = {})
            }
        }
    }

    @Test fun connectorSheet() = golden(n("connector_sheet")) {
        Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background).padding(top = 24.dp)) {
            com.jarves.mh.ui.connect.ConnectorKeySheetContent(nvidia, onAdd = { true }, onCancel = {})
        }
    }

    @Composable
    private fun Page(tab: AgentPageTab) {
        val tasks = listOf(
            AgentTaskRowUi(jules, "p1", "a1-c", "Trier mes mails de la semaine", true, "", startedAt = now - 130_000L),
            AgentTaskRowUi(jules, "p1", "a1-d", "Répondre à Paul", false, "hier"),
        )
        CompositionLocalProvider(LocalChatNow provides { Instant.ofEpochMilli(now) }) {
            AgentDetailScreen(
                AgentDetailUi(jules, "", tasks, running = true, connectors = listOf(AgentConnectorUi("gmail", "Gmail"), AgentConnectorUi("calendar", "Google Agenda"))),
                AgentDetailActions(onStop = {}), initialTab = tab,
            )
        }
    }

    @Test fun agentActivity() = golden(n("agent_activity")) { Page(AgentPageTab.ACTIVITY) }

    @Test fun agentPermissions() = golden(n("agent_permissions")) { Page(AgentPageTab.PERMISSIONS) }

    @Test fun hatch() = golden(n("hatch")) {
        com.jarves.mh.ui.myagents.HatchScreen(
            setOf("Jules"), emptyList(), onCancel = {}, onManual = {}, onCreate = {},
            initialAnswers = listOf("Trier mes mails chaque matin et me dire ce qui est urgent", "répondre à ma place ; supprimer un mail", "Ma boîte mail"),
        )
    }

    @Test fun hatchProposal() = golden(n("hatch_proposal")) {
        val action = com.jarves.mh.outlaw.agents.AgentActions.parseBlock("""{"kind":"agent","title":"Factures","name":"Facto","body":"Range les factures du mois dans le bon dossier","never":["payer","envoyer un mail"]}""")!!
        CompositionLocalProvider(LocalChatAgent provides jules) {
            Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background).padding(16.dp)) { com.jarves.mh.ui.myagents.HatchActionCard(action, "golden#0") }
        }
    }

    @Test fun agentNever() = golden(n("agent_never")) {
        AgentDetailScreen(
            AgentDetailUi(jules.copy(never = listOf("Répondre à ma place", "Supprimer un mail", "Payer quoi que ce soit")), "", emptyList(), running = false, connectors = listOf(AgentConnectorUi("gmail", "Gmail"))),
            AgentDetailActions(onStop = {}), initialTab = AgentPageTab.PERMISSIONS,
        )
    }

    @Test fun approvalChanges() = golden(n("approval_changes")) {
        val edit = com.jarves.mh.model.ToolRequest(
            sessionId = "s", toolName = "Edit", explanation = "Changer le titre", affectedPaths = listOf("site/index.html"),
            commandPreview = "- <h1>Boulangerie</h1>\n+ <h1>Boulangerie Dupont</h1>", risk = com.jarves.mh.model.RiskLevel.REVIEW,
        )
        CompositionLocalProvider(LocalChatAgent provides jules) {
            Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background).padding(16.dp)) { ApprovalCard(edit, onApproval = {}, onMyself = {}) }
        }
    }

    @Composable
    private fun LiveChat(items: List<com.jarves.mh.model.ActivityItem>) {
        val messages = listOf(ChatMessage(fromUser = true, text = "Trouve-moi un train pour Lyon mardi matin, le moins cher"))
        val list = rememberChatEndListState(messages.size)
        CompositionLocalProvider(LocalChatAgent provides jules) { com.jarves.mh.ui.agentChatShot {
            Column(Modifier.fillMaxSize()) {
                val c = OutlawTheme.colors
                AgentChatHeader(
                    jules, true, ChatPolish.Verb.CHECKS, onBack = {}, backLabel = androidx.compose.ui.res.stringResource(com.jarves.mh.R.string.action_back), onName = {},
                    modifier = com.jarves.mh.ui.motion.ChatEdgeToEdge.headerFade(c.background),
                    actions = AgentHeaderActions(onComputer = {}, onOpenPage = {}),
                )
                Box(Modifier.weight(1f)) {
                    CompositionLocalProvider(com.jarves.mh.ui.chat.LocalOpenLiveComputer provides { _ -> }) {
                        ChatTab(
                            state = ChatTabState(
                                messages = messages, isRunning = true, liveProcess = items, taskStartedAtMillis = null,
                                agentKind = com.jarves.mh.model.AgentKind.ANTIGRAVITY, projectName = "train",
                                chatId = "v020l", harness = HarnessState(chatId = "v020l"),
                            ),
                            actions = ChatTabActions(retry = {}, editLast = {}, openModelSheet = {}, stop = {}),
                            listState = list,
                        )
                    }
                }
            }
        }}
    }

    @Test fun liveBrowser() {
        com.jarves.mh.outlaw.devtools.LiveComputer.browser(com.jarves.mh.outlaw.devtools.LiveComputer.Action.READ, "https://www.sncf-connect.com/billets?x=1", fakePageFrame(), now = 1L)
        try {
            golden(n("live_browser")) { LiveChat(listOf(com.jarves.mh.model.ActivityItem(title = "browser", detail = "page", isComplete = false, kind = com.jarves.mh.model.ActivityKind.TOOL, tool = "browser", startedAtMillis = now - 3_000L))) }
        } finally { com.jarves.mh.outlaw.devtools.LiveComputer.clear() }
    }

    @Test fun liveTerminal() = golden(n("live_terminal")) {
        LiveChat(listOf(com.jarves.mh.model.ActivityItem(
            title = "Bash", detail = "python3 prix.py --de Paris --a Lyon", isComplete = false, isCommand = true, kind = com.jarves.mh.model.ActivityKind.TOOL, tool = "Bash",
            output = "Recherche des trains…\n07:04 → 09:01  29 €\n08:04 → 10:00  35 €\n10:04 → 12:00  29 €", startedAtMillis = now - 3_000L,
        )))
    }

    @Test fun keysFound() = golden(n("keys_found")) {
        val found = listOf(
            com.jarves.mh.outlaw.connect.KeyScan.Found("openai", "api.openai.com", "OpenAI", "x9Qe", "~/.env"),
            com.jarves.mh.outlaw.connect.KeyScan.Found("github", "api.github.com", "GitHub", "7mKd", "~/.config/gh/hosts.yml"),
        )
        com.jarves.mh.ui.settings.VaultScreen(
            entries = emptyList(), lastFour = { null }, onRemove = {}, onBack = {}, onAdd = {}, onOpen = {},
            keyScan = { com.jarves.mh.ui.settings.KeyScanSection(com.jarves.mh.ui.settings.KeyScanUi.Done(found, stored = setOf(1)), onSearch = {}, onStore = {}) },
        )
    }

    @Test fun connectorsSuggested() = golden(n("connectors_suggested")) {
        com.jarves.mh.ui.connect.ConnectorsScreen(
            ui = com.jarves.mh.ui.connect.ConnectorsUi(suggested = listOf(com.jarves.mh.outlaw.connect.ConnectorId.NOTION, com.jarves.mh.outlaw.connect.ConnectorId.SLACK)),
            onOpen = {}, onBack = {},
        )
    }

    @Test fun routineNext() = golden(n("routine_next")) {
        val zone = java.time.ZoneId.systemDefault()
        val at = java.time.ZonedDateTime.now(zone).plusDays(1).withHour(8).withMinute(0).toInstant().toEpochMilli()
        Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background).padding(vertical = 16.dp)) {
            com.jarves.mh.ui.myagents.AgentRoutinesSection(
                listOf(com.jarves.mh.ui.myagents.AgentRoutineUi("r1", "Revue de presse", com.jarves.mh.outlaw.run.ScheduleRepeat.DAILY, 8, 0, true, runs = listOf(true, true), nextAt = at)),
                com.jarves.mh.ui.myagents.AgentRoutineActions(onAdd = { _, _, _, _, _, _ -> null }),
            ) {}
        }
    }

    private fun serverController(create: com.jarves.mh.outlaw.remote.CreateServerFlow? = null) = com.jarves.mh.ui.myagents.RemoteServerController(
        publicKey = { "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIExampleKeyExampleKeyX9Qe outlaw" },
        setupFor = { a -> com.jarves.mh.outlaw.remote.RemoteSetup(object : com.jarves.mh.outlaw.remote.SshRunner {
            override suspend fun hostKey(target: com.jarves.mh.outlaw.remote.RemoteTarget) = null
            override suspend fun run(target: com.jarves.mh.outlaw.remote.RemoteTarget, pinned: String, command: String) = com.jarves.mh.outlaw.remote.SshResult(0)
        }, com.jarves.mh.outlaw.remote.MemoryHostKeyPins(), a) },
        create = create,
    )

    @Test fun server() {
        val ctl = serverController()
        kotlinx.coroutines.runBlocking { ctl.loadLine() }
        ctl.show(com.jarves.mh.ui.myagents.RemoteServerController.Ui(
            line = ctl.ui.value.line, target = com.jarves.mh.outlaw.remote.RemoteTarget("ubuntu", "203.0.113.7"), running = true, asking = RemoteStep.TOOLS,
            steps = listOf(
                com.jarves.mh.outlaw.remote.StepState(RemoteStep.CONNECT, StepStatus.DONE), com.jarves.mh.outlaw.remote.StepState(RemoteStep.SECURE, StepStatus.DONE),
                com.jarves.mh.outlaw.remote.StepState(RemoteStep.TOOLS), com.jarves.mh.outlaw.remote.StepState(RemoteStep.SPEED), com.jarves.mh.outlaw.remote.StepState(RemoteStep.SWAP),
            ),
        ))
        golden(n("server")) { com.jarves.mh.ui.myagents.ConnectServerScreen(ctl, onBack = {}, initialAddress = "ubuntu@203.0.113.7") }
    }

    @Test fun serverPrice() {
        val api = object : com.jarves.mh.outlaw.remote.CloudServerApi {
            override suspend fun offer(token: String) = com.jarves.mh.outlaw.remote.ServerOffer("cx22", 2, 4, 40, 451, "EUR", "nbg1")
            override suspend fun create(token: String, offer: com.jarves.mh.outlaw.remote.ServerOffer, publicKey: String): com.jarves.mh.outlaw.remote.CreatedServer? = null
        }
        val flow = com.jarves.mh.outlaw.remote.CreateServerFlow(api)
        kotlinx.coroutines.runBlocking { flow.price("token") }
        val ctl = serverController(flow)
        kotlinx.coroutines.runBlocking { ctl.loadLine() }
        golden(n("server_price")) { com.jarves.mh.ui.myagents.ConnectServerScreen(ctl, onBack = {}) }
    }

    private fun testPayments(): com.jarves.mh.outlaw.vault.TestPayments {
        val dir = kotlin.io.path.createTempDirectory("pay").toFile()
        return com.jarves.mh.outlaw.vault.TestPayments(com.jarves.mh.outlaw.vault.InMemorySecretVault(), java.io.File(dir, "p.json")).apply { addCard("4242424242424242") }
    }

    @Test fun pay() {
        val p = testPayments()
        val a = com.jarves.mh.outlaw.agents.AgentActions.parseBlock("""{"kind":"pay","title":"Deux places pour Dune, samedi 20:30","amount":"37.90","currency":"EUR","merchant":"cinema-lumiere.fr"}""")!!
        val req = com.jarves.mh.ui.myagents.payRequestOf(a, "a1")!!
        val card = p.card()
        golden(n("pay")) {
            CompositionLocalProvider(LocalChatAgent provides jules, com.jarves.mh.ui.myagents.LocalTestPayments provides p) {
                Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    com.jarves.mh.ui.myagents.PurchaseCard("Jules", req, card, state = 0, blocked = null, onPay = {}, onRefuse = {})
                    com.jarves.mh.ui.myagents.PurchaseCard("Jules", req, card, state = 1, blocked = null, onPay = {}, onRefuse = {})
                }
            }
        }
    }

    @Test fun agentBudget() {
        val p = testPayments().apply { setBudget("a1", 10_000L); pay(com.jarves.mh.outlaw.vault.PayRequest("a1", "Deux places pour Dune", "cinema-lumiere.fr", 3_790L)) }
        golden(n("agent_budget")) {
            CompositionLocalProvider(com.jarves.mh.ui.myagents.LocalTestPayments provides p) { Page(AgentPageTab.PERMISSIONS) }
        }
    }

    @Test fun customise() = golden(n("customise")) {
        com.jarves.mh.ui.myagents.AvatarEditorScreen(
            com.jarves.mh.ui.myagents.AgentLook(mascot = AgentMascot.JULES), onBack = {}, onDone = {}, name = "Jules", onName = {},
        )
    }

    @Test fun agentsPinned() = golden(n("agents_pinned")) {
        fun a(id: String, name: String, m: AgentMascot, pinned: Boolean = false) = PersonalAgent(id = id, name = name, role = "", mascot = m.name, pinned = pinned)
        val t = PINNED_NOW // 0.2.3: a fixed clock, so the golden never depends on the hour it is recorded in
        val rows = listOf(
            com.jarves.mh.ui.myagents.AgentRowUi(a("1", "Jules", AgentMascot.JULES, pinned = true), "Relire le site", false, null, at = t - 60_000L),
            com.jarves.mh.ui.myagents.AgentRowUi(a("2", "Astra", AgentMascot.ASTRA, pinned = true), "Tests", true, null, at = t - 120_000L),
            com.jarves.mh.ui.myagents.AgentRowUi(a("3", "Mariner", AgentMascot.MARINER), null, false, null, preview = "J’ai comparé les trois offres d’électricité : la moins chère te ferait gagner 14 € par mois, sans engagement.", at = t - 300_000L, unread = true),
            com.jarves.mh.ui.myagents.AgentRowUi(a("4", "Opal", AgentMascot.OPAL), null, false, null, preview = "Voici les trois idées de logo.", at = t - 7_200_000L),
            com.jarves.mh.ui.myagents.AgentRowUi(a("5", "Stitch", AgentMascot.STITCH), null, false, null, preview = "L’écran d’accueil est prêt, tu veux le voir ?", waiting = true, at = t - 9_000_000L),
        )
        androidx.compose.runtime.CompositionLocalProvider(com.jarves.mh.ui.myagents.LocalAgentClock provides { t }) {
            com.jarves.mh.ui.myagents.AgentsListTab(com.jarves.mh.ui.myagents.MyAgentsUi(rows = rows), com.jarves.mh.ui.myagents.MyAgentsActions(onSetPinned = { _, _ -> })) {}
        }
    }

    @Test fun teamwork() = golden(n("teamwork")) {
        val todd = PersonalAgent(id = "t", name = "Todd", role = "", mascot = AgentMascot.ASTRA.name)
        val opal = PersonalAgent(id = "o", name = "Opal", role = "", mascot = AgentMascot.OPAL.name)
        CompositionLocalProvider(LocalChatAgent provides jules, com.jarves.mh.ui.myagents.LocalForgetMemory provides { _: String -> }) {
            Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                com.jarves.mh.ui.myagents.RelayPill("Jules", com.jarves.mh.ui.myagents.DelegateeUi("Todd", todd, com.jarves.mh.ui.myagents.DelegateeState.SENT)) {}
                com.jarves.mh.ui.myagents.RelayPill("Jules", com.jarves.mh.ui.myagents.DelegateeUi("Opal", opal, com.jarves.mh.ui.myagents.DelegateeState.REPLIED)) {}
                com.jarves.mh.ui.myagents.AgentMemoryNote("Guest préfère le train à l’avion pour Lyon.")
            }
        }
    }

    @Test fun chatPolish() = golden(n("chat_polish")) {
        Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            com.jarves.mh.ui.MarkdownText("Voici les trois offres :\n\n| Offre | Prix | Engagement |\n|---|---:|---|\n| Verte | 41 € | aucun |\n| Fixe | 44 € | 1 an |\n| Heures creuses | 39 € | aucun |\n\nLe rapport est dans /workspace/site/pdf/offres-electricite.pdf.")
        }
    }

    @Test fun questions() = golden(n("questions")) {
        CompositionLocalProvider(LocalChatAgent provides jules) {
            Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background).verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                com.jarves.mh.ui.myagents.AgentQuestionsCard(com.jarves.mh.outlaw.agents.AgentQuestions(listOf(
                    com.jarves.mh.outlaw.agents.AgentQuestion("Quels jours es-tu libre ?", listOf("Lundi", "Mardi", "Jeudi"), multi = true),
                    com.jarves.mh.outlaw.agents.AgentQuestion("Plutôt matin ou soir ?", listOf("Matin", "Soir")),
                )))
                com.jarves.mh.ui.myagents.AgentFormCard(com.jarves.mh.outlaw.agents.AgentForm("Adresse de livraison", listOf("Nom" to "Guest", "Rue" to "12 rue des Lilas", "Ville" to "Lyon")))
            }
        }
    }

    @Test fun connect() = golden(n("connect")) {
        val B = com.jarves.mh.outlaw.connect.AgentConnectBrief
        CompositionLocalProvider(com.jarves.mh.ui.connect.LocalOpenConnectors provides { _ -> }) {
        Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background).verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            com.jarves.mh.ui.connect.ConnectorsNeededCard(B.parseBlocks("""{"connectors":["mail","google_calendar"],"why":"Pour préparer ta semaine, j’ai besoin de tes mails et de ton agenda."}"""))
            com.jarves.mh.ui.connect.ConnectorAssociateCard(com.jarves.mh.outlaw.connect.ConnectorId.NOTION, "Je n’arrive plus à lire tes pages.", access = com.jarves.mh.outlaw.connect.AgentConnectBrief.Access.EXPIRED)
            com.jarves.mh.ui.connect.ConnectorAssociateCard(com.jarves.mh.outlaw.connect.ConnectorId.GITHUB, "", access = com.jarves.mh.outlaw.connect.AgentConnectBrief.Access.MISSING_RIGHT)
        }
        }
    }

    @Test fun idea() = golden(n("idea")) {
        CompositionLocalProvider(LocalChatAgent provides jules) {
            Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background).padding(16.dp)) {
                com.jarves.mh.ui.myagents.AgentIdeaCard(com.jarves.mh.outlaw.agents.AgentIdea("Je peux répondre à Marc pour jeudi", "J’ai vu son mail de 9 h : il demande si jeudi 14 h te va.", "Répondre"))
            }
        }
    }

    @Test fun login() = golden(n("login")) {
        val store = com.jarves.mh.outlaw.vault.SiteLoginStore(com.jarves.mh.outlaw.vault.InMemorySecretVault()).also { it.save("github.com", "guest@exemple.fr", "x".toCharArray()) }
        CompositionLocalProvider(LocalChatAgent provides jules, com.jarves.mh.ui.myagents.LocalSiteLogins provides { store }, com.jarves.mh.ui.myagents.LocalOtpLookup provides { _ -> "482913" }) {
            Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background).padding(16.dp)) {
                com.jarves.mh.ui.myagents.AgentLoginCard(com.jarves.mh.outlaw.agents.AgentLogin("github.com", "Pour lire tes dépôts privés, il faut te connecter à GitHub."))
            }
        }
    }

    @Test fun vaultLogins() = golden(n("vault_logins")) {
        com.jarves.mh.ui.settings.VaultScreen(
            entries = emptyList(), lastFour = { null }, onRemove = {}, onBack = {}, initialTab = com.jarves.mh.ui.settings.VaultTab.LOGINS,
            logins = { com.jarves.mh.ui.settings.VaultLoginsSection(listOf(com.jarves.mh.outlaw.vault.SiteLogin("github.com", "guest@exemple.fr"), com.jarves.mh.outlaw.vault.SiteLogin("notion.so", "guest")), {}, {}, imported = 42) },
            addresses = {},
        )
    }

    @Test fun vaultAddresses() = golden(n("vault_addresses")) {
        com.jarves.mh.ui.settings.VaultScreen(
            entries = emptyList(), lastFour = { null }, onRemove = {}, onBack = {}, initialTab = com.jarves.mh.ui.settings.VaultTab.ADDRESSES,
            logins = {},
            addresses = { com.jarves.mh.ui.settings.VaultAddressesSection(listOf(com.jarves.mh.outlaw.vault.SavedAddress("Maison", "12 rue des Lilas", "69003", "Lyon")), {}, {}) },
        )
    }

    @Test fun call() = golden(n("call")) {
        CompositionLocalProvider(com.jarves.mh.ui.motion.LocalReducedMotion provides true) {
            com.jarves.mh.ui.voice.VoiceCallScreen(jules, com.jarves.mh.ui.voice.CallUi(listening = true, speaking = false, level = 0.5f, elapsedMs = 187_000, heard = "Réserve-moi une table jeudi soir"), onHangUp = {}, onType = {}, onSettings = {})
        }
    }

    @Test fun routines() = golden(n("routines")) {
        val wakes = object : com.jarves.mh.ui.myagents.AgentWakes {
            override fun ensure(wake: com.jarves.mh.outlaw.agents.AgentWake): Long? = java.time.ZonedDateTime.of(2029, 1, 1, 14, 30, 0, 0, java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            override fun cancel(wake: com.jarves.mh.outlaw.agents.AgentWake) {}
            override fun cancelled(wake: com.jarves.mh.outlaw.agents.AgentWake) = false
        }
        Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background)) {
            com.jarves.mh.ui.myagents.AgentRoutinesSection(
                listOf(
                    com.jarves.mh.ui.myagents.AgentRoutineUi("a", "Trier les factures", com.jarves.mh.outlaw.run.ScheduleRepeat.DAILY, 8, 0, enabled = true, runs = listOf(true, true, false), mailMatch = "facture"),
                    com.jarves.mh.ui.myagents.AgentRoutineUi("b", "Résumé du lundi", com.jarves.mh.outlaw.run.ScheduleRepeat.WEEKLY, 9, 0, enabled = false),
                ),
                com.jarves.mh.ui.myagents.AgentRoutineActions(onAdd = { _, _, _, _, _, _ -> null }), onNew = {},
            )
            CompositionLocalProvider(com.jarves.mh.ui.myagents.LocalAgentWakes provides wakes, com.jarves.mh.ui.myagents.LocalChatAgent provides jules) {
                com.jarves.mh.ui.myagents.AgentWakeLine(com.jarves.mh.outlaw.agents.AgentWake(120, "Voir si Marc a répondu"))
            }
        }
    }

    @Test fun rules() = golden(n("rules")) {
        val s = com.jarves.mh.outlaw.tool.HumanRules.State(
            rules = listOf(
                com.jarves.mh.outlaw.tool.HumanRules.Rule(com.jarves.mh.outlaw.tool.HumanRules.Action.WEB, com.jarves.mh.outlaw.tool.HumanRules.Decision.ASK),
                com.jarves.mh.outlaw.tool.HumanRules.Rule(com.jarves.mh.outlaw.tool.HumanRules.Action.DELETE_FILES, com.jarves.mh.outlaw.tool.HumanRules.Decision.REFUSE),
            ),
            computers = mapOf(com.jarves.mh.outlaw.tool.HumanRules.Computer.CLOUD to com.jarves.mh.outlaw.tool.HumanRules.ComputerMode.NEVER),
        )
        Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background)) {
            com.jarves.mh.ui.settings.HumanRulesSections(s, onSet = { _, _ -> }, onRemove = {}, onComputer = { _, _ -> })
        }
    }

    @Test fun ruleCard() = golden(n("rule_card")) {
        CompositionLocalProvider(LocalChatAgent provides jules) {
            Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background).padding(12.dp)) {
                com.jarves.mh.ui.myagents.AgentRuleCard(com.jarves.mh.outlaw.agents.AgentRule(com.jarves.mh.outlaw.tool.HumanRules.Action.MAIL_WRITE, com.jarves.mh.outlaw.tool.HumanRules.Decision.REFUSE, "Tu m’as dit de ne jamais écrire à ta banque."))
            }
        }
    }

    @Test fun disk() = golden(n("disk")) {
        Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background).padding(12.dp)) {
            com.jarves.mh.ui.settings.DiskFullCard(
                820L shl 20,
                listOf("video-demo.mp4" to 1_400_000_000L, "node_modules.zip" to 610_000_000L, "photos-vacances.tar" to 420_000_000L, "build-cache.bin" to 210_000_000L, "dump.sql" to 95_000_000L)
                    .map { (n, b) -> com.jarves.mh.ui.settings.DiskWatch.BigFile("/p/$n", n, b) },
                onDelete = {}, onLater = {},
            )
        }
    }

    @Test fun shop() = golden(n("shop")) {
        val ar = n("shop").contains("_ar_")
        val products = com.jarves.mh.outlaw.agents.AgentCards.parse(com.jarves.mh.outlaw.agents.Shop.PRODUCTS, if (ar)
            """{"items":[{"title":"سماعة لاسلكية","price":"79.99","store":"فناك","rating":4.6,"badges":["توصيل غدًا","-20 %"]},{"title":"سماعات أذن","price":"29","store":"دارتي","rating":4.2}]}"""
        else """{"items":[{"title":"Casque sans fil","price":"79.99","store":"Fnac","rating":4.6,"badges":["Livraison demain","-20 %"]},{"title":"Écouteurs","price":"29","store":"Darty","rating":4.2}]}""") as com.jarves.mh.outlaw.agents.ProductList
        val order = com.jarves.mh.outlaw.agents.AgentCards.parse(com.jarves.mh.outlaw.agents.Shop.ORDER, if (ar)
            """{"title":"سماعة لاسلكية","carrier":"كوليسيمو","stage":"shipped","eta":"الخميس"}"""
        else """{"title":"Casque sans fil","carrier":"Colissimo","stage":"shipped","eta":"jeudi"}""") as com.jarves.mh.outlaw.agents.OrderTrack
        val subs = com.jarves.mh.outlaw.agents.AgentCards.parse(com.jarves.mh.outlaw.agents.Shop.SUBSCRIPTIONS,
            """{"items":[{"name":"Netflix","price":"13.49","renews":"12/11"},{"name":"Spotify","price":"10.99","renews":"03/12"}]}""") as com.jarves.mh.outlaw.agents.SubscriptionList
        CompositionLocalProvider(LocalChatAgent provides jules) {
            Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background).padding(12.dp), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)) {
                com.jarves.mh.ui.myagents.ProductCarousel(products)
                com.jarves.mh.ui.myagents.OrderTrackCard(order)
                com.jarves.mh.ui.myagents.SubscriptionsCard(subs)
            }
        }
    }

    @Test fun spending() = golden(n("spending")) {
        val ar = n("spending").contains("_ar_")
        com.jarves.mh.ui.settings.SpendingPage(
            listOf(com.jarves.mh.ui.settings.SpendLine(if (ar) "جول" else "Jules", 3_790), com.jarves.mh.ui.settings.SpendLine(if (ar) "تود" else "Todd", 1_250), com.jarves.mh.ui.settings.SpendLine(if (ar) "أوبال" else "Opal", 420)),
            15_000, onCap = {}, onBack = {},
        )
    }

    @Test fun account() = golden(n("account")) { com.jarves.mh.ui.settings.AccountPage(onBack = {}, onReport = {}, onErase = {}, backLabel = androidx.compose.ui.res.stringResource(com.jarves.mh.R.string.d6_st_about)) }

    @Test fun memory() = golden(n("memory")) {
        val ar = n("memory").contains("_ar_")
        val lib = listOf(
            com.jarves.mh.outlaw.agents.LibraryItem(if (ar) "دليل الإقامة" else "Guide du séjour à Lisbonne", "https://www.visitlisboa.com/guide", com.jarves.mh.outlaw.agents.LibraryItem.Kind.PAGE, true, now),
            com.jarves.mh.outlaw.agents.LibraryItem(if (ar) "تقرير أكتوبر" else "Rapport d’octobre", "rapports/octobre.pdf", com.jarves.mh.outlaw.agents.LibraryItem.Kind.FILE, false, now - 1),
            com.jarves.mh.outlaw.agents.LibraryItem(if (ar) "سعر التذكرة" else "Billet Paris–Lyon", "https://www.sncf-connect.com/billet", com.jarves.mh.outlaw.agents.LibraryItem.Kind.LINK, false, now - 2),
        )
        Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background).verticalScroll(androidx.compose.foundation.rememberScrollState())) {
            com.jarves.mh.ui.myagents.AgentMemoryExtras(
                "a", "", {}, lib, onPin = { _, _ -> }, onOpenItem = {}, tidy = now to 3,
                facts = com.jarves.mh.outlaw.agents.SharedFacts.Facts(if (ar) "عائشة" else "Awa", "Europe/Paris", if (ar) "العربية" else "français"),
            )
        }
    }

    @Test fun lookCard() = golden(n("look_card")) {
        val ar = n("look_card").contains("_ar_")
        val a = PersonalAgent("j1", if (ar) "جول" else "Jules", "r", mascot = AgentMascot.JULES.name, createdAt = now)
        Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background).padding(12.dp)) {
            CompositionLocalProvider(LocalChatAgent provides a) {
                com.jarves.mh.ui.myagents.AgentLookCard(com.jarves.mh.outlaw.agents.AgentLookChange(if (ar) "جايد" else "Jade", "ASTRA", "VIOLET", if (ar) "اسم أهدأ لمهام البريد." else "Un nom plus doux pour trier tes mails."))
            }
        }
    }

    @Test fun goals() = golden(n("goals")) {
        val ar = n("goals").contains("_ar_")
        val follow = listOf(
            com.jarves.mh.outlaw.agents.AgentGoal(if (ar) "سعر تذكرة القطار" else "Prix du billet Paris–Lyon", if (ar) "انخفض إلى 39 €" else "Descendu à 39 €", true, false, now - 3_600_000L),
            com.jarves.mh.outlaw.agents.AgentGoal(if (ar) "طرد أمازون" else "Colis Amazon", if (ar) "قيد التوصيل" else "En cours de livraison", true, false, now - 90_000_000L),
        )
        val own = (1..13).map { i ->
            com.jarves.mh.outlaw.agents.AgentGoal(
                if (ar) "الهدف $i" else listOf("Répondre au propriétaire", "Préparer le voyage à Lisbonne", "Trier les factures d’octobre", "Relancer le devis plombier", "Réserver le resto de samedi")[(i - 1) % 5] + if (i > 5) " $i" else "",
                if (ar) "مسودة جاهزة للمراجعة" else "Brouillon prêt à valider", false, i == 3, now - i * 600_000L,
            )
        }
        Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background).verticalScroll(androidx.compose.foundation.rememberScrollState())) {
            com.jarves.mh.ui.myagents.AgentPageTabs(com.jarves.mh.ui.myagents.AgentPageTab.GOALS, goals = true) {}
            com.jarves.mh.ui.myagents.AgentGoalsSection(follow + com.jarves.mh.outlaw.agents.AgentGoalStore.sorted(own), onDone = { _, _ -> }, onAdvance = {}, now = now)
        }
    }

    @Test fun computer() = golden(n("computer")) {
        Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background)) {
            com.jarves.mh.ui.settings.ComputerUnreachableCard(onRetry = {}, modifier = Modifier.padding(16.dp))
            com.jarves.mh.ui.settings.ComputerActionsSection(
                com.jarves.mh.ui.settings.ComputerActions(agentsThatStop = { emptyList() }, onRepair = { true }, onReset = {}, reachable = { false }),
                canUpdate = true, onUpdate = {},
            )
        }
    }

    @Test fun callSettings() = golden(n("call_settings")) {
        Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background)) {
            com.jarves.mh.ui.voice.CallSettingsSection(com.jarves.mh.ui.voice.CallSettings(speed = 1.25f), listOf("fr-fr-x-vlf-local", "fr-fr-x-frd-local")) {}
            com.jarves.mh.ui.voice.CallPill(com.jarves.mh.ui.voice.CallRecord(0, 185_000, "m", emptyList()), "Jules")
        }
    }

    @Test fun testCard() {
        val p = testPayments()
        golden(n("test_card")) {
            com.jarves.mh.ui.settings.VaultScreen(
                entries = emptyList(), lastFour = { null }, onRemove = {}, onBack = {}, onAdd = {}, onOpen = {},
                testCard = { com.jarves.mh.ui.settings.TestCardSection(p) },
            )
        }
    }

    @Test fun liveTake() {
        com.jarves.mh.outlaw.devtools.LiveComputer.browser(com.jarves.mh.outlaw.devtools.LiveComputer.Action.READ, "https://www.sncf-connect.com/", fakePageFrame(), now = 1L)
        try {
            golden(n("live_take")) { com.jarves.mh.ui.chat.LiveBrowserScreen("Jules", onBack = {}) }
        } finally { com.jarves.mh.outlaw.devtools.LiveComputer.clear(); com.jarves.mh.outlaw.devtools.TakeOver.reset() }
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V020ShotsFrLight : V020Shots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class V020ShotsFrDark : V020Shots("fr_dark", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class V020ShotsArDark : V020Shots("fr_dark", true, "ar_")

/** 0.2.3: Thursday 5 November 2026, 14:00 UTC — the fixed « now » of the agents_pinned golden. */
private const val PINNED_NOW = 1_793_887_200_000L
