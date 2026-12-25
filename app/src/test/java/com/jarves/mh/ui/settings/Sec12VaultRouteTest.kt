package com.jarves.mh.ui.settings

import android.os.Looper
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.vault.InMemorySecretVault
import com.jarves.mh.outlaw.vault.SecretHandle
import com.jarves.mh.outlaw.vault.SecretVault
import com.jarves.mh.outlaw.vault.VaultEntryInfo
import com.jarves.mh.outlaw.vault.VaultMask
import com.jarves.mh.ui.theme.PocketTheme
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import org.junit.Assert.assertEquals
import java.util.Collections
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** SEC12 (RV-MCPX S-8): the Coffre is FLAG_SECURE and reads its index off the main thread; beta2: the list decrypts nothing. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class Sec12VaultRouteTest {
    @Suppress("DEPRECATION") // same rule as the other Robolectric tests (TopLevelNavTest)
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private class Recording(private val inner: SecretVault) : SecretVault by inner {
        val threads: MutableList<Thread> = Collections.synchronizedList(mutableListOf())
        val listThreads: MutableList<Thread> = Collections.synchronizedList(mutableListOf())
        override fun resolve(handle: SecretHandle): CharArray? { threads += Thread.currentThread(); return inner.resolve(handle) }
        override fun list(): List<VaultEntryInfo> { listThreads += Thread.currentThread(); return inner.list() }
    }

    @After fun tearDown() = VaultMask.clearForTest()

    @Test fun theCoffreIsSecureAndDecryptsOffTheMainThread() {
        val vault = Recording(InMemorySecretVault().apply { store("user", "higgsfield", "Clé API", "sk-hf-abcdefgh1234".toCharArray(), "Higgsfield") })
        rule.setContent { PocketTheme { VaultRoute(vault, onBack = {}) } }
        rule.waitUntil(5_000) { vault.listThreads.isNotEmpty() }
        rule.waitForIdle()
        val main = Looper.getMainLooper().thread
        assertTrue("the Coffre index was read on the main thread", vault.listThreads.none { it == main })
        // 2.0.0-beta2: the list shows domains only; a key's ending is decrypted (off the main thread) only after the
        // phone's lock on its detail page, so opening the Coffre decrypts nothing at all.
        assertTrue("a key was decrypted to draw the list", vault.threads.isEmpty())
        assertTrue("FLAG_SECURE is set", rule.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
    }

    /** AUDIT B #25: a Keystore failure on « Ajouter » is said in the Keystore's words, on the sheet, which stays open. */
    @Test fun aFailedSaveSaysWhyAndKeepsTheSheet() {
        val inner = InMemorySecretVault()
        val vault = object : SecretVault by inner {
            override fun store(namespace: String, slot: String, label: String, secret: CharArray, service: String): SecretHandle =
                throw java.security.KeyStoreException("User not authenticated")
        }
        rule.setContent { PocketTheme { VaultRoute(vault, onBack = {}, io = kotlinx.coroutines.Dispatchers.Unconfined) } }
        rule.waitForIdle()
        rule.onNodeWithTag("vault_add").performClick()
        rule.onNodeWithTag("vault_sheet_domain").performTextInput("api.groq.com")
        rule.onNodeWithTag("vault_sheet_key").performTextInput("gsk-abcdefgh12345678")
        rule.onNodeWithTag("vault_sheet_save").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("vault_sheet_error", useUnmergedTree = true).assertIsDisplayed()
            .assertTextContains("Échec de l’enregistrement : User not authenticated")
        rule.onNodeWithTag("vault_sheet_save").assertIsDisplayed()
        assertEquals(emptyList<VaultEntryInfo>(), inner.list())
    }

    @Test fun theErrorNeverFallsBackToNothing() {
        assertEquals("Échec de l’enregistrement : IllegalStateException", vaultSaveError("Échec de l’enregistrement", IllegalStateException()))
    }
}
