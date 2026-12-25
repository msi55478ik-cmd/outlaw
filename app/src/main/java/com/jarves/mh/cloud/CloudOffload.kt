package com.jarves.mh.cloud

import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.json.JSONObject
import java.io.File

/**
 * v22-ag: heavy jobs sent to the « Ordinateur cloud » (Gradle APK, Godot Android export, Blender render). The Blender
 * (d55678e9) and Godot (21fcff92) lanes call [CloudOffload.run] behind their « Cloud » export target: the project goes
 * up as one tar, the agent installs what the VM lacks (measured: no Java, no Blender, no Godot; apt + internet are
 * there), runs the build, and the artefact comes back into the project's `cloud/` folder.
 */
enum class CloudJobKind { GRADLE_APK, GODOT_ANDROID, GODOT_WEB, BLENDER_RENDER, CUSTOM }

data class CloudJob(
    val kind: CloudJobKind,
    /** Folder of the project on the phone (sent minus build outputs). */
    val projectDir: File,
    /**
     * What to bring back, relative to the project in the VM (« build/game.apk », « blender/renders/frame 1.png »; spaces
     * and accents are fine). Must not be empty, absolute or contain « .. »: [CloudOffload.run] throws
     * IllegalArgumentException for such a path ([CloudPaths.clean]).
     */
    val artifact: String,
    /** Extra words from the person or the calling engine (export preset, frame, …). */
    val note: String = "",
)

data class CloudJobResult(
    val ok: Boolean,
    val artifact: File?,
    val summary: String,
    val environmentId: String?,
    val tokens: Long,
    /** With [CloudOffload.CHANGED]: what the folder holds now, to show again before anything is sent. */
    val plan: CloudJobs.UploadPlan? = null,
)

object CloudJobs {
    /** Where « Envoyer des fichiers » puts the person's working copy (the card's own tasks run there). */
    const val REMOTE_DIR = "workspace/project"

    /** Every upload tar this app writes starts with this (swept by [sweepLeftovers] when nothing runs). */
    const val TAR_PREFIX = "outlaw-cloud-upload-"

    /**
     * When this object was first used in this process: every tar this process writes goes through [pack], so it is
     * written after this moment.
     */
    private val LOADED_AT = System.currentTimeMillis()

    /**
     * Deletes upload tars a killed process left in [dir] (up to 400 MB each): only tars last written before this process
     * started using the cloud code ([before], with 2 s of slack for coarse file times), and nothing at all while a job of
     * this process runs ([CloudOffload.anyJobRunning]). Safe to call at any time, from any lane.
     */
    fun sweepLeftovers(dir: File, before: Long = LOADED_AT - 2_000L) {
        if (CloudOffload.anyJobRunning()) return
        dir.listFiles { f ->
            f.isFile && f.name.endsWith(".tar") && (f.name.startsWith(TAR_PREFIX) || f.name.startsWith("upload-")) &&
                f.lastModified() in 1 until before
        }?.forEach { it.delete() }
    }

    /** Where each job's fresh copy lives in the VM (`workspace/jobs/<id>/project`, result in `…/out/`). */
    const val JOBS_DIR = "workspace/jobs"

    /** The artefact's file name in the job's out/ folder. */
    fun outName(job: CloudJob): String = CloudPaths.clean(job.artifact).substringAfterLast('/')

