package com.jarves.mh.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.v021.turn.LocalTurnFileOpener
import com.jarves.mh.ui.v021.turn.LocalTurnSend
import com.jarves.mh.ui.v021.turn.PlanCard
import com.jarves.mh.ui.v021.turn.PlanParse
import com.jarves.mh.ui.v021.turn.PlanReviews
import com.jarves.mh.ui.v021.turn.PlanScreen
import com.jarves.mh.ui.v021.turn.ReportCard
import com.jarves.mh.ui.v021.turn.SubAgentCard
import com.jarves.mh.ui.v021.turn.SubAgentState
import com.jarves.mh.ui.v021.turn.SubAgentThreadScreen
import com.jarves.mh.ui.v021.turn.SubAgentUi
import com.jarves.mh.ui.v021.turn.SubStep
import com.jarves.mh.ui.v021.turn.SubStepKind
import com.jarves.mh.ui.v021.turn.TaskBoard
import com.jarves.mh.ui.v021.turn.TasksBlock
import com.jarves.mh.ui.v021.turn.TurnFenceParse
import com.jarves.mh.ui.v021.turn.TurnWork
import com.jarves.mh.ui.v021.turn.WorkedLine
import com.jarves.mh.ui.v021.turn.WroteToLine
import org.junit.Test
import org.robolectric.annotation.Config

/** 0.2.1 lane T goldens (fr light + fr dark prefixes, and the Arabic RTL variants under the fr_dark prefix). */
internal val V021T_GOLDEN_SHOTS = setOf(
    "_v021t_worked", "_v021t_tasks", "_v021t_plan", "_v021t_plan_screen", "_v021t_subagents", "_v021t_subagent_thread",
    "_v021t_ar_worked", "_v021t_ar_tasks", "_v021t_ar_plan", "_v021t_ar_plan_screen", "_v021t_ar_subagents", "_v021t_ar_subagent_thread",
)

internal fun ScreenshotBase.v021tGolden(name: String) {
    if (V021T_GOLDEN_SHOTS.any { s -> GOLDEN_PREFIXES.any { p -> name == p + s } }) compose.onRoot().captureRoboImage("src/test/screenshots/$name.png")
}

abstract class V021TShots(private val variant: String, private val dark: Boolean, private val tag: String = "") : ScreenshotBase() {
    private fun n(s: String) = "${variant}_v021t_$tag$s"
    private fun golden(name: String, content: @Composable () -> Unit) { shot(name, dark, settleSpinner = true, content = content); v021tGolden(name) }
    private val ar get() = tag == "ar_"

    @Composable
    private fun Page(content: @Composable () -> Unit) {
        Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
    }

