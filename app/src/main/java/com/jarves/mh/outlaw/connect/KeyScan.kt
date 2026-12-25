package com.jarves.mh.outlaw.connect

import java.io.File

/**
 * OUTLAW 0.2.0 lot I1 « clés trouvées tout seules » (read-only): when the person asks (Coffre › « Chercher mes clés »), the
 * APP — never the model, no tool exposes this — reads a FIXED list of places in the local Ubuntu where keys usually sit
 * (.env files of the home and of its projects one level down, gh / npm / netrc / shell rc), each capped in size, never
 * following a link out of the Linux, and reports what [KeyDetector] recognises as (kind, where it is filed, last four
 * characters, the file). The values themselves are not in the result: [valueOf] re-reads the one file at the moment the
 * person says « Ranger » for that one key, and the caller hands it straight to the Coffre.
 */
object KeyScan {
    data class Found(val kindId: String, val domain: String, val brand: String, val last4: String, val path: String) {
        override fun toString(): String = "Found($brand ••••$last4 in $path)"
    }

    const val MAX_FILE_BYTES = 64 * 1024
    private const val MAX_PROJECT_DIRS = 40

    /** Home-relative files read as they are. */
    val HOME_FILES = listOf(".env", ".env.local", ".config/gh/hosts.yml", ".npmrc", ".netrc", ".bashrc", ".zshrc", ".profile", ".bash_profile")

    /** File names read in each directory directly under the home (projects), never deeper. */
    val PROJECT_FILES = listOf(".env", ".env.local", ".env.development", ".env.production")

    /** The brand shown for a kind (« OpenAI », « GitHub »). */
    fun brandOf(kind: KeyDetector.Kind): String = when (kind.id) {
        "anthropic" -> "Anthropic"
        "openai" -> "OpenAI"
        "tavily" -> "Tavily"
        "huggingface" -> "Hugging Face"
        "gitlab" -> "GitLab"
        "aws" -> "AWS"
        "private-key" -> "SSH"
        else -> kind.connector?.brand ?: kind.id.replaceFirstChar { it.uppercase() }
    }

    /** The candidate files under [rootfs] (« /root » is the Ubuntu's home), only those that exist as plain files inside it. */
    fun candidates(rootfs: File): List<File> {
        val root = rootfs.canonicalFile
        val home = File(root, "root")
        val out = ArrayList<File>()
        HOME_FILES.forEach { out += File(home, it) }
        home.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }?.sortedBy { it.name }?.take(MAX_PROJECT_DIRS)?.forEach { dir ->
            PROJECT_FILES.forEach { out += File(dir, it) }
        }
        return out.filter { inside(root, it) }
    }

    /** True when [f] is a plain file whose real path stays inside [root] (a link out of the Linux is never followed). */
    private fun inside(root: File, f: File): Boolean = runCatching {
        if (!f.isFile) return false
        val real = f.canonicalFile
        real.path.startsWith(root.path + File.separator) && real.length() in 1..MAX_FILE_BYTES.toLong()
    }.getOrDefault(false)

    /** What keys sit in the fixed places of [rootfs]; one entry per distinct value (the first place it was seen). */
    fun scan(rootfs: File): List<Found> {
        val seen = HashSet<Int>()
        val out = ArrayList<Found>()
        for (f in candidates(rootfs)) {
            val text = runCatching { f.readText() }.getOrNull() ?: continue
            for (hit in KeyDetector.find(text)) {
                if (!seen.add(hit.value.hashCode())) continue
                out += Found(hit.kind.id, hit.kind.domain, brandOf(hit.kind), hit.value.takeLast(4), guestPath(rootfs, f))
            }
        }
        return out
    }

    /** The value of [found], read again from its file now (null when it moved or changed): only for the Coffre. */
    fun valueOf(rootfs: File, found: Found): CharArray? {
        val f = candidates(rootfs).firstOrNull { guestPath(rootfs, it) == found.path } ?: return null
        val text = runCatching { f.readText() }.getOrNull() ?: return null
        return KeyDetector.find(text).firstOrNull { it.kind.id == found.kindId && it.value.endsWith(found.last4) }?.value?.toCharArray()
    }

    /** « ~/.env », « ~/site/.env » — the path as the person sees it in the Ubuntu. */
    fun guestPath(rootfs: File, f: File): String {
        val home = File(rootfs.canonicalFile, "root").path
        val p = f.canonicalFile.path
        return if (p.startsWith(home)) "~" + p.removePrefix(home) else p
    }
}
