package com.jarves.mh.outlaw.genui

import java.text.Collator
import java.util.Locale

/**
 * 0.2.6 item 2: OpenUI Lang (https://github.com/thesysdev/openui, MIT, spec 1.0) in Kotlin — the compact, line-oriented
 * language a model writes to describe a UI while it streams (`root = Card([header, chart])`, one statement per line, names
 * usable before they are defined). Ported from packages/lang-core/src/parser (lexer.ts token rules, the statement and
 * expression grammar, evaluation, entry, references, streaming with implicit closing) and checked against the spec's own
 * conformance fixtures (spec/fixtures/1.0, level 1). Nothing in a program is ever run: values, a component tree and action
 * descriptions come out; queries and mutations only read their defaults (Outlaw runs no tool from a card).
 */
object OpenUi {
    const val LANG = "openui"
    val LANGS = setOf("openui", "openui-lang")
    const val MAX_TEXT = 40_000

    // ── Library ───────────────────────────────────────────────────────────────────────────────────────────────────
    data class Param(val name: String, val optional: Boolean, val bindable: Boolean)

    /** The components (and functions) a program may call, each from its signature `Name(a: string, b?: $binding<string>)`. */
    class Library(
        val root: String?,
        components: List<String>,
        functions: List<String> = emptyList(),
        val functionImpl: Map<String, (List<Any?>) -> Any?> = emptyMap(),
        actions: List<String> = emptyList(),
    ) {
        val components: Map<String, List<Param>> = components.associate(::signature)
        val functions: Map<String, List<Param>> = functions.associate(::signature)
        val actions: Map<String, List<Param>> = actions.associate(::signature)
    }

    fun signature(sig: String): Pair<String, List<Param>> {
        val name = sig.substringBefore('(').trim()
        val inside = sig.substringAfter('(', "").let { s ->
            var depth = 0; var end = s.length
            for ((i, ch) in s.withIndex()) { if (ch == '(' || ch == '<' || ch == '[' || ch == '{') depth++; if (ch == ')' || ch == '>' || ch == ']' || ch == '}') { if (depth == 0) { end = i; break }; depth-- } }
            s.substring(0, end)
        }
        val params = ArrayList<Param>()
        var depth = 0; val cur = StringBuilder()
        fun flush() {
            val p = cur.toString().trim(); cur.clear()
            if (p.isEmpty()) return
            val n = p.substringBefore(':').trim()
            val type = p.substringAfter(':', "")
            params += Param(n.removeSuffix("?").trim(), n.endsWith("?"), "\$binding" in type)
        }
        for (ch in inside) {
            if (ch in "(<[{") depth++
            if (ch in ")>]}") depth--
            if (ch == ',' && depth == 0) flush() else cur.append(ch)
        }
        flush()
        return name to params
    }

    // ── Values ────────────────────────────────────────────────────────────────────────────────────────────────────
    /** A component instance: its type and its props in signature order (null and absent props left out). */
    data class Element(val type: String, val props: LinkedHashMap<String, Any?>)
    /** A `$name` given to a bindable prop: the component shows the value and writes changes back. */
    data class Binding(val state: String)
    data class ActionStep(val action: String, val args: List<Any?>)
    data class ActionList(val steps: List<ActionStep>)
    data class Error(val code: String, val statementId: String? = null, val fatal: Boolean = false)

    data class Result(
        val root: Element?,
        val errors: List<Error>,
        val unresolved: Set<String>,
        val orphans: Set<String>,
        val incomplete: Boolean,
        val state: Map<String, Any?>,
        val statements: List<String>,
    )

    private object Unresolved

    // ── Source text (1.2): fences, comments, trim ────────────────────────────────────────────────────────────────
    private val STATEMENT_LINE = Regex("^\\s*\\$?[A-Za-z_][A-Za-z0-9_]*\\s*=(?!=)")

    fun prepare(text: String): String {
        val lines = text.replace("\r\n", "\n").split('\n')
        val blocks = ArrayList<StringBuilder>(); val outside = StringBuilder()
        var inBlock = false; var skip = false; var cur: StringBuilder? = null
        var inString = false
        for (line in lines) {
            val t = line.trimStart()
            val fence = !inString && t.startsWith("```") && t.indexOf("```", 3) < 0
            if (fence) {
                if (!inBlock) {
                    val rest = t.removePrefix("```")
                    val tag = rest.takeWhile { !it.isWhitespace() }
                    inBlock = true; skip = tag == "openui-js"
                    cur = StringBuilder().also { if (!skip) blocks += it }
                    val code = rest.substring(tag.length).trim()
                    if (code.isNotEmpty() && !skip) cur.append(code).append('\n')
                    if (code.isNotEmpty()) inString = quoteOpen(code, false)
                } else { inBlock = false; cur = null; inString = false }
                continue
            }
            if (inBlock) { if (!skip) cur!!.append(line).append('\n'); inString = quoteOpen(line, inString) }
            else { outside.append(line).append('\n'); if (inString || STATEMENT_LINE.containsMatchIn(line)) inString = quoteOpen(line, inString) }
        }
        val program = when {
            blocks.isEmpty() -> outside.toString()
            blocks.first().lines().firstOrNull { it.isNotBlank() && !it.trimStart().startsWith("//") && !it.trimStart().startsWith("#") }
                ?.let { STATEMENT_LINE.containsMatchIn(it) } == true -> blocks.joinToString("\n") { it.toString().trimEnd('\n') }
            outside.lines().any { STATEMENT_LINE.containsMatchIn(it) } -> outside.toString()
            else -> blocks.joinToString("\n") { it.toString().trimEnd('\n') }
        }
        return stripComments(program).trim()
    }

