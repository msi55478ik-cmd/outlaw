package com.jarves.mh.outlaw.tool

import com.jarves.mh.outlaw.tool.fs.DeleteFileTool
import com.jarves.mh.outlaw.tool.fs.DiffEngine
import com.jarves.mh.outlaw.tool.fs.EditFileTool
import com.jarves.mh.outlaw.tool.fs.EditMatcher
import com.jarves.mh.outlaw.tool.fs.GlobTool
import com.jarves.mh.outlaw.tool.fs.GrepTool
import com.jarves.mh.outlaw.tool.fs.ListDirTool
import com.jarves.mh.outlaw.tool.fs.PostEditCheck
import com.jarves.mh.outlaw.tool.fs.ReadFileTool
import com.jarves.mh.outlaw.tool.fs.StrReplaceEditorTool
import com.jarves.mh.outlaw.tool.fs.WriteFileTool
import java.io.File
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FsToolsTest {
    private val k = ToolTestKit()
    @After fun tearDown() = k.close()

    @Test fun readFileWithRangeMultiAndErrors() = runBlocking {
        k.file("a.txt", (1..10).joinToString("\n") { "line $it" } + "\n")
        k.file("b.txt", "bee\n")
        val t = ReadFileTool()
        val one = t.run(k.call("read_file", "path" to "a.txt", "offset" to 3, "limit" to 2), k.context)
        assertFalse(one.isError)
        assertTrue(one.content, one.content.contains("     3\tline 3") && one.content.contains("     4\tline 4") && !one.content.contains("line 5\n"))
        assertTrue(one.content.contains("more lines (use offset=5)"))
        val multi = t.run(k.call("read_file", "paths" to JSONArray(listOf("a.txt", "b.txt", "nope.txt"))), k.context)
        assertTrue(multi.content.contains("==> b.txt <==") && multi.content.contains("bee") && multi.content.contains("nope.txt does not exist"))
        assertFalse("partial failure is not a whole error", multi.isError)
        File(k.project, "bin.dat").writeBytes(byteArrayOf(1, 0, 2, 3))
        assertTrue(t.run(k.call("read_file", "path" to "bin.dat"), k.context).content.startsWith("binary file"))
        assertTrue(t.run(k.raw("read_file", "not json"), k.context).isError)
        assertTrue(t.run(k.call("read_file", "path" to "/workspace/proj/a.txt"), k.context).content.contains("line 1"))
    }

    @Test fun pathsOutsideTheProjectAndIgnoredFilesAreRefused() = runBlocking {
        k.file(".env", "KEY=secret\n")
        k.file("secrets/k.txt", "x\n")
        k.file("src/ok.kt", "ok\n")
        k.file(".outlawignore", "private/\n")
        k.file("private/p.txt", "p\n")
        val t = ReadFileTool()
        for (p in listOf("../outside.txt", "/etc/passwd", "~/x", ".env", "secrets/k.txt", "private/p.txt")) {
            val r = t.run(k.call("read_file", "path" to p), k.context)
            assertTrue("$p must be refused: ${r.content}", r.isError)
        }
        // symlink escaping the project
        java.nio.file.Files.createSymbolicLink(File(k.project, "link").toPath(), k.tmp.toPath())
        File(k.tmp, "outside.txt").writeText("outside\n")
        assertTrue(t.run(k.call("read_file", "path" to "link/outside.txt"), k.context).isError)
        // listing and grep skip ignored files
        val list = ListDirTool().run(k.call("list_dir", "depth" to 3), k.context).content
        assertTrue(list.contains("src/ok.kt") && !list.contains(".env") && !list.contains("private"))
        val grep = GrepTool().run(k.call("grep", "pattern" to "secret|p"), k.context).content
        assertFalse(grep, grep.contains(".env:") || grep.contains("private/p.txt"))
    }

    @Test fun globAndGrep() = runBlocking {
        k.file("app/src/Main.kt", "fun main() {}\n")
        k.file("app/src/Util.kt", "fun util() = 1\n// TODO fix\n")
        k.file("node_modules/x/index.js", "fun main\n")
        k.file("README.md", "readme\n")
        val g = GlobTool().run(k.call("glob", "pattern" to "**/*.kt"), k.context)
        assertTrue(g.content.contains("app/src/Main.kt") && g.content.contains("app/src/Util.kt") && !g.content.contains("README"))
        val g2 = GlobTool().run(k.call("glob", "pattern" to "*.md"), k.context)
        assertEquals("README.md", g2.content.trim())
        val r = GrepTool().run(k.call("grep", "pattern" to "fun \\w+", "glob" to "*.kt"), k.context)
        assertTrue(r.content, r.content.contains("app/src/Main.kt:1:") && r.content.contains("app/src/Util.kt:1:"))
        assertFalse("noise dirs skipped", r.content.contains("node_modules"))
        assertTrue(GrepTool().run(k.call("grep", "pattern" to "todo", "ignore_case" to true), k.context).content.contains("Util.kt:2:"))
        assertTrue(GrepTool().run(k.call("grep", "pattern" to "(unclosed"), k.context).isError)
    }

    @Test fun writeFilePreviewDoesNotWriteAndRunReturnsDiff() = runBlocking {
        val t = WriteFileTool()
        val call = k.call("write_file", "file_path" to "src/New.kt", "content" to "class New\n")
        val p = t.preview(call, k.context)
        assertFalse("preview writes nothing", File(k.project, "src/New.kt").exists())
        assertTrue(p.diffPreview!!.contains("+class New"))
        val r = t.run(call, k.context)
        assertEquals("class New\n", k.read("src/New.kt"))
        assertEquals(listOf("src/New.kt"), r.changedPaths)
        assertTrue(r.content.contains("+class New"))
    }

    @Test fun editFileCascadeAmbiguityAndCrlf() = runBlocking {
        val t = EditFileTool()
        k.file("a.kt", "fun a() {\n    val x = 1\n    val y = 2\n}\n")
        // exact
        assertFalse(t.run(k.call("edit_file", "file_path" to "a.kt", "old_string" to "val x = 1", "new_string" to "val x = 10"), k.context).isError)
        assertTrue(k.read("a.kt").contains("val x = 10"))
        // indentation-flexible: the model forgot the indentation; the replacement is re-indented
        val r = t.run(k.call("edit_file", "file_path" to "a.kt", "old_string" to "val y = 2", "new_string" to "val y = 3"), k.context)
        assertFalse(r.content, r.isError)
        val r2 = t.run(k.call("edit_file", "file_path" to "a.kt", "old_string" to "val x = 10\nval y = 3", "new_string" to "val x = 0\nval y = 0"), k.context)
        assertTrue(r2.content, r2.content.contains("matched ignoring indentation"))
        assertTrue(k.read("a.kt"), k.read("a.kt").contains("    val x = 0\n    val y = 0\n"))
        // ambiguous → error with line numbers, file untouched
        k.file("b.kt", "x()\ny()\nx()\n")
        val amb = t.run(k.call("edit_file", "file_path" to "b.kt", "old_string" to "x()", "new_string" to "z()"), k.context)
        assertTrue(amb.isError && amb.content.contains("lines 1, 3"))
        assertEquals("x()\ny()\nx()\n", k.read("b.kt"))
        assertFalse(t.run(k.call("edit_file", "file_path" to "b.kt", "old_string" to "x()", "new_string" to "z()", "replace_all" to true), k.context).isError)
        assertEquals("z()\ny()\nz()\n", k.read("b.kt"))
        // not found → nearest lines
        val nf = t.run(k.call("edit_file", "file_path" to "b.kt", "old_string" to "y(1)", "new_string" to "q"), k.context)
        assertTrue(nf.isError && nf.content.contains("not found"))
        // CRLF kept, final newline kept
        File(k.project, "w.txt").writeText("one\r\ntwo\r\n")
        assertFalse(t.run(k.call("edit_file", "file_path" to "w.txt", "old_string" to "two", "new_string" to "deux"), k.context).isError)
        assertEquals("one\r\ndeux\r\n", File(k.project, "w.txt").readText())
        // unicode quotes normalised
        k.file("q.txt", "say \u201chello\u201d\n")
        val q = t.run(k.call("edit_file", "file_path" to "q.txt", "old_string" to "say \"hello\"", "new_string" to "say bye"), k.context)
        assertTrue(q.content, q.content.contains("quote/dash"))
        // create with empty old_string
        assertFalse(t.run(k.call("edit_file", "file_path" to "n/new.txt", "old_string" to "", "new_string" to "hi\n"), k.context).isError)
        assertEquals("hi\n", k.read("n/new.txt"))
    }

    @Test fun strReplaceEditorCommands() = runBlocking {
        val t = StrReplaceEditorTool()
        assertFalse(t.run(k.call("str_replace_editor", "command" to "create", "path" to "f.txt", "file_text" to "a\nb\n"), k.context).isError)
        assertTrue(t.run(k.call("str_replace_editor", "command" to "view", "path" to "f.txt"), k.context).content.contains("     2\tb"))
        assertFalse(t.run(k.call("str_replace_editor", "command" to "str_replace", "path" to "f.txt", "old_str" to "b", "new_str" to "B"), k.context).isError)
        assertFalse(t.run(k.call("str_replace_editor", "command" to "insert", "path" to "f.txt", "insert_line" to 0, "new_str" to "top"), k.context).isError)
        assertEquals("top\na\nB\n", k.read("f.txt"))
        assertTrue(t.run(k.call("str_replace_editor", "command" to "insert", "path" to "f.txt", "insert_line" to 99, "new_str" to "x"), k.context).isError)
        assertTrue(t.run(k.call("str_replace_editor", "command" to "explode", "path" to "f.txt"), k.context).isError)
    }

    @Test fun deleteIsDestructiveAndNoAlways() = runBlocking {
        val t = DeleteFileTool()
        k.file("gone.txt", "x")
        assertEquals(com.jarves.mh.outlaw.core.ToolAccess.DESTRUCTIVE, t.spec.access)
        assertFalse(t.preview(k.call("delete_file", "path" to "gone.txt"), k.context).canAlwaysAllow)
        assertFalse(t.run(k.call("delete_file", "path" to "gone.txt"), k.context).isError)
        assertFalse(File(k.project, "gone.txt").exists())
        assertTrue(t.run(k.call("delete_file", "path" to "."), k.context).isError)
    }

    @Test fun postEditCheckOutputIsAppended() = runBlocking {
        val check = PostEditCheck { paths, _ -> "E1 syntax error in ${paths.first()}" }
        val r = WriteFileTool(postCheck = check).run(k.call("write_file", "file_path" to "x.py", "content" to "def (\n"), k.context)
        assertTrue(r.content.contains("checks after the edit found problems") && r.content.contains("E1 syntax error in x.py"))
    }

    @Test fun diffEngineAndMatcherUnits() {
        val d = DiffEngine.unified("a\nb\nc\n", "a\nB\nc\nd\n", "f")
        assertTrue(d, d.contains("-b") && d.contains("+B") && d.contains("+d") && d.startsWith("--- a/f"))
        assertEquals(2 to 1, DiffEngine.stats(d))
        assertEquals("", DiffEngine.unified("same", "same", "f"))
        assertTrue(EditMatcher.find("aXa", "a") is EditMatcher.Result.Ambiguous)
        assertTrue(EditMatcher.find("a  \nb\n", "a\nb") is EditMatcher.Result.Found)
    }
}
