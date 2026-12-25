package com.jarves.mh.outlaw.godot

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GodotR8ForgetTest {
    @Test fun canonicalAndNestedProjectsGoWithTheDeletedWorkspace() {
        val parent = Files.createTempDirectory("r8forget").toFile()
        try {
            val base = File(parent, "workspaces/id").apply { mkdirs() }
            val rootPath = File(base, "nested/game/godot").apply { mkdirs() }
            val mission = File(parent, "mission-worktrees/projectTask/godot").apply { mkdirs() }
            val direct = File(base, "godot").apply { mkdirs() }
            val linked = File(parent, "workspace-alias")
            Files.createSymbolicLink(linked.toPath(), base.toPath())
            val store = AutoloadYesStore(File(parent, "yes"))
            val id = "a".repeat(64)
            store.add(rootPath, id)  // R7-era unowned yes under a nested rootPath
            store.add(direct, id)    // unowned yes under the workspace itself
            store.add(mission, id, "id") // a mission worktree may live outside the workspace
            assertTrue(store.contains(rootPath, id))
            // A non-canonical spelling of the base is used at deletion; the yeses of every project beneath it go.
            store.forgetWorkspace(File(linked, "./"), "id")
            for (project in listOf(rootPath, mission, direct)) assertFalse(project.path, store.contains(project, id))
        } finally { parent.deleteRecursively() }
    }
}