    /** Whether a double-quoted string is still open at the end of [line] (fences inside strings are text). */
    private fun quoteOpen(line: String, open: Boolean): Boolean {
        var o = open; var i = 0
        while (i < line.length) {
            val ch = line[i]
            if (o) { if (ch == '\\') i++ else if (ch == '"') o = false }
            else if (ch == '"') o = true
            i++
        }
        return o
    }

    private fun stripComments(src: String): String {
        val out = StringBuilder(); var i = 0; val n = src.length
        while (i < n) {
            val c = src[i]
            if (c == '"' || c == '\'') {
                val q = c; out.append(c); i++
                while (i < n) { val d = src[i]; out.append(d); i++; if (d == '\\' && i < n) { out.append(src[i]); i++ } else if (d == q) break }
                continue
            }
            if (c == '#' || (c == '/' && i + 1 < n && src[i + 1] == '/')) { while (i < n && src[i] != '\n') i++; continue }
            out.append(c); i++
        }
        return out.toString()
    }

    /** Streaming rule 2: close an unterminated string (a `\` first when it ends mid-escape), then the open brackets. */
    internal fun closeImplicitly(src: String): Pair<String, Boolean> {
        val stack = ArrayDeque<Char>(); var i = 0; val n = src.length
        var q: Char? = null; var escaping = false
        while (i < n) {
            val c = src[i]
            if (q != null) {
                if (escaping) escaping = false
                else if (c == '\\') escaping = true
                else if (c == q) q = null
            } else when (c) {
                '"', '\'' -> q = c
                '(' -> stack.addLast(')'); '[' -> stack.addLast(']'); '{' -> stack.addLast('}')
                ')', ']', '}' -> if (stack.lastOrNull() == c) stack.removeLast()
            }
            i++
        }
        if (q == null && stack.isEmpty()) return src to false
        val sb = StringBuilder(src)
        if (q != null) { if (escaping) sb.append('\\'); sb.append(q) }
        while (stack.isNotEmpty()) sb.append(stack.removeLast())
        return sb.toString() to true
    }

    // ── Lexer (1.3) ───────────────────────────────────────────────────────────────────────────────────────────────
    enum class T { NL, LP, RP, LB, RB, LC, RC, COMMA, COLON, EQ, TRUE, FALSE, NULL, EOF, STR, NUM, IDENT, TYPE, STATE, DOT, PLUS, MINUS, STAR, SLASH, PCT, EQEQ, NEQ, GT, LT, GE, LE, AND, OR, NOT, Q, AT }
    class Tok(val t: T, val v: Any? = null, val start: Int = -1) { override fun toString() = "$t${v?.let { "($it)" } ?: ""}" }

