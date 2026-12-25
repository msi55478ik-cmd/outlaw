package com.jarves.mh.runtime

import java.io.File

/**
 * Reads how busy a process tree is from /proc (same uid only, which is all Outlaw needs: agy and
 * the commands it runs are our own children under PRoot). Used by the Valider watchdog (N-M1) to
 * tell a long command that is working from a run that is really waiting.
 */
object ProcessActivity {
    /** CPU ticks (utime + stime) summed over the processes sampled, their names, and how many there were. */
    data class Sample(val cpuTicks: Long, val names: Set<String>, val processCount: Int)

    /** PRoot itself and its loader: ptrace overhead, never "work" (R3-M2). */
    private val PROOT = Regex("^(proot|libproot.*|proot-loader.*|loader|libloader.*)$")

    /** agy itself: a Go binary whose idle timers and HTTP/2 stream use CPU while it waits (R3-M2). */
    private val AGY = Regex("^(agy|antigravity.*)$")

    /** CPU ticks over [rootPid] and all its descendants (the whole spawned tree). */
    fun sample(rootPid: Int, proc: File = File("/proc")): Sample? = tree(readTable(proc), rootPid) { _, _ -> true }

    /**
     * R3-M2: CPU of the COMMANDS agy runs only: the tree under [rootPid] minus the root (PRoot),
     * any PRoot/loader process, every agy process and the wrappers above agy. A command blocked on
     * consent never spawns, so this stays flat even while agy and PRoot tick over. Null when /proc
     * can't be read or the root is gone (the watchdog then falls back to stream silence alone).
     */
    fun sampleCommands(rootPid: Int, proc: File = File("/proc")): Sample? = commands(readTable(proc), rootPid)

    internal fun commands(stats: Map<Int, Stat>, rootPid: Int): Sample? {
        if (rootPid !in stats) return null
        val inTree = descendants(stats, rootPid)
        val agy = inTree.filter { pid -> stats[pid]?.let(::isAgy) == true }.toSet()
        // The wrappers between PRoot and agy (`sh -c`, `env`…) are infrastructure too.
        val aboveAgy = HashSet<Int>()
        agy.forEach { pid ->
            var parent = stats[pid]?.ppid
            while (parent != null && parent in inTree && aboveAgy.add(parent)) parent = stats[parent]?.ppid
        }
        val infra = agy + aboveAgy + rootPid + inTree.filter { pid -> stats[pid]?.let(::isProot) == true }
        return tree(stats, rootPid) { pid, _ -> pid !in infra }
    }

    private fun isAgy(stat: Stat) = stat.names().any { AGY.matches(it) }
    private fun isProot(stat: Stat) = stat.names().any { PROOT.matches(it) }

    private fun readTable(proc: File): Map<Int, Stat> {
        val stats = HashMap<Int, Stat>()
        proc.listFiles().orEmpty().forEach { dir ->
            val pid = dir.name.toIntOrNull() ?: return@forEach
            val stat = parse(runCatching { File(dir, "stat").readText() }.getOrNull() ?: return@forEach) ?: return@forEach
            // Under PRoot the kernel's name may be the loader's; argv[0] keeps the program's own name.
            val argv0 = runCatching { File(dir, "cmdline").readText().substringBefore('\u0000') }.getOrNull()
                ?.substringAfterLast('/')?.takeIf(String::isNotBlank)
            stats[pid] = stat.copy(argv0 = argv0)
        }
        return stats
    }

    private fun descendants(stats: Map<Int, Stat>, rootPid: Int): Set<Int> {
        val children = HashMap<Int, MutableList<Int>>()
        stats.forEach { (pid, stat) -> children.getOrPut(stat.ppid) { mutableListOf() } += pid }
        val seen = LinkedHashSet<Int>()
        val queue = ArrayDeque(listOf(rootPid))
        while (queue.isNotEmpty()) {
            val pid = queue.removeFirst()
            if (pid !in stats || !seen.add(pid)) continue
            children[pid]?.let(queue::addAll)
        }
        return seen
    }

    private fun tree(stats: Map<Int, Stat>, rootPid: Int, include: (Int, Stat) -> Boolean): Sample? {
        if (rootPid !in stats) return null
        var ticks = 0L
        val names = LinkedHashSet<String>()
        var count = 0
        descendants(stats, rootPid).forEach { pid ->
            val stat = stats.getValue(pid)
            if (!include(pid, stat)) return@forEach
            ticks += stat.ticks
            names += stat.name
            stat.argv0?.let(names::add)
            count++
        }
        return Sample(ticks, names, count)
    }

    internal data class Stat(val name: String, val ppid: Int, val ticks: Long, val argv0: String? = null) {
        fun names(): List<String> = listOfNotNull(name.lowercase(), argv0?.lowercase())
    }

    /** Parses one /proc/<pid>/stat line; the name sits in parentheses and may itself hold spaces. */
    internal fun parse(line: String): Stat? {
        val open = line.indexOf('(')
        val close = line.lastIndexOf(')')
        if (open < 0 || close < open) return null
        val name = line.substring(open + 1, close)
        val rest = line.substring(close + 1).trim().split(' ')
        // rest[0] = state (field 3), rest[1] = ppid (4), rest[11] = utime (14), rest[12] = stime (15)
        if (rest.size < 13) return null
        val ppid = rest[1].toIntOrNull() ?: return null
        val ticks = (rest[11].toLongOrNull() ?: 0L) + (rest[12].toLongOrNull() ?: 0L)
        return Stat(name, ppid, ticks)
    }
}
