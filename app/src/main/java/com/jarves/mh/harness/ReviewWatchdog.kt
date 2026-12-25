package com.jarves.mh.harness

/**
 * Valider mode runs agy with `--mode accept-edits`. agy 1.3.4 has no stdin permission protocol
 * (AGY_FEATURES.md §permissions), so a tool that needs consent may be refused or may wait for an
 * answer that cannot come. Outlaw watches for TRUE silence after such a tool starts (N-M1):
 * - EVERY command is watched (R2-M1: the ones most likely to wait for consent are npm, git,
 *   python, curl…). A known long-running command (npm, gradle, pip, cargo, apt…) after
 *   [LONG_COMMAND_SILENCE_MS], any other after [COMMAND_SILENCE_MS], each only with no event AND
 *   an idle process tree (no CPU used, no known build/install process alive under agy). A
 *   command blocked on consent never spawns its process, so its tree stays idle and the card fires;
 *   a real `npm install` keeps the tree busy and never trips it;
 * - a long process alive but using no CPU counts as work for at most [LONG_ALIVE_GRACE_MS]
 *   (PRoot may show a stuck name forever): never a silent infinite spin;
 * - a non-command wait (an unknown tool) after [WAIT_SILENCE_MS] on the same terms;
 * - R3-M2: "busy" is the CPU of the commands agy runs only (ProcessActivity.sampleCommands: not
 *   PRoot, not agy, whose idle ticks would otherwise keep the watch quiet forever), and whatever
 *   the tree does, [BUSY_CAP_MS] with no stream event shows the card anyway.
 * agy reports a step when it completes, not during it, so stream silence alone proves nothing.
 */
object ReviewWatchdog {
    const val COMMAND_SILENCE_MS = 120_000L
    const val LONG_COMMAND_SILENCE_MS = 180_000L
    const val LONG_ALIVE_GRACE_MS = 600_000L
    const val WAIT_SILENCE_MS = 45_000L
    const val CHECK_EVERY_MS = 15_000L

    /** R3-M2: the hard cap. This long with no stream event shows the card, busy or not. */
    const val BUSY_CAP_MS = 15 * 60_000L

    /** CPU ticks (1/100 s) per check interval above which the tree counts as working (≥ 0.1 s). */
    const val BUSY_TICKS = 10L

    enum class Kind { SAFE, LONG_COMMAND, COMMAND, WAIT }

    /** Tools accept-edits allows on its own: reading, searching and editing files (display names). */
    private val SAFE_TOOLS = setOf("Read", "Write", "List files", "Search", "Wait", "Manage task", "Think")

    /** Commands that routinely run for minutes on a T606 under PRoot. Matched as whole words. */
    private val LONG_COMMAND = Regex(
        "(?<![\\w.-])(npm|npx|pnpm|yarn|bun|node|deno|gradle|gradlew|mvn|ant|kotlinc|javac|java|pip3?|pipx|poetry|uv|python3?|pytest|tox|" +
            "cargo|rustc|rustup|go|apt|apt-get|aptitude|dpkg|make|cmake|ninja|meson|gcc|g\\+\\+|clang|tsc|jest|vitest|webpack|vite|next|nuxt|" +
            "expo|flutter|dart|composer|bundle|gem|rake|dotnet|docker|git|curl|wget|tar|unzip|sdkmanager|conda|mamba)(?![\\w-])",
    )

    /** Process names (as /proc shows them) that mean a build, install or download is under way. */
    private val LONG_PROCESS = Regex(
        "^(npm|npx|pnpm|yarn|bun|node|deno|java|gradle.*|mvn|pip.*|python.*|cargo|rustc|go|apt.*|dpkg.*|http|https|make|cmake|ninja|" +
            "cc1.*|gcc|g\\+\\+|clang.*|ld|tsc|esbuild|git.*|curl|wget|tar|unzip|gzip|dotnet|flutter|dart)$",
    )

    fun classify(toolName: String, detail: String): Kind {
        val tool = toolName.trim()
        if (tool in SAFE_TOOLS) return Kind.SAFE
        if (tool.equals("Bash", ignoreCase = true)) {
            return if (LONG_COMMAND.containsMatchIn(detail.lowercase())) Kind.LONG_COMMAND else Kind.COMMAND
        }
        return Kind.WAIT
    }

    /** Silence (ms) before asking "still running?"; null = never ask. */
    fun thresholdMs(kind: Kind): Long? = when (kind) {
        Kind.SAFE -> null
        Kind.LONG_COMMAND -> LONG_COMMAND_SILENCE_MS
        Kind.COMMAND -> COMMAND_SILENCE_MS
        Kind.WAIT -> WAIT_SILENCE_MS
    }

    /** True when the agy tree runs something known to take minutes (npm, java/gradle, pip…). */
    fun runsLongProcess(names: Collection<String>): Boolean = names.any { LONG_PROCESS.matches(it.lowercase()) }

    /** True for tools accept-edits may hold for consent: commands and anything unknown. */
    fun mayNeedConsent(toolName: String): Boolean = toolName.trim() !in SAFE_TOOLS

    /**
     * One armed watch. [observe] is called every [CHECK_EVERY_MS] with the tree's CPU ticks (null
     * when /proc can't be read) and whether a long process is alive; it returns true once the
     * run has been truly silent for [thresholdMs], or once [capMs] have passed since [startMs]
     * (the last stream event: a new event arms a new tracker) whatever the tree did (R3-M2).
     */
    class Tracker(
        private val thresholdMs: Long,
        private val startMs: Long,
        private val longAliveGraceMs: Long = LONG_ALIVE_GRACE_MS,
        private val capMs: Long = BUSY_CAP_MS,
    ) {
        private var lastActivityMs = startMs
        private var lastCpuMs = startMs
        private var lastTicks: Long? = null
        /** Time spent waiting on the person's approval (0.4 L7): never counts toward the cap. */
        private var approvalMs = 0L
        private var lastObserveMs = startMs

        /**
         * @param awaitingApproval the approval hook holds a tool call for the person: the run is
         *   waiting on them, not stalled, so the silence and the hard cap both pause.
         */
        fun observe(nowMs: Long, cpuTicks: Long?, longProcessAlive: Boolean, awaitingApproval: Boolean = false): Boolean {
            val step = nowMs - lastObserveMs
            lastObserveMs = nowMs
            if (awaitingApproval) {
                approvalMs += step
                lastActivityMs = nowMs
                lastCpuMs = nowMs
                lastTicks = cpuTicks
                return false
            }
            val previous = lastTicks
            lastTicks = cpuTicks
            val cpuBusy = cpuTicks != null && previous != null && cpuTicks - previous >= BUSY_TICKS
            if (cpuBusy) lastCpuMs = nowMs
            // An idle long process (npm waiting on slow 4G) counts as work, but not forever.
            val busy = cpuBusy || (longProcessAlive && nowMs - lastCpuMs < longAliveGraceMs)
            if (busy) lastActivityMs = nowMs
            return nowMs - startMs - approvalMs >= capMs || nowMs - lastActivityMs >= thresholdMs
        }
    }
}
