package com.jarves.mh.runtime

/**
 * AGY-FIX: Outlaw runs ONE known Antigravity CLI build and nothing else. On Oct 14 the phone went
 * 1.3.4 -> 1.3.5 between two sign-ins. agy's own updater was already off (agy logs "Auto-update disabled
 * via environment variable AGY_CLI_DISABLE_AUTO_UPDATE"); the bump came from Outlaw itself:
 * refreshAntigravityAtStartup() installed Google's newest build on every app start, the first install
 * took the newest build from Google's manifest, and « Vérifier les mises à jour » offered agy updates.
 *
 * Now, at every layer:
 * - first install, update and repair all install [VERSION] from [URL] (sha512 checked), never the manifest;
 * - no agy update is offered or accepted except the pinned one ([updateAllowed]);
 * - at app start [check] compares the installed version and the binary's fingerprint (size + mtime
 *   recorded at install) and reinstalls the pinned build when either changed (another version, or a
 *   binary swapped behind our marker by any updater);
 * - agy's own updater stays off: AGY_CLI_DISABLE_AUTO_UPDATE=true is set last in every guest launch,
 *   so no caller's environment can override it (agy has no settings.json switch for it; checked in 1.3.6).
 *
 * 1.3.4 is the build proven on the phone under PRoot (sign-in, `agy models`, turns, key mode).
 *
 * 0.2.1 (Guest 2026-11-02: « tout ce qui est dans Antigravity » + « un système pour mettre à jour les moteurs »): the pin
 * moves to 1.4.12 (Google's manifest of 2026-10-30, sha512 re-checked on the build box by downloading the archive: one
 * entry `antigravity`, 223 433 080 bytes). The pin stays a fixed list of KNOWN builds written in the app — still never
 * Google's manifest at run time: [CURRENT] is what a fresh install and every repair put in place, [PREVIOUS] (1.3.4, the
 * build proven on the phone) is the one-gesture way back when the new one misbehaves on a phone ([chosen] records it), and
 * from there « Mettre à jour » brings [CURRENT] back. 1.4.12 itself is checked on the build box only, not on a phone.
 */
object AgyPin {
    /** One official linux-arm64 build: its version, Google's archive URL and the archive's sha512. */
    data class Build(val version: String, val url: String, val sha512: String)

    val CURRENT = Build(
        "1.4.12",
        "https://storage.googleapis.com/antigravity-public/antigravity-cli/1.4.12-4768735748292608/linux-arm/cli_linux_arm64.tar.gz",
        "7cae317fb6a02eb387982f06bfb234b366879cf9a80ad8969b571e5a55d1e37a6a5a49cd6b703c0443bb417937cf5e3b14a8c80cb26917ad79eef723a9f374c7",
    )

    /** The build proven on the phone (0.1.x–0.2.0): the way back. */
    val PREVIOUS = Build(
        "1.3.4",
        "https://storage.googleapis.com/antigravity-public/antigravity-cli/1.3.4-5524158944247808/linux-arm/cli_linux_arm64.tar.gz",
        "24a1d463319701f4943b2d4932cb86ca34d60d2e9fedcd9018ca31809773d719f272512068911632db175d7233088551033bcecc0a2a56b1bcfa041269687eaf",
    )

    /** Every build Outlaw may install, newest first. Nothing else is ever installed. */
    val BUILDS: List<Build> = listOf(CURRENT, PREVIOUS)

    const val VERSION = "1.4.12"
    const val URL = "https://storage.googleapis.com/antigravity-public/antigravity-cli/1.4.12-4768735748292608/linux-arm/cli_linux_arm64.tar.gz"
    const val SHA512 = "7cae317fb6a02eb387982f06bfb234b366879cf9a80ad8969b571e5a55d1e37a6a5a49cd6b703c0443bb417937cf5e3b14a8c80cb26917ad79eef723a9f374c7"

    /** Host-side marker holding the version the person chose to stay on ([PREVIOUS]); absent = [CURRENT]. */
    const val CHOICE_MARKER = ".pocket-agy-choice"

