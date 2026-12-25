package com.jarves.mh.ui

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.data.ApiKeyVault
import com.jarves.mh.model.ProviderKind
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * F8 critic MUST-1: signing in to Claude again (an old or expired token on file) must make the new token the one
 * Claude Code uses. Before the fix the vault stored it as an extra inactive entry while the row said « Connecté ».
 * The real view model and its real vault; a software Keystore stands in ([SoftwareAndroidKeyStore]).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class F8ClaudeReSignInTest {
    private val app get() = ApplicationProvider.getApplicationContext<android.app.Application>()
    @Before fun keystore() = SoftwareAndroidKeyStore.install()
    @After fun restore() { SoftwareAndroidKeyStore.uninstall() }

    private val old = "sk-ant-oat01-" + "old".repeat(20)
    private val fresh = "sk-ant-oat01-" + "new".repeat(20)

    private fun active(): String? = ApiKeyVault(app).credentials(ProviderKind.CLAUDE.name).firstOrNull { it.isActive }?.secret

    @Test fun aSecondSignInMakesTheNewTokenTheActiveOne() {
        val vm = MainViewModel(app)
        vm.addApiKey(ProviderKind.CLAUDE, "Claude", old)
        assertEquals("control: the first token is active", old, active())
        vm.saveClaudeSignIn(fresh)
        assertEquals(fresh, active())
    }

    @Test fun aFirstSignInIsActiveToo() {
        val vm = MainViewModel(app)
        vm.saveClaudeSignIn(fresh)
        assertEquals(fresh, active())
    }
}
