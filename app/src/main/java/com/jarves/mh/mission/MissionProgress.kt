package com.jarves.mh.mission

/**
 * Lane N: the one counter everywhere (ADR 0003) — « Étape 3 sur 5 · 1 min 12 s » on Poste, in the status row and
 * in the running notification. [MissionProgress.live] is what the foreground service reads (it has no view model);
 * the app (or a background runner) writes it. Formatting is pure and locale-driven by the templates passed in.
 */
object MissionProgress {
    data class Live(
        val missionId: String,
        val step: Int,
        val stepCount: Int?,
        val verb: String?,
        /** Wall-clock millis the turn started (survives the service being re-created). */
        val startedAt: Long,
    )

    @Volatile var live: Live? = null
        private set

    fun update(next: Live?) { live = next }

    fun clear(missionId: String? = null) {
        if (missionId == null || live?.missionId == missionId) live = null
    }

    /** Localised pieces (strings_05n). `%1$d`/`%2$d` placeholders as in Android resources. */
    data class Templates(
        val stepOf: String = "Étape %1\$d sur %2\$d",
        val step: String = "Étape %1\$d",
        val seconds: String = "%1\$d s",
        val minutesSeconds: String = "%1\$d min %2\$d s",
        val hoursMinutes: String = "%1\$d h %2\$02d min",
        val separator: String = " · ",
    )

    /** « 48 s », « 1 min 12 s », « 1 h 02 min ». Negative input reads as 0 s. */
    fun duration(ms: Long, t: Templates = Templates()): String {
        val total = (ms.coerceAtLeast(0L) / 1000L).toInt()
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return when {
            h > 0 -> t.hoursMinutes.format(h, m)
            m > 0 -> t.minutesSeconds.format(m, s)
            else -> t.seconds.format(s)
        }
    }

    /** « Étape 3 sur 5 · 1 min 12 s » (or « Étape 3 · 1 min 12 s » when the plan size is unknown). */
    fun line(step: Int, stepCount: Int?, elapsedMs: Long, t: Templates = Templates()): String {
        val s = step.coerceAtLeast(1)
        val head = if (stepCount != null && stepCount >= s) t.stepOf.format(s, stepCount) else t.step.format(s)
        return head + t.separator + duration(elapsedMs, t)
    }

    fun line(live: Live, now: Long, t: Templates = Templates()): String =
        line(live.step, live.stepCount, now - live.startedAt, t)

    /** The bridges append « · m:ss » to their detail; the counter owns time now, so that suffix is dropped. */
    fun stripElapsed(detail: String): String = detail.replace(ELAPSED_SUFFIX, "").trim()

    private val ELAPSED_SUFFIX = Regex("""\s*·\s*(\d+\s*(h|min|s)\s*)+$|\s*·\s*\d+:\d{2}$""")
}
