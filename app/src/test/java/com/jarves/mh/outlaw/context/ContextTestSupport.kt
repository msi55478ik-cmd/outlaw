package com.jarves.mh.outlaw.context

import com.jarves.mh.outlaw.tool.ToolContext
import java.io.File
import java.util.concurrent.TimeUnit

/** Shared helpers for the H5 context tests (pure JVM, temp dirs). */
internal object ContextTestSupport {
    fun ctx(dir: File, runId: String = "run-1", slug: String = "demo"): ToolContext =
        ToolContext(runId = runId, projectId = "p-$slug", projectSlug = slug, hostWorkspace = dir, guestWorkspace = "/root/$slug")

    fun hasGit(): Boolean = runCatching { git(File("."), "--version").first == 0 }.getOrDefault(false)

    /** Runs the person's git in [dir] with a fixed identity and no global config; returns (exit, stdout). */
    fun git(dir: File, vararg args: String): Pair<Int, String> {
        val pb = ProcessBuilder(listOf("git") + args).directory(dir).redirectErrorStream(true)
        val e = pb.environment()
        e["GIT_CONFIG_NOSYSTEM"] = "1"
        e["GIT_CONFIG_GLOBAL"] = "/dev/null"
        e["GIT_AUTHOR_NAME"] = "Person"
        e["GIT_AUTHOR_EMAIL"] = "person@example.com"
        e["GIT_COMMITTER_NAME"] = "Person"
        e["GIT_COMMITTER_EMAIL"] = "person@example.com"
        val p = pb.start()
        val out = p.inputStream.bufferedReader().readText()
        p.waitFor(60, TimeUnit.SECONDS)
        return p.exitValue() to out
    }

    /** A git repo with one commit holding [files]. */
    fun repo(dir: File, files: Map<String, String>): File {
        dir.mkdirs()
        git(dir, "init", "-q", "-b", "main")
        files.forEach { (path, text) -> File(dir, path).apply { parentFile?.mkdirs() }.writeText(text) }
        git(dir, "add", "-A")
        git(dir, "commit", "-q", "-m", "init")
        return dir
    }
}
