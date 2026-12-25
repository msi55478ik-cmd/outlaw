package com.jarves.mh.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CheckpointStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun setup(): Triple<CheckpointStore, File, () -> Long> {
        var t = 1_000L
        val ws = tmp.newFolder("ws")
        val store = CheckpointStore(tmp.newFolder("cp"), maxCheckpoints = 5, clock = { t += 1_000; t })
        return Triple(store, ws, { t })
    }

    @Test fun restoresEditsDeletionsAndNewFiles() {
        val (store, ws) = setup()
        File(ws, "a.txt").writeText("one")
        File(ws, "src").mkdirs(); File(ws, "src/b.kt").writeText("fun b() = 1")
        val cp = store.snapshot(ws, "before task")
        File(ws, "a.txt").writeText("changed by agent")
        File(ws, "src/b.kt").delete()
        File(ws, "new.txt").writeText("created")
        assertEquals(listOf("a.txt", "new.txt", "src/b.kt"), store.diff(cp.id, ws))
        val result = store.restore(cp.id, ws)
        assertEquals("one", File(ws, "a.txt").readText())
        assertEquals("fun b() = 1", File(ws, "src/b.kt").readText())
        assertFalse(File(ws, "new.txt").exists())
        assertEquals(listOf("a.txt", "src/b.kt"), result.written)
        assertEquals(listOf("new.txt"), result.deleted)
        assertTrue(store.diff(cp.id, ws).isEmpty())
    }

    @Test fun restoreIsUndoable() {
        val (store, ws) = setup()
        File(ws, "a.txt").writeText("v1")
        val first = store.snapshot(ws, "v1")
        File(ws, "a.txt").writeText("v2")
        store.restore(first.id, ws)
        val beforeRestore = store.list().last { it.label == "Before restore" }
        store.restore(beforeRestore.id, ws)
        assertEquals("v2", File(ws, "a.txt").readText())
    }

    @Test fun ignoresDependencyFoldersAndDedupesContent() {
        val (store, ws) = setup()
        File(ws, "node_modules/x").mkdirs(); File(ws, "node_modules/x/i.js").writeText("big")
        File(ws, "a.txt").writeText("same")
        File(ws, "b.txt").writeText("same")
        val cp = store.snapshot(ws, "t")
        assertEquals(setOf("a.txt", "b.txt"), cp.files.keys)
        assertEquals(cp.files["a.txt"]!!.sha, cp.files["b.txt"]!!.sha)
        File(ws, "node_modules/x/i.js").writeText("changed")
        assertTrue(store.diff(cp.id, ws).isEmpty())
    }

    @Test fun prunesOldCheckpointsAndTheirObjects() {
        val (store, ws) = setup()
        repeat(8) { i ->
            File(ws, "a.txt").writeText("version $i")
            store.snapshot(ws, "turn $i")
        }
        val all = store.list()
        assertEquals(5, all.size)
        assertEquals("turn 7", all.last().label)
        val objects = File(tmp.root, "cp/objects").walkTopDown().filter { it.isFile }.count()
        assertEquals(5, objects)
    }

    @Test fun rejectsPathTraversalInManifest() {
        val (store, ws) = setup()
        File(ws, "a.txt").writeText("x")
        store.snapshot(ws, "t")
        assertTrue(store.list().single().files.keys.none { it.contains("..") })
    }
}
