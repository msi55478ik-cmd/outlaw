package com.jarves.mh.outlaw.tool.builtin

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.tool.PolicyDecision
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolPolicy
import com.jarves.mh.outlaw.tool.web.HttpResponse
import java.io.File
import java.net.InetAddress
import java.nio.file.Files
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Lane MCP1 « MCP préinstallés »: the safety rules of every built-in server + one tool-surface check per server. */
class BuiltinMcpTest {
    private val tmp = Files.createTempDirectory("mcp1").toFile()
    private val project = File(tmp, "proj").apply { mkdirs() }
    private val ctx = ToolContext("run1", "p1", "proj", project, "")
    private var n = 0
    private fun call(name: String, json: String) = ToolCall("c${++n}", name, json)
    private fun j(vararg kv: Pair<String, Any?>) = JSONObject().apply { kv.forEach { (k, v) -> put(k, v) } }.toString()

    private class MemSecrets : McpSecrets {
        val m = HashMap<String, String>()
        override fun get(slot: String) = m[slot]
        override fun set(slot: String, secret: String?) { if (secret == null) m.remove(slot) else m[slot] = secret }
    }

    private val deps = BuiltinMcp.Deps(exec = null, memoryFile = File(tmp, "graph.json"), sql = object : SqlBackend {
        override fun query(db: File, sql: String, maxRows: Int) = JSONArray().put(JSONObject().put("sql", sql))
        override fun exec(db: File, sql: String) = "rows affected: 1"
    })
    private val tools = BuiltinMcp.tools(deps).associateBy { it.spec.name }
    private fun t(server: String, tool: String) = tools.getValue(com.jarves.mh.outlaw.tool.mcp.McpTool.wireName(server, tool))

    @After fun clean() { tmp.deleteRecursively() }

    @Test fun filesystemRefusesEveryEscape() = runBlocking {
        File(project, "ok.txt").writeText("a\nb\nc")
        File(tmp, "secret.txt").writeText("nope")
        val outside = File(tmp, "outside").apply { mkdirs() }
        File(outside, "s.txt").writeText("nope")
        Files.createSymbolicLink(File(project, "link").toPath(), outside.toPath())
        val read = t("filesystem", "read_text_file")
        for (p in listOf("../secret.txt", "/etc/passwd", "${tmp.path}/secret.txt", "link/s.txt", "~/x", "sub/../../secret.txt")) {
            val o = read.run(call(read.spec.name, j("path" to p)), ctx)
            assertTrue("$p must be refused", o.isError)
            assertFalse(o.content.contains("nope"))
        }
        val w = t("filesystem", "write_file")
        assertTrue(w.run(call(w.spec.name, j("path" to "link/new.txt", "content" to "x")), ctx).isError)
        assertFalse(File(outside, "new.txt").exists())
        assertTrue(w.run(call(w.spec.name, j("path" to "../new.txt", "content" to "x")), ctx).isError)
        assertEquals("b\nc", read.run(call(read.spec.name, j("path" to "ok.txt", "tail" to 2)), ctx).content)
        val mv = t("filesystem", "move_file")
        assertTrue(mv.run(call(mv.spec.name, j("source" to "ok.txt", "destination" to "../moved.txt")), ctx).isError)
        assertTrue(File(project, "ok.txt").exists())
    }

    @Test fun everyWriteToolAsksInDemanderAndIsRefusedInPlan() {
        val writes = setOf("write_file", "edit_file", "create_directory", "move_file", "create_entities", "create_relations", "add_observations",
            "delete_entities", "delete_observations", "delete_relations", "write_query", "create_table")
        val network = setOf("fetch", "search")
        for (tool in tools.values) {
            val name = tool.spec.name.substringAfterLast("__")
            when (name) {
                in writes -> assertNotEquals(name, ToolAccess.READ, tool.spec.access)
                in network -> assertEquals(name, ToolAccess.NETWORK, tool.spec.access)
                else -> assertEquals(name, ToolAccess.READ, tool.spec.access)
            }
            if (name in writes || name in network) {
                // « Demander » never auto-approves a write or a network call.
                assertEquals(name, PolicyDecision.Ask, ToolPolicy.decide(ProjectApprovalMode.DEMANDER, tool.spec.access))
            }
            // Plan refuses every write; network keeps the ToolPolicy table's « Règle de deux »: it asks in EVERY mode
            // (Plan, Demander and Auto), so nothing leaves the phone without a yes.
            if (name in writes) assertTrue(name, ToolPolicy.decide(ProjectApprovalMode.PLAN, tool.spec.access) is PolicyDecision.Refuse)
            if (name in network) for (m in ProjectApprovalMode.entries) assertEquals("$name/$m", PolicyDecision.Ask, ToolPolicy.decide(m, tool.spec.access))
        }
        assertTrue(GitServer.safeRef("main") && GitServer.safeRef("feature/x") && !GitServer.safeRef("--upload-pack=x") && !GitServer.safeRef("-f"))
    }

