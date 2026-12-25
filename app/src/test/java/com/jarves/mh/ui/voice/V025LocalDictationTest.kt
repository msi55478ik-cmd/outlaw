package com.jarves.mh.ui.voice

import java.io.File
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** 0.2.5 item 10b (Omarchy: 100 % local dictation with Vosk): the models, their words, and a safe unzip. */
class V025LocalDictationTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun oneModelPerAppLanguage() {
        assertEquals(setOf("fr", "en", "es", "ar", "hi", "ru", "zh"), LocalDictation.models.keys)
        LocalDictation.models.values.forEach { m ->
            assertTrue(m.sha256.matches(Regex("[0-9a-f]{64}")))
            assertTrue(m.url.startsWith("https://alphacephei.com/vosk/models/vosk-model-"))
            assertTrue("small models only", m.megabytes in 30..170)
        }
        assertEquals(43, LocalDictation.models.getValue("fr").megabytes)
        assertEquals("vosk-model-small-cn-0.22", LocalDictation.modelFor(Locale.SIMPLIFIED_CHINESE)?.name)
        assertEquals("a language without a model falls back to English", "en", LocalDictation.modelFor(Locale.GERMAN)?.lang)
    }

    @Test fun wordsOfResults() {
        assertEquals("bonjour outlaw", LocalDictation.words("""{"text" : "bonjour outlaw"}"""))
        assertEquals("bonj", LocalDictation.words("""{"partial" : "bonj"}"""))
        assertEquals("", LocalDictation.words("""{"text" : ""}"""))
        assertEquals("", LocalDictation.words(null))
    }

    @Test fun unzipStaysInItsFolder() {
        fun zip(vararg names: String): File = File(tmp.root, "m${names.size}.zip").also { f ->
            ZipOutputStream(f.outputStream()).use { z -> names.forEach { n -> z.putNextEntry(ZipEntry(n)); if (!n.endsWith("/")) z.write(n.toByteArray()); z.closeEntry() } }
        }
        val into = tmp.newFolder("vosk")
        LocalDictation.unzip(zip("vosk-model-small-fr-0.22/", "vosk-model-small-fr-0.22/am/final.mdl"), into, "vosk-model-small-fr-0.22")
        assertTrue(File(into, "vosk-model-small-fr-0.22/am/final.mdl").isFile)
        val bad = runCatching { LocalDictation.unzip(zip("vosk-model-small-fr-0.22/../../evil.sh"), into, "vosk-model-small-fr-0.22") }
        assertTrue(bad.isFailure)
        assertTrue(!File(tmp.root, "evil.sh").exists())
    }
}