    /**
     * The instruction the VM's agent gets for a job uploaded to /[jobDir]/project. Plain, bounded, says where the
     * artefact must end up, and that nothing is copied there when this run did not build it.
     *
     * Older job folders: the agent deletes only folders of [JOBS_DIR] whose name sorts before this job's id (ids start
     * with a fixed-width time, [CloudOffload.jobId], so a job that started later always sorts after), and never the
     * folders of [keep] (jobs of this process still running, whatever their time). Decided when the run is posted.
     */
    fun prompt(job: CloudJob, jobDir: String = "$JOBS_DIR/job", keep: Collection<String> = emptyList()): String {
        val what = when (job.kind) {
            CloudJobKind.GRADLE_APK ->
                "Build the Android app with Gradle (install a JDK 17 and the Android command-line tools/SDK if missing, accept licences, use the project's gradlew). Produce a debug APK."
            CloudJobKind.GODOT_ANDROID ->
                "Export the Godot 4 project for Android (install the matching Godot headless binary, export templates, a JDK 17 and the Android SDK if missing; create a debug keystore if none). Use --headless --export-debug with the project's Android preset."
            CloudJobKind.GODOT_WEB ->
                "Export the Godot 4 project for the Web (install the matching Godot headless binary and export templates if missing). Use --headless --export-release with the project's Web preset."
            CloudJobKind.BLENDER_RENDER ->
                "Render the Blender scene with Cycles on the CPU (install Blender 4.x or newer for Linux x86_64 if missing; no GPU here)."
            CloudJobKind.CUSTOM -> "Do the task below."
        }
        return buildString {
            appendLine("You are running in Google's cloud VM for the Outlaw app; the project was uploaded to /$jobDir/project.")
            val self = jobDir.substringAfterLast('/')
            val except = keep.filter { it != self }.sorted()
            appendLine(
                "First, in /$JOBS_DIR, delete only the folders whose name sorts before `$self` (plain character order: older jobs)" +
                    (if (except.isEmpty()) "" else ", except ${except.joinToString { "`$it`" }} (still running)") +
                    ". Never delete /$jobDir, any later folder or your installed tools.",
            )
            appendLine(what)
            if (job.note.isNotBlank()) appendLine("Details: ${job.note.trim().take(2000)}")
            // Paths between backticks: CloudPaths.clean refuses backticks and line breaks, so a name stays one quoted token.
            appendLine("The result is `/$jobDir/project/${CloudPaths.clean(job.artifact)}`. Only if this run produced it, copy it to `/$jobDir/out/${outName(job)}`; if the build failed, copy nothing.")
            appendLine("Do not print secrets. If something cannot be done, stop and say exactly what is missing.")
            append("Answer in 5 lines max: what you did and the result path.")
        }
    }

    /** Folders never sent (outputs, caches, VCS). */
    val SKIP = setOf("build", ".gradle", ".git", "node_modules", ".godot", ".import", "cloud", ".outlaw", ".idea", ".cxx")

    /**
     * Folders that hold credentials: never sent. `shared_prefs`/`databases`/`no_backup` are an Android app's private
     * data (the Coffre is `shared_prefs/pocket_secrets.xml`): a project pointed at an app's data folder still keeps them.
     */
    val SECRET_DIRS = setOf(
        ".ssh", ".gnupg", ".aws", ".azure", ".kube", ".docker", ".config", ".android",
        ".gemini", ".claude", ".codex", ".openai",
        "shared_prefs", "databases", "no_backup",
    )

    private val SECRET_FILES = setOf(
        "local.properties", "keystore.properties", "secrets.properties", "signing.properties", "google-services.json",
        ".netrc", ".npmrc", ".pypirc", ".git-credentials", ".gitcredentials", ".pgpass",
        "pocket_secrets.xml", "outlaw_provider_keys.xml", "outlaw_mcp_secrets.xml", "outlaw_secret_vault.xml",
    )

    /** Files that hold secrets never leave the phone (signing keys, SSH keys, tokens, env files, service accounts). */
    fun secret(name: String): Boolean {
        val n = name.lowercase()
        return n in SECRET_FILES || n.startsWith(".env") || n.endsWith(".env") ||
            n.startsWith("id_rsa") || n.startsWith("id_ed25519") || n.startsWith("id_ecdsa") || n.startsWith("id_dsa") ||
            (n.endsWith(".json") && (n.startsWith("credentials") || n.startsWith("service-account") || n.startsWith("service_account") || n.startsWith("client_secret"))) ||
            listOf(".jks", ".keystore", ".p12", ".pfx", ".pem", ".key", ".gpg", ".asc", ".ovpn").any { n.endsWith(it) }
    }

