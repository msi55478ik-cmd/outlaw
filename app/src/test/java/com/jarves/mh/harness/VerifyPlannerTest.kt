package com.jarves.mh.harness

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VerifyPlannerTest {
    @Test fun npmTestWinsOverBuild() {
        val pkg = """{"scripts":{"build":"next build","test":"vitest run"}}"""
        assertEquals("npm test --silent", VerifyPlanner.detectFrom(setOf("package.json"), packageJson = pkg))
    }

    @Test fun npmDefaultTestStubIsSkipped() {
        val pkg = """{"scripts":{"test":"echo \"Error: no test specified\" && exit 1","build":"tsc"}}"""
        assertEquals("npm run build --silent", VerifyPlanner.detectFrom(setOf("package.json"), packageJson = pkg))
    }

    @Test fun watchScriptsAreSkippedAndLockfilePicksRunner() {
        val pkg = """{"scripts":{"test":"jest --watch","typecheck":"tsc --noEmit"}}"""
        assertEquals("pnpm run typecheck", VerifyPlanner.detectFrom(setOf("package.json", "pnpm-lock.yaml"), packageJson = pkg))
    }

    @Test fun otherEcosystems() {
        assertEquals("cargo check --quiet", VerifyPlanner.detectFrom(setOf("Cargo.toml")))
        assertEquals("go vet ./... && go test ./...", VerifyPlanner.detectFrom(setOf("go.mod")))
        assertEquals("python3 -m pytest -q -x", VerifyPlanner.detectFrom(setOf("requirements.txt"), requirements = "flask\npytest", hasTestsDir = false))
        assertEquals("python3 -m compileall -q .", VerifyPlanner.detectFrom(setOf("requirements.txt"), requirements = "flask"))
        assertEquals("make test", VerifyPlanner.detectFrom(setOf("Makefile"), makefile = "all:\n\ttrue\ntest:\n\t./run"))
        assertNull(VerifyPlanner.detectFrom(setOf("build.gradle.kts", "settings.gradle.kts")))
        assertNull(VerifyPlanner.detectFrom(setOf("index.html")))
    }

    @Test fun focusLogKeepsErrorsAndTail() {
        val noise = (1..400).joinToString("\n") { "ok line $it with some padding text" }
        val log = "src/app.ts:12:5 - error TS2322: Type 'string' is not assignable\n$noise\n\u001B[31mTests: 1 failed\u001B[0m"
        val focused = VerifyPlanner.focusLog(log, 1_000)
        assertTrue(focused.length <= 1_000)
        assertTrue(focused.contains("src/app.ts:12:5"))
        assertTrue(focused.endsWith("Tests: 1 failed"))
    }

    @Test fun fixPromptCarriesCommandAndAttempt() {
        val prompt = VerifyPlanner.fixPrompt("npm test --silent", 1, "boom", 1)
        assertTrue(prompt.contains("attempt 1 of 2"))
        assertTrue(prompt.contains("`npm test --silent` exited with code 1"))
        assertTrue(prompt.contains("Do not weaken or delete tests"))
    }
}
