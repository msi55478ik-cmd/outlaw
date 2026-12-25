package com.jarves.mh.brand

import com.jarves.mh.model.AgentKind
import com.jarves.mh.runtime.DshFailure
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** Lane B: the dsh engine keeps DeepSeek AI's product name « DeepSeek Harness » and its stored id `deepseek-harness`; failures are typed. */
class DshIdMigrationTest {
    @Test
    fun storedIdKeptLabelRenamed() {
        assertEquals("deepseek-harness", AgentKind.DEEPSEEK_HARNESS.stableId)
        assertEquals("DeepSeek Harness", AgentKind.DEEPSEEK_HARNESS.title)
    }

    @Test
    fun failuresRoundTripByConstant() {
        assertEquals(DshFailure.entries.size, DshFailure.entries.map { it.message }.toSet().size)
        DshFailure.entries.forEach {
            assertSame(it, DshFailure.fromMessage("  ${it.message} "))
        }
        assertNull(DshFailure.fromMessage("DeepSeek Harness turn failed!"))
    }

    @Test
    fun reducerMatchesTheEnumNotACopiedSentence() {
        val module = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
        val reducer = module.resolve("java/com/jarves/mh/ui/AgentTurnReducer.kt").readText()
        DshFailure.entries.filter { it != DshFailure.OVERSIZED }.forEach {
            assertFalse("copied sentence for ${it.name}", reducer.contains("\"${it.message}\""))
            assert(reducer.contains("DshFailure.${it.name}.message")) { "no typed branch for ${it.name}" }
        }
    }
}