    /**
     * Key-shaped text (Google/Gemini and OAuth, OpenAI, Anthropic, ElevenLabs, Stripe, Groq, xAI, GitLab, npm, GitHub,
     * Slack, AWS, Hugging Face tokens, PEM private keys, service-account JSON). A file holding one stays on the phone
     * whatever its name. Read as Latin-1 in 1 MB windows so a binary file cannot throw and memory stays small; files over
     * [SCAN_MAX_BYTES] are not read (counted in the summary). A pattern list is a net, not a proof: the summary shows
     * every file count before anything leaves.
     */
    private val KEY_PATTERNS = listOf(
        Regex("(?<![A-Za-z0-9_])AIza[0-9A-Za-z_\\-]{35}"),
        Regex("(?<![A-Za-z0-9_-])sk-(?:ant-|proj-)[A-Za-z0-9_\\-]{20,}"),
        // A bare « sk- » key has a digit and 32+ characters: kebab-case CSS/HTML names (« sk-header-title-… ») stay sendable.
        Regex("(?<![A-Za-z0-9_-])sk-(?=[A-Za-z_\\-]*[0-9])[A-Za-z0-9_\\-]{32,}"),
        Regex("(?<![A-Za-z0-9_])(?:sk|rk)_(?:live|test)_[A-Za-z0-9]{16,}"),
        Regex("(?<![A-Za-z0-9_])sk_[a-f0-9]{40,}"),
        Regex("(?<![A-Za-z0-9_])gsk_[A-Za-z0-9]{40,}"),
        Regex("(?<![A-Za-z0-9_])xai-[A-Za-z0-9]{40,}"),
        Regex("(?<![A-Za-z0-9_])glpat-[A-Za-z0-9_\\-]{20,}"),
        Regex("(?<![A-Za-z0-9_])npm_[A-Za-z0-9]{36}"),
        Regex("(?<![A-Za-z0-9_])ya29\\.[0-9A-Za-z_\\-]{20,}"),
        Regex("(?<![A-Za-z0-9_])gh[pousr]_[A-Za-z0-9]{36}"),
        Regex("(?<![A-Za-z0-9_])github_pat_[A-Za-z0-9_]{40,}"),
        Regex("(?<![A-Za-z0-9_])xox[abprs]-[A-Za-z0-9-]{10,}"),
        Regex("(?<![A-Za-z0-9_])AKIA[0-9A-Z]{16}"),
        Regex("(?<![A-Za-z0-9_])hf_[A-Za-z0-9]{30,}"),
        Regex("-----BEGIN [A-Z ]*PRIVATE KEY-----"),
        Regex("\"private_key\"\\s*:"),
    )

    /** Files are read in windows of this size (with [SCAN_OVERLAP] carried over so a key on a boundary is seen). */
    const val SCAN_WINDOW = 1L * 1024 * 1024
    private const val SCAN_OVERLAP = 4 * 1024

    /** Files bigger than this are sent without reading them (counted in [UploadPlan.unscanned], said in the summary). */
    const val SCAN_MAX_BYTES = 64L * 1024 * 1024

    fun holdsKey(text: String): Boolean = KEY_PATTERNS.any { it.containsMatchIn(text) }

    private fun holdsKey(f: File): Boolean {
        if (f.length() > SCAN_MAX_BYTES) return false
        f.inputStream().buffered().use { input ->
            val buf = ByteArray((SCAN_WINDOW + SCAN_OVERLAP).toInt())
            var carry = 0
            while (true) {
                var k = 0
                while (k < SCAN_WINDOW) {
                    val r = input.read(buf, carry + k, SCAN_WINDOW.toInt() - k)
                    if (r < 0) break
                    k += r
                }
                if (k <= 0) return false
                val n = carry + k
                if (holdsKey(String(buf, 0, n, Charsets.ISO_8859_1))) return true
                carry = minOf(SCAN_OVERLAP, n)
                System.arraycopy(buf, n - carry, buf, 0, carry)
            }
        }
    }

    /** `gradle.properties` is needed by builds but often carries signing passwords: those lines stay on the phone. */
    private val SECRET_LINE = Regex("(?i)^\\s*[^#!=:\\s]*(password|passwd|secret|token|apikey|api_key|credential|private)[^=:]*[=:]")

    fun filterProperties(text: String): String =
        text.lineSequence().filterNot { SECRET_LINE.containsMatchIn(it) || holdsKey(it) }.joinToString("\n")

    /**
     * What [tar] would send, computed before anything leaves the phone: the card shows it and waits for a tap.
     * [excluded] lists every secret file or folder kept on the phone (relative paths, sorted, at most [MAX_LISTED]
     * plus a count in [moreExcluded]); [unscanned] counts the files bigger than [SCAN_MAX_BYTES] that were sent
     * without reading their content.
     */
    data class UploadPlan(
        val files: Int,
        val bytes: Long,
        val excluded: List<String>,
        val moreExcluded: Int = 0,
        val unscanned: Int = 0,
        val tooBig: Boolean = false,
    )