    fun tokenize(src: String): List<Tok> {
        val out = ArrayList<Tok>(); var i = 0; val n = src.length
        fun isAlpha(c: Char) = c in 'a'..'z' || c in 'A'..'Z' || c == '_'
        fun isDigit(c: Char) = c in '0'..'9'
        while (i < n) {
            while (i < n && (src[i] == ' ' || src[i] == '\t' || src[i] == '\r')) i++
            if (i >= n) break
            val c = src[i]
            val two = if (i + 1 < n) src[i + 1] else '\u0000'
            when {
                c == '\n' -> { out += Tok(T.NL, start = i); i++ }
                c == '(' -> { out += Tok(T.LP); i++ }
                c == ')' -> { out += Tok(T.RP); i++ }
                c == '[' -> { out += Tok(T.LB); i++ }
                c == ']' -> { out += Tok(T.RB); i++ }
                c == '{' -> { out += Tok(T.LC); i++ }
                c == '}' -> { out += Tok(T.RC); i++ }
                c == ',' -> { out += Tok(T.COMMA); i++ }
                c == ':' -> { out += Tok(T.COLON); i++ }
                c == '=' -> if (two == '=') { out += Tok(T.EQEQ); i += 2 } else { out += Tok(T.EQ, start = i); i++ }
                c == '!' -> if (two == '=') { out += Tok(T.NEQ); i += 2 } else { out += Tok(T.NOT); i++ }
                c == '>' -> if (two == '=') { out += Tok(T.GE); i += 2 } else { out += Tok(T.GT); i++ }
                c == '<' -> if (two == '=') { out += Tok(T.LE); i += 2 } else { out += Tok(T.LT); i++ }
                c == '&' -> { out += Tok(T.AND); i += if (two == '&') 2 else 1 }
                c == '|' -> { out += Tok(T.OR); i += if (two == '|') 2 else 1 }
                c == '.' -> { out += Tok(T.DOT); i++ }
                c == '?' -> { out += Tok(T.Q); i++ }
                c == '+' -> { out += Tok(T.PLUS); i++ }
                c == '*' -> { out += Tok(T.STAR); i++ }
                c == '#' || (c == '/' && two == '/') -> { while (i < n && src[i] != '\n') i++ }
                c == '/' -> { out += Tok(T.SLASH); i++ }
                c == '%' -> { out += Tok(T.PCT); i++ }
                c == '"' -> {
                    i++; val sb = StringBuilder()
                    while (i < n && src[i] != '"') {
                        if (src[i] == '\\' && i + 1 < n) {
                            val e = src[i + 1]
                            when (e) {
                                'n' -> sb.append('\n'); 't' -> sb.append('\t'); 'r' -> sb.append('\r'); 'b' -> sb.append('\b'); 'f' -> sb.append('\u000c')
                                'u' -> { val hex = src.substring(i + 2, minOf(n, i + 6)); val cp = hex.takeIf { it.length == 4 }?.toIntOrNull(16); if (cp != null) { sb.append(cp.toChar()); i += 4 } else sb.append('u') }
                                else -> sb.append(e)
                            }
                            i += 2
                        } else { sb.append(src[i]); i++ }
                    }
                    if (i < n) i++
                    out += Tok(T.STR, sb.toString())
                }
                c == '\'' -> {
                    i++; val sb = StringBuilder()
                    while (i < n && src[i] != '\'') {
                        if (src[i] == '\\' && i + 1 < n) {
                            when (val e = src[i + 1]) { 'n' -> sb.append('\n'); 't' -> sb.append('\t'); else -> sb.append(e) }
                            i += 2
                        } else { sb.append(src[i]); i++ }
                    }
                    if (i < n) i++
                    out += Tok(T.STR, sb.toString())
                }
                c == '-' && !(isDigit(two) && !afterValue(out.lastOrNull())) -> { out += Tok(T.MINUS); i++ }
                isDigit(c) || c == '-' -> {
                    val st = i
                    if (src[i] == '-') i++
                    while (i < n && isDigit(src[i])) i++
                    if (i + 1 < n && src[i] == '.' && isDigit(src[i + 1])) { i++; while (i < n && isDigit(src[i])) i++ }
                    if (i < n && (src[i] == 'e' || src[i] == 'E')) { i++; if (i < n && (src[i] == '+' || src[i] == '-')) i++; while (i < n && isDigit(src[i])) i++ }
                    out += Tok(T.NUM, src.substring(st, i).toDoubleOrNull() ?: 0.0)
                }
                c == '$' && i + 1 < n && isAlpha(two) -> {
                    val st = i; i++
                    while (i < n && (isAlpha(src[i]) || isDigit(src[i]))) i++
                    out += Tok(T.STATE, src.substring(st, i), st)
                }
                c == '@' && i + 1 < n && isAlpha(two) -> {
                    i++; val st = i
                    while (i < n && (isAlpha(src[i]) || isDigit(src[i]))) i++
                    out += Tok(T.AT, src.substring(st, i))
                }
                isAlpha(c) -> {
                    val st = i
                    while (i < n && (isAlpha(src[i]) || isDigit(src[i]))) i++
                    val w = src.substring(st, i)
                    out += when (w) {
                        "true" -> Tok(T.TRUE, start = st); "false" -> Tok(T.FALSE, start = st); "null" -> Tok(T.NULL, start = st)
                        else -> Tok(if (w[0] in 'A'..'Z') T.TYPE else T.IDENT, w, st)
                    }
                }
                else -> i++ // lexing never fails: an unknown character is skipped
            }
        }
        out += Tok(T.EOF, start = n)
        return out
    }

    private fun afterValue(p: Tok?) = p != null && p.t in setOf(T.NUM, T.STR, T.IDENT, T.TYPE, T.RP, T.RB, T.TRUE, T.FALSE, T.NULL, T.STATE, T.AT)

