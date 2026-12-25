package com.jarves.mh.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import com.jarves.mh.ui.design.CodeToken
import com.jarves.mh.ui.design.TokenKind

/**
 * The 0.2 Markdown path, copied verbatim from git (3eaf60b: ui/MarkdownText.kt parseMarkdown and
 * highlightCode, ui/design/SyntaxHighlighter.kt tokenize), renamed. Test-only: it is the "before"
 * of MarkdownStreamingBenchmarkTest.
 */
internal object LegacyMarkdown {
    sealed interface MarkdownBlock {
        data class Header(val level: Int, val text: String) : MarkdownBlock
        data class CodeBlock(val language: String, val code: String) : MarkdownBlock
        data class BulletItem(val depth: Int, val text: String) : MarkdownBlock
        data class NumberedItem(val number: String, val text: String) : MarkdownBlock
        data class BlockQuote(val text: String) : MarkdownBlock
        object HorizontalRule : MarkdownBlock
        data class Paragraph(val text: String) : MarkdownBlock
    }

    fun parseMarkdown(raw: String): List<MarkdownBlock> {
        val lines = raw.lines()
        val blocks = mutableListOf<MarkdownBlock>()
        var inCodeBlock = false
        var codeLang = ""
        val codeLines = mutableListOf<String>()
        val currentParagraphLines = mutableListOf<String>()

        fun flushParagraph() {
            if (currentParagraphLines.isNotEmpty()) {
                val text = currentParagraphLines.joinToString("\n").trim()
                if (text.isNotEmpty()) {
                    blocks.add(MarkdownBlock.Paragraph(text))
                }
                currentParagraphLines.clear()
            }
        }

        for (line in lines) {
            val trimmed = line.trim()

            if (trimmed.startsWith("```")) {
                if (inCodeBlock) {
                    blocks.add(MarkdownBlock.CodeBlock(codeLang, codeLines.joinToString("\n")))
                    codeLines.clear()
                    codeLang = ""
                    inCodeBlock = false
                } else {
                    flushParagraph()
                    inCodeBlock = true
                    codeLang = trimmed.removePrefix("```").trim()
                }
                continue
            }

            if (inCodeBlock) {
                codeLines.add(line)
                continue
            }

            if (trimmed.isEmpty()) {
                flushParagraph()
                continue
            }

            // Horizontal Rule
            if (trimmed == "---" || trimmed == "***" || trimmed == "___") {
                flushParagraph()
                blocks.add(MarkdownBlock.HorizontalRule)
                continue
            }

            // Headings (#, ##, ###)
            if (trimmed.startsWith("#")) {
                flushParagraph()
                val level = trimmed.takeWhile { it == '#' }.length
                val text = trimmed.drop(level).trim()
                blocks.add(MarkdownBlock.Header(level, text))
                continue
            }

            // Blockquotes (> text)
            if (trimmed.startsWith(">")) {
                flushParagraph()
                val text = trimmed.removePrefix(">").trim()
                blocks.add(MarkdownBlock.BlockQuote(text))
                continue
            }

            // Unordered List (- item, * item, + item)
            if (trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("+ ")) {
                flushParagraph()
                val indent = line.takeWhile { it.isWhitespace() }.length / 2
                val text = trimmed.substring(2).trim()
                blocks.add(MarkdownBlock.BulletItem(indent, text))
                continue
            }

            // Ordered List (1. item, 2. item)
            val orderedMatch = Regex("^([0-9]+[.)])\\s+(.*)").find(trimmed)
            if (orderedMatch != null) {
                flushParagraph()
                val num = orderedMatch.groupValues[1]
                val text = orderedMatch.groupValues[2]
                blocks.add(MarkdownBlock.NumberedItem(num, text))
                continue
            }

            // Normal paragraph text
            currentParagraphLines.add(line)
        }

        if (inCodeBlock) {
            blocks.add(MarkdownBlock.CodeBlock(codeLang, codeLines.joinToString("\n")))
        }
        flushParagraph()

        return blocks
    }