    /** Stand-in for the chat's own step cards (the chat passes its WorkCards; here a plain row per step). */
    @Composable
    private fun StepRow(icon: androidx.compose.ui.graphics.vector.ImageVector, verb: String, target: String) {
        val c = OutlawTheme.colors
        Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = c.textSecondary, modifier = Modifier.size(16.dp))
            Text(verb, style = MaterialTheme.typography.bodyMedium, color = c.textPrimary, modifier = Modifier.padding(horizontal = 8.dp))
            Text(target, style = MaterialTheme.typography.bodySmall.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Ltr), color = c.textSecondary)
        }
    }

    private fun tool(name: String, command: Boolean = false) = ActivityItem(title = "", detail = name, kind = ActivityKind.TOOL, tool = name, isCommand = command)

    @Test fun worked() {
        val msgs = listOf(
            ChatMessage(fromUser = true, text = "x"),
            ChatMessage(fromUser = false, text = "", workItems = listOf(tool("view_file"), tool("grep_search"), tool("view_file")), workedMillis = 9_000),
            ChatMessage(fromUser = false, text = "", workItems = listOf(tool("run_command", true), tool("run_command", true), tool("replace_file_content")), workedMillis = 17_000),
            ChatMessage(fromUser = false, text = "y", workedMillis = 26_000),
        )
        val g = TurnWork.group(msgs).single()
        golden(n("worked")) {
            Page {
                MarkdownText(if (ar) "أصلحت الاختبار: صار التاريخ يُقرأ بتوقيت UTC." else "C’est corrigé : la date est maintenant lue en UTC, le test passe.", color = OutlawTheme.colors.textPrimary)
                WorkedLine(g, key = "closed") {}
                MarkdownText(if (ar) "سأشغّل الأوامر بعد موافقتك." else "Je lance la migration dès que tu acceptes.", color = OutlawTheme.colors.textPrimary)
                WorkedLine(g, key = "open", awaitingApproval = true) {
                    StepRow(OutlawIcons.FileText, if (ar) "قراءة" else "Lecture", "DateUtils.kt")
                    StepRow(OutlawIcons.Terminal, if (ar) "أمر" else "Commande", "./gradlew test")
                    StepRow(OutlawIcons.Pencil, if (ar) "تعديل" else "Modification", "DateUtils.kt")
                }
            }
        }
    }

    @Test fun tasks() {
        TaskBoard.reset()
        val items = if (ar) "[\"قراءة الكود\",\"كتابة الاختبار\",\"الإصلاح\",\"التحقق على الهاتف\"]" else "[\"Lire le code de la date\",\"Écrire le test qui échoue\",\"Corriger DateUtils\",\"Vérifier sur le téléphone\"]"
        val list = TurnFenceParse.tasks("{\"id\":\"t1\",\"items\":$items,\"done\":[0]}")!!
        val update = TurnFenceParse.tasks("{\"id\":\"t1\",\"done\":[0,1,2]}")!!
        val report = TurnFenceParse.report(
            if (ar) "{\"summary\":\"صار الاختبار ينجح.\",\"changes\":[\"يُقرأ التاريخ بتوقيت UTC\"],\"files\":[\"app/src/main/DateUtils.kt\"],\"media\":[\"/sdcard/Outlaw/capture-reglages.png\"]}"
            else "{\"summary\":\"Le test passe maintenant ; rien d’autre n’a bougé.\",\"changes\":[\"La date est lue en UTC\",\"Un test couvre minuit\"],\"files\":[\"app/src/main/DateUtils.kt\",\"app/src/test/DateUtilsTest.kt\"],\"media\":[\"/sdcard/Outlaw/capture-reglages.png\"]}",
        )!!
        golden(n("tasks")) {
            CompositionLocalProvider(LocalTurnFileOpener provides {}) {
                Page { TasksBlock(list); TasksBlock(update); ReportCard(report) }
            }
        }
        TaskBoard.reset()
    }

    private val planMd get() = if (ar) "# إضافة الوضع الداكن\n\nنقرأ إعداد الهاتف ونطبقه على كل الشاشات.\n\n- إنشاء `Theme.kt`\n- ربط شاشة الإعدادات\n- اختبار لكل لغة" else
        "# Ajouter le mode sombre\n\nOn lit le réglage du téléphone et on l’applique à tous les écrans.\n\n## Étapes\n\n- Créer `Theme.kt` avec les deux palettes\n- Brancher l’écran Réglages\n- Un test par langue\n\n```kotlin\nval dark = isSystemInDarkTheme()\n```"

    @Test fun plan() {
        PlanReviews.reset()
        val doc = PlanParse.parse(planMd)!!
        PlanReviews.comments("shot2")[1] = "x"; PlanReviews.comments("shot2")[2] = "y"
        PlanReviews.answered("shot3", continued = true)
        golden(n("plan")) {
            Page {
                PlanCard(doc, "shot1", onOpen = {})
                PlanCard(doc, "shot2", onOpen = {})
                PlanCard(doc, "shot3", onOpen = {})
            }
        }
        PlanReviews.reset()
    }

    @Test fun planScreen() {
        PlanReviews.reset()
        val doc = PlanParse.parse(planMd)!!
        PlanReviews.comments("s")[if (ar) 3 else 4] = if (ar) "ليس الآن، لاحقًا." else "Garde aussi le choix manuel dans Réglages."
        golden(n("plan_screen")) {
            CompositionLocalProvider(LocalTurnSend provides {}) { PlanScreen(doc, "s", onClose = {}) }
        }
        PlanReviews.reset()
    }

    private fun subs() = listOf(
        SubAgentUi("a", "research", if (ar) "يبحث عن مكان قراءة التاريخ" else "Cherche où la date est lue dans le code"),
        SubAgentUi("b", "code-auditor", if (ar) "يراجع الأمان" else "Relit la sécurité des changements", state = SubAgentState.WAITING),
        SubAgentUi("c", "browser", if (ar) "فتح صفحة الإعدادات" else "A ouvert la page Réglages et pris une capture", state = SubAgentState.DONE),
    )

    @Test fun subagents() = golden(n("subagents")) {
        Page {
            subs().forEach { SubAgentCard(it, onOpen = {}, onStop = {}) }
            WroteToLine(subs().first())
        }
    }

    @Test fun subagentThread() = golden(n("subagent_thread")) {
        val sub = subs().first().copy(
            steps = listOf(
                SubStep(1, SubStepKind.SEARCH, "LocalDate.now", done = true),
                SubStep(2, SubStepKind.READ, "app/src/main/DateUtils.kt", done = true),
                SubStep(3, SubStepKind.COMMAND, "./gradlew test --tests DateUtilsTest", done = false),
            ),
            text = if (ar) "وجدت قراءة التاريخ في `DateUtils.kt`." else "La date est lue dans `DateUtils.kt`, ligne 42, sans fuseau.",
            sent = listOf(if (ar) "ابحث في الاختبارات أيضًا" else "Regarde aussi dans les tests"),
        )
        SubAgentThreadScreen(sub, onSend = {}, onStop = {}, onClose = {})
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V021TShotsFrLight : V021TShots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class V021TShotsFrDark : V021TShots("fr_dark", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class V021TShotsArDark : V021TShots("fr_dark", true, "ar_")
