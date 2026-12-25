package com.jarves.mh.outlaw.sec12

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.provider.SecretBackend
import com.jarves.mh.outlaw.vault.KeystoreSecretVault
import com.jarves.mh.outlaw.vault.VaultMask
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** SEC12 (RV-MCPX S-10): replacing a key whose new value fails to store keeps the old one (was: removed first, lost). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class Sec12KeystoreStoreOrderTest {
    private class Backend : SecretBackend {
        val values = LinkedHashMap<String, String>()
        var failAdd = false
        private var n = 0
        override fun add(namespace: String, label: String, secret: CharArray): String {
            if (failAdd) error("keystore unavailable")
            val id = "id-${++n}"; values[id] = String(secret); return id
        }
        override fun get(namespace: String, id: String): CharArray? = values[id]?.toCharArray()
        override fun remove(namespace: String, id: String) { values.remove(id) }
    }

    @After fun tearDown() = VaultMask.clearForTest()

    @Test fun aFailedReplaceKeepsTheOldKeyResolvable() {
        val prefs = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("sec12_vault_index", Context.MODE_PRIVATE)
        val backend = Backend()
        val vault = KeystoreSecretVault(backend, prefs)
        val h = vault.store("user", "higgsfield", "Clé", "ancienne-cle-1234".toCharArray(), "Higgsfield")
        backend.failAdd = true
        runCatching { vault.store("user", "higgsfield", "Clé", "nouvelle-cle-5678".toCharArray(), "Higgsfield") }
        assertEquals("ancienne-cle-1234", vault.resolve(h)?.let { String(it) })
        backend.failAdd = false
        vault.store("user", "higgsfield", "Clé", "nouvelle-cle-5678".toCharArray(), "Higgsfield")
        assertEquals("nouvelle-cle-5678", vault.resolve(h)?.let { String(it) })
        assertEquals("the replaced value is removed from the backend", 1, backend.values.size)
        assertNotNull(vault.list().singleOrNull())
    }
}
