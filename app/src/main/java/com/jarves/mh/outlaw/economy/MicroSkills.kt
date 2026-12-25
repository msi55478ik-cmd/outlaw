/*
 * Portions adapted from Microsoft TokenEconomizer (https://github.com/microsoft/TokenEconomizer, main of 2026-10-31;
 * paper arXiv 2610.22732), Copyright the TokenEconomizer authors, licensed under the Apache License, Version 2.0
 * (http://www.apache.org/licenses/LICENSE-2.0). Ported to Kotlin and changed for Outlaw: only the two LLM-free fact families that matter on a phone (FormRepair, EnvValue) are ported, over Outlaw's shell tool; a versioned interpreter (`python3`) may repair the unversioned one (`python`), which Ubuntu on the phone ships without; learned facts live in the app's files (never in the person's repository) and are added to the run's context as one short block; a value that may be a secret is never learned (the fact keeps the variable's name only).
 * See THIRD_PARTY_NOTICES.
 */
package com.jarves.mh.outlaw.economy

import org.json.JSONArray
import org.json.JSONObject

/** microskills/observe.py, reduced: one shell command → what it tried to do (intent), how (form), and how it ended. */
object CommandObserver {
    data class Obs(
        val call: Int,
        val intent: String,
        val form: String,
        /** An environment error class (FORM_ERRORS), "ran" (exit 0), or "failed". */
        val outcome: String,
        val testsRan: Boolean,
        /** `VAR=value` set in front of the command (its form leaves them out). */
        val env: Map<String, String>,
        /** Environment variables the output asks for by name. */
        val need: List<String>,
        val ok: Boolean,
    )

    private val INTERPRETERS = setOf("python", "python2", "python3", "pypy", "pypy3", "node", "nodejs", "deno", "bun", "tsx", "ts-node", "ruby", "perl", "php", "Rscript", "julia", "lua", "elixir")
    private val RUNNER_HEADS = setOf("pytest", "py.test", "tox", "nox", "nosetests", "trial", "jest", "vitest", "mocha", "playwright", "cypress", "ava", "karma", "rspec", "phpunit", "ctest", "bats")
    private val RUNNER_MODULES = setOf("pytest", "unittest", "nose", "django", "tox", "nox")
    private val PACKAGE_TOOLS = setOf("pip", "pip3", "conda", "mamba", "poetry", "pipenv", "uv", "apt", "apt-get", "npm", "yarn", "pnpm", "corepack", "gem", "bundle", "composer", "cargo", "go", "mvn", "gradle", "dotnet", "rustup", "pyenv", "nvm", "asdf")
    private val TASK_HEADS = setOf("make", "npm", "yarn", "pnpm", "cargo", "go", "mvn", "gradle", "gradlew", "dotnet", "mix", "swift", "rake")
    private val BUILD_HEADS = setOf("make", "cmake", "ninja", "bazel", "tsc", "eslint", "prettier", "ruff", "flake8", "pylint", "mypy", "pyright", "black", "isort", "golangci-lint", "gcc", "g++", "clang", "javac", "webpack", "vite")
    private val BUILD_SUBS = setOf("build", "check", "compile", "lint", "vet", "typecheck", "type-check", "clippy", "package", "verify", "fmt", "format", "assemble", "assembleDebug")
    private val RUN_SCRIPT_HEADS = setOf("npm", "yarn", "pnpm", "bun")
    private val PREFIX_HEADS = setOf("sudo", "env", "time", "exec", "nice", "nohup", "timeout")
    private val VERSIONED = Regex("""^(?:python|node)\d(?:\.\d+)?$""")
    private val ASSIGN = Regex("""^([A-Za-z_][A-Za-z0-9_]*)=(['"]?)([^'"\s]*)\2$""")