    // ── AST and parser (1.5, 1.6) ────────────────────────────────────────────────────────────────────────────────
    sealed class Node
    data class Lit(val v: Any?) : Node()
    data class Arr(val items: List<Node>) : Node()
    data class Obj(val entries: List<Pair<String, Node>>) : Node()
    data class Ref(val name: String) : Node()
    data class StateRef(val name: String) : Node()
    data class Comp(val name: String, val args: List<Node>) : Node()
    data class Call(val name: String, val args: List<Node>) : Node()
    data class Bin(val op: T, val l: Node, val r: Node) : Node()
    data class Un(val op: T, val e: Node) : Node()
    data class Tern(val c: Node, val a: Node, val b: Node) : Node()
    data class Member(val e: Node, val field: String) : Node()
    data class Index(val e: Node, val idx: Node) : Node()
    data class Assign(val state: String, val e: Node) : Node()

    enum class Kind { VALUE, STATE, QUERY, MUTATION }
    data class Statement(val name: String, val expr: Node, val kind: Kind)

    private class Parser(val toks: List<Tok>) {
        var p = 0
        fun peek(o: Int = 0) = toks.getOrElse(p + o) { toks.last() }
        fun next() = toks[p].also { if (p < toks.size - 1) p++ }
        fun at(t: T) = peek().t == t
        fun eat(t: T) = if (at(t)) { next(); true } else false

        fun expr(): Node = ternary()
        fun ternary(): Node {
            val c = binary(0)
            if (!eat(T.Q)) return c
            val a = ternary()
            eat(T.COLON)
            val b = ternary()
            return Tern(c, a, b)
        }
        private val levels = listOf(setOf(T.OR), setOf(T.AND), setOf(T.EQEQ, T.NEQ), setOf(T.GT, T.LT, T.GE, T.LE), setOf(T.PLUS, T.MINUS), setOf(T.STAR, T.SLASH, T.PCT))
        fun binary(level: Int): Node {
            if (level == levels.size) return unary()
            var l = binary(level + 1)
            while (peek().t in levels[level]) { val op = next().t; l = Bin(op, l, binary(level + 1)) }
            return l
        }
        fun unary(): Node = if (at(T.NOT) || at(T.MINUS)) { val op = next().t; Un(op, unary()) } else postfix()
        fun postfix(): Node {
            var e = primary()
            while (true) {
                if (at(T.DOT)) { next(); e = Member(e, key() ?: break) }
                else if (at(T.LB)) { next(); val i = expr(); eat(T.RB); e = Index(e, i) }
                else break
            }
            return e
        }
        /** Object keys and member fields: names, strings, numbers, component names or $ names (the $ dropped). */
        fun key(): String? {
            val t = peek()
            return when (t.t) {
                T.IDENT, T.TYPE -> { next(); t.v as String }
                T.STR -> { next(); t.v as String }
                T.NUM -> { next(); numText(t.v as Double) }
                T.STATE -> { next(); (t.v as String).removePrefix("$") }
                T.TRUE -> { next(); "true" }; T.FALSE -> { next(); "false" }; T.NULL -> { next(); "null" }
                else -> null
            }
        }
        fun args(close: T): List<Node> {
            val out = ArrayList<Node>()
            while (!at(close) && !at(T.EOF)) {
                if (eat(T.COMMA)) continue
                val before = p
                out += expr()
                if (p == before) next() // never stall on a stray token
            }
            eat(close)
            return out
        }
        fun primary(): Node {
            val t = peek()
            return when (t.t) {
                T.STR -> { next(); Lit(t.v) }
                T.NUM -> { next(); Lit(t.v) }
                T.TRUE -> { next(); Lit(true) }
                T.FALSE -> { next(); Lit(false) }
                T.NULL -> { next(); Lit(null) }
                T.LB -> { next(); Arr(args(T.RB)) }
                T.LC -> {
                    next(); val entries = ArrayList<Pair<String, Node>>()
                    while (!at(T.RC) && !at(T.EOF)) {
                        if (eat(T.COMMA)) continue
                        val k = key() ?: run { next(); "?" }
                        eat(T.COLON)
                        entries += k to expr()
                    }
                    eat(T.RC); Obj(entries)
                }
                T.LP -> { next(); val e = expr(); eat(T.RP); e }
                T.TYPE -> { next(); if (at(T.LP)) { next(); Comp(t.v as String, args(T.RP)) } else Ref(t.v as String) }
                T.AT -> { next(); if (eat(T.LP)) Call(t.v as String, args(T.RP)) else Call(t.v as String, emptyList()) }
                T.IDENT -> { next(); Ref(t.v as String) }
                T.STATE -> {
                    next()
                    if (at(T.EQ)) { next(); Assign(t.v as String, expr()) } else StateRef(t.v as String)
                }
                else -> Lit(null)
            }
        }
    }

