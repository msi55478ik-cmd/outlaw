package com.jarves.mh.ui.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** V1 « Lire »: the prose is read, code blocks never. */
class ReadAloudTextTest {
    private val answer = """
        ## Résumé

        J'ai ajouté le **panier persistant** à la boutique. Voir [le guide](https://example.com/guide).

        ```kotlin
        fun secret() = println("ne pas lire")
        ```

        - Les tests passent (`npm test`).
        - Fichier modifié : `src/app/cart/CartStore.kt`

        ~~~
        rm -rf build
        ~~~
        Prochaine étape : déployer.
    """.trimIndent()

    @Test fun skipsCodeBlocksAndMarkup() {
        val t = ReadAloudText.prepare(answer)
        assertFalse(t, t.contains("println"))
        assertFalse(t, t.contains("ne pas lire"))
        assertFalse(t, t.contains("rm -rf"))
        assertFalse(t, t.contains("```"))
        assertFalse(t, t.contains("https://"))
        assertFalse(t, t.contains("CartStore.kt"))
        assertFalse(t, t.contains("**"))
        assertFalse(t, t.contains("#"))
        assertTrue(t, t.contains("Résumé"))
        assertTrue(t, t.contains("J'ai ajouté le panier persistant à la boutique."))
        assertTrue(t, t.contains("le guide"))
        assertTrue(t, t.contains("Les tests passent (npm test)."))
        assertTrue(t, t.contains("Prochaine étape : déployer."))
    }

    @Test fun anUnclosedBlockAtTheEndIsCodeToo() {
        assertEquals("Voici :", ReadAloudText.prepare("Voici :\n```sh\nnpm run build\nnpm test"))
    }

    @Test fun codeOnlyAnswerHasNothingToRead() {
        assertEquals("", ReadAloudText.prepare("```\nls -la\n```"))
    }

    @Test fun longTextIsChunkedAtSentences() {
        val text = (1..400).joinToString(" ") { "Phrase numéro $it." }
        val parts = ReadAloudText.chunks(text, max = 500)
        assertTrue(parts.size > 1)
        assertTrue(parts.all { it.length <= 500 })
        assertTrue(parts.all { it.endsWith(".") })
        assertEquals(text, parts.joinToString(" "))
    }
}