    const val MAX_LISTED = 12
    const val MAX_UPLOAD_BYTES = 400L * 1024 * 1024

    /** Why a project entry stays on the phone, or null when it is sent. SKIP folders are silent (outputs, caches, VCS). */
    private sealed interface Pick {
        data object Send : Pick
        data object Quiet : Pick
        data object Secret : Pick
    }

    private fun pick(k: File): Pick = when {
        java.nio.file.Files.isSymbolicLink(k.toPath()) -> Pick.Quiet
        k.isDirectory && k.name in SKIP -> Pick.Quiet
        k.isDirectory && k.name.lowercase() in SECRET_DIRS -> Pick.Secret
        k.isDirectory -> Pick.Send
        !k.isFile -> Pick.Quiet
        secret(k.name) -> Pick.Secret
        k.name != "gradle.properties" && holdsKey(k) -> Pick.Secret
        else -> Pick.Send
    }

    /** Walks [dir] the way [tar] does and calls [file] for each file sent; returns the secrets kept back. */
    private fun walk(dir: File, cancelled: () -> Boolean, file: (File, String) -> Unit): List<String> {
        val excluded = ArrayList<String>()
        fun go(f: File, rel: String) {
            val kids = f.listFiles()?.sortedBy { it.name } ?: return
            for (k in kids) {
                if (cancelled()) throw CloudException(CloudError.FAILED, "cancelled")
                val r = if (rel.isEmpty()) k.name else "$rel/${k.name}"
                when (pick(k)) {
                    Pick.Quiet -> Unit
                    Pick.Secret -> excluded += if (k.isDirectory) "$r/" else r
                    Pick.Send -> if (k.isDirectory) go(k, r) else file(k, r)
                }
            }
        }
        go(dir.canonicalFile, "")
        return excluded
    }

    /** The summary shown before an upload (no network, no file written). */
    fun plan(dir: File, maxBytes: Long = MAX_UPLOAD_BYTES, cancelled: () -> Boolean = { false }): UploadPlan {
        var files = 0
        var bytes = 0L
        var unscanned = 0
        val excluded = walk(dir, cancelled) { k, _ ->
            files++
            bytes += if (k.name == "gradle.properties") filterProperties(k.readText()).toByteArray().size.toLong() else k.length()
            if (k.length() > SCAN_MAX_BYTES) unscanned++
        }
        return UploadPlan(files, bytes, excluded.take(MAX_LISTED), (excluded.size - MAX_LISTED).coerceAtLeast(0), unscanned, bytes > maxBytes)
    }

    /**
     * Writes [dir] as a tar into [out] with exactly what [plan] counts: [SKIP] folders, symlinks, secret names and
     * folders and key-holding files stay out, `gradle.properties` loses its secret lines. Returns what was packed in the
     * same shape as [plan], so a caller compares it with the summary the person approved.
     * Throws [CloudException] TOO_BIG past [maxBytes]; DISK when the phone cannot keep [AgyCloudClient.MIN_FREE_BYTES]
     * free beside [expectedBytes] (checked before and during the write).
     */
    fun pack(dir: File, out: File, maxBytes: Long = MAX_UPLOAD_BYTES, expectedBytes: Long = 0L, cancelled: () -> Boolean = { false }): UploadPlan {
        val free = { out.parentFile?.usableSpace ?: Long.MAX_VALUE }
        if (free() < expectedBytes + AgyCloudClient.MIN_FREE_BYTES) throw CloudException(CloudError.DISK, "")
        var total = 0L
        var files = 0
        var unscanned = 0
        val excluded: List<String>
        TarArchiveOutputStream(out.outputStream().buffered()).use { tar ->
            tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
            tar.setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX)
            excluded = walk(dir, cancelled) { k, r ->
                if (free() < AgyCloudClient.MIN_FREE_BYTES) throw CloudException(CloudError.DISK, "")
                files++
                if (k.length() > SCAN_MAX_BYTES) unscanned++
                if (k.name == "gradle.properties") {
                    val bytes = filterProperties(k.readText()).toByteArray()
                    total += bytes.size
                    val e = TarArchiveEntry(r).apply { size = bytes.size.toLong(); modTime = java.util.Date(k.lastModified()) }
                    tar.putArchiveEntry(e)
                    tar.write(bytes)
                    tar.closeArchiveEntry()
                } else {
                    total += k.length()
                    if (total > maxBytes) throw CloudException(CloudError.TOO_BIG, "$maxBytes")
                    tar.putArchiveEntry(TarArchiveEntry(k, r))
                    k.inputStream().use { it.copyTo(tar) }
                    tar.closeArchiveEntry()
                }
            }
            tar.finish()
        }
        return UploadPlan(files, total, excluded.take(MAX_LISTED), (excluded.size - MAX_LISTED).coerceAtLeast(0), unscanned, false)
    }

    /** [pack] for callers that only need the size. */
    fun tar(dir: File, out: File, maxBytes: Long = MAX_UPLOAD_BYTES, cancelled: () -> Boolean = { false }): Long =
        pack(dir, out, maxBytes, cancelled = cancelled).bytes
}