    private val resolver: (String) -> List<InetAddress> = { h ->
        when (h) { "pub.example" -> listOf(InetAddress.getByAddress(h, byteArrayOf(93, 184.toByte(), 216.toByte(), 34))); else -> listOf(InetAddress.getByName(h)) }
    }

    @Test fun fetchRefusesPrivateLoopbackAndLinkLocal() {
        for (h in listOf("127.0.0.1", "10.0.0.2", "192.168.1.1", "172.16.0.1", "169.254.169.254", "100.64.0.1", "0.0.0.0", "[::1]", "[fe80::1]", "[fd00::1]", "[::ffff:127.0.0.1]")) {
            assertTrue(h, AddressGuard.check("http://$h/x", resolver) != null)
        }
        assertNull(AddressGuard.check("https://pub.example/x", resolver))
        assertTrue(AddressGuard.check("file:///etc/passwd", resolver) != null)
        assertTrue(AddressGuard.check("http://user:pw@pub.example/", resolver) != null)
    }

    @Test fun fetchRefusesARedirectIntoAPrivateAddress() = runBlocking {
        val hops = ArrayList<String>()
        val f = SafeFetcher({ t, _ -> val url = t.url; hops += url; if (url.endsWith("robots.txt")) Hop(404, "", ByteArray(0), false) else Hop(302, "", ByteArray(0), false, "http://127.0.0.1:8080/admin") }, resolver)
        val r = f.get("https://pub.example/start", 1000)
        assertTrue(r is SafeFetcher.Result.Refused)
        assertFalse(hops.any { "127.0.0.1" in it })
    }

    @Test fun fetchRespectsRobotsAndPagesFor4G() = runBlocking {
        val robots = "User-agent: *\nDisallow: /private\nAllow: /private/ok\n"
        val f = SafeFetcher({ t, _ ->
            val url = t.url
            when {
                url.endsWith("/robots.txt") -> Hop(200, "text/plain", robots.toByteArray(), false)
                else -> Hop(200, "text/plain", "x".repeat(12_000).toByteArray(), false)
            }
        }, resolver)
        assertTrue(f.get("https://pub.example/private/a", 1000) is SafeFetcher.Result.Refused)
        assertTrue(f.get("https://pub.example/private/ok", 1000) is SafeFetcher.Result.Ok)
        val tool = FetchServer.Fetch(f)
        val o = tool.run(call(tool.spec.name, j("url" to "https://pub.example/page")), ctx)
        assertFalse(o.isError)
        assertTrue(o.content.contains("start_index=5000"))
        assertFalse(RobotsTxt.parse("User-agent: outlaw\nDisallow: /\n").allowed("/a"))
    }

    @Test fun remotePresetsAreOffByDefaultAndTokensNeverPrinted() {
        val s = BuiltinMcpSettings(File(tmp, "s.json"), MemSecrets())
        assertTrue(RemotePresets.servers(s).isEmpty())
        RemotePresets.all.forEach { assertFalse(s.remoteOn(it.id)) }
        BuiltinMcp.ids.forEach { assertTrue(s.builtinOn(it)) }
        assertTrue(s.githubReadOnly())
        s.setRemote("github", true)
        assertTrue("GitHub needs a token", RemotePresets.servers(s).isEmpty())
        s.secrets.set(RemotePresets.secretSlot(RemotePresets.GITHUB), "ghp_SECRET123")
        val gh = RemotePresets.servers(s).single()
        assertEquals("Bearer ghp_SECRET123", gh.headers["Authorization"])
        assertEquals("true", gh.headers["X-MCP-Readonly"])
        assertFalse(gh.toString().contains("SECRET123"))
        assertFalse(File(tmp, "s.json").readText().contains("SECRET123"))
        s.setRemote("deepwiki", true)
        assertEquals(2, RemotePresets.servers(s).size)
    }

    @Test fun searchKeyNeverLeavesInTextOrCard() = runBlocking {
        val key = "BSA-key-42"
        val tool = KeyedSearchTool({ SearchProvider.BRAVE to key }, { _, _, h ->
            assertEquals(key, h["X-Subscription-Token"])
            HttpResponse(200, "application/json", """{"web":{"results":[{"title":"T","url":"https://a.b","description":"echo $key"}]}}""".toByteArray(), false, "")
        })
        val o = tool.run(call(tool.spec.name, j("query" to "kotlin")), ctx)
        assertFalse(o.content.contains(key))
        assertTrue(o.content.contains("https://a.b"))
        assertFalse(tool.preview(call(tool.spec.name, j("query" to "kotlin")), ctx).toString().contains(key))
        val failing = KeyedSearchTool({ SearchProvider.BRAVE to key }, { _, _, _ -> throw java.io.IOException("bad token $key") })
        assertFalse(failing.run(call(tool.spec.name, j("query" to "x")), ctx).content.contains(key))
    }

