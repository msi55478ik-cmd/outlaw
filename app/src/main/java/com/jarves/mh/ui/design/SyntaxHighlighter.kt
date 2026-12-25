package com.jarves.mh.ui.design

/**
 * Small, dependency-free syntax highlighter for chat code blocks. It tokenizes into
 * comment / string / keyword / number / type / function / plain spans; colours come from
 * [SyntaxPalette] so light and dark themes stay in the design system.
 */
enum class TokenKind { PLAIN, COMMENT, STRING, KEYWORD, NUMBER, TYPE, FUNCTION, TAG }

data class CodeToken(val start: Int, val end: Int, val kind: TokenKind)

object SyntaxHighlighter {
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

    /** Tokens of the whole [code]. */
    fun tokenize(code: String, language: String): List<CodeToken> {
        val out = ArrayList<CodeToken>()
        scan(code, language, 0, lineCommentFor(language, code), out)
        return out
    }

    /**
     * The line-comment marker for [language]. For an unknown language it depends on the code
     * itself (whether it contains "//"), so an incremental caller re-checks it as the code grows.
     */
    fun lineCommentFor(language: String, code: String): String? {
        val lang = language.trim().lowercase()
        return when {
            lang in hashComment -> "#"
            lang in cLike -> "//"
            lang in markup -> null
            else -> if (code.contains("//")) "//" else "#"
        }
    }

    /**
     * Scan [code] from [from] (0 or a value previously returned in [ScanResult.safeStart]) and
     * append tokens to [out]. The scanner never looks back further than one character and never
     * looks ahead past a newline it consumes as plain text, so a line start it reaches outside any
     * token is a safe restart point: tokens before it are final whatever is appended later.
     */
    fun scan(code: String, language: String, from: Int, lineComment: String?, out: MutableList<CodeToken>): ScanResult {
        val lang = language.trim().lowercase()
        val words = keywords[lang] ?: defaultWords
        val blockComment = when {
            lang in markup -> "<!--" to "-->"
            lang in cLike || lang.isEmpty() -> "/*" to "*/"
            lang == "python" || lang == "py" -> "\"\"\"" to "\"\"\""
            else -> null
        }
        val isShell = lang == "bash" || lang == "sh" || lang == "shell" || lang == "zsh"
        val isMarkup = lang in markup
        var safeStart = from
        var safeCount = out.size
        var i = from
        val n = code.length
        fun add(start: Int, end: Int, kind: TokenKind) { if (end > start) out += CodeToken(start, end, kind) }
        while (i < n) {
            if (i > from && code[i - 1] == '\n') { safeStart = i; safeCount = out.size }
            val c = code[i]
            if (blockComment != null && code.startsWith(blockComment.first, i)) {
                val close = code.indexOf(blockComment.second, i + blockComment.first.length)
                val end = if (close < 0) n else close + blockComment.second.length
                add(i, end, if (blockComment.first == "\"\"\"") TokenKind.STRING else TokenKind.COMMENT); i = end; continue
            }
            if (lineComment != null && code.startsWith(lineComment, i) &&
                !(lineComment == "#" && isShell && i > 0 && code[i - 1] == '$')
            ) {
                val end = code.indexOf('\n', i).let { if (it < 0) n else it }
                add(i, end, TokenKind.COMMENT); i = end; continue
            }
            if (isMarkup && c == '<') {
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
        return ScanResult(safeStart, safeCount)
    }

    private val defaultWords: Set<String> by lazy { keywords.getValue("js") + keywords.getValue("python") }
}

/** [safeStart]: the last safe restart offset reached; [safeCount]: tokens in the output before it. */
data class ScanResult(val safeStart: Int, val safeCount: Int)
