package com.jarves.mh.ui.settings

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.vault.SecretRequest
import com.jarves.mh.ui.approval.VaultCard
import com.jarves.mh.ui.approval.VaultCardActions
import com.jarves.mh.ui.theme.PocketTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** SEC12 (RV-MCPX S-2): an `oauth` card with no sign-in behind it shows honest copy, never a button that does nothing. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class Sec12VaultCardOAuthTest {
    @Suppress("DEPRECATION") // same rule as the other Robolectric tests (TopLevelNavTest)
    @get:Rule val rule = createComposeRule()

    @Test fun anOauthCardWithoutSignInHasNoDeadButton() {
        val req = SecretRequest(service = "Notion", label = "", purpose = "Lire tes pages", kind = SecretRequest.Kind.OAUTH, namespace = "user", slot = "notion")
        rule.setContent { PocketTheme { VaultCard(req, VaultCardActions(save = { _, v -> v.fill('\u0000') }, cancel = {})) } }
        rule.onNodeWithTag("vault_card_connect").assertDoesNotExist()
        rule.onNodeWithTag("vault_card_oauth_unavailable").assertExists()
        rule.onNodeWithTag("vault_card_cancel").assertExists()
    }
}
