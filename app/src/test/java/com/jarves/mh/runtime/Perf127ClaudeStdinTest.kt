package com.jarves.mh.runtime

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PERF127 / ARCH-3: a long Claude chat must not put its prompt in argv (MAX_ARG_STRLEN 128 KiB → « Argument list too
 * long », and argv is readable in /proc/<pid>/cmdline). The prompt goes to stdin. The launch builder is reached by
 * reflection so that on aecf7698 (where it does not exist) these tests fail red instead of not compiling.
 */
class Perf127ClaudeStdinTest {
    private val cls by lazy { Class.forName("com.jarves.mh.runtime.ClaudeCliInvocation") }
    private fun call(name: String, vararg a: Any?): Any? =
        cls.methods.first { it.name == name && it.parameterCount == a.size }.invoke(null, *a)
    private fun prop(o: Any, getter: String): Any? = o.javaClass.getMethod(getter).invoke(o)
    private fun main(path: String): File = listOf(File("src/main/$path"), File("app/src/main/$path")).first { it.exists() }

    private val longPrompt = buildString { while (length < 140_000) append("Écris le fichier « été ». ") }

    @Test
    fun aLongPromptNeverGoesInArgv() {
        val plan = call("plan", "/usr/local/bin/claude", "claude-sonnet-4-6", null, longPrompt, "new", null)!!
        @Suppress("UNCHECKED_CAST") val args = prop(plan, "getArgs") as List<String>
        assertTrue(args.all { it.toByteArray(Charsets.UTF_8).size < 4096 })
        assertFalse(args.any { it.contains("été") })
        assertTrue(args.contains("-p"))
        assertTrue(args.containsAll(listOf("--output-format", "stream-json", "--include-partial-messages", "--verbose")))
        assertEquals(longPrompt, prop(plan, "getStdin"))
    }

    @Test
    fun thePromptIsWrittenToStdinAndStdinIsClosed() {
        val sink = object : ByteArrayOutputStream() { var closed = false; override fun close() { closed = true } }
        val fake = object : Process() {
            override fun getOutputStream(): OutputStream = sink
            override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))
            override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))
            override fun waitFor() = 0
            override fun exitValue() = 0
            override fun destroy() = Unit
        }
        (call("writePrompt", fake, longPrompt) as Thread).join(5_000)
        assertEquals(longPrompt, sink.toString(Charsets.UTF_8.name()))
        assertTrue(sink.closed)
    }

    @Test
    fun theBridgeNoLongerAddsThePromptToTheCommand() {
        val bridge = main("java/com/jarves/mh/runtime/ClaudeRuntimeBridge.kt").readText()
        assertFalse(bridge.contains("add(contextPrompt)"))
        assertTrue(bridge.contains("ClaudeCliInvocation.writePrompt(process, invocation.stdin)"))
    }
}
