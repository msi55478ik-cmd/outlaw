package com.jarves.mh.ui.webapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Outlaw 0.2 item 4: the home-screen app reads only its own folder's files. RED on fee097c7 + stub. */
class WebAppFilesTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun onlyTheAppsOwnFilesAreServed() {
        val root = File(tmp.root, "app").apply { mkdirs() }
        File(root, "index.html").writeText("<h1>x</h1>")
        File(root, "css").mkdirs(); File(root, "css/style.css").writeText("h1{}")
        File(tmp.root, "secret.txt").writeText("no")
        assertEquals(File(root, "index.html").canonicalFile, WebAppFiles.resolve(root, "/"))
        assertEquals(File(root, "index.html").canonicalFile, WebAppFiles.resolve(root, ""))
        assertEquals(File(root, "css/style.css").canonicalFile, WebAppFiles.resolve(root, "/css/style.css"))
        assertNull(WebAppFiles.resolve(root, "/../secret.txt"))
        assertNull(WebAppFiles.resolve(root, "/css/../../secret.txt"))
        assertNull(WebAppFiles.resolve(root, "/missing.js"))
        assertNull("a folder without index.html", WebAppFiles.resolve(root, "/css/"))
    }

    @Test fun typesForTheBrowser() {
        assertEquals("text/html", WebAppFiles.mime("index.html"))
        assertEquals("text/css", WebAppFiles.mime("a/style.CSS"))
        assertEquals("text/javascript", WebAppFiles.mime("app.js"))
        assertEquals("image/png", WebAppFiles.mime("icon.png"))
        assertEquals("application/octet-stream", WebAppFiles.mime("data.bin"))
    }
}
