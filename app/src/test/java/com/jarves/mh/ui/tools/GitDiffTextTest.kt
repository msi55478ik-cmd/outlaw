package com.jarves.mh.ui.tools

import com.jarves.mh.model.DiffLineType
import org.junit.Assert.assertEquals
import org.junit.Test

class GitDiffTextTest {
    private val diff = """
        diff --git a/app/panier.tsx b/app/panier.tsx
        index 3b18e51..a9c2f0d 100644
        --- a/app/panier.tsx
        +++ b/app/panier.tsx
        @@ -10,4 +10,5 @@ export default function Panier() {
           const total = somme(items);
        -  return <p>{total}</p>;
        +  return (
        +    <p>{fcfa(total)}</p>
        +  );
         }
        \ No newline at end of file
    """.trimIndent() + "\n"

    @Test fun parsesHunkWithLineNumbers() {
        val lines = GitDiffText.parse(diff)
        assertEquals(DiffLineType.INFO, lines.first().type)
        assertEquals(listOf(DiffLineType.CONTEXT, DiffLineType.DELETION, DiffLineType.ADDITION, DiffLineType.ADDITION, DiffLineType.ADDITION, DiffLineType.CONTEXT), lines.drop(1).map { it.type })
        assertEquals(10, lines[1].oldLine); assertEquals(10, lines[1].newLine)
        assertEquals(11, lines[2].oldLine); assertEquals(null, lines[2].newLine)
        assertEquals(13, lines[5].newLine)
        assertEquals("  return (", lines[3].text)
        assertEquals(3 to 1, GitDiffText.counts(diff))
    }

    @Test fun emptyAndHeaderOnlyDiffs() {
        assertEquals(0, GitDiffText.parse("").size)
        assertEquals(0, GitDiffText.parse("diff --git a/x b/x\nnew file mode 100644\n").size)
    }
}
