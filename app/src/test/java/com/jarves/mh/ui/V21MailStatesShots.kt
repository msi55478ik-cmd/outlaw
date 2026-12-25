package com.jarves.mh.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.agents.AgentAction
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.ui.connect.LocalMailCardHost
import com.jarves.mh.ui.connect.MailCardHost
import com.jarves.mh.ui.connect.MailCardMemory
import com.jarves.mh.ui.connect.MailSendResult
import com.jarves.mh.ui.myagents.AgentActionCard
import com.jarves.mh.ui.myagents.LocalChatAgent
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * v21 (beta2 design R2 S4): the e-mail card's states in Arabic (RTL, an address and an error inside RTL text) and at
 * 150 % text, with the contrast check ON (the states use tokens): sending, failed (plain sentence + « Détails »),
 * « Statut inconnu » after a cut send, sent.
 */
abstract class V21MailStatesShots(private val tag: String, private val dark: Boolean) : ScreenshotBase() {
    @Test fun actionCardMailStates() = shot("v2b2_${tag}_action_card_mail_states", dark) {
        val host = object : MailCardHost {
            override suspend fun memory(action: AgentAction) = when (action.title) {
                "Réponse à Awa" -> MailCardMemory.SENDING
                "Facture 7" -> MailCardMemory.UNKNOWN
                else -> MailCardMemory.NONE
            }
            override suspend fun send(action: AgentAction): MailSendResult = kotlinx.coroutines.awaitCancellation()
            override suspend fun decline(action: AgentAction) = Unit
        }
        val mail = AgentAction("email", "Réponse à Awa", "Bonjour Awa, ta commande part demain matin.", "awa@exemple.ci", null, null, draft = "n1")
        CompositionLocalProvider(
            LocalChatAgent provides PersonalAgent(id = "w", name = "Whisk", role = "Assistant", mascot = AgentMascot.WHISK.name),
            LocalMailCardHost provides host,
        ) {
            Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                AgentActionCard(mail, initial = 3)
                AgentActionCard(mail.copy(title = "Relance Koffi"), initial = 4, initialError = stringResource(R.string.cb2_mail_fail_network))
                AgentActionCard(mail.copy(title = "Facture 7", body = "Voici la facture."), initial = 0)
                AgentActionCard(mail.copy(title = "Devis 42", body = "Voici le devis."), initial = 1)
            }
        }
    }
}

@Config(sdk = [35], qualifiers = "ar-w360dp-h806dp-xhdpi")
class V21MailStatesShotsArLight : V21MailStatesShots("ar_light", false)

@Config(sdk = [35], qualifiers = "ar-w360dp-h806dp-night-xhdpi")
class V21MailStatesShotsArDark : V21MailStatesShots("ar_dark", true)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi", fontScale = 1.5f)
class V21MailStatesShotsFrLargeFont : V21MailStatesShots("fr_light_font150", false)
