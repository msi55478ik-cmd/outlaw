package com.jarves.mh.ui.tools

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * beta-4 F3 (r2 goldens, mcpxb_blender_sheet held back): the Blender « Comment connecter » rows are numbered by
 * McpxbStepRow (« 1. », « 2. »…), so a step's own text must not carry a number too — the copy cut's short steps did
 * (« 1. Module MCP › Connect »), and the sheet read « 1. 1. … » and « 4. 3. Adresse Tailscale ».
 */
class F3BlenderStepNumbersTest {
    private fun file(p: String) = listOf(File(p), File("app/$p")).first { it.exists() }

    @Test fun theStepTextsCarryNoNumberOfTheirOwnInAnyLocale() {
        val res = file("src/main/res")
        val dirs = listOf("values", "values-fr", "values-ar", "values-es", "values-hi", "values-ru", "values-zh")
        for (dir in dirs) {
            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(res, "$dir/strings_mcpxb.xml"))
            val nodes = doc.getElementsByTagName("string")
            var steps = 0
            for (i in 0 until nodes.length) {
                val name = nodes.item(i).attributes.getNamedItem("name").nodeValue
                if (!name.startsWith("mcpxb_blender_step")) continue
                steps++
                val text = nodes.item(i).textContent.trim()
                assertTrue("$dir $name « $text » repeats the row's number", !Regex("^\\p{N}+\\s*[.)]").containsMatchIn(text))
                // CRITIC_COPY_R2 S-R2-4: a step is a title, not a sentence leading into the next row.
                assertTrue("$dir $name « $text » is a sentence", !text.trimEnd().endsWith(":") && !text.trimEnd().endsWith("：") && text.split(Regex("\\s+")).size <= 6)
            }
            assertTrue("$dir: the four steps are there", steps == 4)
        }
        // The rows really draw the number themselves (so the texts must not).
        val src = file("src/main/java/com/jarves/mh/ui/tools/McpScreens.kt").readText()
        assertTrue(src.contains("Text(\"\$n.\""))
        for (n in 1..4) assertTrue("step $n", src.contains("McpxbStepRow($n, stringResource(R.string.mcpxb_blender_step"))
    }
}