    /** One statement's tokens (after `name =`), split at statement boundaries (1.4): depth zero, no open ternary. */
    private fun statements(toks: List<Tok>): List<Statement> {
        val out = ArrayList<Statement>()
        var i = 0
        while (i < toks.size && toks[i].t != T.EOF) {
            while (toks[i].t == T.NL) i++
            if (toks[i].t == T.EOF) break
            val start = i
            var depth = 0; var openQ = 0; var needOperand = false
            while (toks[i].t != T.EOF) {
                val t = toks[i].t
                if (t == T.NL && depth == 0) {
                    val nextT = toks.subList(i, toks.size).firstOrNull { it.t != T.NL }?.t
                    if (!(openQ > 0 || needOperand || nextT == T.Q)) break
                    i++; continue
                }
                when (t) {
                    T.LP, T.LB, T.LC -> depth++
                    T.RP, T.RB, T.RC -> if (depth > 0) depth--
                    else -> {}
                }
                if (depth == 0 && t == T.Q) { openQ++; needOperand = true }
                else if (depth == 0 && t == T.COLON && openQ > 0) { openQ--; needOperand = true }
                else if (t != T.NL) needOperand = false
                i++
            }
            val line = toks.subList(start, i).filter { it.t != T.NL }
            if (line.size >= 3 && line[0].t in setOf(T.IDENT, T.TYPE, T.STATE) && line[1].t == T.EQ) {
                val name = line[0].v as String
                val expr = Parser(line.drop(2) + Tok(T.EOF)).expr()
                val kind = when {
                    expr is Comp && expr.name == "Query" -> Kind.QUERY
                    expr is Comp && expr.name == "Mutation" -> Kind.MUTATION
                    name.startsWith("$") -> Kind.STATE
                    else -> Kind.VALUE
                }
                out += Statement(name, expr, kind)
            }
        }
        return out
    }

    // ── Program: parse, evaluate, materialize ─────────────────────────────────────────────────────────────────────
    /** Parses [text] as a whole program (the end of the stream has arrived). */
    fun parse(text: String, lib: Library, state: Map<String, Any?> = emptyMap()): Result = program(text, lib, state, streaming = false)

    /** Chunks in, a render after every chunk (section 4); at [end] the result equals a batch parse of the whole text. */
    class Stream(private val lib: Library) {
        private val buf = StringBuilder()
        var ended = false; private set
        /** What the person changed (a filter, a field): kept over every re-parse. */
        val userState = LinkedHashMap<String, Any?>()
        fun push(chunk: String): Result { buf.append(chunk); return result() }
        fun end(): Result { ended = true; return result() }
        fun result(): Result = program(buf.toString(), lib, userState, streaming = !ended)
        val text: String get() = buf.toString()
    }

    private fun program(text: String, lib: Library, userState: Map<String, Any?>, streaming: Boolean): Result {
        val prepared = prepare(if (text.length > MAX_TEXT) text.take(MAX_TEXT) else text)
        val (closed, needed) = closeImplicitly(prepared)
        var stmts = statements(tokenize(closed))
        if (streaming && needed && stmts.isNotEmpty()) {
            // Rule 3: a pending statement that needed implicit closing never overwrites a completed one.
            val last = stmts.last()
            if (stmts.dropLast(1).any { it.name == last.name }) stmts = stmts.dropLast(1)
        }
        val byName = LinkedHashMap<String, Statement>()
        stmts.forEach { byName.remove(it.name); byName[it.name] = it }
        val ev = Evaluator(lib, byName, userState)
        ev.initState(stmts)
        val errors = ArrayList<Error>()
        val entry: Statement? = byName["root"]?.takeIf { it.kind == Kind.VALUE }
            ?: lib.root?.let { r -> stmts.firstOrNull { s -> s.kind == Kind.VALUE && byName[s.name] === s && s.expr is Comp && s.expr.name == r } }
        var root: Element? = null
        if (entry != null) {
            val v = ev.evalStatement(entry.name)
            root = v as? Element
            if (root == null) { if (!streaming) errors += Error("no-root", fatal = true) }
            else if (entry.name != "root") errors += Error("no-root")
        } else if (!streaming) errors += Error("no-root", fatal = true)
        errors += ev.errors
        val orphans = if (entry == null) emptySet() else {
            val seen = HashSet<String>(); val todo = ArrayDeque(listOf(entry.name))
            byName.values.filter { it.kind != Kind.VALUE }.forEach { todo += it.name }
            while (todo.isNotEmpty()) { val n = todo.removeFirst(); if (!seen.add(n)) continue; byName[n]?.let { refs(it.expr, todo) } }
            byName.values.filter { it.kind == Kind.VALUE && it.name !in seen }.map { it.name }.toSet()
        }
        return Result(root, errors, ev.unresolved, orphans, needed && !streaming, LinkedHashMap(ev.store), stmts.map { it.name }.distinct())
    }

