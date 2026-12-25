package com.jarves.mh.cloud

import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** v22-ag: heavy jobs offloaded to the cloud VM (the Blender/Godot lanes' « Cloud » target), against a fake API. */
class CloudOffloadTest {
    @get:Rule val tmp = TemporaryFolder()

    private class Fake(val script: MutableList<Pair<String, Pair<Int, String>>>) : CloudTransport {
        val seen = ArrayList<String>()
        override fun exchange(method: String, url: String, headers: Map<String, String>, body: ByteArray?): CloudResponse = next("$method $url ${body?.toString(Charsets.UTF_8).orEmpty()}")
        override fun upload(url: String, headers: Map<String, String>, file: File, cancelled: () -> Boolean): CloudResponse {
            val names = TarArchiveInputStream(file.inputStream()).use { t -> generateSequence { t.nextEntry }.map { it.name }.toList() }
            return next("PUT $url ${names.joinToString(",")}")
        }
        private fun next(line: String): CloudResponse {
            seen += line
            val (expect, answer) = script.removeAt(0)
            check(expect in line) { "expected «$expect» in «$line»" }
            return CloudResponse(answer.first) { answer.second.byteInputStream() }
        }
    }

    private fun project(): File = tmp.newFolder("game").apply {
        File(this, "project.godot").writeText("[application]")
        File(this, "scenes").mkdirs(); File(this, "scenes/main.tscn").writeText("[gd_scene]")
        File(this, "build").mkdirs(); File(this, "build/old.apk").writeText("old")
        File(this, ".git").mkdirs(); File(this, ".git/HEAD").writeText("ref")
        File(this, "local.properties").writeText("sdk.dir=/x"); File(this, "release.jks").writeText("k"); File(this, ".env").writeText("TOKEN=x")
        File(this, "prod.env").writeText("A=1"); File(this, "id_ed25519").writeText("k"); File(this, ".ssh").mkdirs(); File(this, ".ssh/config").writeText("x")
        File(this, "service-account-dev.json").writeText("{}")
        File(this, "gradle.properties").writeText("org.gradle.jvmargs=-Xmx2g\nRELEASE_STORE_PASSWORD=hunter2\nsigning.keyPassword: x\nandroid.useAndroidX=true")
        runCatching { java.nio.file.Files.createSymbolicLink(File(this, "link").toPath(), File("/etc/passwd").toPath()) }
    }

    @Test fun aFirstJobMakesTheVmSendsTheProjectRunsAndBringsTheApkBack() {
        val dir = project()
        val store = CloudEnvStore(File(tmp.root, "envs.json"))
        val f = Fake(mutableListOf(
            "POST https://generativelanguage.googleapis.com/v1beta/interactions" to (200 to """{"id":"i0","status":"completed","environment_id":"envA"}"""),
            "/upload/v1beta/environments/envA/files/workspace/jobs/" to (200 to "{}"),
            "\"background\":true" to (200 to """{"id":"i1","status":"in_progress","environment_id":"envA"}"""),
            "GET https://generativelanguage.googleapis.com/v1beta/interactions/i1" to (200 to """{"id":"i1","status":"in_progress"}"""),
            "GET https://generativelanguage.googleapis.com/v1beta/interactions/i1" to (200 to """{"id":"i1","status":"completed","usage":{"total_tokens":"900000"},"steps":[{"type":"model_output","content":[{"text":"Built build/game.apk"}]}]}"""),
            "/out/game.apk?alt=media" to (200 to "APKBYTES"),
        ))
        val steps = ArrayList<String>()
        val r = CloudOffload(AgyCloudClient({ "AIzaK" }, f), store, { 1_000_000L }, sleep = {}).run(
            "p1", CloudJob(CloudJobKind.GODOT_ANDROID, dir, "build/game.apk"), tmp.newFolder("t"), progress = { steps += it },
        )
        assertTrue(r.ok)
        assertEquals("APKBYTES", r.artifact!!.readText())
        assertEquals(File(dir, "cloud/game.apk").canonicalFile, r.artifact)
        assertEquals("envA", store.get("p1"))
        assertEquals(900_000L, r.tokens)
        assertEquals(listOf("start", "upload", "run", "download"), steps)
        val sent = f.seen[1]
        assertTrue(sent, "project.godot" in sent && "scenes/main.tscn" in sent)
        assertFalse(sent, "build/" in sent.substringAfter("extract=true") || ".git" in sent || "link" in sent.substringAfter("overwrite=true"))
        assertFalse(sent, "local.properties" in sent || "release.jks" in sent || ".env" in sent || "id_ed25519" in sent || ".ssh" in sent || "service-account" in sent)
        assertTrue(sent, "gradle.properties" in sent)
        assertTrue(f.seen[2], "\"max_total_tokens\":1000000" in f.seen[2] && "\"environment\":\"envA\"" in f.seen[2])
        assertTrue(f.script.isEmpty())
    }

    @Test fun anExpiredVmIsForgottenAndANewOneMade() {
        val store = CloudEnvStore(File(tmp.root, "envs.json")).apply { put("p1", "gone") }
        val f = Fake(mutableListOf(
            "GET https://generativelanguage.googleapis.com/v1beta/environments/gone" to (404 to """{"error":{"code":"not_found"}}"""),
            "\"environment\":\"remote\"" to (200 to """{"id":"i0","status":"completed","environment_id":"envB"}"""),
            "extract=true" to (200 to "{}"),
            "background" to (200 to """{"id":"i1","status":"failed","steps":[{"type":"model_output","content":[{"text":"No Android SDK licence"}]}]}"""),
        ))
        val r = CloudOffload(AgyCloudClient({ "AIzaK" }, f), store, { 300_000L }, sleep = {})
            .run("p1", CloudJob(CloudJobKind.GRADLE_APK, project(), "app/build/outputs/apk/debug/app-debug.apk"), tmp.newFolder("t"))
        assertFalse(r.ok)
        assertEquals("No Android SDK licence", r.summary)
        assertEquals("envB", store.get("p1"))
    }

    @Test fun cancellingStopsTheRemoteRun() {
        val store = CloudEnvStore(File(tmp.root, "envs.json")).apply { put("p1", "envA") }
        val f = Fake(mutableListOf(
            "environments/envA" to (200 to """{"id":"envA","status":"idle"}"""),
            "extract=true" to (200 to "{}"),
            "background" to (200 to """{"id":"i9","status":"in_progress"}"""),
            "interactions/i9:cancel" to (200 to "{}"),
        ))
        val r = CloudOffload(AgyCloudClient({ "AIzaK" }, f), store, { 300_000L }, sleep = {})
            .run("p1", CloudJob(CloudJobKind.BLENDER_RENDER, project(), "blender/renders/f.png"), tmp.newFolder("t"), cancelled = { true })
        assertFalse(r.ok)
        assertEquals("cancelled", r.summary)
    }

    @Test fun thePromptNamesTheJobAndWhereTheResultGoes() {
        val p = CloudJobs.prompt(CloudJob(CloudJobKind.BLENDER_RENDER, File("x"), "blender/renders/f 1.png", note = "frame 12"))
        assertTrue("Cycles on the CPU" in p)
        assertTrue("/workspace/jobs/job/project/blender/renders/f 1.png" in p && "/workspace/jobs/job/out/f 1.png" in p)
        assertTrue("frame 12" in p)
        assertTrue("Do not print secrets" in p)
    }

    @Test fun storeKeepsOneVmPerProject() {
        val s = CloudEnvStore(File(tmp.root, "d/envs.json"))
        s.put("a", "e1"); s.put("b", "e2"); s.put("a", null)
        assertEquals(null, s.get("a"))
        assertEquals("e2", s.get("b"))
    }

    @Test fun gradlePropertiesLoseTheirSecretLines() {
        val out = CloudJobs.filterProperties("org.gradle.jvmargs=-Xmx2g\nRELEASE_STORE_PASSWORD=hunter2\nsigning.keyPassword: x\nMY_API_TOKEN=abc\n# password=comment\nandroid.useAndroidX=true")
        assertEquals("org.gradle.jvmargs=-Xmx2g\n# password=comment\nandroid.useAndroidX=true", out)
    }

    @Test fun aNetworkBlipWhilePollingIsRetriedThenTheRunIsCancelled() {
        val store = CloudEnvStore(File(tmp.root, "envs.json")).apply { put("p1", "envA") }
        val f = Fake(mutableListOf(
            "environments/envA" to (200 to """{"id":"envA","status":"idle"}"""),
            "extract=true" to (200 to "{}"),
            "background" to (200 to """{"id":"i9","status":"in_progress"}"""),
            "interactions/i9" to (503 to "busy"),
            "interactions/i9" to (200 to """{"id":"i9","status":"in_progress"}"""),
            "interactions/i9" to (503 to "busy"), "interactions/i9" to (503 to "busy"), "interactions/i9" to (503 to "busy"), "interactions/i9" to (503 to "busy"),
            "interactions/i9:cancel" to (200 to "{}"),
        ))
        val e = org.junit.Assert.assertThrows(CloudException::class.java) {
            CloudOffload(AgyCloudClient({ "AIzaK" }, f), store, { 300_000L }, sleep = {})
                .run("p1", CloudJob(CloudJobKind.GODOT_WEB, project(), "build/web/index.html"), tmp.newFolder("t"))
        }
        assertEquals(CloudError.SERVER, e.error)
        assertTrue(f.script.isEmpty())
    }

    @Test fun aRunPastTheTimeLimitIsCancelled() {
        val store = CloudEnvStore(File(tmp.root, "envs.json")).apply { put("p1", "envA") }
        var now = 0L
        val f = Fake(mutableListOf(
            "environments/envA" to (200 to """{"id":"envA","status":"active"}"""),
            "extract=true" to (200 to "{}"),
            "background" to (200 to """{"id":"i5","status":"in_progress"}"""),
            "interactions/i5" to (200 to """{"id":"i5","status":"in_progress"}"""),
            "interactions/i5:cancel" to (200 to "{}"),
        ))
        val r = CloudOffload(AgyCloudClient({ "AIzaK" }, f), store, { 300_000L }, sleep = { now += it }, maxWaitMs = 5_000L, pollMs = 10_000L, clock = { now })
            .run("p1", CloudJob(CloudJobKind.GRADLE_APK, project(), "a.apk"), tmp.newFolder("t"))
        assertEquals("timeout", r.summary)
        assertTrue(f.script.isEmpty())
    }

    @Test fun aMissingArtifactIsAPlainFailureNotAnExpiredVm() {
        val store = CloudEnvStore(File(tmp.root, "envs.json")).apply { put("p1", "envA") }
        val f = Fake(mutableListOf(
            "environments/envA" to (200 to """{"id":"envA","status":"active"}"""),
            "extract=true" to (200 to "{}"),
            "background" to (200 to """{"id":"i1","status":"completed","steps":[{"type":"model_output","content":[{"text":"no apk"}]}]}"""),
            "alt=media" to (404 to """{"error":{"message":"Requested entity was not found.","code":"not_found"}}"""),
        ))
        val r = CloudOffload(AgyCloudClient({ "AIzaK" }, f), store, { 300_000L }, sleep = {})
            .run("p1", CloudJob(CloudJobKind.GRADLE_APK, project(), "a.apk"), tmp.newFolder("t"))
        assertFalse(r.ok)
        assertEquals("envA", store.get("p1"))
    }
}
