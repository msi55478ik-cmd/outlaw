package com.jarves.mh.hooks

import java.io.File
import java.nio.file.Files
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * v22-chatfix (Guest 2026-10-26 13:03Z « Il y a trop d'autorisation », 5 screenshots of an agy run in « Demander »):
 * the read-only calls of that run — `ls …/ 2>/dev/null`, `cat -n f | head -30`, `grep … 2>/dev/null`, agy 1.3.4's
 * read_file / write_file / manage_task — must never ask while « Mode strict » is off; everything that writes outside,
 * runs code or reads a secret still does.
 */
class V22ChatFixApprovalTest {
    private val tmp: File = Files.createTempDirectory("chatfix-approval").toFile()
    @After fun tearDown() { tmp.deleteRecursively() }

    private fun resolver(): (String) -> File? = { guest ->
        when {
            guest == "/workspace/demo" || guest.startsWith("/workspace/demo/") -> File(tmp, "host-demo" + guest.removePrefix("/workspace/demo"))
            guest == "/workspace" -> tmp
            guest.startsWith("/workspace/") -> File(tmp, "host-" + guest.removePrefix("/workspace/"))
            else -> File(tmp, "outside" + guest)
        }
    }

    private fun cmd(c: String, cwd: String = "/workspace/demo") =
        JSONObject().put("toolCall", JSONObject().put("name", "run_command").put("args", JSONObject().put("CommandLine", c).put("Cwd", cwd))).toString()
    private fun call(tool: String, args: JSONObject) = JSONObject().put("toolCall", JSONObject().put("name", tool).put("args", args)).toString()
    private fun verdict(tool: String, body: String) = SafeAutoAllow.verdict(tool, body, "demo", resolver()) { true }

    private fun project() = File(tmp, "host-demo").apply {
        File(this, "app/src").mkdirs()
        File(this, "app/src/Main.kt").writeText("fun main() {}\n")
        File(this, "README.md").writeText("# demo\n")
    }

    @Test fun guestsRunReadOnlyLinesPassWithoutACard() {
        project()
        listOf(
            // The exact shapes of Guest's screenshots (13:03Z): « ls …/null », « cat …-n 30 », « gr…/null ».
            "ls -la /workspace/demo/ 2>/dev/null",
            "ls /workspace/demo/app 2>/dev/null",
            "cat -n /workspace/demo/README.md | head -30",
            "grep -n TODO /workspace/demo/app/src/Main.kt 2>/dev/null",
            "cd /workspace/demo && ls -la",
            "cd app && ls src",
            "ls app && cat README.md",
            "ls app; cat README.md",
            "ls nothing-here 2>/dev/null || echo none",
            "grep -n \"a|b\" app/src/Main.kt | wc -l",
            "ls >/dev/null 2>&1",
            "wc -l app/src/Main.kt", "pwd", "stat README.md", "file README.md", "du -sh app", "tree app", "head -n 5 README.md 2>&1",
            "timeout 10 ls -la",
            // The allowlisted options of tree / du / wc / file / sums still pass.
            // Critic R2 S-2: git's own `~` is not a home folder.
            "git diff HEAD~1", "git log --oneline HEAD~3..HEAD",
            "tree -L 2 app", "tree -a -L2 app", "du -sh app", "du -d 1 app", "du --max-depth=1 app", "wc -lc README.md", "file -b README.md", "sha256sum README.md",
        ).forEach { c -> assertNotNull(c, verdict("run_command", cmd(c))) }
    }

    @Test fun anythingThatWritesRunsCodeOrReadsOutsideStillAsks() {
        project()
        listOf(
            "ls > out.txt", "ls 2>/tmp/x", "ls >> /dev/null", "cat < README.md", "ls & rm x", "ls |& cat", "ls 2>&3",
            "cat README.md | sh", "ls | xargs rm", "ls | tee x", "ls && rm -rf app", "ls; rm -rf app", "ls || rm x",
            "cd /root && ls", "cd .. && ls", "cd && ls", "cd - && ls", "ls && cd /root", "cd /workspace/demo/.git && cat config",
            "cat /workspace/demo/.env 2>/dev/null", "cat README.md | cat /root/.ssh/id_rsa", "ls /", "ls ~", "ls \$HOME", "ls `id`",
            "(ls)", "ls # x", "ls *", "sort -o x README.md", "uniq README.md out", "sed -n 1p README.md", "awk 1 README.md",
            "tree -o out app", "file -C -m x", "file -zC x", "find . -delete 2>/dev/null", "grep -r TODO . 2>/dev/null",
            "git push 2>/dev/null", "python3 -c 1", "echo x > README.md", "ls >/dev/null/../x", "timeout 5 rm x",
            "cat 'unbalanced", "ls ;", "| ls",
            // Critic R1 M1: diff prints every file of two folders (`diff -rN . empty` dumps .env, local.properties…).
            "diff -rN . app", "diff -r app app", "diff README.md app/src/Main.kt",
            // Critic R1 M3: tree -R writes 00Tree.html in every folder (with -l through links).
            "tree -R -L 1 app", "tree -aRlL 2 .", "tree -H . app", "tree --fromfile x",
            // Critic R1 S2: names read from a pipe, or from a list file.
            "du --files0-from=- 2>/dev/null", "wc -c --files0-from=x", "file -f -", "sha256sum -c sums", "md5sum --check x", "du -sh --exclude-from=x",
            // Critic R1 S3: bash expands an unquoted ~ after = or :.
            "echo a=~/x", "ls x:~/y", "cat ~/x", "cat a=b:~/x",
            // Critic R2 S-3: names outside through a start list or a followed link.
            "find -files0-from app/list -maxdepth 1", "ls -RL .", "ls -L app", "ls --dereference app",
        ).forEach { c -> assertNull(c, verdict("run_command", cmd(c))) }
        // Critic R1 S1: after `--` a word is a file — `-k` here is a link to a secret outside.
        val outside = File(tmp, "outside/root/.ssh").apply { mkdirs() }
        File(outside, "id_rsa").writeText("KEY")
        Files.createSymbolicLink(File(tmp, "host-demo/-k").toPath(), File(outside, "id_rsa").toPath())
        assertNull("cat -- -k", verdict("run_command", cmd("cat -- -k")))
        // A working directory outside the project still asks, even for `ls`.
        assertNull(verdict("run_command", cmd("ls 2>/dev/null", cwd = "/root")))
    }

    @Test fun agy134ToolNamesAreJudgedByWhatTheyDo() {
        project()
        // read_file is a READ, never « a file edit » (its card and its « Toujours » follow the kind).
        assertNotEquals(com.jarves.mh.tools.ApprovalKind.FILE_EDIT, ApprovalProtocol.kindOf("read_file"))
        assertNotEquals(com.jarves.mh.tools.ApprovalKind.FILE_EDIT, ApprovalProtocol.kindOf("view_file"))
        assertEquals(com.jarves.mh.tools.ApprovalKind.FILE_EDIT, ApprovalProtocol.kindOf("write_file"))
        assertEquals(com.jarves.mh.tools.ApprovalKind.FILE_EDIT, ApprovalProtocol.kindOf("edit_file"))
        assertNotNull(verdict("read_file", call("read_file", JSONObject().put("AbsolutePath", "/workspace/demo/app/src/Main.kt"))))
        assertNotNull(verdict("list_directory", call("list_directory", JSONObject().put("DirectoryPath", "/workspace/demo/app"))))
        assertNull("a secret asks", verdict("read_file", call("read_file", JSONObject().put("AbsolutePath", "/workspace/demo/.env"))))
        assertNull("outside asks", verdict("read_file", call("read_file", JSONObject().put("AbsolutePath", "/root/.bashrc"))))
        assertNull("a relative path asks", verdict("read_file", call("read_file", JSONObject().put("AbsolutePath", "app/src/Main.kt"))))
        assertNull("a model cwd asks", verdict("read_file", call("read_file", JSONObject().put("AbsolutePath", "/workspace/demo/README.md").put("Cwd", "/root"))))
        assertNull(".. asks", verdict("read_file", call("read_file", JSONObject().put("AbsolutePath", "/workspace/demo/../other/x"))))
        // Critic R1 M2: every argument counts — a decoy key, an array, an unknown key all ask.
        assertNull(verdict("read_file", call("read_file", JSONObject().put("AbsolutePath", "/workspace/demo/README.md").put("path", "../../root/.ssh/id_rsa"))))
        assertNull(verdict("list_directory", call("list_directory", JSONObject().put("DirectoryPath", "/workspace/demo").put("paths", org.json.JSONArray().put("/root/.ssh")))))
        assertNull(verdict("read_file", call("read_file", JSONObject().put("AbsolutePath", "/workspace/demo/README.md").put("workdir", "/root"))))
        assertNull(verdict("read_file", call("read_file", JSONObject().put("AbsolutePath", "/workspace/demo/README.md").put("StartLine", "../x"))))
        assertNotNull(verdict("read_file", call("read_file", JSONObject().put("AbsolutePath", "/workspace/demo/README.md").put("StartLine", 1).put("EndLine", 20))))
        // write_file / edit_file inside the project are edits like write_to_file.
        assertNotNull(verdict("write_file", call("write_file", JSONObject().put("TargetFile", "/workspace/demo/app/src/New.kt").put("CodeContent", "x"))))
        assertNotNull(verdict("edit_file", call("edit_file", JSONObject().put("TargetFile", "/workspace/demo/README.md").put("CodeContent", "x"))))
        assertNull(verdict("write_file", call("write_file", JSONObject().put("TargetFile", "/root/.bashrc").put("CodeContent", "x"))))
        assertNull(verdict("write_file", call("write_file", JSONObject().put("TargetFile", "/workspace/demo/.git/config").put("CodeContent", "x"))))
        assertNull(verdict("write_file", call("write_file", JSONObject().put("TargetFile", "/workspace/demo/build.gradle").put("CodeContent", "x"))))
        // The agent's own bookkeeping: list / status / kill pass; typing into a task and starting a subagent still ask.
        assertNotNull(verdict("manage_task", call("manage_task", JSONObject().put("Action", "kill").put("TaskId", "t1"))))
        assertNotNull(verdict("manage_task", call("manage_task", JSONObject().put("Action", "list"))))
        assertNotNull(verdict("manage_subagents", call("manage_subagents", JSONObject().put("Action", "list"))))
        assertNotNull(verdict("schedule", call("schedule", JSONObject().put("DurationSeconds", 30))))
        // Critic R1 S4: a scheduled prompt is a future agent turn, not a wait.
        assertNull(verdict("schedule", call("schedule", JSONObject().put("DurationSeconds", 30).put("Prompt", "rm -rf app"))))
        assertNull(verdict("schedule", call("schedule", JSONObject())))
        assertNull(verdict("manage_task", call("manage_task", JSONObject().put("Action", "send_input").put("Input", "rm -rf /"))))
        assertNull(verdict("manage_task", call("manage_task", JSONObject().put("TaskId", "t1"))))
        assertNull(verdict("invoke_subagent", call("invoke_subagent", JSONObject().put("Prompt", "x"))))
        // Root steer 14:2xZ: unproven that agy's hook sees a subagent's own steps, so it asks — and its card says why.
        assertEquals(true, SafeAutoAllow.isSubagentLaunch("invoke_subagent"))
        assertEquals(true, SafeAutoAllow.isSubagentLaunch("Invoke subagent"))
        assertEquals(false, SafeAutoAllow.isSubagentLaunch("manage_subagents"))
    }

    @Test fun theBrokerAnswersThemAtOnceAndStrictModeStillAsksEverything() {
        project()
        fun broker(strictOff: Boolean): Pair<ApprovalBroker, File> {
            val dir = File(tmp, "approvals-$strictOff").apply { File(this, "requests").mkdirs(); File(this, "replies").mkdirs() }
            return ApprovalBroker(dir, allowStore = File(tmp, "allow-$strictOff"), safeListOn = { strictOff }, resolveGuestPath = resolver()) to dir
        }
        fun request(dir: File, id: String, body: String) = File(dir, "requests/demo__$id.json").writeText(body)
        fun reply(dir: File, id: String) = File(dir, "replies/demo__$id.json").takeIf { it.isFile }?.let { JSONObject(it.readText()) }
        val (b, dir) = broker(strictOff = true)
        request(dir, "1", cmd("ls -la /workspace/demo/ 2>/dev/null"))
        request(dir, "2", cmd("cat -n README.md | head -30"))
        request(dir, "3", call("manage_task", JSONObject().put("Action", "kill").put("TaskId", "t1")))
        request(dir, "4", cmd("ls && rm -rf app"))
        b.pollOnce()
        listOf("1", "2", "3").forEach { assertEquals(it, "allow", reply(dir, it)?.optString("decision")) }
        assertNull("rm asks", reply(dir, "4"))
        assertEquals(listOf("demo__4"), b.pending.value.map { it.request.id })
        b.stop()
        val (strict, sdir) = broker(strictOff = false)
        request(sdir, "1", cmd("ls -la /workspace/demo/ 2>/dev/null"))
        strict.pollOnce()
        assertNull("Mode strict: every call asks", reply(sdir, "1"))
        assertFalse(strict.pending.value.isEmpty())
        strict.stop()
    }
}