    fun highlightCode(code: String, language: String, dark: Boolean): AnnotatedString = buildAnnotatedString {
        append(code)
        // Very long blocks are shown plain: tokenizing 100 KB on a slow phone is not worth a jank.
        if (code.length > 40_000) return@buildAnnotatedString
        LegacySyntaxHighlighter.tokenize(code, language).forEach { token ->
            val color = syntaxColor(token.kind, dark) ?: return@forEach
            addStyle(
                SpanStyle(
                    color = color,
                    fontStyle = if (token.kind == TokenKind.COMMENT) FontStyle.Italic else null,
                ),
                token.start,
                token.end,
            )
        }
    }

}

internal object LegacySyntaxHighlighter {
    private val cLike = setOf("kotlin", "kt", "kts", "java", "js", "javascript", "jsx", "ts", "typescript", "tsx", "c", "cpp", "c++", "h", "cs", "go", "rust", "rs", "swift", "dart", "php", "scala", "groovy", "gradle", "json", "jsonc", "css", "scss")
    private val hashComment = setOf("python", "py", "bash", "sh", "shell", "zsh", "console", "terminal", "yaml", "yml", "toml", "ruby", "rb", "dockerfile", "makefile", "r", "ini", "properties", "conf")
    private val markup = setOf("html", "xml", "svg", "vue")

    private val keywords: Map<String, Set<String>> = run {
        val js = setOf("const", "let", "var", "function", "return", "if", "else", "for", "while", "do", "switch", "case", "break", "continue", "new", "class", "extends", "import", "from", "export", "default", "async", "await", "try", "catch", "finally", "throw", "typeof", "instanceof", "in", "of", "this", "super", "null", "undefined", "true", "false", "interface", "type", "enum", "implements", "public", "private", "protected", "readonly", "static", "as", "void", "yield")
        val kotlin = setOf("fun", "val", "var", "class", "object", "interface", "data", "sealed", "enum", "if", "else", "when", "for", "while", "do", "return", "break", "continue", "import", "package", "private", "internal", "public", "protected", "override", "open", "abstract", "suspend", "inline", "companion", "is", "in", "as", "null", "true", "false", "this", "super", "try", "catch", "finally", "throw", "by", "lateinit", "const", "init", "constructor", "typealias", "reified", "operator", "infix", "out", "vararg", "where")
        val java = setOf("public", "private", "protected", "class", "interface", "enum", "extends", "implements", "static", "final", "void", "int", "long", "double", "float", "boolean", "char", "byte", "short", "new", "return", "if", "else", "for", "while", "do", "switch", "case", "break", "continue", "try", "catch", "finally", "throw", "throws", "import", "package", "null", "true", "false", "this", "super", "abstract", "synchronized", "var", "record")
        val python = setOf("def", "class", "return", "if", "elif", "else", "for", "while", "in", "not", "and", "or", "is", "import", "from", "as", "with", "try", "except", "finally", "raise", "pass", "break", "continue", "lambda", "yield", "global", "nonlocal", "None", "True", "False", "async", "await", "self", "del", "assert", "match", "case")
        val shell = setOf("if", "then", "else", "elif", "fi", "for", "in", "do", "done", "while", "until", "case", "esac", "function", "return", "export", "local", "echo", "cd", "sudo", "apt", "npm", "npx", "git", "pip", "python3", "node", "set", "source", "exit", "mkdir", "rm", "cp", "mv", "cat", "ls")
        val go = setOf("func", "package", "import", "var", "const", "type", "struct", "interface", "map", "chan", "go", "defer", "return", "if", "else", "for", "range", "switch", "case", "default", "break", "continue", "nil", "true", "false", "select")
        val rust = setOf("fn", "let", "mut", "pub", "struct", "enum", "impl", "trait", "use", "mod", "crate", "self", "Self", "match", "if", "else", "for", "while", "loop", "return", "break", "continue", "as", "ref", "move", "async", "await", "true", "false", "where", "const", "static", "unsafe", "dyn")
        val css = setOf("important", "media", "import", "keyframes", "from", "to")
        val json = setOf("true", "false", "null")
        buildMap {
            listOf("js", "javascript", "jsx", "ts", "typescript", "tsx", "vue", "dart", "swift", "cs", "php", "scala", "groovy", "gradle", "c", "cpp", "c++", "h").forEach { put(it, js + java) }
            listOf("kotlin", "kt", "kts").forEach { put(it, kotlin) }
            put("java", java)
            listOf("python", "py").forEach { put(it, python) }
            listOf("bash", "sh", "shell", "zsh", "console", "terminal", "dockerfile", "makefile").forEach { put(it, shell) }
            put("go", go)
            listOf("rust", "rs").forEach { put(it, rust) }
            listOf("css", "scss").forEach { put(it, css) }
            listOf("json", "jsonc", "yaml", "yml", "toml").forEach { put(it, json) }
        }
    }

