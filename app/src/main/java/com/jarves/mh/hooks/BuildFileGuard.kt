package com.jarves.mh.hooks

import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

/**
 * A1 (2.1 security audit): « ask once a build file changed ». The broker keeps, per project, the TRUSTED fingerprint of
 * its build files ([SafeAutoAllow.isBuildFile]): taken the first time the project is ever seen (its first request, before
 * anything of that request executed), and replaced only when the PERSON allows a build ([trust]: a card tap or an unlocked
 * notification), which lets run what is on disk at that moment. A safe-listed debug build passes only while the files on
 * disk match it; once anything changed `build.gradle`, the wrapper, `gradle/…`, `settings.gradle`, CMake… (an agent edit,
 * a person-approved `sed` or `npm install`), every build asks until the person allows one.
 *
 * R1 M3/S1: there is no per-run reset. The trusted fingerprint is kept in the app-private [store] (beside the « Toujours
 * autoriser » lists), so neither a new run, a native ask toggling the broker, nor an app restart can launder a change.
 * Unreadable or oversized trees have no fingerprint: builds then always ask, and the tree is walked once (R1 S10).
 * A brand-new project (or one whose folder cannot be read) starts UNKNOWN: its first safe-listed build asks once, until
 * the person allows one. Honest limits: a tree of more than 50 000 entries outside [SKIP] stays unknown (builds ask), and
 * an included build nested deeper than 24 folders is not seen.
 */
class BuildFileGuard(private val store: File? = null) {
    private val baseline = HashMap<String, String>()

    private fun file(slug: String): File? = store?.let {
        val h = MessageDigest.getInstance("SHA-256").digest(slug.toByteArray()).joinToString("") { b -> "%02x".format(b) }
        // R2 S3d: in its own sub-folder, never beside the per-project « Toujours » lists (`<slug>.txt`).
        File(File(it, "buildfp"), "${h.take(32)}.fp")
    }

    private fun save(slug: String, fp: String?) {
        val f = file(slug) ?: return
        runCatching {
            // R2 S3a: an unknown tree is persisted as unknown too, so a restart never turns it into « first sight ».
            val v = fp ?: UNKNOWN
            f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, f.name + ".tmp"); tmp.writeText(v); if (!tmp.renameTo(f)) { f.writeText(v); tmp.delete() }
        }
    }

    /** Fixes [slug]'s trusted fingerprint the first time it is ever seen (kept across runs and restarts). */
    @Synchronized fun observe(slug: String, projectDir: File?) {
        if (slug in baseline) return
        val f = file(slug)
        if (f != null && (f.exists() || Files.isSymbolicLink(f.toPath()))) {
            // R2 S3a: only an ABSENT file is first sight; an unreadable, corrupt or unknown one stays unknown (builds ask).
            val kept = runCatching { f.takeIf { it.isFile }?.readText()?.trim() }.getOrNull()
            baseline[slug] = kept?.takeIf { FP.matches(it) } ?: UNKNOWN
            return
        }
        val fp = fingerprint(projectDir)
        baseline[slug] = fp ?: UNKNOWN
        save(slug, fp)
    }

    /** True only when a trusted fingerprint exists and the build files on disk are byte-for-byte what it recorded. */
    @Synchronized fun unchanged(slug: String, projectDir: File?): Boolean {
        val b = baseline[slug]?.takeIf { it != UNKNOWN } ?: return false
        return fingerprint(projectDir) == b
    }

    /** The person allowed a build: what is on disk now is what they let run. */
    @Synchronized fun trust(slug: String, projectDir: File?) {
        val fp = fingerprint(projectDir)
        baseline[slug] = fp ?: UNKNOWN
        save(slug, fp)
    }

    companion object {
        private const val UNKNOWN = "?"
        private val FP = Regex("[0-9a-f]{64}")
        private val SKIP = setOf(
            ".git", "build", "node_modules", ".gradle", ".idea", ".cxx", ".outlaw-harness", ".kotlin",
            // R3 S2: other ecosystems' generated trees; none of them is Gradle build logic.
            ".venv", "venv", "dist", "target", "Pods", ".dart_tool", ".next",
        )
        private const val MAX_ENTRIES = 50_000
        private const val MAX_DEPTH = 24
        private const val MAX_HASHED = 4L * 1024 * 1024

        /** sha-256 over every build file's relative path, size and content (sorted); null = cannot tell. */
        fun fingerprint(projectDir: File?): String? {
            val root = runCatching { projectDir?.canonicalFile }.getOrNull()?.takeIf { it.isDirectory } ?: return null
            val found = ArrayList<Pair<String, File>>()
            var seen = 0
            fun walk(dir: File, rel: List<String>, inBuild: Boolean): Boolean {
                val kids = dir.listFiles() ?: return true
                for (f in kids) {
                    if (++seen > MAX_ENTRIES) return false
                    val r = rel + f.name
                    val link = Files.isSymbolicLink(f.toPath())
                    val buildPos = inBuild || SafeAutoAllow.isBuildFile(r) || SafeAutoAllow.isBuildFile(r + "x")
                    if (link && f.isDirectory) {
                        // R2 S3b: a symlinked folder where build logic lives (buildSrc -> src/conv) would hash as a name
                        // and a date, not its contents: cannot tell, so builds ask.
                        if (buildPos) return false
                    } else if (f.isDirectory) {
                        if (f.name in SKIP) continue
                        // R2 NIT / R3 S2: too deep means « cannot tell » where build logic may live (an included build);
                        // a deep ordinary tree (docs, assets) is simply not build logic.
                        if (r.size >= MAX_DEPTH) { if (inBuild) return false else continue }
                        // R2 S3c: a folder with its own settings.gradle* is an included build: all of it is build logic.
                        val included = inBuild || File(f, "settings.gradle").exists() || File(f, "settings.gradle.kts").exists()
                        if (!walk(f, r, included)) return false
                    } else if (buildPos) {
                        found += r.joinToString("/") to f
                    }
                }
                return true
            }
            if (!walk(root, emptyList(), false)) return null
            val md = MessageDigest.getInstance("SHA-256")
            for ((rel, f) in found.sortedBy { it.first }) {
                md.update(rel.toByteArray()); md.update(0)
                val len = runCatching { f.length() }.getOrDefault(-1L)
                md.update(len.toString().toByteArray()); md.update(0)
                if (f.isFile && len in 0..MAX_HASHED) {
                    md.update(runCatching { f.readBytes() }.getOrNull() ?: return null)
                } else {
                    md.update((runCatching { f.canonicalPath }.getOrDefault("?") + ":" + f.lastModified()).toByteArray())
                }
                md.update(0)
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
