package com.jarves.mh.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.jarves.mh.hooks.ActionKind
import com.jarves.mh.tools.ApprovalKind
import com.jarves.mh.ui.approval.ApprovalCardV022
import com.jarves.mh.ui.approval.ApprovalSentence
import com.jarves.mh.ui.theme.OutlawTheme
import org.junit.Test
import org.robolectric.annotation.Config

/** OUTLAW 0.2.2 builder B goldens (fr light + fr dark prefixes; the Arabic RTL variants under the fr_dark prefix). */
internal val V022B_GOLDEN_SHOTS = listOf("approval_cards", "approval_details", "smart_options", "smart_widgets", "smart_form")
    .flatMap { listOf("_v022b_$it", "_v022b_ar_$it") }.toSet()

internal fun ScreenshotBase.v022bGolden(name: String) {
    if (V022B_GOLDEN_SHOTS.any { s -> GOLDEN_PREFIXES.any { p -> name == p + s } }) compose.onRoot().captureRoboImage("src/test/screenshots/$name.png")
}

abstract class V022BShots(private val variant: String, private val dark: Boolean, private val tag: String = "") : ScreenshotBase() {
    protected fun n(s: String) = "${variant}_v022b_$tag$s"
    protected val ar get() = tag == "ar_"
    protected fun golden(name: String, content: @Composable () -> Unit) { shot(name, dark, checkContrast = true, content = content); v022bGolden(name) }

    @Composable private fun Page(content: @Composable () -> Unit) {
        Column(
            Modifier.fillMaxSize().background(OutlawTheme.colors.background).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) { content() }
    }

    /** Guest's cases: a delete outside the project, an e-mail (Sensible), an install (« Toujours »), a host, then answered. */
    @Test fun approvalCards() = golden(n("approval_cards")) {
        Page {
            // B2: an in-project edit in « Mode strict » — the three choices (« Toujours autoriser » visible).
            ApprovalCardV022(ApprovalSentence.of("write_to_file", ApprovalKind.FILE_EDIT, "/workspace/app/src/App.kt", ActionKind.EDIT_IN_PROJECT, true), {}, {}, onAlways = {})
            ApprovalCardV022(ApprovalSentence.of("run_command", ApprovalKind.COMMAND, "rm /root/notes.txt /root/a.log /root/b.log", ActionKind.DELETE_OUTSIDE, true), {}, {}, onAlways = {})
            ApprovalCardV022(ApprovalSentence.of("mcp__gmail__send_email", ApprovalKind.OTHER, if (ar) "to: sara@example.com" else "to: lea@example.com", ActionKind.SEND, true), {}, {}, onAlways = {})
            ApprovalCardV022(ApprovalSentence.of("run_command", ApprovalKind.COMMAND, "npm install lodash", ActionKind.INSTALL_IN_PROOT, true), {}, {}, onAlways = {})
            ApprovalCardV022(ApprovalSentence.of("run_command", ApprovalKind.COMMAND, "curl -H 'Authorization: Bearer …' https://api.github.com/user", ActionKind.NETWORK, true), {}, {}, onAlways = {})
            ApprovalCardV022(ApprovalSentence.of("run_command", ApprovalKind.COMMAND, "npm install lodash", ActionKind.INSTALL_IN_PROOT, true), {}, {}, answered = true)
        }
    }

    /** « Détails › » open: the whole command, left to right, in a code block. */
    @Test fun approvalDetails() = golden(n("approval_details")) {
        Page {
            ApprovalCardV022(
                ApprovalSentence.of("run_command", ApprovalKind.COMMAND, "git push origin main", ActionKind.GIT_PUSH, false),
                {}, {}, initiallyOpen = true,
            )
            ApprovalCardV022(ApprovalSentence.of("stripe_create_payment", ApprovalKind.OTHER, "https://api.stripe.com/v1/charges", ActionKind.PAYMENT, true), {}, {}, onAlways = {})
        }
    }
}

private fun smart(json: String) = com.jarves.mh.outlaw.smartui.SmartUi.parse(json)!!

/** 0.2.2 C goldens: the option list (single + multi), the widgets (code, table, key-value, link, progress, steps, images), the form. */
abstract class V022BSmartShots(private val variant: String, private val dark: Boolean, private val tag: String = "") : ScreenshotBase() {
    private fun n(s: String) = "${variant}_v022b_$tag$s"
    private val ar get() = tag == "ar_"
    private fun golden(name: String, content: @Composable () -> Unit) { shot(name, dark, checkContrast = true, content = content); v022bGolden(name) }
    @Composable private fun P(content: @Composable () -> Unit) = Column(
        Modifier.fillMaxSize().background(OutlawTheme.colors.background).verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) { content() }

