package com.jarves.mh.outlaw.run

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** PB2d: RV-PB2 (delta) MUST-1 and SHOULDs 1-2. The MUST and SHOULD-1 tests fail on pb2 @7f96e54. */
class Pb2dReviewFixTest {

    @get:Rule val tmp = TemporaryFolder()

    /** MUST-1 (delta): a comment, a negation, an `exec` or any word before the installer never becomes live text. */
    @Test fun mustOne_commentNegationExecOrPrefix_runWhole() {
        listOf(
            "npm ci # deps && rm -rf build",
            "echo hi && npm ci # && rm -rf build",
            "! npm ci && rm -rf build",
            "exec npm ci && rm -rf build",
            "echo npm ci",
        ).forEach { assertNull(it, EnvSnapshot.splitInstall(it)) }
        assertEquals(EnvSnapshot.Companion.InstallSplit("npm ci", "npm test"), EnvSnapshot.splitInstall("npm ci && npm test"))
    }

    /** MUST-1 (delta), same class: grouping and other prefixes (`time`, `FOO=1`, `env`) run whole too. */
    @Test fun mustOne_groupingAndOtherPrefixes_runWhole() {
        listOf(
            "npm ci && { rm -rf build }",
            "time npm ci && rm -rf build",
            "FOO=1 npm ci && make",
            "env CI=1 npm ci && make",
            "sudo npm ci && make",
        ).forEach { assertNull(it, EnvSnapshot.splitInstall(it)) }
        assertFalse(EnvSnapshot.isInstall("echo npm ci"))
        assertEquals(
            EnvSnapshot.Companion.InstallSplit("pip install -r requirements.txt", "cd app && pytest"),
            EnvSnapshot.splitInstall("pip install -r requirements.txt && cd app && pytest"),
        )
        assertEquals(EnvSnapshot.Companion.InstallSplit("npm ci", ""), EnvSnapshot.splitInstall("npm ci"))
    }

    /** SHOULD-1 (delta): an installer flag pointing at another folder or lock file is not a plain install of the root's. */
    @Test fun shouldOne_installerFlagsPointingElsewhere_areNotPlainInstalls() {
        listOf(
            "npm ci --prefix web", "pip install -r web/requirements.txt", "poetry install -C web", "uv sync --project web",
            "composer install -d web", "bundle install --gemfile web/Gemfile", "yarn --cwd web", "uv sync --directory=web",
        ).forEach { assertFalse(it, EnvSnapshot.isInstall(it)); assertNull(it, EnvSnapshot.splitInstall(it)) }
        listOf("npm ci", "pip install -r requirements.txt", "poetry install", "uv sync", "composer install", "bundle install", "yarn")
            .forEach { assertTrue(it, EnvSnapshot.isInstall(it)) }
    }

    /** SHOULD-2 (delta): a store that cannot be deleted neither throws out of sweepOrphans/forget nor stops the others. */
    @Test fun shouldTwo_oneUndeletableStore_doesNotStopTheSweep() {
        val root = File(tmp.root, "store").apply { mkdirs() }
        val gone = File(tmp.root, "gone").apply { mkdirs() }.absolutePath // parent exists, project does not: an orphan
        fun store(name: String) = File(root, name).apply {
            mkdirs(); File(this, EnvSnapshot.PROJECT_FILE).writeText(gone + "/" + name)
        }
        val stuck = store("a-stuck")
        val locked = File(stuck, "locked").apply { mkdirs(); File(this, "f.tgz").writeText("x"); setWritable(false, false) }
        val free = store("b-free")
        try {
            EnvSnapshot(root).sweepOrphans()
            assertFalse(free.exists())
            EnvSnapshot(root).forget(File(gone))
        } finally {
            locked.setWritable(true, false)
        }
    }
}