    /** Host-side marker holding the build the last update replaced ([choiceOf] form), for « Revenir à la version précédente ». */
    const val PREVIOUS_MARKER = ".pocket-agy-previous"

    /** The known build for [version], or null. */
    fun build(version: String?): Build? = BUILDS.firstOrNull { it.version == version?.trim() }

    /**
     * The build the phone should run: the person's recorded choice ([CHOICE_MARKER]) — a known version, or (0.2.1 engine
     * updates) the JSON of a newer build they installed from Google's manifest on a « Mettre à jour » tap, re-checked
     * here like the manifest itself — else [CURRENT].
     */
    fun target(chosen: String?): Build = build(chosen) ?: fromChoice(chosen) ?: CURRENT

    /** A recorded newer build ([choiceOf]), or null. */
    fun fromChoice(chosen: String?): Build? =
        chosen?.trim()?.takeIf { it.startsWith("{") }?.let(EngineUpdateSources::parseAgyManifest)

    /** What [CHOICE_MARKER] holds for [build]: its version when known, else its manifest JSON. */
    fun choiceOf(build: Build): String =
        if (build(build.version) != null) build.version
        else org.json.JSONObject().put("version", build.version).put("url", build.url).put("sha512", build.sha512).toString()

    /** Host-side marker (next to the version marker) holding [fingerprint] of the binary we installed. */
    const val FINGERPRINT_MARKER = ".pocket-agy-fingerprint"

    enum class Action {
        /** agy is not installed (the normal install flow installs the pin). */
        NOT_INSTALLED,
        /** The pinned build, unchanged since we installed it. */
        OK,
        /** The pinned version, installed before fingerprints existed: record the fingerprint now. */
        ADOPT,
        /** Another version, or the binary changed behind our marker: reinstall the pinned build. */
        REINSTALL,
    }

    fun fingerprint(size: Long, modifiedMillis: Long, version: String = VERSION): String = "$version:$size:$modifiedMillis"

    /**
     * What to do at app start. [markerVersion] is Outlaw's version marker, [binarySize]/[binaryModified]
     * describe the guest's agy binary (null when absent), [recorded] is the fingerprint written at install,
     * [chosen] the person's recorded build ([CHOICE_MARKER]; null = [CURRENT]).
     */
    fun check(markerVersion: String?, binarySize: Long?, binaryModified: Long?, recorded: String?, chosen: String? = null): Action {
        val version = markerVersion?.trim().orEmpty()
        if (binarySize == null || binaryModified == null || binarySize <= 0L || version.isEmpty()) return Action.NOT_INSTALLED
        val target = target(chosen)
        if (version != target.version) return Action.REINSTALL
        val current = fingerprint(binarySize, binaryModified, target.version)
        val saved = recorded?.trim().orEmpty()
        if (saved.isEmpty()) return Action.ADOPT
        return if (saved == current) Action.OK else Action.REINSTALL
    }

    /**
     * The only agy installs Outlaw accepts: one of the known [BUILDS], or (0.2.1) the build Google's manifest offered on
     * the person's « Mettre à jour » tap, when its version is exactly the one they were shown ([offered]).
     */
    fun updateAllowed(expectedVersion: String, offered: Build? = null): Boolean =
        build(expectedVersion) != null || (offered != null && offered.version == expectedVersion.trim())

    /**
     * The version « Mettre à jour » offers: [CURRENT] when the phone runs an older known build (the person went back),
     * else null. Never a version read from Google at run time.
     */
    fun updateOffered(installed: String? = null): String? {
        val v = installed?.trim().orEmpty()
        return CURRENT.version.takeIf { v.isNotEmpty() && v != it && build(v) != null }
    }

    /** The version « Revenir à la version précédente » installs: [PREVIOUS] while the phone runs [CURRENT], else null. */
    fun rollbackOffered(installed: String?): String? =
        PREVIOUS.version.takeIf { installed?.trim() == CURRENT.version }
}
