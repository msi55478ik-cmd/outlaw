package com.jarves.mh.outlaw.context

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProjectMapBuilderTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun put(path: String, text: String) = File(tmp.root, path).apply { parentFile?.mkdirs() }.writeText(text)

    private fun render(b: ProjectMapBuilder, max: Int) = runBlocking { b.render(ContextTestSupport.ctx(tmp.root), max) }

    @Test
    fun treeSymbolsAndIgnoredFolders() {
        put("app/src/main/java/ci/App.kt", "package ci\n\nclass App\ninternal object Registry\nfun start() = Unit\n")
        put("web/index.ts", "export function boot() {}\nexport class Shell {}\n")
        put("tool.py", "def run():\n    pass\nclass Helper:\n    pass\n")
        put("node_modules/x/index.js", "export function hidden() {}")
        put("build/out.kt", "class Hidden")
        put(".gradle/cache.bin", "x")
        put("README.md", "# hi")
        val map = render(ProjectMapBuilder(), 4_000)
        assertTrue(map, map.startsWith("4 files"))
        assertTrue(map.contains("app/\n  src/\n    main/ (1 files)"))
        assertTrue(map.contains("README.md"))
        assertTrue(map.contains("app/src/main/java/ci/App.kt: App, Registry, start"))
        assertTrue(map.contains("web/index.ts: boot, Shell"))
        assertTrue(map.contains("tool.py: run, Helper"))
        assertFalse(map.contains("hidden") || map.contains("Hidden") || map.contains("cache.bin"))
    }

    @Test
    fun bigProjectStaysUnderTheCapAndIsDeterministicAndCached() {
        for (d in 0 until 20) for (f in 0 until 25) {
            put("mod$d/src/pkg/File$f.kt", (0 until 12).joinToString("\n") { "fun symbol${d}_${f}_$it() = $it" })
        }
        val b = ProjectMapBuilder()
        val a = render(b, 4_000)
        assertTrue(a.length <= 4_000)
        assertTrue(a.startsWith("500 files"))
        assertTrue(a.contains("more)"))
        assertEquals(a, render(b, 4_000))
        assertEquals(a, render(ProjectMapBuilder(), 4_000))
        val small = render(b, 600)
        assertTrue(small.length <= 600)
        // A change re-renders.
        put("mod0/src/pkg/New.kt", "class BrandNew")
        assertTrue(render(b, 4_000).startsWith("501 files"))
    }

    @Test
    fun symbolRegexes() {
        val kt = ProjectMapBuilder.languageOf("A.kt")!!
        assertEquals(listOf("Foo", "Bar", "baz", "String.ext", "Alias"), ProjectMapBuilder.symbolsOf(
            "data class Foo(val a: Int)\nsealed interface Bar\nsuspend fun baz()\nfun String.ext() = 1\ntypealias Alias = Int\n  fun inner() {}\n",
            kt,
        ))
        val go = ProjectMapBuilder.languageOf("a.go")!!
        assertEquals(listOf("Serve", "Server"), ProjectMapBuilder.symbolsOf("func (s *S) Serve() {}\ntype Server struct{}\n", go))
        val c = ProjectMapBuilder.languageOf("a.c")!!
        assertEquals(listOf("main"), ProjectMapBuilder.symbolsOf("int main(int argc, char **argv) {\n  if (x) {\n  return f(x);\n}\n", c))
    }
}