    private fun refs(n: Node, into: MutableCollection<String>) {
        when (n) {
            is Ref -> into += n.name
            is Arr -> n.items.forEach { refs(it, into) }
            is Obj -> n.entries.forEach { refs(it.second, into) }
            is Comp -> n.args.forEach { refs(it, into) }
            is Call -> n.args.forEach { refs(it, into) }
            is Bin -> { refs(n.l, into); refs(n.r, into) }
            is Un -> refs(n.e, into)
            is Tern -> { refs(n.c, into); refs(n.a, into); refs(n.b, into) }
            is Member -> refs(n.e, into)
            is Index -> { refs(n.e, into); refs(n.idx, into) }
            is Assign -> refs(n.e, into)
            else -> {}
        }
    }

    private class Evaluator(val lib: Library, val stmts: Map<String, Statement>, val user: Map<String, Any?>) {
        val store = LinkedHashMap<String, Any?>()
        val unresolved = LinkedHashSet<String>()
        val errors = ArrayList<Error>()
        private val stack = ArrayList<String>()
        private val scopes = ArrayList<Pair<String, Any?>>()
        private var current: String? = null

        fun initState(order: List<Statement>) {
            for (s in order) if (s.kind == Kind.STATE && stmts[s.name] === s) {
                if (s.name !in store) store[s.name] = norm(eval(s.expr, false))
            }
            user.forEach { (k, v) -> store[k] = v }
        }

        fun evalStatement(name: String): Any? {
            val s = stmts[name] ?: run { unresolved += name; return Unresolved }
            if (name in stack) { unresolved += name; return Unresolved }
            stack += name; val was = current; current = name
            try {
                return when (s.kind) {
                    Kind.QUERY -> (s.expr as Comp).args.getOrNull(2)?.let { norm(eval(it, false)) }
                    Kind.MUTATION -> linkedMapOf("status" to "idle", "data" to null, "error" to null)
                    else -> eval(s.expr, false)
                }
            } finally { stack.removeAt(stack.size - 1); current = was }
        }

        fun norm(v: Any?): Any? = if (v === Unresolved) null else v

        fun eval(n: Node, valuePos: Boolean): Any? = when (n) {
            is Lit -> n.v
            is Arr -> n.items.map { eval(it, true) }.filter { it !== Unresolved && it !== Dropped }
            is Obj -> LinkedHashMap<String, Any?>().also { m -> n.entries.forEach { (k, v) -> m[k] = norm(eval(v, false)).takeUnless { it === Dropped } } }
            is Ref -> scopes.lastOrNull { it.first == n.name }?.second ?: evalStatement(n.name)
            is StateRef -> { if (n.name !in store) store[n.name] = null; store[n.name] }
            is Assign -> eval(n.e, false).also { store[n.state] = norm(it) }
            is Comp -> component(n, valuePos)
            is Call -> call(n)
            is Un -> { val v = norm(eval(n.e, false)); if (n.op == T.NOT) !truthy(v) else -toNumber(v) }
            is Tern -> if (truthy(norm(eval(n.c, false)))) eval(n.a, valuePos) else eval(n.b, valuePos)
            is Bin -> binary(n)
            is Member -> member(norm(eval(n.e, false)), n.field)
            is Index -> index(norm(eval(n.e, false)), norm(eval(n.idx, false)))
        }

        private object Dropped

        private fun component(n: Comp, valuePos: Boolean): Any? {
            if (n.name == "Query" || n.name == "Mutation") { if (valuePos) { errors += Error("inline-reserved", current); return Dropped }; return null }
            if (n.name == "Action") return action(n.args)
            val params = lib.components[n.name] ?: run { errors += Error("unknown-component", current); return null }
            val props = LinkedHashMap<String, Any?>()
            n.args.forEachIndexed { i, a ->
                val p = params.getOrNull(i) ?: return@forEachIndexed
                if (p.bindable && a is StateRef) { if (a.name !in store) store[a.name] = null; props[p.name] = Binding(a.name); return@forEachIndexed }
                val v = eval(a, true)
                if (v != null && v !== Unresolved && v !== Dropped) props[p.name] = v
            }
            return Element(n.name, props)
        }

        private fun action(args: List<Node>): ActionList {
            val steps = ArrayList<ActionStep>()
            fun add(v: Any?) { when (v) { is ActionList -> steps += v.steps; is List<*> -> v.forEach(::add); else -> {} } }
            args.forEach { add(eval(it, false)) }
            return ActionList(steps)
        }

