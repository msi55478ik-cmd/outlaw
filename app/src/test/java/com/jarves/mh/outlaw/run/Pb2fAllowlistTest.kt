package com.jarves.mh.outlaw.run

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PB2f: RV-PB2 delta-2 MUST-1 (C68 root cause: an ASCII allowlist replaces the blocklist) and SHOULDs 1-3.
 * The MUST tests fail on pb2 @364b5cf: there `trim()` drops Unicode spaces and `\s` matches VT/FF, which sh treats as
 * word characters, so `npm ci && <NBSP>rm -rf build` split into a live `rm -rf build` the original never ran.
 */
class Pb2fAllowlistTest {

    private fun split(c: String) = EnvSnapshot.splitInstall(c)
    private fun s(skipped: String, rest: String) = EnvSnapshot.Companion.InstallSplit(skipped, rest)

    /** MUST-1: Unicode spaces, VT, FF, ZWSP and fullwidth `＆＆` are not shell blanks / operators — never split. */
    @Test fun mustOne_unicodeAndControlBlanks_neverSplit() {
        listOf(
            "npm ci && \u00A0rm -rf build",          // NBSP
            "npm ci && \u202Frm -rf build",          // NNBSP
            "npm ci && \u2007rm -rf build",          // figure space
            "npm ci && \u3000rm -rf build",          // ideographic space
            "npm ci && \u200Brm -rf build",          // ZWSP
            "npm ci &&\u000Brm -rf build",           // VT right after &&
            "npm ci && \u000Crm -rf build",          // FF
            "npm ci\u000B&& rm -rf build",
            "npm\u00A0ci && rm -rf build",
            "npm ci \uFF06\uFF06 rm -rf build",      // fullwidth ＆＆
            "npm ci && rm\u0000 -rf build",          // NUL
            "npm ci && rm -rf build\r",
            "npm ci\n&& rm -rf build",
        ).forEach { assertNull(it, split(it)) }
    }

    /** MUST-1: a leading or trailing Unicode space is part of the first/last word for sh — never trimmed away. */
    @Test fun mustOne_leadingOrTrailingUnicodeSpace_neverSplit() {
        listOf(
            "\u00A0npm ci && npm test", "npm ci && npm test\u00A0", "\u3000npm ci", "npm ci\u2007",
            "\u000Bnpm ci && make", "npm ci && make\u000C", "\u2028npm ci && make", "\uFEFFnpm ci && make",
        ).forEach { assertNull(it, split(it)) }
        assertFalse(EnvSnapshot.isInstall("\u00A0npm ci"))
    }

    /** MUST-1, property: any char outside the allowlist, inserted anywhere in a destructive chain, means no split. */
    @Test fun mustOne_anyCharOutsideTheAllowlist_atAnyPosition_neverSplits() {
        val base = "npm ci && rm -rf build"
        val allowed = ('A'..'Z') + ('a'..'z') + ('0'..'9') + "_./@:=+%,~^- \t".toList()
        var checked = 0
        for (code in 0..0xFFFF) {
            val ch = code.toChar()
            if (ch in allowed) continue
            for (i in 0..base.length) {
                val c = base.substring(0, i) + ch + base.substring(i)
                val r = split(c)
                if (r != null) assertEquals("U+%04X at %d".format(code, i), c, r.skipped + " && " + r.rest)
                checked++
            }
        }
        assertTrue(checked > 1_000_000)
        // and a supplementary-plane space-like char too
        assertNull(split("npm ci && \uD83D\uDE00rm -rf build"))
    }

    /** The plain cases keep working; tabs are sh blanks too. */
    @Test fun plainChains_stillSplit() {
        assertEquals(s("npm ci", "npm test"), split("npm ci && npm test"))
        assertEquals(s("npm ci", "npm test"), split("npm ci\t&&\tnpm test"))
        assertEquals(s("npm ci", "npm test"), split("npm ci&&npm test"))
        assertEquals(s("npm ci", "npm test"), split("  npm ci && npm test  "))
        assertEquals(s("npm ci", ""), split("npm ci"))
        assertEquals(s("pip install -r requirements.txt", "cd app && pytest"), split("pip install -r requirements.txt && cd app && pytest"))
        assertEquals(s("npm ci --omit=dev", "npm run build"), split("npm ci --omit=dev && npm run build"))
        assertNull(split("npm ci && rm -rf build/*"))      // a glob is outside the grammar: runs whole
        assertNull(split("npm ci && if true"))             // reserved word: runs whole
    }

    /** SHOULD-1: only the root requirements.txt is the lock file restore() keyed on. */
    @Test fun shouldOne_otherRequirementFiles_areNotPlainInstalls() {
        listOf("pip install -r requirements-dev.txt", "pip install -r requirements.txt -r requirements-dev.txt", "pip3 install --requirement=dev.txt")
            .forEach { assertFalse(it, EnvSnapshot.isInstall(it)); assertNull(it, split(it)) }
        listOf("pip install -r requirements.txt", "python3 -m pip install -r requirements.txt")
            .forEach { assertTrue(it, EnvSnapshot.isInstall(it)) }
    }

    /** SHOULD-2: `&&&` (and a lone `&`) is never split. */
    @Test fun shouldTwo_tripleOrLoneAmpersand_neverSplit() {
        listOf("npm ci &&& rm -rf build", "npm ci & rm -rf build", "npm ci &&&& make", "npm ci && & make").forEach { assertNull(it, split(it)) }
    }

    /** SHOULD-3: every installer word ends on a boundary — `poetry installx` is not an install. */
    @Test fun shouldThree_installerWordsEndOnABoundary() {
        listOf("poetry installx", "uv syncx", "bundle installer", "composer installs", "flutter pub getx", "pip install -rfoo.txt")
            .forEach { assertFalse(it, EnvSnapshot.isInstall(it)) }
        assertNull(split("poetry installx && make"))
        listOf("poetry install", "uv sync", "bundle install", "composer install", "flutter pub get", "dart pub get")
            .forEach { assertTrue(it, EnvSnapshot.isInstall(it)) }
    }
}