    /** observe.py ERROR_CLASSES (the environment's errors, not the code's); first match names the class. */
    private val ERROR_CLASSES = listOf(
        "module_missing" to Regex("ModuleNotFoundError|No module named|Cannot find module|ERR_MODULE_NOT_FOUND", RegexOption.IGNORE_CASE),
        "command_missing" to Regex("command not found|: not found\\b|is not recognized", RegexOption.IGNORE_CASE),
        "script_missing" to Regex("can't open file .*No such file or directory", RegexOption.IGNORE_CASE),
        "permission_denied" to Regex("Permission denied|EACCES", RegexOption.IGNORE_CASE),
        "usage_error" to Regex("(?m)^usage:|unrecognized arguments|no such option|error: argument|unknown option", RegexOption.IGNORE_CASE),
    )
    val FORM_ERRORS = ERROR_CLASSES.map { it.first }.toSet()
    private val LOADED = Regex("""\bRan [1-9]\d* tests?\b|\b[1-9]\d* (?:passed|failed|passing|failing)\b|\bcollected [1-9]\d* items?\b""")
    private val LOADED_GENERIC = Regex("""^ok\s+\S+\s+[\d.]+s\b|^--- (?:PASS|FAIL)\b|\btest result: (?:ok|FAILED)\b|\b[1-9]\d* examples?, \d+ failures?\b|\b(?:Passed|Failed)!\s+-|\bTests run: [1-9]\d*|\b[1-9]\d* tests? completed\b""", RegexOption.MULTILINE)
    private val ENV_NEED = Regex("""environment variable\s+['"`]?([A-Z][A-Z0-9_]{2,})""")

    fun errorClass(output: String): String? = ERROR_CLASSES.firstOrNull { it.second.containsMatchIn(output) }?.first

    /**
     * The observation of one shell call, or null when it is not one Outlaw learns from: a compound command (several
     * segments that each do something — the outcome cannot be pinned on one), a pass-through, or an unknown head.
     */
    fun observe(call: Int, command: String, output: String, ok: Boolean): Obs? {
        val segs = command.split(Regex("""&&|\|\||;|\n""")).map { it.trim() }.filter { it.isNotEmpty() }
            .map { it.split('|').first().trim() }
            .filterNot { s -> s.startsWith("cd ") || s == "cd" || s.startsWith("echo ") || s.startsWith("export ") || s.startsWith("source ") || s.startsWith(". ") }
        if (segs.size != 1) return null
        var tokens = segs.single().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val env = LinkedHashMap<String, String>()
        while (tokens.isNotEmpty()) {
            val m = ASSIGN.matchEntire(tokens.first())
            if (m != null) { env[m.groupValues[1]] = m.groupValues[3]; tokens = tokens.drop(1); continue }
            val h = tokens.first()
            if (h in PREFIX_HEADS) {
                tokens = tokens.drop(1)
                if (h == "timeout" || h == "nice") tokens = tokens.dropWhile { it.startsWith("-") || it.first().isDigit() }
                continue
            }
            break
        }
        if (tokens.isEmpty()) return null
        val head = tokens.first()
        val base = head.substringAfterLast('/')
        val rest = tokens.drop(1)
        val (intent, form) = classify(head, base, rest) ?: return null
        val outcome = if (ok) "ran" else errorClass(output) ?: "failed"
        val testsRan = intent == "run_tests" && (LOADED.containsMatchIn(output) || LOADED_GENERIC.containsMatchIn(output))
        val need = if (ok) emptyList() else ENV_NEED.findAll(output).map { it.groupValues[1] }.distinct().toList()
        return Obs(call, intent, form, outcome, testsRan, env, need, ok)
    }

    private fun classify(head: String, base: String, rest: List<String>): Pair<String, String>? {
        if (base in INTERPRETERS || VERSIONED.matches(base)) {
            if (rest.isNotEmpty() && rest.all { it in setOf("--version", "-V", "-VV", "-v") }) return null
            val m = rest.indexOf("-m")
            if (m >= 0 && m + 1 < rest.size && rest[m + 1] in RUNNER_MODULES) return "run_tests" to "$head -m ${rest[m + 1]}"
            return "run_interpreter" to head
        }
        if (base in RUNNER_HEADS) return "run_tests" to head
        if (base in RUN_SCRIPT_HEADS && rest.size > 1 && rest[0] == "run") {
            val kind = rest[1].substringBefore(':')
            if (kind == "test") return "run_tests" to "$head run ${rest[1]}"
            if (kind in BUILD_SUBS) return "run_build" to "$head run ${rest[1]}"
        }
        if (base in TASK_HEADS && rest.isNotEmpty() && rest[0] == "test") return "run_tests" to "$head test"
        if (base in TASK_HEADS && rest.isNotEmpty() && rest[0] in BUILD_SUBS) return "run_build" to "$head ${rest[0]}"
        if (base in BUILD_HEADS) return "run_build" to head
        if (base in PACKAGE_TOOLS) {
            if (rest.firstOrNull() in setOf("install", "download", "add", "ci")) return null // a fetch, not a form
            return "package_tool" to head
        }
        return null
    }