        private fun call(n: Call): Any? {
            val name = n.name
            fun arg(i: Int) = n.args.getOrNull(i)?.let { norm(eval(it, false)) }
            when (name) {
                "Set" -> return ActionList(listOf(ActionStep("Set", listOf((n.args.getOrNull(0) as? StateRef)?.name, arg(1)))))
                "Reset" -> return ActionList(listOf(ActionStep("Reset", n.args.mapNotNull { (it as? StateRef)?.name })))
                "Run" -> return ActionList(listOf(ActionStep("Run", listOf((n.args.getOrNull(0) as? Ref)?.name))))
                "ToAssistant" -> return ActionList(listOf(ActionStep("ToAssistant", n.args.indices.map { arg(it) })))
                "OpenUrl" -> return ActionList(listOf(ActionStep("OpenUrl", n.args.indices.map { arg(it) })))
                "Each" -> {
                    val arr = arg(0) as? List<*> ?: return emptyList<Any?>()
                    val v = arg(1) as? String ?: return emptyList<Any?>()
                    val tpl = n.args.getOrNull(2) ?: return emptyList<Any?>()
                    return arr.map { el -> scopes += v to el; try { norm(eval(tpl, true)) } finally { scopes.removeAt(scopes.size - 1) } }
                }
            }
            builtin(name, n.args.indices.map { arg(it) })?.let { return it.value }
            lib.actions[name]?.let { return ActionList(listOf(ActionStep(name, n.args.indices.map { arg(it) }))) }
            val params = lib.functions[name]
            val impl = lib.functionImpl[name]
            if (params == null || impl == null) { errors += Error("unknown-function", current); return null }
            val values = n.args.indices.map { arg(it) }
            params.forEachIndexed { i, p -> if (!p.optional && values.getOrNull(i) == null) return null }
            return runCatching { impl(values) }.getOrElse { errors += Error("runtime-error", current); null }
        }

        private fun binary(n: Bin): Any? {
            if (n.op == T.AND) { val l = norm(eval(n.l, false)); return if (!truthy(l)) l else norm(eval(n.r, false)) }
            if (n.op == T.OR) { val l = norm(eval(n.l, false)); return if (truthy(l)) l else norm(eval(n.r, false)) }
            val l = norm(eval(n.l, false)); val r = norm(eval(n.r, false))
            return when (n.op) {
                T.PLUS -> if (l is String || r is String) jsString(l) + jsString(r) else toNumber(l) + toNumber(r)
                T.MINUS -> toNumber(l) - toNumber(r)
                T.STAR -> toNumber(l) * toNumber(r)
                T.SLASH -> toNumber(r).let { d -> if (d == 0.0) 0.0 else toNumber(l) / d }
                T.PCT -> toNumber(r).let { d -> if (d == 0.0) 0.0 else toNumber(l) % d }
                T.EQEQ -> looseEq(l, r)
                T.NEQ -> !looseEq(l, r)
                T.GT -> toNumber(l) > toNumber(r)
                T.LT -> toNumber(l) < toNumber(r)
                T.GE -> toNumber(l) >= toNumber(r)
                T.LE -> toNumber(l) <= toNumber(r)
                else -> null
            }
        }
    }

    // ── Coercion (3.1, 3.2) and built-ins (3.3, 3.4) ─────────────────────────────────────────────────────────────
    fun truthy(v: Any?): Boolean = when (v) {
        null -> false
        is Boolean -> v
        is Double -> v != 0.0 && !v.isNaN()
        is Number -> v.toDouble() != 0.0
        is String -> v.isNotEmpty()
        else -> true
    }

    /** ECMA ToNumber; NaN where JS gives NaN (the spec's toNumber turns that into 0). */
    private fun jsNumber(v: Any?): Double = when (v) {
        null -> 0.0
        is Boolean -> if (v) 1.0 else 0.0
        is Number -> v.toDouble()
        is String -> v.trim().let { s ->
            when {
                s.isEmpty() -> 0.0
                s.startsWith("0x") || s.startsWith("0X") -> s.substring(2).toLongOrNull(16)?.toDouble() ?: Double.NaN
                s == "Infinity" || s == "+Infinity" -> Double.POSITIVE_INFINITY
                s == "-Infinity" -> Double.NEGATIVE_INFINITY
                Regex("[+-]?(\\d+\\.?\\d*|\\.\\d+)([eE][+-]?\\d+)?").matches(s) -> s.toDouble()
                else -> Double.NaN
            }
        }
        else -> Double.NaN
    }

    fun toNumber(v: Any?): Double = when (v) { is String, null, is Boolean, is Number -> jsNumber(v).let { if (it.isNaN()) 0.0 else it }; else -> 0.0 }

    fun numText(d: Double): String = when {
        d.isNaN() -> "NaN"
        d.isInfinite() -> if (d > 0) "Infinity" else "-Infinity"
        d == Math.floor(d) && Math.abs(d) < 1e21 -> d.toLong().toString()
        else -> d.toString().let { s -> if ("E" in s) java.math.BigDecimal(d).round(java.math.MathContext(17)).stripTrailingZeros().toString().lowercase().replace("e", "e+").replace("e+-", "e-") else s }
    }

