package com.jarves.mh.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontStyle
import com.jarves.mh.ui.design.CodeToken
import com.jarves.mh.ui.design.SyntaxHighlighter
import com.jarves.mh.ui.design.TokenKind

/** Token colours for code blocks (WCAG AA against codeBackground in both themes). */
internal fun syntaxColor(kind: TokenKind, dark: Boolean): Color? = if (dark) {
    when (kind) {
        TokenKind.KEYWORD, TokenKind.TAG -> Color(0xFFFF8A65)
        TokenKind.STRING -> Color(0xFFA6D189)
        TokenKind.NUMBER -> Color(0xFFE5C07B)
        TokenKind.TYPE -> Color(0xFF8CCFFF)
        TokenKind.FUNCTION -> Color(0xFFF2D7A0)
        TokenKind.COMMENT -> Color(0xFF8B8B84)
        TokenKind.PLAIN -> null
    }
} else {
    when (kind) {
        TokenKind.KEYWORD, TokenKind.TAG -> Color(0xFFB0300E)
        TokenKind.STRING -> Color(0xFF2B6B2F)
        TokenKind.NUMBER -> Color(0xFF8A5A00)
        TokenKind.TYPE -> Color(0xFF0A5E86)
        TokenKind.FUNCTION -> Color(0xFF6A3A9E)
        TokenKind.COMMENT -> Color(0xFF6B6B65)
        TokenKind.PLAIN -> null
    }
}

/** Very long blocks are shown plain: tokenizing 100 KB on a slow phone is not worth a jank. */
internal const val HIGHLIGHT_MAX_CHARS = 40_000

private fun spanOf(token: CodeToken, dark: Boolean): AnnotatedString.Range<SpanStyle>? {
    val color = syntaxColor(token.kind, dark) ?: return null
    return AnnotatedString.Range(
        SpanStyle(color = color, fontStyle = if (token.kind == TokenKind.COMMENT) FontStyle.Italic else null),
        token.start,
        token.end,
    )
}

/** Full highlight of one block, no cache. */
internal fun highlightCode(code: String, language: String, dark: Boolean): AnnotatedString {
    if (code.length > HIGHLIGHT_MAX_CHARS) return AnnotatedString(code)
    val spans = SyntaxHighlighter.tokenize(code, language).mapNotNull { spanOf(it, dark) }
    return AnnotatedString(code, spanStyles = spans)
}

/**
 * Process-wide cache of finished code blocks, keyed by (language, content, theme): scrolling a
 * long chat back and forth, or recomposing an old message, never re-highlights a block.
 * Bounded by total characters, least recently used out first. Main-thread use only in the app;
 * synchronized anyway because it is cheap.
 */
internal object CodeHighlightCache {
    private data class Key(val language: String, val code: String, val dark: Boolean)

    private const val MAX_CHARS = 400_000
    private var chars = 0
    private val map = LinkedHashMap<Key, AnnotatedString>(32, 0.75f, true)

    fun get(code: String, language: String, dark: Boolean): AnnotatedString = synchronized(this) {
        val key = Key(language, code, dark)
        map[key]?.let { return it }
        val value = highlightCode(code, language, dark)
        put(key, value)
        value
    }

    /** Store a block highlighted elsewhere (the streaming highlighter, when its fence closes). */
    fun offer(code: String, language: String, dark: Boolean, value: AnnotatedString) = synchronized(this) {
        val key = Key(language, code, dark)
        if (!map.containsKey(key)) put(key, value)
    }

    private fun put(key: Key, value: AnnotatedString) {
        map[key] = value
        chars += key.code.length
        val it = map.entries.iterator()
        while (chars > MAX_CHARS && map.size > 1 && it.hasNext()) {
            val eldest = it.next()
            chars -= eldest.key.code.length
            it.remove()
        }
    }

    fun clear() = synchronized(this) { map.clear(); chars = 0 }
}

/**
 * Highlighter for the code block that is still being streamed. Tokens up to the last safe line
 * start are kept and only the rest is scanned again, so each token costs about one line of work.
 * Its output always equals [highlightCode] for the same text. One instance per message.
 */
internal class StreamingCodeHighlighter {
    private var language: String? = null
    private var dark = false
    private var lineComment: String? = null
    private var source = ""
    private var safeStart = 0
    private val tokens = ArrayList<CodeToken>()
    private val spans = ArrayList<AnnotatedString.Range<SpanStyle>>()
    private var lastResult: AnnotatedString? = null

    fun highlight(code: String, language: String, dark: Boolean): AnnotatedString {
        if (code === source && language == this.language && dark == this.dark) lastResult?.let { return it }
        if (code.length > HIGHLIGHT_MAX_CHARS) {
            reset()
            return AnnotatedString(code).also { lastResult = it; source = code }
        }
        val comment = SyntaxHighlighter.lineCommentFor(language, code)
        if (language != this.language || dark != this.dark || comment != lineComment ||
            code.length < safeStart || !samePrefix(code, source, safeStart)
        ) {
            reset()
            this.language = language
            this.dark = dark
            lineComment = comment
        }
        val scan = SyntaxHighlighter.scan(code, language, safeStart, comment, tokens)
        // Spans for tokens before the new safe point become permanent; the rest are this frame's.
        val tail = ArrayList<AnnotatedString.Range<SpanStyle>>()
        for (index in spansTokenCount until tokens.size) {
            val span = spanOf(tokens[index], dark) ?: continue
            if (index < scan.safeCount) spans += span else tail += span
        }
        while (tokens.size > scan.safeCount) tokens.removeAt(tokens.size - 1)
        spansTokenCount = tokens.size
        safeStart = scan.safeStart
        source = code
        val all = ArrayList<AnnotatedString.Range<SpanStyle>>(spans.size + tail.size)
        all.addAll(spans)
        all.addAll(tail)
        return AnnotatedString(code, spanStyles = all).also { lastResult = it }
    }

    private var spansTokenCount = 0

    private fun reset() {
        tokens.clear()
        spans.clear()
        spansTokenCount = 0
        safeStart = 0
        source = ""
        lineComment = null
        language = null
        lastResult = null
    }
}
