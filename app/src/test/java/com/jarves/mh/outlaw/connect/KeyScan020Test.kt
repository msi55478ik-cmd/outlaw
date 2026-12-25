package com.jarves.mh.outlaw.connect

import com.jarves.mh.outlaw.vault.InMemorySecretVault
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

/** OUTLAW 0.2.0 lot I1: keys found in the local Ubuntu, read-only, values never in the result, nothing stored without « Ranger ». */
class KeyScan020Test {
    @get:Rule val tmp = TemporaryFolder()

    private val openai = "sk-proj-" + "A1b2C3d4E5f6G7h8I9j0K1l2M3n4"
    private val github = "ghp_" + "abcdefghijklmnopqrstuvwxyz0123456789"

    private fun rootfs(): File {
        val r = tmp.newFolder("rootfs")
        File(r, "root/site").mkdirs()
        File(r, "root/.env").writeText("OPENAI_API_KEY=$openai\nDEBUG=1\n")
        File(r, "root/.config/gh").mkdirs()
        File(r, "root/.config/gh/hosts.yml").writeText("github.com:\n    oauth_token: $github\n")
        File(r, "root/site/.env").writeText("OPENAI_API_KEY=$openai\n") // the same key twice: listed once
        return r
    }

    @Test fun findsTheKindsWhereTheyAreWithoutTheirValues() {
        val r = rootfs()
        val found = KeyScan.scan(r)
        assertEquals(listOf("OpenAI", "GitHub"), found.map { it.brand })
        assertEquals("~/.env", found[0].path)
        assertEquals(openai.takeLast(4), found[0].last4)
        val printed = found.toString() + found.joinToString { it.path + it.domain + it.kindId }
        assertFalse(printed.contains(openai)); assertFalse(printed.contains(github))
        assertFalse(printed.contains(openai.dropLast(4)))
    }

    @Test fun filesOutsideTheListAreNeverRead() {
        val r = rootfs()
        File(r, "root/notes.txt").writeText("ANTHROPIC=sk-ant-" + "x".repeat(40))
        File(r, "root/site/deep").mkdirs()
        File(r, "root/site/deep/.env").writeText("K=gsk_" + "y".repeat(30))
        File(r, "etc").mkdirs(); File(r, "etc/environment").writeText("T=hf_" + "z".repeat(34))
        assertEquals(setOf("openai", "github"), KeyScan.scan(r).map { it.kindId }.toSet())
    }

    @Test fun aLinkOutOfTheLinuxIsNotFollowed() {
        val r = rootfs()
        val outside = tmp.newFile("outside.env").apply { writeText("K=gsk_" + "q".repeat(30)) }
        File(r, "root/.env.local").let { runCatching { Files.createSymbolicLink(it.toPath(), outside.toPath()) } }
        assertTrue(KeyScan.scan(r).none { it.kindId == "groq" })
    }

    @Test fun hugeFilesAreSkipped() {
        val r = rootfs()
        File(r, "root/.bashrc").writeText("export K=gsk_" + "w".repeat(30) + "\n" + "#".repeat(KeyScan.MAX_FILE_BYTES))
        assertTrue(KeyScan.scan(r).none { it.kindId == "groq" })
    }

    @Test fun nothingIsStoredWithoutRangerAndRangerStoresOnlyThatKey() {
        val r = rootfs()
        val vault = InMemorySecretVault()
        val found = KeyScan.scan(r)
        assertTrue("scanning stores nothing", vault.list().isEmpty())
        val gh = found.first { it.kindId == "github" }
        val value = KeyScan.valueOf(r, gh)
        assertNotNull(value)
        assertEquals(github, String(value!!))
        vault.store(CoffreKeys.NS, gh.domain, gh.domain, value, gh.domain)
        assertEquals(listOf("api.github.com"), vault.list().map { it.handle.slot })
        // The key changed on disk since the scan: nothing is read for it.
        File(r, "root/.config/gh/hosts.yml").writeText("github.com:\n")
        assertNull(KeyScan.valueOf(r, gh))
    }

    @Test fun noToolOrModelPathReachesTheScan() {
        val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
        val users = main.walk().filter { it.isFile && it.extension == "kt" && it.readText().contains("KeyScan.") }.map { it.name }.toSet()
        assertTrue("only the Coffre screen calls the scan: $users", users.all { it == "VaultScreen.kt" || it == "KeyScan.kt" || it == "KeyScanCard.kt" })
    }
}