    /** observe.py form_failed: the way the command was CALLED fails here (not a runner rejecting its arguments). */
    fun formFailed(o: Obs): Boolean = o.outcome in FORM_ERRORS && !(o.intent == "run_tests" && o.outcome == "usage_error")
    /** observe.py form_worked: it ran — and a test run showed tests running. */
    fun formWorked(o: Obs): Boolean = o.outcome == "ran" && (o.intent != "run_tests" || o.testsRan)
    /** envfacts.py typed_ok: it worked exactly as typed, no `VAR=value` helped. */
    fun typedOk(o: Obs): Boolean = formWorked(o) && o.env.isEmpty()
    /** observe.py is_bare: no explicit path and no activation in the head. */
    fun isBare(form: String): Boolean {
        val h = form.substringBefore(' ')
        return '/' !in h && " activate " !in form && " run " !in form && !form.startsWith("npx ")
    }
}

/** microskills/lifecycle.py, constant for constant. */
class Lifecycle(val key: String, val high: Boolean, val drift: Boolean = false) {
    var state = "CANDIDATE"
    val confirms = ArrayList<Int>()
    val contradicts = ArrayList<Int>()
    var fireNum = 0
    var fireDen = 0

    fun score(now: Int): Double =
        confirms.sumOf { Math.pow(GAMMA, (now - it).toDouble()) } - LAMBDA * contradicts.sumOf { Math.pow(GAMMA, (now - it).toDouble()) }

    fun firingRate(): Double = if (fireDen == 0) 0.0 else fireNum.toDouble() / fireDen

    /** ACTIVE and clears the firing gate: goes into the block. */
    fun injectable(): Boolean = state == "ACTIVE" && fireDen >= FIRE_MIN_N && firingRate() >= FIRE_GATE

    fun update(now: Int, verdict: String?, fired: Boolean, exercised: Boolean) {
        if (exercised) { fireDen++; if (fired) fireNum++ }
        when (verdict) { "confirm" -> confirms += now; "contradict" -> contradicts += now }
        if (state == "CANDIDATE") {
            if (confirms.size >= K_PROMOTE) state = "ACTIVE"
        } else if (state == "ACTIVE") {
            val hard = high && verdict == "contradict" && HARD_KILL
            if (hard || score(now) < SCORE_FLOOR) state = "RETIRED"
        }
    }

    fun toJson(): JSONObject = JSONObject().put("key", key).put("high", high).put("state", state)
        .put("confirms", JSONArray(confirms)).put("contradicts", JSONArray(contradicts)).put("fireNum", fireNum).put("fireDen", fireDen)

    companion object {
        const val K_PROMOTE = 3
        const val GAMMA = 0.8
        const val LAMBDA = 5.0
        const val SCORE_FLOOR = 0.0
        const val HARD_KILL = true
        const val FIRE_GATE = 0.40
        const val FIRE_MIN_N = 4

        fun fromJson(o: JSONObject): Lifecycle = Lifecycle(o.getString("key"), o.optBoolean("high")).apply {
            state = o.optString("state", "CANDIDATE")
            o.optJSONArray("confirms")?.let { a -> for (i in 0 until a.length()) confirms += a.getInt(i) }
            o.optJSONArray("contradicts")?.let { a -> for (i in 0 until a.length()) contradicts += a.getInt(i) }
            fireNum = o.optInt("fireNum"); fireDen = o.optInt("fireDen")
        }
    }
}

