package com.jarves.mh.ui.connect

import android.os.Looper
import com.jarves.mh.outlaw.connect.ConnectorEnv
import com.jarves.mh.outlaw.connect.ConnectorStore
import com.jarves.mh.outlaw.vault.InMemorySecretVault
import com.jarves.mh.outlaw.vault.SecretHandle
import com.jarves.mh.outlaw.vault.SecretVault
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/** v21: the beta2 release fixer's deferred SHOULDs S8 (silent Coffre failure) and S9 (pending lost on rotation). RED on f3c779b1. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "fr")
class KeyPasteGuardV21Test {
    @get:Rule val tmp = TemporaryFolder()
    private val key = "sk-ant-" + "api03-Zq7Lm2Np8Rt4Vx6Bc1Df3Gh5Jk9"
    private val withKey = "Voici ma clé $key, branche-la stp"

    private fun idleUntil(done: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < end && !done()) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) }
    }

    private class BrokenVault : SecretVault by InMemorySecretVault() {
        override fun store(namespace: String, slot: String, label: String, secret: CharArray, service: String): SecretHandle =
            throw java.io.IOException("keystore unavailable")
    }

    @Test fun aFailedCoffreStoreSendsNothingTellsThePersonAndGivesTheTextBack() {
        val sent = mutableListOf<String>()
        var told = false
        val guard = KeyPasteGuard { sent += it }
        guard.send(withKey)
        guard.resolve(true, ConnectorEnv(BrokenVault(), ConnectorStore(File(tmp.root, "s.json"))), onStoreFailed = { told = true }, io = Dispatchers.Unconfined)
        idleUntil { told }
        assertTrue("the person is told", told)
        assertTrue("nothing sent: $sent", sent.isEmpty())
        assertEquals("the text comes back to the composer", withKey, guard.takeReturned())
        assertNull(guard.pending)
    }

    @Test fun aSuccessfulStoreSendsTheMaskedMessageAfterTheKeyIsInTheCoffre() {
        val sent = mutableListOf<String>()
        val vault = InMemorySecretVault()
        val guard = KeyPasteGuard { msg -> sent += msg; assertTrue("stored before sending", vault.list().isNotEmpty()) }
        guard.send(withKey)
        guard.resolve(true, ConnectorEnv(vault, ConnectorStore(File(tmp.root, "s.json"))), io = Dispatchers.Unconfined)
        idleUntil { sent.isNotEmpty() }
        assertEquals(1, sent.size)
        assertFalse("raw key never sent", sent.single().contains(key))
        assertNull(guard.takeReturned())
    }

    @Test fun theAppsGuardLivesInTheViewModelSoARotationKeepsTheMessage() {
        val src = File("src/main/java/com/jarves/mh/ui/PocketDevApp.kt").readText()
        assertTrue("PocketDevApp takes the ViewModel's guard", src.contains("viewModel.keyPasteGuard"))
        assertFalse("no remember-held guard any more", src.contains("rememberKeyPasteGuard("))
        val vm = File("src/main/java/com/jarves/mh/ui/MainViewModel.kt").readText()
        assertTrue(vm.contains("val keyPasteGuard"))
    }
}