    @Test fun memoryGraphRoundTripsAndStaysBounded() = runBlocking {
        val g = KnowledgeGraph(File(tmp, "g.json"), maxChars = 400)
        val tools = MemoryServer.tools(g).associateBy { it.spec.name.substringAfterLast("__") }
        val ce = tools.getValue("create_entities")
        assertFalse(ce.run(call(ce.spec.name, """{"entities":[{"name":"Guest","entityType":"person","observations":["parle français"]}]}"""), ctx).isError)
        val sn = tools.getValue("search_nodes")
        assertTrue(sn.run(call(sn.spec.name, j("query" to "français")), ctx).content.contains("Guest"))
        val ao = tools.getValue("add_observations")
        val big = JSONArray((1..10).map { "observation numéro $it assez longue pour remplir" })
        assertTrue(ao.run(call(ao.spec.name, JSONObject().put("observations", JSONArray().put(JSONObject().put("entityName", "Guest").put("contents", big))).toString()), ctx).isError)
        assertEquals(1, g.load().first.single().observations.size)
    }

    @Test fun sqliteReadQueryTakesOnlyReads() = runBlocking {
        assertTrue(SqlGuard.isReadOnly("SELECT * FROM t"))
        assertTrue(SqlGuard.isReadOnly("PRAGMA table_info(t)"))
        for (q in listOf("DELETE FROM t", "SELECT 1; DROP TABLE t", "WITH x AS (SELECT 1) DELETE FROM t", "ATTACH 'x' AS y", "PRAGMA journal_mode=WAL", "INSERT INTO t VALUES(1)")) assertFalse(q, SqlGuard.isReadOnly(q))
        assertTrue(SqlGuard.isCreateTable("CREATE TABLE a(x)"))
        File(project, "app.db").writeText("")
        val rq = t("sqlite", "read_query")
        assertTrue(rq.run(call(rq.spec.name, j("db" to "app.db", "query" to "DELETE FROM t")), ctx).isError)
        assertFalse(rq.run(call(rq.spec.name, j("db" to "app.db", "query" to "SELECT 1")), ctx).isError)
        assertTrue(rq.run(call(rq.spec.name, j("db" to "../x.db", "query" to "SELECT 1")), ctx).isError)
        val wq = t("sqlite", "write_query")
        assertTrue(wq.run(call(wq.spec.name, j("db" to "app.db", "query" to "SELECT 1")), ctx).isError)
    }

    @Test fun timeAndThinking() = runBlocking {
        val clock = Clock.fixed(Instant.parse("2026-10-17T12:00:00Z"), ZoneOffset.UTC)
        val conv = TimeServer.tools(clock).last()
        val o = JSONObject(conv.run(call(conv.spec.name, j("source_timezone" to "Africa/Abidjan", "time" to "10:00", "target_timezone" to "Europe/Paris")), ctx).content)
        assertTrue(o.getJSONObject("target").getString("datetime").startsWith("2026-10-17T12:00"))
        assertEquals("+2h", o.getString("time_difference"))
        val th = ThinkingServer.tools().single()
        val r = JSONObject(th.run(call(th.spec.name, j("thought" to "a", "nextThoughtNeeded" to true, "thoughtNumber" to 1, "totalThoughts" to 2)), ctx).content)
        assertEquals(1, r.getInt("thoughtHistoryLength"))
    }

    @Test fun toolSurfacePerServer() {
        val names = tools.keys.map { it.removePrefix("mcp__") }.toSet()
        val expected = listOf(
            "filesystem__read_text_file", "filesystem__read_multiple_files", "filesystem__list_directory", "filesystem__search_files", "filesystem__get_file_info",
            "filesystem__list_allowed_directories", "filesystem__write_file", "filesystem__edit_file", "filesystem__create_directory", "filesystem__move_file",
            "fetch__fetch", "memory__read_graph", "memory__search_nodes", "memory__open_nodes", "sequential-thinking__sequentialthinking",
            "time__get_current_time", "time__convert_time", "sqlite__read_query", "sqlite__write_query", "sqlite__create_table", "sqlite__list_tables",
            "sqlite__describe_table", "web-search__search",
        )
        expected.forEach { assertTrue(it, it in names) }
        assertTrue(tools.keys.all { it.length <= 64 && it.matches(Regex("[A-Za-z0-9_-]+")) })
        assertEquals(8, BuiltinMcp.ids.size)
    }
}
