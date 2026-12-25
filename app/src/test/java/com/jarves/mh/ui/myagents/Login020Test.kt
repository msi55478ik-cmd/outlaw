package com.jarves.mh.ui.myagents

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.agents.AgentCards
import com.jarves.mh.outlaw.agents.AgentLogin
import com.jarves.mh.outlaw.devtools.BrowserTool
import com.jarves.mh.outlaw.vault.AddressBook
import com.jarves.mh.outlaw.vault.InMemorySecretVault
import com.jarves.mh.outlaw.vault.LoginBridge
import com.jarves.mh.outlaw.vault.OtpFinder
import com.jarves.mh.outlaw.vault.PasswordCsv
import com.jarves.mh.outlaw.vault.SavedAddress
import com.jarves.mh.outlaw.vault.SiteLoginStore
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** OUTLAW 0.2.0 lot U: sign in without the agent ever seeing the password, saved logins (a yes each time), addresses, CSV import, codes. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class Login020Test {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()
    private val secret = "S3cr3t\"pw'</script>"

    @Test fun thePasswordNeverReachesTheAgent() {
        val login = AgentCards.parse("outlaw-login", """{"site":"https://www.GitHub.com/login","why":"Pour lire tes dépôts privés"}""") as AgentLogin
        assertEquals("github.com", login.site)
        assertFalse(LoginWords.signedIn(login.site).contains(secret))
        // The page's controls never carry a password field's value; the filler quotes the value (no injection).
        assertTrue(BrowserTool.STATE_JS.contains("e.type==='password'?'':e.value"))
        val js = LoginBridge.fillScript("github.com", "guest@ex.fr", secret.toCharArray())
        assertTrue(js.contains(org.json.JSONObject.quote(secret)))
        assertFalse(js.contains("'" + secret + "'"))
        assertTrue(BrowserTool.LOGIN_HINT.contains("outlaw-login") && BrowserTool.LOGIN_HINT.contains("Never ask"))
        // The sheet keeps the password in plain remember (never saved state).
        val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
        val src = File(main, "java/com/jarves/mh/ui/myagents/Login020.kt").readText()
        assertTrue(src.contains("var password by remember { mutableStateOf(\"\") }"))
        assertFalse(src.contains("var password by rememberSaveable"))
    }

    @Test fun theSheetHandsTheValuesOnOnlyOnSeConnecter() {
        var submitted = 0
        compose.setContent {
            ScreenshotFrame(false) {
                var u by remember { mutableStateOf("") }
                var p by remember { mutableStateOf("") }
                LoginSheetContent("github.com", u, { u = it }, p, { p = it }) { submitted++ }
            }
        }
        compose.onNodeWithTag(LOGIN_USER_TAG).performTextInput("guest@ex.fr")
        compose.onNodeWithTag(LOGIN_PASSWORD_TAG).performTextInput(secret)
        assertEquals(0, submitted)
        compose.onNodeWithTag(LOGIN_SUBMIT_TAG).performClick()
        assertEquals(1, submitted)
    }

    @Test fun aSavedLoginIsUsedOnlyAfterATapEachTime() {
        val vault = InMemorySecretVault()
        val store = SiteLoginStore(vault)
        store.save("github.com", "guest", secret.toCharArray())
        val fills = mutableListOf<Pair<String, String>>()
        val sent = mutableListOf<String>()
        compose.setContent {
            ScreenshotFrame(false) {
                CompositionLocalProvider(
                    LocalSiteLogins provides { store },
                    LocalLoginFill provides { _, u, p -> fills += u to String(p); true },
                    LocalAgentCardHandler provides AgentCardHandler(onAnswer = { sent += it; true }),
                ) { AgentLoginCard(AgentLogin("github.com", "")) }
            }
        }
        compose.waitForIdle()
        assertTrue(fills.isEmpty())
        compose.onNodeWithTag(LOGIN_SAVED_TAG).performClick()
        compose.waitForIdle()
        assertEquals(listOf("guest" to secret), fills)
        assertEquals(listOf(LoginWords.signedIn("github.com")), sent)
        assertTrue(sent.none { it.contains(secret) || it.contains("guest") })
    }

    @Test fun aCodeFromTheMailIsShownNeverTyped() {
        assertEquals("482913", OtpFinder.find("Votre code de vérification GitHub : 482913"))
        assertNull(OtpFinder.find("Rendez-vous le 12 mars 2026 à 14 h"))
        assertNull(OtpFinder.find("Code postal 2026"))
        assertTrue(OtpFinder.isFor("github.com", "noreply@github.com", "Your code"))
        var fills = 0
        compose.setContent {
            ScreenshotFrame(false) {
                CompositionLocalProvider(LocalOtpLookup provides { _ -> "482913" }, LocalLoginFill provides { _, _, _ -> fills++; true }) {
                    AgentLoginCard(AgentLogin("github.com", ""))
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag(LOGIN_OTP_TAG).assertExists()
        assertEquals(0, fills)
    }

    @Test fun addressesKeepInTheVaultAndPostalCodesProposeTheCity() {
        assertEquals("Lyon", AddressBook.cityOf("69003"))
        assertEquals("Paris", AddressBook.cityOf("75011"))
        assertNull(AddressBook.cityOf("1234"))
        val book = AddressBook(InMemorySecretVault())
        book.save(SavedAddress("Maison", "12 rue des Lilas", "69003", "Lyon"))
        assertEquals(listOf(SavedAddress("Maison", "12 rue des Lilas", "69003", "Lyon")), book.all())
        assertEquals(listOf("12 rue des Lilas"), AddressBook.streetsLike("lilas", book.all()))
    }

    @Test fun csvIsReadOnceStoredAndTheFileDeleted() {
        val chrome = "name,url,username,password\nGitHub,https://github.com/login,guest,pw1\nVide,https://x.fr,,\n"
        val bitwarden = "folder,favorite,type,name,notes,fields,reprompt,login_uri,login_username,login_password,login_totp\n,,login,Notion,,,,https://www.notion.so,g@ex.fr,\"p,w\"\"2\",\n"
        val onePassword = "Title,Url,Username,Password\nSlack,https://slack.com,guest,pw3\n"
        assertEquals(listOf(PasswordCsv.Row("github.com", "guest", "pw1")), PasswordCsv.parse(chrome))
        assertEquals(listOf(PasswordCsv.Row("notion.so", "g@ex.fr", "p,w\"2")), PasswordCsv.parse(bitwarden))
        assertEquals("slack.com", PasswordCsv.parse(onePassword).single().site)
        val f = File.createTempFile("passwords", ".csv").apply { writeText(chrome) }
        val store = SiteLoginStore(InMemorySecretVault())
        val n = PasswordCsv.import(f.inputStream(), store) { f.delete() }
        assertEquals(1, n)
        assertFalse(f.exists())
        assertEquals("guest", store.find("github.com")!!.user)
    }

    // Gauntlet R1 (code MUST 1): a saved password is filled only on its own site's https page.
    @Test fun aSavedPasswordGoesOnlyToItsOwnSite() {
        assertTrue(LoginBridge.siteMatches("https://github.com/login", "github.com"))
        assertTrue(LoginBridge.siteMatches("https://gist.github.com/x", "https://www.GitHub.com"))
        assertFalse(LoginBridge.siteMatches("https://evil.com/github.com", "github.com"))
        assertFalse(LoginBridge.siteMatches("https://github.com.evil.com/login", "github.com"))
        assertFalse(LoginBridge.siteMatches("https://notgithub.com/", "github.com"))
        assertFalse(LoginBridge.siteMatches("http://github.com/login", "github.com"))
        assertFalse(LoginBridge.siteMatches("http://127.0.0.1:8080/", "github.com"))
        assertFalse(LoginBridge.siteMatches(null, "github.com"))
        val js = LoginBridge.fillScript("github.com", "u", "p".toCharArray())
        assertTrue("the page checks its own host before filling", js.indexOf("wrong-site") in 0 until js.indexOf("input[type=password]"))
        val dev = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }.resolve("java/com/jarves/mh/outlaw/devtools/DevTools.kt").readText()
        assertTrue(dev.contains("LoginBridge.siteMatches(b.currentUrl(), site)"))
    }

    // Gauntlet R1 (code MUST 3): a file that is not a password export (or a huge one) is never deleted.
    @Test fun aFileThatIsNotAPasswordExportIsLeftAlone() {
        val store = SiteLoginStore(InMemorySecretVault())
        val notes = File.createTempFile("notes", ".txt").apply { writeText("Courses : pain, lait\nRappeler Awa demain\n") }
        assertEquals(0, PasswordCsv.import(notes.inputStream(), store) { notes.delete() })
        assertTrue(notes.exists())
        val big = File.createTempFile("big", ".csv").apply { writeText("name,url,username,password\n" + "x".repeat(PasswordCsv.MAX_BYTES)) }
        assertEquals(0, PasswordCsv.import(big.inputStream(), store) { big.delete() })
        assertTrue(big.exists())
        notes.delete(); big.delete()
    }

    // Gauntlet R1 (design S6): a saved sign-in is removed in two taps, never one.
    @Test fun aSavedSignInNeedsTwoTapsToGo() {
        val removed = mutableListOf<String>()
        compose.setContent { ScreenshotFrame(false) { com.jarves.mh.ui.settings.VaultLoginsSection(listOf(com.jarves.mh.outlaw.vault.SiteLogin("github.com", "guest")), onRemove = { removed += it }, onImport = {}) } }
        compose.onNodeWithTag(com.jarves.mh.ui.settings.VAULT_REMOVE_TAG + "github.com").performClick()
        assertTrue(removed.isEmpty())
        compose.onNodeWithText("Retirer pour de bon").assertExists()
        compose.onNodeWithTag(com.jarves.mh.ui.settings.VAULT_REMOVE_TAG + "github.com").performClick()
        assertEquals(listOf("github.com"), removed)
    }
}
