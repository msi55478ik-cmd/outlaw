package com.jarves.mh.runtime

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v21 (critic R1 N2): the bridges' test spawn seam ([CliBridgeTestSeam]) is unreachable in the app. Nothing under
 * src/main assigns or hands out a seam; the only uses are each bridge's declaration (null) and its own read of it.
 */
class V21TestSeamGuardTest {
    private fun srcDir(): File = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }

    @Test
    fun noAppCodeSetsTheTestSeam() {
        val uses = srcDir().walkTopDown().filter { it.isFile && it.extension == "kt" }.flatMap { file ->
            file.readLines().mapIndexedNotNull { index, raw ->
                val code = raw.trim()
                val comment = code.startsWith("//") || code.startsWith("*") || code.startsWith("/*")
                val seamBuilt = code.contains("CliBridgeTestSeam(") && !code.startsWith("internal class CliBridgeTestSeam(")
                if (!comment && (code.contains("testSeam") || seamBuilt)) "${file.name}:${index + 1}: $code" else null
            }
        }.toList()
        val declaration = Regex("^@Volatile internal var testSeam: CliBridgeTestSeam\\? = null$")
        val ownRead = Regex("^val seam = testSeam$")
        val unknown = uses.filterNot { use -> use.substringAfter(": ").let { declaration.matches(it) || ownRead.matches(it) } }
        assertTrue("app code may not set or pass the test seam:\n" + unknown.joinToString("\n"), unknown.isEmpty())
        val bridges = setOf("ClaudeRuntimeBridge.kt", "DshRuntimeBridge.kt", "AcpRuntimeBridge.kt")
        assertEquals("one declaration per bridge", bridges, uses.filter { declaration.matches(it.substringAfter(": ")) }.map { it.substringBefore(':') }.toSet())
        assertEquals("3 declarations and 3 reads", 6, uses.size)
    }
}
