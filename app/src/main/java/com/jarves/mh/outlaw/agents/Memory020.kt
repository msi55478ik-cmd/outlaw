package com.jarves.mh.outlaw.agents

import java.text.Normalizer

/**
 * 0.2.0 AD1: « Importer ma mémoire » — the export of another assistant, pasted, becomes a list of facts to tick; the
 * ticked ones are filed into the agent's Mémoire (« Ranger »), once each.
 */
object MemoryImport {
    const val MAX_ITEMS = 60
    private val bullet = Regex("""^\s*(?:[-*•·–]|\d+[.)])\s+""")

    /** The facts in [text]: one per bullet or line, headings and empty lines left out, duplicates once. */
    fun items(text: String, max: Int = MAX_ITEMS): List<String> {
        val seen = HashSet<String>()
        return text.lines().asSequence()
            .map { it.replace(bullet, "").trim().trim('"', '“', '”') }
            .filter { it.length in 3..400 }
            .filterNot { it.startsWith("#") || it.endsWith(":") || it.all { ch -> !ch.isLetter() } }
            .filter { seen.add(MemoryTidy.norm(it)) }
            .take(max)
            .toList()
    }

    /** [memory] with the [picked] facts added as « - » lines (a fact already there is not added again). */
    fun file(memory: String, picked: List<String>): String {
        val have = memory.lines().map { MemoryTidy.norm(it.replace(bullet, "")) }.toHashSet()
        val add = picked.map { it.trim() }.filter { it.isNotEmpty() && have.add(MemoryTidy.norm(it)) }
        if (add.isEmpty()) return memory
        val base = memory.trimEnd()
        return (if (base.isEmpty()) "" else base + "\n") + add.joinToString("\n") { "- $it" } + "\n"
    }
}

/** 0.2.0 AD2: the Mémoire tidied once a night — the same fact written twice is kept once; nothing else changes. */
object MemoryTidy {
    data class Result(val text: String, val merged: Int)

    fun norm(s: String): String = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "").replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    fun tidy(memory: String): Result {
        val seen = HashSet<String>()
        var merged = 0
        val out = ArrayList<String>()
        for (line in memory.lines()) {
            val key = norm(line.replace(Regex("""^\s*(?:[-*•·–]|\d+[.)])\s+"""), ""))
            if (key.isNotEmpty() && !seen.add(key)) { merged++; continue }
            if (line.isBlank() && out.lastOrNull()?.isBlank() == true) continue
            out += line
        }
        return Result(out.joinToString("\n"), merged)
    }

    /** True when the last tidy was on an earlier day than [nowDay] (local epoch days). */
    fun due(lastDay: Long, nowDay: Long): Boolean = nowDay > lastDay
}

/** 0.2.0 AD3: the facts every agent shares (first name, time zone, language); each agent keeps its own Mémoire. */
object SharedFacts {
    data class Facts(val firstName: String?, val zone: String, val language: String)

    fun line(f: Facts): String = buildString {
        append("Faits partagés : ")
        val parts = listOfNotNull(f.firstName?.trim()?.takeIf { it.isNotEmpty() }?.let { "prénom $it" }, "fuseau ${f.zone}", "langue ${f.language}")
        append(parts.joinToString(" ; ")).append(".\n")
    }
}