/** One project's VM: the id is kept per project in the app's private files (never in the project folder). */
class CloudEnvStore(private val file: File) {
    private companion object {
        /** One lock for every store in the process (two screens may hold two stores on one file). */
        val LOCK = Any()
        const val RUN = "run:"
    }

    fun get(project: String): String? = synchronized(LOCK) {
        runCatching { JSONObject(file.readText()).optString(project).takeIf { it.isNotEmpty() } }.getOrNull()
    }

    /** The interactions recorded as running for [project] (kept so a run a killed process lost track of is cancelled later). */
    fun running(project: String): List<String> = synchronized(LOCK) {
        val o = runCatching { JSONObject(file.readText()) }.getOrNull() ?: return@synchronized emptyList()
        o.keys().asSequence().filter { it.startsWith("$RUN$project|") }.map { o.optString(it) }.filter { it.isNotEmpty() }.toList()
    }

    /** Records [id] as running for [project] (one entry per interaction, so two jobs never clear each other's). */
    fun addRunning(project: String, id: String) = put("$RUN$project|$id", id)

    fun removeRunning(project: String, id: String) = put("$RUN$project|$id", null)

    fun put(project: String, env: String?): Unit = synchronized(LOCK) {
        val o = runCatching { JSONObject(file.readText()) }.getOrElse { JSONObject() }
        if (env == null) o.remove(project) else o.put(project, env)
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, ".${file.name}.tmp")
        tmp.writeText(o.toString())
        if (!tmp.renameTo(file)) { file.writeText(o.toString()); tmp.delete() }
    }
}

/**
 * Upload → run (background + poll) → download, for one [CloudJob]. Blocking: call from Dispatchers.IO.
 *
 * The shared « Cloud » target (stable interface for the Blender v22-bl and Godot v22-gd lanes):
 * ```
 * val plan = CloudJobs.plan(projectDir)            // 1. show plan.files / plan.bytes / plan.excluded, wait for a tap
 * val r = CloudOffload(client, store, budget)       // 2. only after that tap, with the plan the person saw
 *     .run(projectKey, CloudJob(CloudJobKind.GODOT_ANDROID, projectDir, "build/game.apk"), tmpDir, cancelled, progress, approved = plan)
 * if (r.summary == CloudOffload.CHANGED) showAgain(r.plan!!)   // the folder changed after the summary: nothing was sent
 * ```
 * - Each job gets a fresh folder in the VM (`workspace/jobs/<id>/project`, result copied to `workspace/jobs/<id>/out/`),
 *   so a failed build can never hand back an older artefact and files deleted on the phone are not built. Older job
 *   folders are removed by the agent at the start of the next job: only folders sorting before the new job's id
 *   (a fixed-width time, so never a job that started later), never one of a job of this process still running.
 * - The VM is made on first use (background run, polled, cancellable; id kept in [store], one per project) and an
 *   expired one is forgotten. The interaction id is kept in [store] while it runs; a run the app lost track of (killed
 *   process) is cancelled at the next job.
 * - [cancelled] is read between steps, every 64 KB of the upload and at every poll; the remote run is cancelled too.
 * - Poll errors (network/server) are retried [MAX_POLL_MISSES] times with doubling waits, then the remote run is
 *   cancelled and the [CloudException] rethrown. Past [maxWaitMs] the run is cancelled and the result says [TIMEOUT].
 * - The artefact lands in `<projectDir>/cloud/` ([CloudPaths.localTarget]); a missing artefact is `ok = false`, not an
 *   expired VM. [CloudJobResult.tokens] counts every interaction of the job, the VM-creating one included.
 * Not verified on a phone (Google's preview API, called with a real key from a desktop JVM only).
 */
