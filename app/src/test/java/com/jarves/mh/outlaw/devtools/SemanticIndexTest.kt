package com.jarves.mh.outlaw.devtools

import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.tool.ToolTestKit
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SemanticIndexTest {
    private val kit = ToolTestKit()
    private val indexDir = File(kit.tmp, "index")
    private val index = SemanticIndex(indexDir)
    private val pid = kit.context.projectId

    private fun seed() {
        kit.file("app/src/main/kotlin/net/RetryPolicy.kt", """
            package net

            /** Retries a provider request after a network failure, with exponential backoff. */
            class RetryPolicy(val maxAttempts: Int) {
                fun delayFor(attempt: Int): Long = 500L shl attempt
            }

            fun isRetryable(code: Int): Boolean = code == 429 || code >= 500
        """.trimIndent())
        kit.file("web/src/cart.ts", """
            export interface CartItem { id: string; qty: number }
            // Total price of the shopping cart, taxes included
            export function cartTotal(items: CartItem[]): number {
              return items.reduce((s, i) => s + i.qty, 0)
            }
        """.trimIndent())
        kit.file("tools/compact.py", """
            def compact_history(messages, budget):
                ""\"Summarise old turns when the token budget is exceeded.""\"
                return messages[-10:]

            class TokenCounter:
                pass
        """.trimIndent())
        kit.file("README.md", "# Outlaw demo\n\n## Setup\nRun the dev server.\n")
        kit.file(".env", "OPENAI_API_KEY=sk-proj-supersecretvalue123456\n")
        kit.file("build/generated/Junk.kt", "class GeneratedJunkRetryPolicy")
        kit.file("node_modules/lib/index.js", "export function cartTotalLib() {}")
    }

    @After fun tearDown() = kit.close()

    @Test fun searchRanksTheRightSymbolFirst() = runBlocking {
        seed()
        val stats = index.refresh(pid, kit.project)
        assertTrue(stats.complete)
        val hits = index.search(pid, "retry network failure backoff")
        assertEquals("RetryPolicy", hits.first().chunk.symbol)
        assertEquals("app/src/main/kotlin/net/RetryPolicy.kt", hits.first().chunk.path)
        assertEquals("cartTotal", index.search(pid, "shopping cart total price").first().chunk.symbol)
        assertEquals("compact_history", index.search(pid, "summarise token budget").first().chunk.symbol)
    }

    @Test fun camelAndSnakeCaseAreSplit() {
        assertTrue(SemanticIndex.tokenize("parseHTTPResponseCode").containsAll(listOf("parsehttpresponsecode", "parse", "http", "response", "code")))
        assertTrue(SemanticIndex.tokenize("compact_history").containsAll(listOf("compact_history", "compact", "history")))
    }

    @Test fun findSymbolExactPrefixAndHumps() = runBlocking {
        seed()
        index.refresh(pid, kit.project)
        assertEquals("RetryPolicy", index.findSymbol(pid, "RetryPolicy").first().name)
        assertEquals(4, index.findSymbol(pid, "RetryPolicy").first().line)
        assertEquals("isRetryable", index.findSymbol(pid, "isRetry").first().name)
        assertEquals("RetryPolicy", index.findSymbol(pid, "RP").first().name)
        assertEquals("function", index.findSymbol(pid, "delayFor").first().kind)
        assertTrue(index.findSymbol(pid, "TokenCounter", kind = "function").isEmpty())
        assertEquals("class", index.findSymbol(pid, "TokenCounter", kind = "class").first().kind)
    }

    @Test fun secretsBuildOutputAndVendoredCodeAreNeverIndexed() = runBlocking {
        seed()
        index.refresh(pid, kit.project)
        assertTrue(index.search(pid, "supersecretvalue123456 OPENAI_API_KEY").none { it.chunk.path == ".env" })
        assertTrue(index.findSymbol(pid, "GeneratedJunkRetryPolicy").isEmpty())
        assertTrue(index.findSymbol(pid, "cartTotalLib").isEmpty())
        assertFalse(index.indexFile(pid).readText().contains("supersecret"))
    }

    @Test fun incrementalRefreshOnlyRereadsChangedFiles() = runBlocking {
        seed()
        val first = index.refresh(pid, kit.project)
        assertTrue(first.reindexed >= 4)
        assertEquals(0, index.refresh(pid, kit.project).reindexed)
        val f = File(kit.project, "web/src/cart.ts")
        f.writeText(f.readText() + "\nexport function applyCoupon(code: string) { return code }\n")
        f.setLastModified(f.lastModified() + 5_000)
        val again = index.refresh(pid, kit.project)
        assertEquals(1, again.reindexed)
        assertEquals("applyCoupon", index.findSymbol(pid, "applyCoupon").first().name)
        File(kit.project, "tools/compact.py").delete()
        assertEquals(1, index.refresh(pid, kit.project).removed)
        assertTrue(index.findSymbol(pid, "compact_history").isEmpty())
        // A fresh instance reads the saved index (no re-chunking needed).
        val reopened = SemanticIndex(indexDir)
        assertEquals(0, reopened.refresh(pid, kit.project).reindexed)
        assertEquals("applyCoupon", reopened.findSymbol(pid, "applyCoupon").first().name)
    }

    @Test fun indexStaysUnderItsSizeCap() = runBlocking {
        repeat(60) { i -> kit.file("src/F$i.kt", (0 until 40).joinToString("\n") { j -> "fun function${i}x$j(alpha$j: Int, beta$i: String) = alpha$j // comment word$j$i" }) }
        val small = SemanticIndex(indexDir, maxIndexBytes = 60_000)
        val stats = small.refresh(pid, kit.project)
        assertTrue(stats.truncated)
        assertTrue(small.indexFile(pid).length() <= 60_000)
        assertTrue(small.findSymbol(pid, "function0x0").isNotEmpty() || small.findSymbol(pid, "function59x0").isNotEmpty())
    }

    @Test fun brokenIndexFileIsRebuilt() = runBlocking {
        seed()
        indexDir.mkdirs()
        index.indexFile(pid).writeText("{not json")
        val fresh = SemanticIndex(indexDir)
        fresh.refresh(pid, kit.project)
        assertEquals("RetryPolicy", fresh.findSymbol(pid, "RetryPolicy").first().name)
    }

    @Test fun toolsAreReadAndAnswerWithPathAndLines() = runBlocking {
        seed()
        val search = SearchCodeTool(index)
        val find = FindSymbolTool(index)
        assertEquals(ToolAccess.READ, search.spec.access)
        assertEquals(ToolAccess.READ, find.spec.access)
        val out = search.run(kit.call("search_code", "query" to "exponential backoff retry"), kit.context)
        assertFalse(out.isError)
        assertTrue(out.content, out.content.startsWith("app/src/main/kotlin/net/RetryPolicy.kt:"))
        assertTrue(out.content.contains("class RetryPolicy"))
        val f = find.run(kit.call("find_symbol", "name" to "cartTotal"), kit.context)
        assertTrue(f.content, f.content.startsWith("web/src/cart.ts:3"))
        assertTrue(find.run(kit.call("find_symbol"), kit.context).isError)
        assertTrue(search.run(kit.call("search_code", "query" to "zzzqqq"), kit.context).content.startsWith("no match"))
    }
}
