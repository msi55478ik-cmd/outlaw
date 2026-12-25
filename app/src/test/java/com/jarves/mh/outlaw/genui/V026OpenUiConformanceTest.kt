package com.jarves.mh.outlaw.genui

import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 0.2.6 item 2: OpenUI Lang conformance, level 1 — the spec's own fixtures (spec/fixtures/1.0, MIT, copied unchanged under
 * src/test/resources/openui/fixtures): grammar, streaming (chunk by chunk, then the end of the stream, and as one batch),
 * entry, evaluation and state. Each case prints the canonical JSON (root, errors as {code, statementId}, unresolved,
 * orphans, incomplete, state) and is compared with the README's rules.
 */
class V026OpenUiConformanceTest {
    private val dir = listOf(File("src/test/resources/openui/fixtures"), File("app/src/test/resources/openui/fixtures")).first { it.isDirectory }

    private fun library(): OpenUi.Library {
        val j = JSONObject(dir.resolve("library.json").readText())
        val comps = j.getJSONObject("components").let { c -> c.keys().asSequence().map { c.getJSONObject(it).getString("signature") }.toList() }
        val fns = j.getJSONObject("functions").let { c -> c.keys().asSequence().map { c.getJSONObject(it).getString("signature").substringBefore(" →").substringBefore(" ->") }.toList() }
        val acts = j.getJSONObject("actions").let { c -> c.keys().asSequence().map { c.getJSONObject(it).getString("signature") }.toList() }
        return OpenUi.Library(j.optString("root").ifEmpty { null }, comps, fns, mapOf("Upper" to { a: List<Any?> -> (a[0] as? String)?.uppercase() }), acts)
    }

    private fun canon(v: Any?): Any? = when (v) {
        null -> JSONObject.NULL
        is OpenUi.Element -> JSONObject().put("type", v.type).put("props", JSONObject().also { p -> v.props.forEach { (k, x) -> if (x != null) p.put(k, canon(x)) } })
        is OpenUi.Binding -> JSONObject().put("\$binding", v.state)
        is OpenUi.ActionList -> JSONObject().put("actions", JSONArray(v.steps.map { s -> JSONObject().put("action", s.action).put("args", JSONArray(s.args.map(::canon))) }))
        is List<*> -> JSONArray(v.map(::canon))
        is Map<*, *> -> JSONObject().also { o -> v.forEach { (k, x) -> o.put(k.toString(), canon(x)) } }
        is Double -> if (v == Math.floor(v) && !v.isInfinite() && Math.abs(v) < 1e15) v.toLong() else v
        else -> v
    }

    private fun keys(o: JSONObject): Set<String> = o.keys().asSequence().toSet()

    /** Deep equality with numbers compared by value and object keys unordered. */
    private fun same(a: Any?, b: Any?): Boolean = when {
        a is JSONObject && b is JSONObject -> keys(a) == keys(b) && keys(a).all { same(a.get(it), b.get(it)) }
        a is JSONArray && b is JSONArray -> a.length() == b.length() && (0 until a.length()).all { same(a.get(it), b.get(it)) }
        a is Number && b is Number -> a.toDouble() == b.toDouble()
        else -> a == b
    }

    private fun check(case: File, r: OpenUi.Result): List<String> {
        val e = JSONObject(case.resolve("expected.json").readText())
        val bad = ArrayList<String>()
        val root = r.root?.let(::canon) ?: JSONObject.NULL
        if (!same(root, e.opt("root") ?: JSONObject.NULL)) bad += "root: $root"
        val errs = r.errors.map { it.code to it.statementId }.toMutableList()
        val want = e.optJSONArray("errors") ?: JSONArray()
        for (i in 0 until want.length()) {
            val w = want.getJSONObject(i); val code = w.getString("code"); val sid = w.optString("statementId").ifEmpty { null }
            val hit = errs.indexOfFirst { it.first == code && (sid == null || it.second == sid) }
            if (hit < 0) bad += "missing error $code/$sid" else errs.removeAt(hit)
        }
        if (errs.isNotEmpty()) bad += "extra errors $errs"
        fun set(k: String) = (e.optJSONArray(k) ?: JSONArray()).let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }
        if (set("unresolved") != r.unresolved) bad += "unresolved ${r.unresolved}"
        if (set("orphans") != r.orphans) bad += "orphans ${r.orphans}"
        if (e.optBoolean("incomplete") != r.incomplete) bad += "incomplete ${r.incomplete}"
        e.optJSONObject("state")?.let { s -> if (!same(s, canon(r.state))) bad += "state ${canon(r.state)}" }
        return bad
    }

    private fun run(case: File): List<String> {
        val lib = library()
        val chunks = case.resolve("chunks.json").takeIf { it.isFile }?.let { f -> JSONArray(f.readText()).let { a -> (0 until a.length()).map { a.getString(it) } } }
        if (chunks == null) return check(case, OpenUi.parse(case.resolve("input.oui").readText(), lib))
        val s = OpenUi.Stream(lib)
        chunks.forEach { s.push(it) }
        val streamed = check(case, s.end()).map { "streamed $it" }
        val batch = check(case, OpenUi.parse(chunks.joinToString(""), lib)).map { "batch $it" }
        return streamed + batch
    }

    @Test fun everyLevelOneCasePasses() {
        val cases = listOf("grammar", "streaming", "entry", "evaluation", "state").flatMap { d ->
            dir.resolve(d).listFiles().orEmpty().filter { it.isDirectory && it.resolve("expected.json").isFile }.sortedBy { it.name }
        }
        assertTrue("fixtures found: ${cases.size}", cases.size >= 30)
        val failures = cases.mapNotNull { c -> run(c).takeIf { it.isNotEmpty() }?.let { "${c.parentFile.name}/${c.name}: $it" } }
        assertEquals("OpenUI conformance failures:\n" + failures.joinToString("\n"), 0, failures.size)
    }

    @Test fun streamingRendersAfterEveryChunk() {
        val lib = library()
        val s = OpenUi.Stream(lib)
        val first = s.push("root = Stack([title, chart])\ntitle = Text(\"Ventes")
        assertEquals("the heading shows while its string is still open", "Ventes", ((first.root!!.props["children"] as List<*>)[0] as OpenUi.Element).props["text"])
        val second = s.push(" de la semaine\")\nchart = Metric(\"Total\", 12")
        assertEquals(2, (second.root!!.props["children"] as List<*>).size)
        assertEquals("a statement cut mid-call still renders", "Total", ((second.root!!.props["children"] as List<*>)[1] as OpenUi.Element).props["label"])
        s.push(")\n")
        val end = s.end()
        assertEquals(false, end.incomplete || end.errors.isNotEmpty())
    }

    @Test fun whatThePersonChoseSurvivesAReparse() {
        val s = OpenUi.Stream(library())
        s.push("\$week = \"s1\"\nroot = Stack([Text(\$week)])\n")
        s.userState["\$week"] = "s2"
        val r = s.end()
        assertEquals("s2", ((r.root!!.props["children"] as List<*>)[0] as OpenUi.Element).props["text"])
    }
}
