package com.jarves.mh.outlaw.devtools

import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.tool.HostProcessLauncher
import com.jarves.mh.outlaw.tool.ToolTestKit
import com.jarves.mh.outlaw.tool.accessFor
import com.jarves.mh.tools.impl.ExecResult
import java.io.ByteArrayInputStream
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class LspDiagnosticsTest {
    private val kit = ToolTestKit()

    @After fun tearDown() = kit.close()

    @Test fun kotlinCompilerLinesAreParsedRelativeToTheProject() {
        val out = """
            > Task :app:compileDebugKotlin FAILED
            e: file:///workspace/proj/app/src/main/java/a/Main.kt:12:5 Unresolved reference 'foo'.
            w: file:///workspace/proj/app/src/main/java/a/Util.kt:3:1 Parameter 'x' is never used
            e: /workspace/proj/app/build.gradle.kts: (7, 9): Unresolved reference: android
            FAILURE: Build failed with an exception.
        """.trimIndent()
        val d = LspDiagnostics.parseKotlinc(out, "/host/proj", "/workspace/proj")
        assertEquals(3, d.size)
        assertEquals(Diagnostic("app/src/main/java/a/Main.kt", 12, 5, Diagnostic.Severity.ERROR, "Unresolved reference 'foo'.", "kotlinc"), d[0])
        assertEquals(Diagnostic.Severity.WARNING, d[1].severity)
        assertEquals("app/build.gradle.kts", d[2].path)
        assertEquals(7, d[2].line)
    }

    @Test fun tscAndRuffOutputsParse() {
        val t = LspDiagnostics.parseTsc("src/cart.ts(3,7): error TS2322: Type 'string' is not assignable to type 'number'.\nnoise")
        assertEquals(1, t.size)
        assertEquals("src/cart.ts:3:7 error: Type 'string' is not assignable to type 'number'. (TS2322) [tsc]", t[0].render())
        val r = LspDiagnostics.parseRuff("""warning: x\n[{"filename":"/workspace/proj/tools/a.py","location":{"row":4,"column":1},"code":"F821","message":"Undefined name `y`"},{"filename":"/workspace/proj/tools/a.py","location":{"row":1,"column":8},"code":"F401","message":"`os` imported but unused"}]""", "/workspace/proj")
        assertEquals(listOf("tools/a.py:4:1", "tools/a.py:1:8"), r.map { "${it.path}:${it.line}:${it.column}" })
        assertEquals(Diagnostic.Severity.ERROR, r[0].severity)
        assertEquals(Diagnostic.Severity.WARNING, r[1].severity)
    }

    @Test fun framingSurvivesLogNoiseBetweenMessages() {
        val a = """{"jsonrpc":"2.0","id":1,"result":{}}"""
        val b = """{"jsonrpc":"2.0","method":"x","params":{"é":1}}"""
        val raw = "booting server...\nContent-Length: ${a.toByteArray().size}\r\n\r\n$a[warn] stderr line\nContent-Length: ${b.toByteArray().size}\r\nContent-Type: application/vscode-jsonrpc; charset=utf-8\r\n\r\n$b"
        val input = ByteArrayInputStream(raw.toByteArray())
        assertEquals(1, LspConnection.readMessage(input)!!.getInt("id"))
        assertEquals("x", LspConnection.readMessage(input)!!.getString("method"))
        assertNull(LspConnection.readMessage(input))
    }

    @Test fun urisMapBackToProjectPaths() {
        assertEquals("file:///workspace/my%20proj/src/a.ts", LspDiagnostics.guestUri("/workspace/my proj", "src/a.ts"))
        assertEquals("src/a.ts", LspDiagnostics.relFromUri("file:///workspace/my%20proj/src/a.ts", "/workspace/my proj", "/host/x"))
        assertNull(LspDiagnostics.relFromUri("file:///etc/passwd", "/workspace/p", "/host/p"))
    }

    /** A real JSON-RPC exchange with a tiny language server (python3 on the build box), started like PRoot starts it. */
    @Test fun languageServerRoundTrip() = runBlocking {
        assumeTrue(runCatching { ProcessBuilder("python3", "--version").start().waitFor() == 0 }.getOrDefault(false))
        val server = File(kit.tmp, "fake_lsp.py").apply { writeText(FAKE_SERVER) }
        kit.file("src/a.ts", "const a = 1\nconst b = ERR\n")
        kit.file("src/b.ts", "ok\n")
        val ctx = kit.context.copy(guestWorkspace = kit.project.absolutePath)
        val exec = ScriptedExec { ExecResult(0, "") }
        val lsp = LspDiagnostics(exec, HostProcessLauncher(), File(kit.tmp, "logs"), quietMs = 300, maxWaitMs = 8_000)
        val s = LspDiagnostics.Server("fake", listOf("python3", server.absolutePath), setOf("ts")) { "typescript" }
        val first = lsp.serverDiagnostics(ctx, s, listOf("src/a.ts", "src/b.ts"))
        assertNotNull(first)
        assertEquals(listOf("src/a.ts:2:11 error: found ERR (E1) [fake]"), first!!.map { it.render() })
        assertEquals(listOf("${ctx.projectId}:fake"), lsp.liveServers())
        // Edit: the same server gets didChange and re-publishes.
        File(kit.project, "src/a.ts").writeText("const a = 1\n")
        assertTrue(lsp.serverDiagnostics(ctx, s, listOf("src/a.ts"))!!.isEmpty())
        lsp.trimMemory()
        assertTrue(lsp.liveServers().isEmpty())
    }

    @Test fun kotlinWithoutCompileUsesTheLastResultAndCompileIsExec() = runBlocking {
        kit.file("build.gradle.kts", "")
        val exec = ScriptedExec { ExecResult(1, "e: file://${kit.context.guestWorkspace}/src/A.kt:1:1 Expecting a top level declaration\n") }
        val lsp = LspDiagnostics(exec, null, File(kit.tmp, "logs"))
        val tool = DiagnosticsTool(lsp)
        assertEquals(ToolAccess.READ, tool.accessFor(kit.call("diagnostics")))
        assertEquals(ToolAccess.EXEC, tool.accessFor(kit.call("diagnostics", "compile" to true)))
        val before = tool.run(kit.call("diagnostics"), kit.context)
        assertTrue(before.content, before.content.contains("compile=true"))
        assertTrue(exec.commands.none { it.contains("gradle") })
        val compiled = tool.run(kit.call("diagnostics", "compile" to true), kit.context)
        assertTrue(compiled.content, compiled.content.startsWith("src/A.kt:1:1 error: Expecting a top level declaration"))
        assertEquals("diagnostics : 1 erreurs, 0 avertissements", compiled.summary)
        val cached = tool.run(kit.call("diagnostics"), kit.context)
        assertTrue(cached.content.contains("src/A.kt:1:1"))
        assertFalse(tool.run(kit.call("diagnostics", "path" to "../outside.kt"), kit.context).content.contains("src/A.kt"))
    }

    companion object {
        private val FAKE_SERVER = """
import sys, json
out = sys.stdout.buffer
inp = sys.stdin.buffer
def send(o):
    b = json.dumps(o).encode()
    out.write(b"Content-Length: %d\r\n\r\n" % len(b) + b)
    out.flush()
sys.stdout.write("fake server starting\n"); sys.stdout.flush()
docs = {}
def publish(uri):
    diags = []
    for i, line in enumerate(docs[uri].split("\n")):
        c = line.find("ERR")
        if c >= 0:
            diags.append({"range": {"start": {"line": i, "character": c}, "end": {"line": i, "character": c + 3}}, "severity": 1, "code": "E1", "message": "found ERR"})
    send({"jsonrpc": "2.0", "method": "textDocument/publishDiagnostics", "params": {"uri": uri, "diagnostics": diags}})
while True:
    line = inp.readline()
    if not line:
        break
    if not line.lower().startswith(b"content-length:"):
        continue
    n = int(line.split(b":")[1])
    while inp.readline().strip():
        pass
    msg = json.loads(inp.read(n))
    m = msg.get("method")
    if m == "initialize":
        send({"jsonrpc": "2.0", "id": msg["id"], "result": {"capabilities": {"textDocumentSync": 1}}})
        send({"jsonrpc": "2.0", "id": 99, "method": "workspace/configuration", "params": {"items": [{}]}})
    elif m == "textDocument/didOpen":
        d = msg["params"]["textDocument"]; docs[d["uri"]] = d["text"]; publish(d["uri"])
    elif m == "textDocument/didChange":
        d = msg["params"]; docs[d["textDocument"]["uri"]] = d["contentChanges"][0]["text"]; publish(d["textDocument"]["uri"])
""".trimStart()
    }
}
