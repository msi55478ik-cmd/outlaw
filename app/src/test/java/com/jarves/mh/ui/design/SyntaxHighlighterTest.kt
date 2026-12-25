package com.jarves.mh.ui.design

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SyntaxHighlighterTest {
    private fun kinds(code: String, lang: String) =
        SyntaxHighlighter.tokenize(code, lang).associate { code.substring(it.start, it.end) to it.kind }

    @Test fun kotlinBasics() {
        val k = kinds("val total = fcfa(1500) // prix\nclass Panier", "kotlin")
        assertEquals(TokenKind.KEYWORD, k["val"])
        assertEquals(TokenKind.FUNCTION, k["fcfa"])
        assertEquals(TokenKind.NUMBER, k["1500"])
        assertEquals(TokenKind.COMMENT, k["// prix"])
        assertEquals(TokenKind.TYPE, k["Panier"])
    }

    @Test fun stringsWithEscapes() {
        val k = kinds("const s = 'l\\'agent'; let t = \"ok\"", "ts")
        assertEquals(TokenKind.STRING, k["'l\\'agent'"])
        assertEquals(TokenKind.STRING, k["\"ok\""])
    }

    @Test fun shellHashCommentAndVariable() {
        val k = kinds("echo \$#  # nombre d'arguments\nnpm run build", "bash")
        assertEquals(TokenKind.KEYWORD, k["npm"])
        assertTrue(k.keys.any { it.startsWith("# nombre") })
    }

    @Test fun pythonDocstringIsString() {
        val k = kinds("def f():\n    \"\"\"Doc.\"\"\"\n    return None", "python")
        assertEquals(TokenKind.STRING, k["\"\"\"Doc.\"\"\""])
        assertEquals(TokenKind.KEYWORD, k["None"])
    }

    @Test fun htmlTags() {
        val k = kinds("<div class=\"a\"><!-- c --></div>", "html")
        assertEquals(TokenKind.TAG, k["<div"])
        assertEquals(TokenKind.COMMENT, k["<!-- c -->"])
        assertEquals(TokenKind.TAG, k["</div"])
    }

    @Test fun tokensNeverOverlapOrOverflow() {
        val code = "/* open comment\nfun x() = \"unterminated"
        var last = 0
        SyntaxHighlighter.tokenize(code, "kotlin").forEach {
            assertTrue(it.start >= last && it.end <= code.length && it.end > it.start)
            last = it.end
        }
    }
}
