package com.jarves.mh.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.jarves.mh.harness.AgyMode
import com.jarves.mh.harness.ContextSummary
import com.jarves.mh.harness.FileChangeKind
import com.jarves.mh.harness.FileDecision
import com.jarves.mh.harness.TurnChanges
import com.jarves.mh.harness.TurnFileChange
import com.jarves.mh.harness.TurnReviewer
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * Lane L chunk 4: "Résumer et continuer" (summary divider, suggestion card, running row) and the
 * reviewer pass ("Relire", running, OK, findings, raw answer, failed), plus the "Relecture auto"
 * switch in the model sheet. Rendered through the shared [ScreenshotBase] wrapper.
 */
abstract class ChatL4Shots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    private fun goldenShot(name: String, dark: Boolean, content: @Composable () -> Unit) {
        shot(name, dark, content = content)
        laneLGolden(name)
    }

    private val fr = prefix.startsWith("fr")
    private val ar = prefix.startsWith("ar")
    /** FD4 minor 12: ar shots get Arabic prose (Latin code and paths stay as they are). */
    private fun pick(fr: String, en: String, ar: String) = when { this.ar -> ar; this.fr -> fr; else -> en }

    private val noChangeActions = TurnChangeActions({ _, _ -> }, { _, _ -> }, { _, _ -> }, { _, _ -> emptyList() })

    private val noHarness = object : ChatHarnessActions {
        override fun compact() = Unit
        override fun cancelCompaction() = Unit
        override fun undoCompaction() = Unit
        override fun snoozeCompactHint() = Unit
        override fun review(messageId: String) = Unit
        override fun cancelReview() = Unit
        override fun fixFromReview(messageId: String) = Unit
        override fun setAutoReview(enabled: Boolean) = Unit
    }

    /** The chat scrolled to its end, like the app after a turn. */
    @Composable
    private fun Chat(messages: List<ChatMessage>, harness: HarnessState = HarnessState(chatId = "chat-1")) {
        ChatTab(
            messages = messages,
            approval = null,
            liveProcess = emptyList(),
            isRunning = false,
            onSend = {},
            onStop = {},
            onApproval = {},
            // DRFIX6 (DR-DRFIX N1): opened at the very end with a REAL first index (messages.size + 2 dropped the offset).
            listState = rememberChatEndListState(messages.size),
            taskStartedAtMillis = null,
            taskFinishedAtMillis = null,
            thinkingActive = false,
            agentKind = AgentKind.ANTIGRAVITY,
            pendingAttachments = emptyList(),
            onAttach = {},
            onRemoveAttachment = {},
            onOpenAttachment = {},
            onRunInTerminal = {},
            projectName = "outlaw-site",
            composerModel = ComposerModel(label = "Claude Sonnet 5.5", effortLabel = agyEffortLabelRes(composerEffortFor("claude-sonnet-5-5", "high"))?.let { androidx.compose.ui.res.stringResource(it) }, mode = AgyMode.AUTO),
            onRetry = {},
            onEditLast = {},
            onRunPlan = {},
            onRestoreCheckpoint = {},
            chatId = "chat-1",
            turnChangeActions = noChangeActions,
            harness = harness,
            harnessActions = noHarness,
        )
    }

    private fun ask(fr: String, en: String, ar: String) = ChatMessage(fromUser = true, text = pick(fr, en, ar), checkpointId = "cp-" + en.length)
    private fun answer(fr: String, en: String, ar: String, tools: Int = 1) = ChatMessage(
        fromUser = false,
        text = pick(fr, en, ar),
        workedMillis = 21_000,
        workItems = List(tools) { ActivityItem("Write completed", "src/app/page.tsx", kind = ActivityKind.TOOL, tool = "Write") },
    )

    private val longChat = listOf(
        ask("Crée une page d'accueil pour mon portfolio.", "Create a landing page for my portfolio.", "أنشئ صفحة رئيسية لمعرض أعمالي."),
        answer("Page créée avec un en-tête, trois projets et un pied de page.", "Page created with a header, three projects and a footer.", "أنشأتُ الصفحة مع ترويسة وثلاثة مشاريع وتذييل."),
        ask("Ajoute un formulaire de contact.", "Add a contact form.", "أضف نموذج تواصل."),
        answer("Formulaire ajouté, avec validation côté client.", "Form added, with client-side validation.", "أضفتُ النموذج مع تحقق من جهة العميل."),
        ask("Branche-le sur Formspree.", "Wire it to Formspree.", "اربطه بـ Formspree."),
        answer("C'est branché : l'action pointe vers ton endpoint Formspree.", "Done: the action points at your Formspree endpoint.", "تم: الإجراء يشير إلى نقطة Formspree الخاصة بك."),
        ask("Rends le tout responsive.", "Make it all responsive.", "اجعل كل شيء متجاوبًا."),
        answer("Grille en une colonne sous 640 px, menu replié en burger.", "One column under 640 px, the menu folds into a burger.", "عمود واحد تحت 640 px، والقائمة تُطوى في زر."),
    )

    private val summaryText = if (ar) {
        "## الهدف\nمعرض أعمال من صفحة واحدة مع نموذج تواصل.\n\n## القرارات\n- Next.js + Tailwind\n- Formspree للنموذج\n\n" +
            "## الملفات المعدّلة\n- `src/app/page.tsx` — الأقسام والشبكة المتجاوبة\n- `src/components/Contact.tsx` — النموذج + التحقق\n\n" +
            "## الحالة الحالية\nكل شيء يُبنى، والنموذج يُرسل.\n\n## المتبقي\n- إضافة الصور الحقيقية للمشاريع"
    } else if (fr) {
        "## Objectif\nPortfolio d'une page avec formulaire de contact.\n\n## Décisions\n- Next.js + Tailwind\n- Formspree pour le formulaire\n\n" +
            "## Fichiers touchés\n- `src/app/page.tsx` — sections et grille responsive\n- `src/components/Contact.tsx` — formulaire + validation\n\n" +
            "## État actuel\nTout compile, le formulaire envoie bien.\n\n## À faire\n- Ajouter les vraies images des projets"
    } else {
        "## Goal\nOne-page portfolio with a contact form.\n\n## Decisions\n- Next.js + Tailwind\n- Formspree for the form\n\n" +
            "## Files touched\n- `src/app/page.tsx` — sections and responsive grid\n- `src/components/Contact.tsx` — form + validation\n\n" +
            "## Current state\nEverything builds, the form sends.\n\n## Open TODOs\n- Add the real project images"
    }
    private val summary = ChatMessage(fromUser = false, text = summaryText, contextSummary = ContextSummary("conv-1", 4, 0L))

    private val reviewAsk = ask("Ajoute un mode sombre au site.", "Add a dark mode to the site.", "أضف وضعًا داكنًا إلى الموقع.")
    private val reviewAnswer = answer(
        "C'est fait : le thème suit le système, avec un bouton dans l'en-tête.",
        "Done: the theme follows the system, with a toggle in the header.",
        "تم: السمة تتبع النظام، مع زر تبديل في الترويسة.",
        tools = 3,
    )
    private val card = ChatMessage(
        id = "diff-1",
        fromUser = false,
        text = "",
        changes = TurnChanges(
            "cp1", "cp1b", AgyMode.AUTO,
            listOf(
                TurnFileChange("tailwind.config.ts", FileChangeKind.MODIFIED, 3, 2, "a1", "a2", decision = FileDecision.KEPT),
                TurnFileChange("src/components/ThemeToggle.tsx", FileChangeKind.ADDED, 38, 0, null, "b2", decision = FileDecision.KEPT),
                TurnFileChange("src/app/layout.tsx", FileChangeKind.MODIFIED, 6, 2, "c1", "c2", decision = FileDecision.KEPT),
            ),
        ),
    )
    private fun reviewed(answer: String) = card.copy(review = TurnReviewer.parse(answer))

    private val findings = if (ar) {
        "VERDICT: FIX\nFINDINGS:\n- [high] src/components/ThemeToggle.tsx:14 — تتم قراءة `localStorage` أثناء العرض على الخادم: يتعطل البناء. اقرأه داخل useEffect.\n" +
            "- [medium] src/app/layout.tsx:9 — تُضاف الفئة `dark` بعد أول عرض، فتومض الشاشة بالأبيض.\n" +
            "- [low] tailwind.config.ts:5 — اللون `night` غير مستخدم؛ احذفه أو استخدمه للخلفية الداكنة."
    } else if (fr) {
        "VERDICT: FIX\nFINDINGS:\n- [high] src/components/ThemeToggle.tsx:14 — `localStorage` est lu pendant le rendu serveur : plantage au build. Lis-le dans un useEffect.\n" +
            "- [medium] src/app/layout.tsx:9 — la classe `dark` est posée après le premier rendu, l'écran clignote en blanc.\n" +
            "- [low] tailwind.config.ts:5 — la couleur `night` n'est utilisée nulle part ; retire-la ou sers-t'en pour le fond sombre."
    } else {
        "VERDICT: FIX\nFINDINGS:\n- [high] src/components/ThemeToggle.tsx:14 — `localStorage` is read during server rendering: the build crashes. Read it in a useEffect.\n" +
            "- [medium] src/app/layout.tsx:9 — the `dark` class is set after the first paint, so the screen flashes white.\n" +
            "- [low] tailwind.config.ts:5 — the `night` colour is never used; remove it or use it for the dark background."
    }

    @Test fun summaryDivider() = goldenShot("${prefix}_l4_summary_divider", dark) {
        Chat(longChat + summary)
    }

    @Test fun summaryOpen() = shot("${prefix}_l4_summary_open", dark) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
            SummaryDivider("s1", summary.contextSummary!!, summaryText, onUndo = {}, initiallyOpen = true)
        }
    }

    @Test fun compacting() = shot("${prefix}_l4_compacting", dark, checkContrast = false) {
        Chat(longChat, HarnessState(chatId = "chat-1", compacting = true))
    }

    @Test fun reviewAction() = shot("${prefix}_l4_review_action", dark) {
        Chat(listOf(reviewAsk, reviewAnswer, card))
    }

    @Test fun reviewRunning() = goldenShot("${prefix}_l4_review_running", dark) {
        Chat(listOf(reviewAsk, reviewAnswer, card), HarnessState(chatId = "chat-1", reviewingMessageId = "diff-1"))
    }

    @Test fun reviewOk() = goldenShot("${prefix}_l4_review_ok", dark) {
        Chat(listOf(reviewAsk, reviewAnswer, reviewed("VERDICT: OK\nFINDINGS: none")))
    }

    @Test fun reviewFindings() = goldenShot("${prefix}_l4_review_findings", dark) {
        Chat(listOf(reviewAsk, reviewAnswer, reviewed(findings)))
    }

    @Test fun reviewRaw() = shot("${prefix}_l4_review_raw", dark) {
        Chat(
            listOf(
                reviewAsk, reviewAnswer,
                reviewed(
                    pick(
                        "Le changement me semble correct, mais je n'ai pas pu vérifier `layout.tsx` en entier : le fichier est tronqué dans le diff.",
                        "The change looks right, but I couldn't check all of `layout.tsx`: the file is cut in the diff.",
                        "يبدو التغيير صحيحًا، لكنني لم أتمكن من فحص `layout.tsx` كاملًا: الملف مقطوع في الفرق.",
                    ),
                ),
            ),
        )
    }

    @Test fun reviewFailed() = shot("${prefix}_l4_review_failed", dark) {
        Chat(
            listOf(reviewAsk, reviewAnswer, card),
            HarnessState(chatId = "chat-1", reviewError = "diff-1" to pick("Antigravity n'a pas répondu.", "Antigravity did not answer.", "لم يستجب Antigravity.")),
        )
    }

    /** The sheet's bottom (where the switch is): the sheet scrolls itself, so it is laid out whole and bottom-aligned. */
    @Test fun autoReviewSwitch() = shot("${prefix}_l4_auto_review", dark) {
        androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
            androidx.compose.material3.Surface(
                color = com.jarves.mh.ui.theme.OutlawTheme.colors.surfaceRaised,
                modifier = Modifier
                    .align(androidx.compose.ui.Alignment.BottomCenter)
                    .wrapContentHeight(align = androidx.compose.ui.Alignment.Bottom, unbounded = true)
                    .heightIn(max = 2_400.dp),
            ) {
                ModelSheetContent(
                    ModelSheetState(
                        models = listOf("claude-sonnet-5-5", "gemini-3.8-flash-high"),
                        selected = "claude-sonnet-5-5",
                        effort = "high",
                        mode = AgyMode.AUTO,
                        loading = false,
                        error = null,
                        autoReview = true,
                    ),
                    {}, {}, {}, {},
                )
            }
        }
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class ChatL4ShotsFrLight : ChatL4Shots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class ChatL4ShotsFrDark : ChatL4Shots("fr_dark", true)

@Config(sdk = [35], qualifiers = "en-w360dp-h806dp-xhdpi")
class ChatL4ShotsEnLight : ChatL4Shots("en_light", false)

@Config(sdk = [35], qualifiers = "en-w360dp-h806dp-night-xhdpi")
class ChatL4ShotsEnDark : ChatL4Shots("en_dark", true)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi", fontScale = 1.5f)
class ChatL4ShotsFrLightLargeFont : ChatL4Shots("fr_light_font150", false)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class ChatL4ShotsArDark : ChatL4Shots("ar_dark", true)
