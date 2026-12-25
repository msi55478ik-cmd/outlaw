package com.jarves.mh.outlaw.tool.mcp

import com.jarves.mh.mcp.OwnerOnlyFiles
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v22-mcp R2 (critic 2-S1): bridge tokens per project AND engine session, revocable; token files owner-only from the first byte. */
class V22BridgeTokenScopeTest {
    @Test fun oneTokenPerProjectAndEngineSession_stableForAWarmEngine_revokedPerProject() {
        val t = BridgeTokens()
        val aClaude = t.tokenFor("A", BridgeTokens.CLAUDE)
        val aAgy = t.tokenFor("A", BridgeTokens.AGY)
        val aCursor = t.tokenFor("A", BridgeTokens.acp("cursor"))
        val bClaude = t.tokenFor("B", BridgeTokens.CLAUDE)
        assertEquals(4, setOf(aClaude, aAgy, aCursor, bClaude).size)
        assertEquals(64, aClaude.length)
        assertEquals(aClaude, t.tokenFor("A", "Claude"))
        assertEquals(BridgeTokens.Key("A", BridgeTokens.AGY), t.find(aAgy))
        assertEquals(BridgeTokens.Key("B", BridgeTokens.CLAUDE), t.find(bClaude))
        assertNull(t.find(""))
        assertNull(t.find(aClaude.dropLast(1)))
        t.forget("A")
        assertNull(t.find(aClaude)); assertNull(t.find(aAgy)); assertNull(t.find(aCursor))
        assertEquals(BridgeTokens.Key("B", BridgeTokens.CLAUDE), t.find(bClaude))
        assertNotEquals(aClaude, t.tokenFor("A", BridgeTokens.CLAUDE))
    }

    @Test fun tokenFilesAreOwnerOnlyFromTheFirstByte_andTightenAnOldWorldReadableCopy() {
        val home = Files.createTempDirectory("v22tok").toFile()
        try {
            val dir = File(home, ".outlaw/mcp/demo")
            val old = File(dir.apply { mkdirs() }, "claude.json").apply { writeText("old") }
            Files.setPosixFilePermissions(old.toPath(), PosixFilePermissions.fromString("rw-r--r--"))
            Files.setPosixFilePermissions(dir.toPath(), PosixFilePermissions.fromString("rwxr-xr-x"))
            val f = OwnerOnlyFiles.write(dir, "claude.json", "{\"token\":\"x\"}")
            assertEquals("{\"token\":\"x\"}", f.readText())
            assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(f.toPath())))
            assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(dir.toPath())))
            assertTrue(dir.listFiles()!!.map { it.name } == listOf("claude.json"))
        } finally { home.deleteRecursively() }
    }
}
