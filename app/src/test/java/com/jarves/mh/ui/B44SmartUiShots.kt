package com.jarves.mh.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import com.jarves.mh.outlaw.smartui.SmartUi
import com.jarves.mh.ui.smartui.SMART_UI_OPTION_TAG
import com.jarves.mh.ui.smartui.SMART_UI_SEND_TAG
import com.jarves.mh.ui.smartui.SmartUiView
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.annotation.Config

/** B4.4 D « Interface intelligente »: the catalogue drawn by our components. <variant>_b44_[ar_]ui_<screen>; goldens. */
abstract class B44SmartUiShots(private val variant: String, private val dark: Boolean, private val ar: String = "") : ScreenshotBase() {
    private fun n(s: String) = "${variant}_b44_${ar}ui_$s"

    private val data = SmartUi.parse(
        """{"v":1,"blocks":[
          {"type":"chart","chart":"bar","title":"Tests réussis","labels":["Lun","Mar","Mer","Jeu","Ven"],"series":[{"name":"2025","values":[40,52,47,60,58]},{"name":"2026","values":[44,55,61,66,70]}],"unit":"tests"},
          {"type":"table","title":"Équipe","columns":["Nom","Rôle","Tâches"],"rows":[["Awa","Design",4],["Tom","Code",7],["Lina","Tests",3]]}]}""",
    )!!
    private val ask = SmartUi.parse(
        """{"v":1,"blocks":[
          {"type":"buttons","id":"stack","title":"Quelle pile ?","options":[{"id":"kt","label":"Kotlin"},{"id":"rn","label":"React Native"},{"id":"fl","label":"Flutter"}]},
          {"type":"form","id":"resa","title":"Réservation","fields":[{"id":"nom","label":"Nom","placeholder":"Ton nom"},{"id":"n","label":"Personnes","kind":"slider","min":1,"max":8,"value":2},{"id":"t","label":"Terrasse","kind":"toggle","value":true},{"id":"h","label":"Heure","kind":"choice","options":["19 h","21 h"],"value":"21 h"}],"submit":"Réserver"}]}""",
    )!!
    private val progress = SmartUi.parse(
        """{"v":1,"blocks":[
          {"type":"steps","title":"Mise en ligne","steps":[{"label":"Lire le projet","state":"done"},{"label":"Écrire les tests","state":"done"},{"label":"Construire l’APK","state":"active"},{"label":"Publier","state":"todo"}]},
          {"type":"checklist","id":"courses","title":"À vérifier","items":[{"id":"a","label":"Les icônes","checked":true},{"id":"b","label":"Le mode sombre"}],"submit":"Valider"},
          {"type":"card","title":"Build","subtitle":"Branche principale","fields":[{"label":"Durée","value":"4 min 12 s"},{"label":"Taille","value":"38 Mo"}]}]}""",
    )!!

    @Test fun data() = shot(n("data"), dark) { Column(Modifier.padding(16.dp)) { SmartUiView(data) } }

    @Test fun ask() = shot(n("ask"), dark) { Column(Modifier.padding(16.dp)) { SmartUiView(ask, onAnswer = { true }) } }

    @Test fun progress() = shot(n("progress"), dark) { Column(Modifier.padding(16.dp)) { SmartUiView(progress, onAnswer = { true }) } }

    @Test fun answered() = shot(n("answered"), dark) {
        Column(Modifier.padding(16.dp)) { SmartUiView(ask, answered = { id -> if (id == "stack") "[outlaw-ui:stack] Kotlin" else "[outlaw-ui:resa] Réservation\n- Nom\u00A0: Awa\n- Personnes\u00A0: 2\n- Terrasse\u00A0: Oui\n- Heure\u00A0: 21 h" }, onAnswer = { true }) }
    }

    @Test fun aTapIsTheChatsNextMessage_once() {
        val sent = mutableListOf<String>()
        val kept = mutableMapOf<String, String>()
        compose.setContent { ScreenshotFrame(dark) { SmartUiView(ask, answered = { kept[it] }, onAnswered = { id, t -> kept[id] = t }, onAnswer = { sent += it; true }) } }
        compose.onAllNodesWithTag(SMART_UI_OPTION_TAG)[0].performClick()
        compose.waitForIdle()
        assertEquals(listOf("[outlaw-ui:stack] Kotlin"), sent)
        assertEquals("[outlaw-ui:stack] Kotlin", kept["stack"])
        compose.onAllNodesWithTag(SMART_UI_OPTION_TAG)[1].assertIsNotEnabled()
    }

    @Test fun aFormIsSentAsOneMessage() {
        val sent = mutableListOf<String>()
        compose.setContent { ScreenshotFrame(dark) { SmartUiView(ask, onAnswer = { sent += it; true }) } }
        // 0.1.1 (filled fields): the label sits above the field; the field itself carries it for TalkBack.
        compose.onNode(androidx.compose.ui.test.hasSetTextAction() and androidx.compose.ui.test.hasContentDescription("Nom")).performTextInput("Awa")
        compose.onNodeWithText("19 h").performClick()
        compose.onNodeWithTag(SMART_UI_SEND_TAG).performClick()
        compose.waitForIdle()
        // Design review MUST 2: the answer reads in the person's language (it is their bubble too).
        val expected = if (ar.isEmpty()) "[outlaw-ui:resa] Réservation\n- Nom\u00A0: Awa\n- Personnes\u00A0: 2\n- Terrasse\u00A0: Oui\n- Heure\u00A0: 19 h"
        else "[outlaw-ui:resa] Réservation\n- Nom: Awa\n- Personnes: \u0662\n- Terrasse: \u0646\u0639\u0645\n- Heure: 19 h"
        assertEquals(listOf(expected), sent)
    }

    @Test fun aRefusedAnswerKeepsTheBlockAsking() {
        compose.setContent { ScreenshotFrame(dark) { SmartUiView(ask, onAnswer = { false }) } }
        compose.onAllNodesWithTag(SMART_UI_OPTION_TAG)[0].performClick()
        compose.waitForIdle()
        compose.onAllNodesWithTag(SMART_UI_OPTION_TAG)[1].assertExists()
        compose.onNodeWithTag(SMART_UI_SEND_TAG).assertExists()
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class B44SmartUiShotsFrLight : B44SmartUiShots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class B44SmartUiShotsFrDark : B44SmartUiShots("fr_dark", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class B44SmartUiShotsArDark : B44SmartUiShots("fr_dark", true, "ar_")