class CloudOffload(
    private val client: AgyCloudClient,
    private val store: CloudEnvStore,
    private val budget: () -> Long,
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
    private val maxWaitMs: Long = 90 * 60_000L,
    private val pollMs: Long = 10_000L,
    private val clock: () -> Long = System::currentTimeMillis,
    private val newJobId: () -> String = { jobId(System.currentTimeMillis()) },
) {
    /** Tokens spent by the interactions this offload ran (VM creation included). */
    var tokens = 0L
        private set

    /**
     * The project's VM id, made on first use (a small background run, polled). null when [cancelled] turned true.
     * Also cancels a run of this project the app lost track of: one recorded in [store] that no job of this process is
     * polling (a killed process left it). A run another job of this process is polling is never touched.
     */
    fun liveEnv(projectKey: String, cancelled: () -> Boolean = { false }, progress: (String) -> Unit = {}): String? {
        // One caller per project at a time: two first uses would otherwise each make a VM (the second one orphaned for
        // 7 days). A waiting caller still hears Annuler.
        val lock = CREATING.computeIfAbsent(projectKey) { java.util.concurrent.locks.ReentrantLock() }
        while (!lock.tryLock(200, java.util.concurrent.TimeUnit.MILLISECONDS)) if (cancelled()) return null
        try {
            return liveEnvLocked(projectKey, cancelled, progress)
        } finally {
            lock.unlock()
        }
    }

    private fun liveEnvLocked(projectKey: String, cancelled: () -> Boolean, progress: (String) -> Unit): String? {
        for (stale in store.running(projectKey)) {
            if (stale in LIVE) continue
            runCatching { client.cancel(stale) }
            store.removeRunning(projectKey, stale)
        }
        var env = store.get(projectKey)
        if (env != null && client.environment(env) == null) {
            store.put(projectKey, null)
            env = null
        }
        if (env != null || cancelled()) return env
        progress("start")
        val first = client.run("Create the folder /${CloudJobs.JOBS_DIR} and answer OK.", null, 60_000L, background = true)
        val made = first.environmentId
        if (made != null) store.put(projectKey, made)
        val done = await(projectKey, first, cancelled, 10 * 60_000L) ?: return null
        val id = made ?: done.environmentId ?: throw CloudException(CloudError.API_CHANGED, "no environment_id")
        store.put(projectKey, id)
        return id
    }

    /**
     * Polls [first] until it is done. null = [cancelled] (the remote run is cancelled). Past [limitMs] the remote run is
     * cancelled and [CloudException] TIMEOUT thrown. Its tokens are added to [tokens].
     */
    private fun await(projectKey: String, first: CloudRun, cancelled: () -> Boolean, limitMs: Long): CloudRun? {
        var r = first
        val started = clock()
        var misses = 0
        val id = r.id
        if (!r.done) track(store, projectKey, id)
        try {
            while (!r.done) {
                if (cancelled()) {
                    runCatching { client.cancel(r.id) }
                    tokens += r.totalTokens
                    return null
                }
                if (clock() - started > limitMs) {
                    runCatching { client.cancel(r.id) }
                    tokens += r.totalTokens
                    throw CloudException(CloudError.TIMEOUT, "")
                }
                sleep(pollMs shl misses.coerceAtMost(4))
                r = try {
                    client.interaction(r.id).also { misses = 0 }
                } catch (e: CloudException) {
                    // A blip on the phone's network must not abandon a paid remote run: retry, then cancel it.
                    if ((e.error == CloudError.NETWORK || e.error == CloudError.SERVER) && ++misses <= MAX_POLL_MISSES) continue
                    runCatching { client.cancel(r.id) }
                    throw e
                }
            }
        } finally {
            untrack(store, projectKey, id)
        }
        tokens += r.totalTokens
        return r
    }

    fun run(
        projectKey: String,
        job: CloudJob,
        tmpDir: File,
        cancelled: () -> Boolean = { false },
        progress: (String) -> Unit = {},
        /** The summary the person approved; when the folder no longer matches it nothing is sent ([CHANGED]). */
        approved: CloudJobs.UploadPlan? = null,
    ): CloudJobResult {
        // The id is taken at entry, so a job that starts later sorts after this one; it stays in JOBS until the job ends.
        val id = newJobId()
        JOBS[id] = projectKey
        try {
            return runJob(projectKey, job, id, tmpDir, cancelled, progress, approved)
        } finally {
            JOBS.remove(id)
        }
    }

    private fun runJob(
        projectKey: String, job: CloudJob, id: String, tmpDir: File, cancelled: () -> Boolean, progress: (String) -> Unit,
        approved: CloudJobs.UploadPlan?,
    ): CloudJobResult {
        fun stopped(env: String?) = CloudJobResult(false, null, CANCELLED, env, tokens)
        val env = liveEnv(projectKey, cancelled, progress) ?: return stopped(null)
        if (cancelled()) return stopped(env)
        progress("upload")
        val jobDir = "${CloudJobs.JOBS_DIR}/$id"
        val tar = File(tmpDir, "${CloudJobs.TAR_PREFIX}${System.nanoTime()}.tar")
        try {
            val packed = CloudJobs.pack(job.projectDir, tar, expectedBytes = approved?.bytes ?: 0L, cancelled = cancelled)
            if (approved != null && packed != approved) return CloudJobResult(false, null, CHANGED, env, tokens, plan = packed)
            if (cancelled()) return stopped(env)
            client.upload(env, "$jobDir/project/", tar, extract = true, cancelled = cancelled)
        } finally {
            tar.delete()
        }
        if (cancelled()) return stopped(env)
        progress("run")
        // Decided now, at post time: the other jobs of this project still running in this process are named as kept.
        val keep = JOBS.entries.filter { it.value == projectKey && it.key != id }.map { it.key }
        val first = client.run(CloudJobs.prompt(job, jobDir, keep), env, budget(), background = true)
        val r = try {
            await(projectKey, first, cancelled, maxWaitMs) ?: return stopped(env)
        } catch (e: CloudException) {
            if (e.error != CloudError.TIMEOUT) throw e
            return CloudJobResult(false, null, TIMEOUT, env, tokens)
        }
        if (!r.ok) return CloudJobResult(false, null, r.text.ifBlank { r.status }, env, tokens)
        progress("download")
        val dest = CloudPaths.localTarget(job.projectDir, job.artifact, directory = false)
        return try {
            client.download(env, "$jobDir/out/${CloudJobs.outName(job)}", dest)
            CloudJobResult(true, dest, r.text, env, tokens)
        } catch (e: CloudException) {
            if (e.error != CloudError.NOT_FOUND) throw e
            CloudJobResult(false, null, r.text.ifBlank { "no artifact" }, env, tokens)
        }
    }

    companion object {
        const val MAX_POLL_MISSES = 3

        /** Interactions some job of this process is polling right now (never cancelled as « lost »). */
        private val LIVE: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

        /** One lock per project around « no VM yet → make one » ([liveEnv]). */
        private val CREATING = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.locks.ReentrantLock>()

        /** Every job of this process from entry to end: job id → project (named as kept in other jobs' prompts). */
        private val JOBS = java.util.concurrent.ConcurrentHashMap<String, String>()

        /** True while a job of this process runs or an interaction of this process is polled (the tar sweep then waits). */
        fun anyJobRunning(): Boolean = JOBS.isNotEmpty() || LIVE.isNotEmpty()

        /**
         * A job id: « j », the time in base-36 milliseconds zero-padded to 8 characters (fixed width until 2059, so a job
         * that starts later sorts after in plain character order), « - », 8 random hex characters.
         */
        fun jobId(ms: Long): String =
            "j" + java.lang.Long.toString(ms.coerceAtLeast(0L), 36).padStart(8, '0') + "-" + java.util.UUID.randomUUID().toString().take(8)

        /** Marks [id] as polled by this process and records it in [store] (so a killed process's run is found later). */
        fun track(store: CloudEnvStore, project: String, id: String) {
            LIVE += id
            store.addRunning(project, id)
        }

        fun untrack(store: CloudEnvStore, project: String, id: String) {
            store.removeRunning(project, id)
            LIVE -= id
        }
        /** [CloudJobResult.summary] words for the three outcomes that carry no agent text. */
        const val CANCELLED = "cancelled"
        const val TIMEOUT = "timeout"
        const val CHANGED = "changed"
    }
}