    @Test fun smartOptions() = golden(n("smart_options")) {
        P {
            com.jarves.mh.ui.smartui.SmartUiView(smart(if (ar) """{"v":1,"type":"buttons","id":"s","title":"أي إطار؟","options":[{"id":"kt","label":"Kotlin"},{"id":"rn","label":"React Native"},{"id":"fl","label":"Flutter"}]}"""
                else """{"v":1,"type":"buttons","id":"s","title":"Quelle base pour l’appli ?","options":[{"id":"kt","label":"Kotlin + Compose"},{"id":"rn","label":"React Native"},{"id":"fl","label":"Flutter"}]}"""), onAnswer = { true })
            com.jarves.mh.ui.smartui.SmartUiView(smart(if (ar) """{"v":1,"type":"buttons","id":"m","multi":true,"title":"أي لغات؟","options":[{"id":"fr","label":"الفرنسية"},{"id":"en","label":"الإنجليزية"},{"id":"ar","label":"العربية"}]}"""
                else """{"v":1,"type":"buttons","id":"m","multi":true,"title":"Quelles langues ?","options":[{"id":"fr","label":"Français"},{"id":"en","label":"Anglais"},{"id":"ar","label":"Arabe"}]}"""), onAnswer = { true })
            com.jarves.mh.ui.smartui.SmartUiView(smart("""{"v":1,"type":"buttons","id":"a","title":"${if (ar) "تم" else "Déjà répondu"}","options":[{"id":"o","label":"Oui"},{"id":"n","label":"Non"}]}"""), answered = { "[outlaw-ui:a] Oui" }, onAnswer = { true })
        }
    }

    @Test fun smartWidgets() = golden(n("smart_widgets")) {
        P {
            com.jarves.mh.ui.smartui.SmartUiView(smart("""{"v":1,"blocks":[
                {"type":"code","title":"${if (ar) "البناء" else "Compiler"}","lang":"bash","code":"./gradlew assembleDebug\nadb install -r app-debug.apk"},
                {"type":"table","title":"${if (ar) "الخطط" else "Forfaits"}","columns":["${if (ar) "الخطة" else "Forfait"}","${if (ar) "السعر" else "Prix"}","Go"],"rows":[["Basic","5 €","10"],["Pro","12 €","50"],["Max","25 €","200"]]},
                {"type":"card","title":"${if (ar) "الطلب" else "Commande"}","fields":[{"label":"${if (ar) "الحالة" else "Statut"}","value":"${if (ar) "تم الشحن" else "Expédiée"}"},{"label":"${if (ar) "الوصول" else "Arrivée"}","value":"${if (ar) "الخميس" else "jeudi"}"}]},
                {"type":"link","url":"https://developer.android.com/training/data-storage/shared/photopicker","title":"${if (ar) "منتقي الصور" else "Sélecteur de photos"}","site":"Android Developers","description":"${if (ar) "اختيار الصور دون أذونات" else "Choisir des photos sans permission"}"},
                {"type":"progress","title":"Tests","label":"${if (ar) "اختبارات الوحدة" else "Tests unitaires"}","value":0.6,"detail":"36 / 60"}
            ]}"""))
        }
    }

    @Test fun smartForm() = golden(n("smart_form")) {
        P {
            com.jarves.mh.ui.smartui.SmartUiView(smart("""{"v":1,"type":"form","id":"r","title":"${if (ar) "موعد" else "Rendez-vous"}","fields":[
                {"id":"d","label":"Date","kind":"date","value":"2026-11-12"},{"id":"h","label":"${if (ar) "الوقت" else "Heure"}","kind":"time","value":"14:30"},
                {"id":"m","label":"Mode","kind":"segmented","options":["${if (ar) "فيديو" else "Visio"}","${if (ar) "حضوري" else "Sur place"}"],"value":"${if (ar) "فيديو" else "Visio"}"},
                {"id":"t","label":"${if (ar) "المدة (دقيقة)" else "Durée (min)"}","kind":"slider","min":15,"max":90,"step":15,"value":45},
                {"id":"rap","label":"${if (ar) "تذكير" else "Rappel la veille"}","kind":"toggle","value":true}],"submit":"${if (ar) "تأكيد" else "Réserver"}"}"""), onAnswer = { true })
            com.jarves.mh.ui.smartui.SmartUiView(smart("""{"v":1,"type":"checklist","id":"c","title":"${if (ar) "قبل النشر" else "Avant la mise en ligne"}","items":[{"id":"a","label":"${if (ar) "الاختبارات" else "Tests verts"}","checked":true},{"id":"b","label":"${if (ar) "لقطات الشاشة" else "Captures à jour"}"}],"submit":"${if (ar) "إرسال" else "Envoyer"}"}"""), onAnswer = { true })
        }
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V022BSmartShotsFrLight : V022BSmartShots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class V022BSmartShotsFrDark : V022BSmartShots("fr_dark", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class V022BSmartShotsArDark : V022BSmartShots("fr_dark", true, "ar_")

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V022BShotsFrLight : V022BShots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class V022BShotsFrDark : V022BShots("fr_dark", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class V022BShotsArDark : V022BShots("fr_dark", true, "ar_")
