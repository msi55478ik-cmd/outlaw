package com.jarves.mh.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Benchmark-style test of the streaming Markdown path (critique M4): a ~10 k-char answer streamed
 * 4 characters at a time through parse + highlight, the way MarkdownText recomposes per token.
 *
 * Before = the 0.2 path from git (LegacyMarkdown): full re-parse per token; a code block is
 * re-highlighted when its value changed (what remember(code) did), and every block is compared
 * by value with the previous frame (what Compose's skipping compares).
 * After = IncrementalMarkdownParser + CodeHighlightCache + StreamingCodeHighlighter: only blocks
 * whose instance changed are touched.
 *
 * JVM numbers on the build box, not the phone; the shape (linear vs quadratic) is what transfers.
 */
class MarkdownStreamingBenchmarkTest {

    private class Result(val totalMs: Double, val perTokenUs: Double, val firstTenthUs: Double, val lastTenthUs: Double)

    private fun measure(frames: List<String>, step: (String) -> Unit): Result {
        val times = LongArray(frames.size)
        for ((i, frame) in frames.withIndex()) {
            val t0 = System.nanoTime()
            step(frame)
            times[i] = System.nanoTime() - t0
        }
        val tenth = frames.size / 10
        val first = times.copyOfRange(0, tenth).average() / 1000
        val last = times.copyOfRange(frames.size - tenth, frames.size).average() / 1000
        return Result(times.sum() / 1e6, times.average() / 1000, first, last)
    }

    private fun legacyRun(frames: List<String>, dark: Boolean): Result {
        var previous: List<LegacyMarkdown.MarkdownBlock> = emptyList()
        var sink = 0
        return measure(frames) { raw ->
            val blocks = LegacyMarkdown.parseMarkdown(raw)
            blocks.forEachIndexed { i, block ->
                val unchanged = i < previous.size && previous[i] == block
                if (!unchanged && block is LegacyMarkdown.MarkdownBlock.CodeBlock) {
                    sink += LegacyMarkdown.highlightCode(block.code, block.language, dark).spanStyles.size
                }
            }
            previous = blocks
        }.also { check(sink >= 0) }
    }

    private fun newRun(frames: List<String>, dark: Boolean): Result {
        CodeHighlightCache.clear()
        val parser = IncrementalMarkdownParser()
        val streaming = StreamingCodeHighlighter()
        var previous: List<MarkdownBlock> = emptyList()
        var sink = 0
        return measure(frames) { raw ->
            val blocks = parser.parse(raw)
            blocks.forEachIndexed { i, block ->
                val unchanged = i < previous.size && previous[i] === block
                if (!unchanged && block is MarkdownBlock.CodeBlock) {
                    val hl = if (block.closed) CodeHighlightCache.get(block.code, block.language, dark)
                    else streaming.highlight(block.code, block.language, dark)
                    sink += hl.spanStyles.size
                }
            }
            previous = blocks
        }.also { check(sink >= 0) }
    }

    @Test
    fun streamingStaysLinearAndBeatsTheOldPath() {
        val text = MarkdownSamples.longAnswer()
        assertTrue("answer is 8-12 k chars, was ${text.length}", text.length in 8_000..12_000)
        assertEquals(3, text.split("```").size / 2)
        val frames = MarkdownSamples.tokens(text)
        // Warm up the JIT on both paths, then take the best of 3 runs each.
        repeat(2) { legacyRun(frames, true); newRun(frames, true) }
        val before = (1..3).map { legacyRun(frames, true) }.minBy { it.totalMs }
        val after = (1..3).map { newRun(frames, true) }.minBy { it.totalMs }
        val report = String.format(
            java.util.Locale.ROOT,
            "MARKDOWN-BENCH chars=%d tokens=%d | before: total %.1f ms, %.1f us/token, first10%% %.1f us, last10%% %.1f us | " +
                "after: total %.1f ms, %.1f us/token, first10%% %.1f us, last10%% %.1f us",
            text.length, frames.size,
            before.totalMs, before.perTokenUs, before.firstTenthUs, before.lastTenthUs,
            after.totalMs, after.perTokenUs, after.firstTenthUs, after.lastTenthUs,
        )
        println(report)
        java.io.File("build/markdown-bench.txt").writeText(report + "\n")
        assertTrue("linear: last 10%% of tokens < 3x the first 10%% ($report)", after.lastTenthUs < 3 * after.firstTenthUs)
        assertTrue("faster than the 0.2 path ($report)", after.totalMs < before.totalMs)
    }
}
