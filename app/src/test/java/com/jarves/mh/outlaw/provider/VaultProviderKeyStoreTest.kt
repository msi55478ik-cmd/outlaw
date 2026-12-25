package com.jarves.mh.outlaw.provider

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultProviderKeyStoreTest {
    /** Stands in for ApiKeyVault (Android Keystore is not available on the JVM); keeps what was stored per namespace. */
    private class MemoryBackend : SecretBackend {
        val data = HashMap<String, MutableMap<String, String>>()
        private var n = 0
        override fun add(namespace: String, label: String, secret: CharArray): String = "k${++n}".also { data.getOrPut(namespace) { HashMap() }[it] = String(secret) }
        override fun get(namespace: String, id: String): CharArray? = data[namespace]?.get(id)?.toCharArray()
        override fun remove(namespace: String, id: String) { data[namespace]?.remove(id) }
    }

    private class MemoryMeta : KeyMetaStore {
        var json: String? = null
        override fun load(): String? = json
        override fun save(json: String) { this.json = json }
    }

    private fun store(backend: SecretBackend, meta: KeyMetaStore, checked: MutableList<String> = ArrayList(), result: KeyStatus = KeyStatus.OK) =
        VaultProviderKeyStore(backend, meta, { _, _, s -> checked += String(s); result }, clock = { 42L }, io = Dispatchers.Unconfined)

    @Test
    fun putCleansWipesAndListsOnlyAHint() = runBlocking {
        val backend = MemoryBackend()
        val meta = MemoryMeta()
        val s = store(backend, meta)
        val pasted = "Bearer AIzaFAKE-not-real\n-1234".toCharArray()
        val alias = s.put(ProviderId.GEMINI, "", pasted)
        assertTrue(pasted.all { it == '\u0000' })
        val key = s.keys.value.single()
        assertEquals("1234", key.hint)
        assertEquals("Perso", key.label)
        assertEquals(KeyStatus.UNCHECKED, key.status)
        assertEquals("AIzaFAKE-not-real-1234", backend.data[VaultProviderKeyStore.namespaceFor(ProviderId.GEMINI)]!!.values.single())
        assertEquals("agy-gemini-api-key", VaultProviderKeyStore.namespaceFor(ProviderId.GEMINI))
        assertFalse(meta.json!!.contains("AIzaFAKE"))
        assertEquals("AIzaFAKE-not-real-1234", String(s.secret(alias)!!))
    }

    @Test
    fun checkWritesStatusAndMetadataSurvivesARestart() = runBlocking {
        val backend = MemoryBackend()
        val meta = MemoryMeta()
        val checked = ArrayList<String>()
        val s = store(backend, meta, checked, KeyStatus.NO_QUOTA)
        val alias = s.put(ProviderId.DEEPSEEK, "Boulot", "sk-test-0000".toCharArray(), "https://api.deepseek.com/")
        assertEquals(KeyStatus.NO_QUOTA, s.check(alias))
        assertEquals(listOf("sk-test-0000"), checked)
        val again = store(backend, meta)
        val k = again.keys.value.single()
        assertEquals("Boulot", k.label)
        assertEquals("https://api.deepseek.com", k.baseUrl)
        assertEquals(KeyStatus.NO_QUOTA, k.status)
        assertEquals(42L, k.checkedAtMillis)
        again.rename(alias, "Perso 2")
        assertEquals("Perso 2", again.keys.value.single().label)
        again.remove(alias)
        assertTrue(again.keys.value.isEmpty())
        assertNull(again.secret(alias))
        assertTrue(backend.data["outlaw.deepseek"]!!.isEmpty())
    }

    @Test
    fun firstForPrefersCheckedKeysAndSkipsInvalidOnes() = runBlocking {
        val s = store(MemoryBackend(), MemoryMeta(), result = KeyStatus.INVALID)
        val bad = s.put(ProviderId.OPENROUTER, "a", "sk-or-bad1".toCharArray())
        s.check(bad)
        val good = s.put(ProviderId.OPENROUTER, "b", "sk-or-good".toCharArray())
        assertEquals(good, s.firstFor(ProviderId.OPENROUTER)!!.alias)
    }

    @Test
    fun aBaseUrlThatIsNotAbsoluteHttpIsRefusedBeforeAnythingIsStored() = runBlocking {
        // RV-H2 MUST 6: OPENAI_COMPATIBLE has no default URL; "" or "localhost:8080" must not reach the transport.
        val backend = MemoryBackend()
        val s = store(backend, MemoryMeta())
        listOf("", "  ", "localhost:8080", "ftp://x/v1", "https://").forEach { url ->
            val r = runCatching { s.put(ProviderId.OPENAI_COMPATIBLE, "local", "sk-local-123456".toCharArray(), url) }
            assertTrue(url, r.isFailure)
        }
        assertTrue(backend.data.values.all { it.isEmpty() })
        assertTrue(s.keys.value.isEmpty())
        val alias = s.put(ProviderId.OPENAI_COMPATIBLE, "local", "sk-local-123456".toCharArray(), "http://192.168.1.5:8080/v1/")
        assertEquals("http://192.168.1.5:8080/v1", s.keys.value.single { it.alias == alias }.baseUrl)
        assertTrue(VaultProviderKeyStore.isValidBaseUrl("https://openrouter.ai/api/v1"))
        assertFalse(VaultProviderKeyStore.isValidBaseUrl("URI is not absolute"))
    }

    @Test
    fun localServerUrlsWithUnderscoreHostsAreAcceptedAndARefusedUrlStillWipesTheKey() = runBlocking {
        // RV-H2b SHOULD: java.net.URI gives no host for "my_server"; a local OpenAI-compatible server must still be accepted.
        assertTrue(VaultProviderKeyStore.isValidBaseUrl("http://my_server:8080/v1"))
        assertTrue(VaultProviderKeyStore.isValidBaseUrl("http://127.0.0.1:11434/v1"))
        assertTrue(VaultProviderKeyStore.isValidBaseUrl("http://localhost:8080/v1"))
        assertFalse(VaultProviderKeyStore.isValidBaseUrl("http://"))
        assertFalse(VaultProviderKeyStore.isValidBaseUrl("http://bad host/v1"))
        val s = store(MemoryBackend(), MemoryMeta())
        val secret = "sk-local-123456".toCharArray()
        assertTrue(runCatching { s.put(ProviderId.OPENAI_COMPATIBLE, "local", secret, "ftp://x") }.isFailure)
        assertTrue(secret.all { it == '\u0000' })
    }
    /** RV-H1b2 SHOULD 2: the runtime mark is persisted in the metadata file only — the secret is never touched. */
    @Test
    fun markStatusPersistsInTheMetadataNeverTouchesTheSecretAndIgnoresAnUnknownAlias() = runBlocking {
        val backend = MemoryBackend()
        val meta = MemoryMeta()
        val s = store(backend, meta)
        val alias = s.put(ProviderId.DEEPSEEK, "Perso", "sk-test-1111".toCharArray())
        val secretsBefore = backend.data.mapValues { HashMap(it.value) }
        s.markStatus(alias, KeyStatus.NO_QUOTA)
        assertEquals(KeyStatus.NO_QUOTA, s.keys.value.single().status)
        assertTrue(meta.json!!.contains("NO_QUOTA"))
        assertFalse(meta.json!!.contains("sk-test-1111"))
        assertEquals("secrets untouched", secretsBefore, backend.data.mapValues { HashMap(it.value) })
        val again = store(backend, meta)
        assertEquals("survives a new store on the same files", KeyStatus.NO_QUOTA, again.keys.value.single().status)
        assertEquals(42L, again.keys.value.single().checkedAtMillis)
        assertEquals("sk-test-1111", String(again.secret(alias)!!))
        val json = meta.json
        again.markStatus("deepseek:nope", KeyStatus.INVALID)
        assertEquals("unknown alias: no-op", json, meta.json)
        assertEquals(1, again.keys.value.size)
    }

    /** RV-H1b2 MUST 1a: a secret the phone cannot read is not the provider's answer — no INVALID written. */
    @Test
    fun aCheckWhoseSecretCannotBeReadLeavesTheStatusAsItWas() = runBlocking {
        val backend = MemoryBackend()
        val meta = MemoryMeta()
        val checked = ArrayList<String>()
        val s = store(backend, meta, checked, KeyStatus.OK)
        val alias = s.put(ProviderId.GEMINI, "", "AIzaFAKE-0000".toCharArray())
        assertEquals(KeyStatus.OK, s.check(alias))
        val flaky = object : SecretBackend by backend {
            override fun get(namespace: String, id: String): CharArray? = throw IllegalStateException("keystore locked")
        }
        val locked = store(flaky, meta, checked, KeyStatus.INVALID)
        assertEquals(KeyStatus.UNREACHABLE, locked.check(alias))
        assertEquals("the stored status is kept", KeyStatus.OK, locked.keys.value.single().status)
        assertEquals("no provider call without a secret", 1, checked.size)
    }
}