    fun tokenize(code: String, language: String): List<CodeToken> {
        val lang = language.trim().lowercase()
        val words = keywords[lang] ?: (keywords["js"]!! + keywords["python"]!!)
        val lineComment = when {
            lang in hashComment -> "#"
            lang in cLike -> "//"
            lang in markup -> null
            else -> if (code.contains("//")) "//" else "#"
        }
        val blockComment = when {
            lang in markup -> "<!--" to "-->"
            lang in cLike || lang.isEmpty() -> "/*" to "*/"
            lang in setOf("python", "py") -> "\"\"\"" to "\"\"\""
            else -> null
        }
        val out = ArrayList<CodeToken>()
        var i = 0
        val n = code.length
        fun add(start: Int, end: Int, kind: TokenKind) { if (end > start) out += CodeToken(start, end, kind) }
        while (i < n) {
            val c = code[i]
            if (blockComment != null && code.startsWith(blockComment.first, i)) {
                val close = code.indexOf(blockComment.second, i + blockComment.first.length)
                val end = if (close < 0) n else close + blockComment.second.length
                add(i, end, if (blockComment.first == "\"\"\"") TokenKind.STRING else TokenKind.COMMENT); i = end; continue
            }
            if (lineComment != null && code.startsWith(lineComment, i) &&
                !(lineComment == "#" && lang in setOf("bash", "sh", "shell", "zsh") && i > 0 && code[i - 1] == '$')
            ) {
                val end = code.indexOf('\n', i).let { if (it < 0) n else it }
                add(i, end, TokenKind.COMMENT); i = end; continue
            }
            if (lang in markup && c == '<') {
                var j = i + 1
                if (j < n && (code[j] == '/' || code[j] == '!' || code[j] == '?')) j++
                val start = j
                while (j < n && (code[j].isLetterOrDigit() || code[j] == '-' || code[j] == ':')) j++
                if (j > start) { add(i, j, TokenKind.TAG); i = j; continue }
            }
            if (c == '"' || c == '\'' || c == '`') {
                var j = i + 1
                while (j < n && code[j] != c && code[j] != '\n') { if (code[j] == '\\') j++; j++ }
                val end = (j + 1).coerceAtMost(n)
                add(i, end, TokenKind.STRING); i = end; continue
            }
            if (c.isDigit() && (i == 0 || !code[i - 1].isLetterOrDigit() && code[i - 1] != '_')) {
                var j = i
                while (j < n && (code[j].isLetterOrDigit() || code[j] == '.' || code[j] == '_')) j++
                add(i, j, TokenKind.NUMBER); i = j; continue
            }
            if (c.isLetter() || c == '_' || c == '$' || c == '@') {
                var j = i + 1
                while (j < n && (code[j].isLetterOrDigit() || code[j] == '_')) j++
                val word = code.substring(i, j).trimStart('$', '@')
                var k = j
                while (k < n && code[k] == ' ') k++
                val kind = when {
                    word in words -> TokenKind.KEYWORD
                    k < n && code[k] == '(' -> TokenKind.FUNCTION
                    word.firstOrNull()?.isUpperCase() == true && word.length > 1 -> TokenKind.TYPE
                    else -> TokenKind.PLAIN
                }
                add(i, j, kind); i = j; continue
            }
            i++
        }
        return out
    }
}