    fun jsString(v: Any?): String = when (v) {
        null -> ""
        is Double -> numText(v)
        is Number -> numText(v.toDouble())
        is Boolean -> v.toString()
        is String -> v
        is List<*> -> v.joinToString(",") { jsString(it) }
        else -> "[object Object]"
    }

    private fun looseEq(a: Any?, b: Any?): Boolean = when {
        a == null || b == null -> a == null && b == null
        a is Number && b is Number -> a.toDouble() == b.toDouble()
        a is String && b is String -> a == b
        a is Boolean -> looseEq(if (a) 1.0 else 0.0, b)
        b is Boolean -> looseEq(a, if (b) 1.0 else 0.0)
        a is Number && b is String -> a.toDouble() == jsNumber(b)
        a is String && b is Number -> jsNumber(a) == b.toDouble()
        else -> a === b
    }

    fun member(o: Any?, field: String): Any? = when (o) {
        is List<*> -> if (field == "length") o.size.toDouble() else o.map { el -> when (el) { is Map<*, *> -> el[field]; is List<*> -> field.toIntOrNull()?.let { el.getOrNull(it) }; else -> null } }
        is Map<*, *> -> o[field]
        else -> null
    }

    private fun index(o: Any?, i: Any?): Any? = when {
        o == null || i == null -> null
        o is List<*> -> toNumber(i).toInt().let { k -> o.getOrNull(k) }
        o is Map<*, *> -> o[jsString(i)]
        else -> null
    }

    private fun path(o: Any?, field: String): Any? = if (field.isEmpty()) o else field.split('.').fold(o) { acc, k -> (acc as? Map<*, *>)?.get(k) }

    private val collator: Collator = Collator.getInstance(Locale.ENGLISH).apply { strength = Collator.TERTIARY }

    private class Boxed(val value: Any?)

    private fun builtin(name: String, a: List<Any?>): Boxed? {
        val arr = a.getOrNull(0) as? List<*>
        fun nums() = arr.orEmpty().map(::toNumber)
        fun eachNum(v: Any?, f: (Double) -> Double): Any? = if (v is List<*>) v.map { eachNum(it, f) } else f(toNumber(v))
        return Boxed(when (name) {
            "Count" -> (arr?.size ?: 0).toDouble()
            "First" -> arr?.firstOrNull()
            "Last" -> arr?.lastOrNull()
            "Sum" -> nums().sum()
            "Avg" -> nums().let { if (it.isEmpty()) 0.0 else it.sum() / it.size }
            "Min" -> nums().minOrNull() ?: 0.0
            "Max" -> nums().maxOrNull() ?: 0.0
            "Filter" -> {
                arr ?: return Boxed(emptyList<Any?>())
                val field = jsString(a.getOrNull(1)); val op = (a.getOrNull(2) as? String) ?: "=="; val want = a.getOrNull(3)
                arr.filter { el ->
                    val v = path(el, field)
                    when (op) {
                        "==" -> looseEq(v, want); "!=" -> !looseEq(v, want)
                        ">" -> toNumber(v) > toNumber(want); "<" -> toNumber(v) < toNumber(want)
                        ">=" -> toNumber(v) >= toNumber(want); "<=" -> toNumber(v) <= toNumber(want)
                        "contains" -> jsString(v).contains(jsString(want))
                        else -> false
                    }
                }
            }
            "Sort" -> {
                arr ?: return Boxed(a.getOrNull(0))
                val field = jsString(a.getOrNull(1)); val desc = a.getOrNull(2) == "desc"
                val cmp = Comparator<Any?> { x, y ->
                    val vx = path(x, field); val vy = path(y, field)
                    val nx = if (vx is Number) vx.toDouble() else if (vx is String) jsNumber(vx).takeIf { vx.isNotBlank() } else null
                    val ny = if (vy is Number) vy.toDouble() else if (vy is String) jsNumber(vy).takeIf { vy.isNotBlank() } else null
                    if (nx != null && ny != null && !nx.isNaN() && !ny.isNaN()) nx.compareTo(ny) else collator.compare(jsString(vx), jsString(vy))
                }
                arr.sortedWith(if (desc) cmp.reversed() else cmp)
            }
            "Round" -> { val d = toNumber(a.getOrNull(1)).toInt(); val m = Math.pow(10.0, d.toDouble()); eachNum(a.getOrNull(0)) { Math.floor(it * m + 0.5) / m } }
            "Abs" -> eachNum(a.getOrNull(0)) { Math.abs(it) }
            "Floor" -> eachNum(a.getOrNull(0)) { Math.floor(it) }
            "Ceil" -> eachNum(a.getOrNull(0)) { Math.ceil(it) }
            else -> return null
        })
    }
}
