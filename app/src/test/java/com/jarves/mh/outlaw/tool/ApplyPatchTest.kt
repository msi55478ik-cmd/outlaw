package com.jarves.mh.outlaw.tool

import com.jarves.mh.outlaw.tool.fs.ApplyPatch
import com.jarves.mh.outlaw.tool.fs.ApplyPatchTool
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ApplyPatchTest {
    private val k = ToolTestKit()
    private val tool = ApplyPatchTool()
    @After fun tearDown() = k.close()

    private fun patch(body: String) = k.call("apply_patch", "input" to "*** Begin Patch\n$body\n*** End Patch")

    @Test fun addUpdateMoveInOnePatch() = runBlocking {
        k.file("src/A.kt", "package a\n\nfun a() {\n    println(1)\n}\n")
        k.file("src/Old.kt", "class Old\n")
        val r = tool.run(
            patch(
                """
                *** Add File: src/B.kt
                +package b
                +class B
                *** Update File: src/A.kt
                @@ fun a() {
                -    println(1)
                +    println(2)
                *** Update File: src/Old.kt
                *** Move to: src/New.kt
                @@
                -class Old
                +class New
                """.trimIndent(),
            ),
            k.context,
        )
        assertFalse(r.content, r.isError)
        assertEquals("package b\nclass B\n", k.read("src/B.kt"))
        assertTrue(k.read("src/A.kt").contains("println(2)"))
        assertFalse(File(k.project, "src/Old.kt").exists())
        assertEquals("class New\n", k.read("src/New.kt"))
        assertTrue(r.changedPaths.containsAll(listOf("src/B.kt", "src/A.kt", "src/New.kt", "src/Old.kt")))
    }

    @Test fun badContextChangesNothingAllOrNothing() = runBlocking {
        k.file("a.txt", "one\ntwo\n")
        k.file("b.txt", "x\n")
        val r = tool.run(patch("*** Update File: a.txt\n@@\n-one\n+ONE\n*** Update File: b.txt\n@@\n-not there\n+y"), k.context)
        assertTrue(r.isError)
        assertTrue(r.content, r.content.contains("could not find"))
        assertEquals("one\ntwo\n", k.read("a.txt"))
        assertEquals("x\n", k.read("b.txt"))
    }

    @Test fun deleteIsRefusedAndPathsAreConfined() = runBlocking {
        k.file("d.txt", "d\n")
        assertTrue(tool.run(patch("*** Delete File: d.txt"), k.context).content.contains("delete_file"))
        assertTrue(File(k.project, "d.txt").exists())
        assertTrue(tool.run(patch("*** Add File: ../evil.txt\n+x"), k.context).isError)
        assertFalse(File(k.tmp, "evil.txt").exists())
        assertTrue(tool.run(k.call("apply_patch", "input" to "no envelope"), k.context).isError)
    }

    @Test fun seekIsLenientOnWhitespaceAndCrlfIsKept() = runBlocking {
        File(k.project, "w.txt").writeText("alpha  \r\nbeta\r\n")
        val r = tool.run(patch("*** Update File: w.txt\n@@\n-alpha\n+ALPHA"), k.context)
        assertFalse(r.content, r.isError)
        assertEquals("ALPHA\r\nbeta\r\n", File(k.project, "w.txt").readText())
    }

    @Test fun parserUnits() {
        val ops = ApplyPatch.parse("```\n*** Begin Patch\n*** Update File: f\n@@ ctx\n a\n-b\n+c\n*** End of File\n*** End Patch\n```")
        val u = ops.single() as ApplyPatch.Op.Update
        assertEquals("ctx", u.chunks.single().context)
        assertTrue(u.chunks.single().endOfFile)
        assertEquals("ctx\na\nc\n", ApplyPatch.applyUpdate("ctx\na\nb\n", u.chunks, "f"))
        assertEquals(1, ApplyPatch.seek(listOf("x", "y", "y"), listOf("y"), 0, false))
        assertEquals(2, ApplyPatch.seek(listOf("x", "y", "y"), listOf("y"), 0, true))
    }
}