/**
 * microskills/envfacts.py, FormRepair and EnvValue: facts learned for free from recurring failures, one session (one
 * Outlaw run) at a time. A fact is a CANDIDATE until three sessions confirm it, then injected only while the waste it
 * prevents keeps occurring — or keeps being prevented — in at least 40 % of the sessions that exercise it (over four).
 */
class EnvFacts(
    private val facts: LinkedHashMap<String, Fact> = LinkedHashMap(),
    var now: Int = 0,
    /** v25: the facts the person deleted from the project's Mémoire: never learned again (the screen keeps its word). */
    private val gone: LinkedHashSet<String> = LinkedHashSet(),
) {
    class Fact(val id: String, val family: String, val params: JSONObject, val life: Lifecycle) {
        fun claim(): String {
            return when (family) {
                "form_repair" -> {
                    val b = workingForm() ?: return ""
                    val e = best(params.optJSONObject("error_counts")) ?: "module_missing"
                    "`${params.getString("a")} …` fails here with ${ERROR_PHRASE[e] ?: e}; `$b …` works."
                }
                "env_value" -> {
                    val v = params.getString("var")
                    if (params.optBoolean("secret")) "Code that imports the project needs `$v` set here (a private value: ask the person, keep it out of files)."
                    else best(params.optJSONObject("good"))?.let { g -> "Code that imports the project needs `$v` set here: `$v=$g` works." } ?: ""
                }
                else -> ""
            }
        }

        /** envfacts.py working_form: the repairing form with the best record (worked as typed less failed). */
        fun workingForm(): String? {
            val c = params.optJSONObject("b_counts") ?: return null
            val bad = params.optJSONObject("b_fails") ?: JSONObject()
            return c.keys().asSequence().map { it to (c.optInt(it) - bad.optInt(it)) }.filter { it.second > 0 }
                .maxWithOrNull(compareBy<Pair<String, Int>>({ it.second }, { c.optInt(it.first) }))?.first
        }

        fun toJson(): JSONObject = JSONObject().put("id", id).put("family", family).put("params", params).put("life", life.toJson())
    }

    fun all(): List<Fact> = facts.values.toList()

    /** v25: what the project's Mémoire shows — the facts that held up (ACTIVE) and read as a claim. */
    fun learned(): List<Fact> = facts.values.filter { it.life.state == "ACTIVE" && it.claim().isNotEmpty() }

    /** v25: the person deletes [id] from the project's Mémoire: gone now, and never learned again. */
    fun forget(id: String): Boolean {
        val removed = facts.remove(id) != null
        if (id.isNotEmpty()) { gone += id; while (gone.size > GONE_MAX) gone.remove(gone.first()) }
        return removed
    }

    /** The block for the next session (MAX_FACTS facts, MAX_CHARS characters), lint-checked; empty when none qualifies. */
    fun injectable(): List<Fact> = facts.values.filter { it.life.injectable() }.filter { f -> f.claim().let { it.isNotEmpty() && !LINT.containsMatchIn(it) } }
        .sortedByDescending { it.life.firingRate() }.take(MAX_FACTS)
        .let { list -> var total = HEADER.length; list.takeWhile { f -> total += f.claim().length + 3; total <= MAX_CHARS } }

    /** Folds one finished session; [injected] are the fact ids that were in its context. */
    fun update(obs: List<CommandObserver.Obs>, injected: Set<String>) {
        now++
        val byIntent = obs.groupBy { it.intent }
        for (intent in listOf("run_interpreter", "run_tests", "run_build", "package_tool")) {
            val seq = byIntent[intent].orEmpty()
            var fails = seq.filter(CommandObserver::formFailed)
            if (intent !in setOf("run_tests", "run_build")) fails = fails.filter { CommandObserver.isBare(it.form) }
            for (a in fails) {
                if (seq.none { o -> CommandObserver.typedOk(o) && o.call > a.call && repairs(o.form, a.form, intent) }) continue
                val fid = "form_repair:$intent:${a.form}"
                if (fid in gone) continue
                val f = facts.getOrPut(fid) {
                    Fact(fid, "form_repair", JSONObject().put("intent", intent).put("a", a.form).put("b_counts", JSONObject()).put("error_counts", JSONObject()), Lifecycle(fid, high = false))
                }
                bump(f.params.getJSONObject("error_counts"), a.outcome)
            }
            val ok = seq.filter(CommandObserver::typedOk).map { it.form }.toSet()
            val failed = seq.filter { CommandObserver.formFailed(it) && it.env.isEmpty() }.map { it.form }.toSet() - ok
            facts.values.filter { it.family == "form_repair" && it.params.getString("intent") == intent }.forEach { f ->
                ok.filter { repairs(it, f.params.getString("a"), intent) }.forEach { bump(f.params.getJSONObject("b_counts"), it) }
                val bf = f.params.optJSONObject("b_fails") ?: JSONObject().also { f.params.put("b_fails", it) }
                val bc = f.params.getJSONObject("b_counts")
                failed.filter { bc.has(it) }.forEach { bump(bf, it) }
            }
        }
        facts.values.filter { it.family == "form_repair" }.forEach { f ->
            val intent = f.params.getString("intent")
            val aForm = f.params.getString("a")
            val seq = byIntent[intent].orEmpty()
            val exercised = seq.isNotEmpty()
            val aFailed = seq.any { it.form == aForm && CommandObserver.formFailed(it) }
            val bForms = f.params.getJSONObject("b_counts").keys().asSequence().toSet()
            val bRan = seq.any { it.form in bForms && CommandObserver.formWorked(it) } || seq.any { CommandObserver.formWorked(it) && !CommandObserver.isBare(it.form) }
            val aRunnerOk = byIntent["run_tests"].orEmpty().any { it.form == aForm && CommandObserver.formWorked(it) }
            val fired = aFailed || (f.id in injected && bRan && !aFailed)
            val verdict = when {
                aFailed || (bRan && !aRunnerOk) -> "confirm"
                aRunnerOk -> "contradict"
                else -> null
            }
            fold(f, verdict, fired, exercised)
        }
        // EnvValue: a variable the code asks for, and the value that satisfied it.
        obs.forEachIndexed { i, c ->
            for (v in c.need) {
                val later = obs.drop(i + 1).filter { v in it.env }
                val good = later.filter { it.ok && v !in it.need }.map { it.env.getValue(v) }
                if (good.isEmpty()) continue
                val fid = "env_value:$v"
                if (fid in gone) continue
                // RV-v24 MUST 3: a value that may be a secret is never learned nor kept: the fact keeps the name only.
                val secret = secretLike(v, good.first())
                val f = facts.getOrPut(fid) {
                    Fact(fid, "env_value", JSONObject().put("var", v).put("good", JSONObject()).put("bad", JSONObject()).put("secret", secret), Lifecycle(fid, high = false))
                }
                if (secret || f.params.optBoolean("secret")) { f.params.put("secret", true); f.params.put("good", JSONObject()) }
                else bump(f.params.getJSONObject("good"), good.first())
            }
        }
        facts.values.filter { it.family == "env_value" }.forEach { f ->
            val v = f.params.getString("var")
            val secret = f.params.optBoolean("secret")
            val good = best(f.params.optJSONObject("good"))
            val asked = obs.any { v in it.need }
            // A name-only fact: any value that let the command run confirms it; nothing about a value can contradict it.
            val goodOk = obs.any { (if (secret) v in it.env && v !in it.need else it.env[v] == good) && it.ok }
            val goodFailed = !secret && obs.any { it.env[v] == good && v in it.need }
            val exercised = asked || obs.any { v in it.env }
            val fired = asked || (f.id in injected && goodOk)
            fold(f, if (goodFailed) "contradict" else if (goodOk) "confirm" else null, fired, exercised)
        }
    }

    /** envfacts.py fold: a FormRepair contradiction counts only after CONTRADICT_STREAK exercised sessions in a row. */
    private fun fold(f: Fact, verdict0: String?, fired: Boolean, exercised: Boolean) {
        var verdict = verdict0
        if (f.family == "form_repair" && exercised) {
            val streak = if (verdict == "contradict") f.params.optInt("contra_streak") + 1 else 0
            f.params.put("contra_streak", streak)
            if (verdict == "contradict" && streak < CONTRADICT_STREAK) verdict = null
        }
        f.life.update(now, verdict, fired, exercised)
        if (verdict == "contradict" && f.life.high && f.life.state == "CANDIDATE") f.life.state = "RETIRED"
    }

    fun toJson(): JSONObject = JSONObject().put("now", now).put("facts", JSONArray().apply { facts.values.forEach { put(it.toJson()) } })
        .put("gone", JSONArray(gone.toList()))

    companion object {
        const val MAX_FACTS = 4
        /** envfacts.py MAX_TOKENS 150 at ~4 characters a token. */
        const val MAX_CHARS = 600
        const val CONTRADICT_STREAK = 2
        const val GONE_MAX = 200
        const val HEADER = "Environment facts learned from earlier sessions in this project:"
        /** envfacts.py _LINT_RE: a fact never reads as completion or verification advice. */
        private val LINT = Regex("""\b(skip|no need|don'?t|do not|stop|done|completed?|finish(?:ed)?|verify|verification|instead of (?:running|testing))\b""", RegexOption.IGNORE_CASE)
        private val ERROR_PHRASE = mapOf(
            "module_missing" to "ModuleNotFoundError", "command_missing" to "command not found", "script_missing" to "a file-not-found error",
            "usage_error" to "a usage error", "permission_denied" to "permission denied",
        )

        /**
         * envfacts.py _repairs: another form — and outside test runs and builds, not a bare one (only a fuller spelling
         * repairs a bare interpreter or package tool). Outlaw: a versioned interpreter repairs the unversioned one too.
         */
        fun repairs(form: String, aForm: String, intent: String): Boolean {
            if (form == aForm) return false
            if (intent in setOf("run_tests", "run_build") || !CommandObserver.isBare(form)) return true
            return intent == "run_interpreter" && form.startsWith(aForm) && form.removePrefix(aForm).matches(Regex("""\d(\.\d+)?"""))
        }

        private val SECRET_NAME = Regex("""key|token|secret|pass|pwd|auth|cred|private|session|cookie|pin|cert|salt|sig""", RegexOption.IGNORE_CASE)

        /** A variable whose name or value looks like a credential: never learned, never written anywhere. */
        fun secretLike(name: String, value: String): Boolean =
            SECRET_NAME.containsMatchIn(name) || com.jarves.mh.outlaw.context.SecretRedaction.redact("$name=$value") != "$name=$value"

        /** The params a fact of [family] cannot do without (RV-v24 SHOULD 4: a malformed fact is dropped, not fatal). */
        private fun valid(family: String, p: JSONObject): Boolean = when (family) {
            "form_repair" -> p.optString("intent").isNotEmpty() && p.optString("a").isNotEmpty() && p.optJSONObject("b_counts") != null && p.optJSONObject("error_counts") != null
            "env_value" -> p.optString("var").isNotEmpty() && p.optJSONObject("good") != null &&
                (p.optBoolean("secret") && p.optJSONObject("good")!!.length() == 0 ||
                    !p.optBoolean("secret") && p.optJSONObject("good")!!.keys().asSequence().none { secretLike(p.optString("var"), it) })
            else -> false
        }

        private fun bump(o: JSONObject, k: String) { o.put(k, o.optInt(k) + 1) }
        internal fun best(o: JSONObject?): String? = o?.keys()?.asSequence()?.maxByOrNull { o.optInt(it) }

        fun fromJson(o: JSONObject?): EnvFacts {
            if (o == null) return EnvFacts()
            val map = LinkedHashMap<String, Fact>()
            o.optJSONArray("facts")?.let { a ->
                for (i in 0 until a.length()) runCatching {
                    val f = a.getJSONObject(i)
                    val fact = Fact(f.getString("id"), f.getString("family"), f.getJSONObject("params"), Lifecycle.fromJson(f.getJSONObject("life")))
                    if (valid(fact.family, fact.params)) map[fact.id] = fact
                }
            }
            val gone = LinkedHashSet<String>()
            o.optJSONArray("gone")?.let { a -> for (i in 0 until a.length()) a.optString(i).takeIf { it.isNotEmpty() }?.let(gone::add) }
            gone.forEach { map.remove(it) }
            return EnvFacts(map, o.optInt("now"), gone)
        }
    }
}
