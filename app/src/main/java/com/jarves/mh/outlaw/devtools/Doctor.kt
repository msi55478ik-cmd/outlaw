package com.jarves.mh.outlaw.devtools

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.StatFs
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.outlaw.tool.fs.objectSchema
import com.jarves.mh.runtime.resolverConfig
import com.jarves.mh.tools.ApprovalKind
import com.jarves.mh.tools.impl.LinuxExec
import java.io.File
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * « Docteur » (HARNESS_ALL 46), engine side: one line per part of the install — the Linux env, its DNS (the agy
 * DNS failure), the phone's DNS and network, storage, memory, the toolchain inside Linux, the language servers and the
 * provider keys — green / orange / red, each with a « Réparer » action when one exists. The screen is a UI lane's;
 * this is the API it calls ([runAll], [repair]) and the READ tool `doctor` the agent can call.
 * Repairs run only from the person's tap on « Réparer » (never from the agent).
 */
class Doctor(private val probes: List<Probe>, private val probeTimeoutMs: Long = 12_000) {
    enum class Status { OK, WARN, FAIL, SKIPPED }

    data class Result(val id: String, val title: String, val status: Status, val detail: String, val repairLabel: String? = null)

    data class RepairOutcome(val ok: Boolean, val message: String)

    interface Probe {
        val id: String
        val title: String
        suspend fun check(): Result
        /** Null when there is nothing Outlaw can fix by itself for this line. */
        val repairLabel: String? get() = null
        suspend fun repair(): RepairOutcome = RepairOutcome(false, "rien à réparer ici")
        /**
         * True when [check] may send anything over the network (DNS lookups, HTTPS): the agent's READ tool skips it.
         * Fail-closed (RV-H7b SHOULD 7): true unless a probe states it stays on the phone.
         */
        val usesNetwork: Boolean get() = true
        /** The part of [check] that stays on the phone, for the agent's READ tool; null = skipped there. */
        suspend fun checkOffline(): Result? = null
    }

    /** All probes at once (each bounded by [probeTimeoutMs]; a probe that hangs is a red line, not a stuck screen). */
    suspend fun runAll(network: Boolean = true): List<Result> = coroutineScope {
        probes.map { p ->
            async {
                val offline = !network && p.usesNetwork
                val r = withTimeoutOrNull(probeTimeoutMs) {
                    runCatching {
                        if (offline) p.checkOffline() ?: Result(p.id, p.title, Status.SKIPPED, NETWORK_SKIPPED) else p.check()
                    }.getOrElse { Result(p.id, p.title, Status.FAIL, "erreur : ${it.message ?: it.javaClass.simpleName}") } }
                    ?: Result(p.id, p.title, Status.FAIL, "pas de réponse en ${probeTimeoutMs / 1000} s")
                if (r.status == Status.OK || r.status == Status.SKIPPED) r else r.copy(repairLabel = p.repairLabel)
            }
        }.awaitAll()
    }

    /** The « Réparer » button of line [id], then that line checked again (the person's tap: network allowed). */
    suspend fun repair(id: String): Pair<RepairOutcome, Result?> {
        val p = probes.firstOrNull { it.id == id } ?: return RepairOutcome(false, "ligne inconnue : $id") to null
        val outcome = runCatching { p.repair() }.getOrElse { RepairOutcome(false, "échec : ${it.message ?: it.javaClass.simpleName}") }
        val after = withTimeoutOrNull(probeTimeoutMs) { runCatching { p.check() }.getOrNull() }
        return outcome to after
    }

    companion object {
        const val NETWORK_SKIPPED = "test réseau non lancé par l’agent (Réglages › Docteur le lance)"

        fun line(r: Result): String {
            val mark = when (r.status) { Status.OK -> "OK  "; Status.WARN -> "WARN"; Status.FAIL -> "FAIL"; Status.SKIPPED -> "--  " }
            return "$mark ${r.title}: ${r.detail}" + (r.repairLabel?.let { "  [« $it »]" } ?: "")
        }

        /** The phone's standard probe set. [rootfs] is the Linux root (filesDir/runtime/ubuntu). */
        fun standard(
            context: Context,
            exec: LinuxExec,
            rootfs: File,
            extra: List<Probe> = emptyList(),
            onRelease: () -> Unit = {},
        ): Doctor {
            val cm = context.getSystemService(ConnectivityManager::class.java)
            val dns: () -> List<String> = {
                runCatching { cm.getLinkProperties(cm.activeNetwork)?.dnsServers.orEmpty().mapNotNull { it.hostAddress } }.getOrDefault(emptyList())
            }
            val metered: () -> Boolean? = { runCatching { cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)?.not() }.getOrNull() }
            val am = context.getSystemService(ActivityManager::class.java)
            return Doctor(
                listOf(
                    LinuxEnvProbe(exec),
                    GuestDnsProbe(exec, rootfs, dns),
                    HostDnsProbe(),
                    NetworkProbe(metered = metered),
                    StorageProbe(context.filesDir, listOf(File(context.cacheDir, "outlaw"), File(context.cacheDir, BugReporter.DIR))),
                    MemoryProbe(
                        read = { ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }.let { MemoryProbe.Snapshot(it.availMem, it.totalMem, it.lowMemory) } },
                        release = onRelease,
                    ),
                    ToolchainProbe(exec),
                ) + extra,
            )
        }
    }
}

/** The Linux env answers a trivial command, and how fast. */
class LinuxEnvProbe(private val exec: LinuxExec) : Doctor.Probe {
    override val id = "linux"
    override val title = "Linux (PRoot)"
    override val usesNetwork = false // local only

    override suspend fun check(): Doctor.Result {
        if (!exec.available()) return Doctor.Result(id, title, Doctor.Status.FAIL, "pas installé — Réglages › Linux")
        val t0 = System.nanoTime()
        val r = exec.run(listOf("sh", "-c", "echo outlaw-ok"), exec.toolsDir(), timeoutMs = 10_000)
        val ms = (System.nanoTime() - t0) / 1_000_000
        return when {
            r.ok && "outlaw-ok" in r.output -> Doctor.Result(id, title, if (ms > 5_000) Doctor.Status.WARN else Doctor.Status.OK, "répond en $ms ms")
            r.timedOut -> Doctor.Result(id, title, Doctor.Status.FAIL, "ne répond pas (délai dépassé)")
            else -> Doctor.Result(id, title, Doctor.Status.FAIL, "code ${r.exitCode} : ${r.output.trim().take(160)}")
        }
    }
}

/**
 * The Linux env's /etc/resolv.conf (the agy DNS failure): missing, empty or only unusable servers is red; a name that
 * does not resolve inside Linux is red too. « Réparer » rewrites it from Android's current DNS servers (same builder
 * as the installer: [resolverConfig]).
 */
class GuestDnsProbe(
    private val exec: LinuxExec,
    private val rootfs: File,
    private val androidDns: () -> List<String>,
    private val testHost: String = "generativelanguage.googleapis.com",
) : Doctor.Probe {
    override val id = "dns-linux"
    override val title = "DNS dans Linux"
    override val repairLabel = "Réécrire le DNS"

    override val usesNetwork = true

    private val file get() = File(rootfs, "etc/resolv.conf")

    /** resolv.conf only (no lookup). */
    override suspend fun checkOffline(): Doctor.Result {
        if (!exec.available()) return Doctor.Result(id, title, Doctor.Status.SKIPPED, "Linux pas installé")
        val usable = usableServers() ?: return Doctor.Result(id, title, Doctor.Status.FAIL, "resolv.conf manquant")
        if (usable.isEmpty()) return Doctor.Result(id, title, Doctor.Status.FAIL, "aucun serveur DNS utilisable")
        return Doctor.Result(id, title, Doctor.Status.OK, "${usable.joinToString()} (résolution non testée par l’agent)")
    }

    private suspend fun usableServers(): List<String>? {
        val text = withContext(Dispatchers.IO) { runCatching { file.readText() }.getOrNull() } ?: return null
        return text.lines().mapNotNull { Regex("^\\s*nameserver\\s+(\\S+)").find(it)?.groupValues?.get(1) }.filter { '%' !in it }
    }

    override suspend fun check(): Doctor.Result {
        val offline = checkOffline()
        if (offline.status != Doctor.Status.OK) return offline
        val usable = usableServers().orEmpty()
        val r = exec.run(listOf("sh", "-c", "getent hosts $testHost || nslookup $testHost"), exec.toolsDir(), timeoutMs = 8_000)
        return if (r.ok) Doctor.Result(id, title, Doctor.Status.OK, "${usable.joinToString()} — $testHost résolu")
        else Doctor.Result(id, title, Doctor.Status.FAIL, "$testHost ne se résout pas (serveurs : ${usable.joinToString()})")
    }

    override suspend fun repair(): Doctor.RepairOutcome = withContext(Dispatchers.IO) {
        if (!rootfs.isDirectory) return@withContext Doctor.RepairOutcome(false, "Linux pas installé")
        val content = resolverConfig(androidDns())
        File(rootfs, "etc").mkdirs()
        file.writeText(content)
        Doctor.RepairOutcome(true, "resolv.conf réécrit : " + content.lines().filter { it.isNotBlank() }.joinToString(", ") { it.removePrefix("nameserver ") })
    }
}

/** The phone itself resolves the providers' names. */
class HostDnsProbe(
    private val hosts: List<String> = listOf("generativelanguage.googleapis.com", "api.anthropic.com", "api.openai.com", "api.deepseek.com", "api.github.com"),
    private val resolve: (String) -> Boolean = { h -> runCatching { InetAddress.getAllByName(h).isNotEmpty() }.getOrDefault(false) },
) : Doctor.Probe {
    override val id = "dns-phone"
    override val title = "DNS du téléphone"
    override val usesNetwork = true

    override suspend fun check(): Doctor.Result = coroutineScope {
        val failed = hosts.map { h -> async(Dispatchers.IO) { h to resolve(h) } }.awaitAll().filter { !it.second }.map { it.first }
        when {
            failed.isEmpty() -> Doctor.Result(id, title, Doctor.Status.OK, "${hosts.size} fournisseurs résolus")
            failed.size == hosts.size -> Doctor.Result(id, title, Doctor.Status.FAIL, "aucun nom ne se résout (pas de réseau, ou DNS privé bloquant)")
            else -> Doctor.Result(id, title, Doctor.Status.WARN, "ne se résout pas : ${failed.joinToString()}")
        }
    }
}

/** One HTTPS round trip (any HTTP status counts as reachable), and whether the connection is metered (4G). */
class NetworkProbe(
    private val url: String = "https://generativelanguage.googleapis.com/",
    private val metered: () -> Boolean? = { null },
    private val timeoutMs: Int = 6_000,
) : Doctor.Probe {
    override val id = "network"
    override val title = "Réseau"
    override val usesNetwork = true

    override suspend fun check(): Doctor.Result {
        val t0 = System.nanoTime()
        val status = runInterruptible(Dispatchers.IO) {
            runCatching {
                val c = URL(url).openConnection() as HttpURLConnection
                try {
                    c.connectTimeout = timeoutMs
                    c.readTimeout = timeoutMs
                    c.requestMethod = "HEAD"
                    c.responseCode
                } finally {
                    c.disconnect()
                }
            }
        }
        val ms = (System.nanoTime() - t0) / 1_000_000
        val m = when (metered()) { true -> " · données mobiles"; false -> " · Wi-Fi"; null -> "" }
        return status.fold(
            onSuccess = { Doctor.Result(id, title, if (ms > 3_000) Doctor.Status.WARN else Doctor.Status.OK, "HTTPS en $ms ms$m") },
            onFailure = { Doctor.Result(id, title, Doctor.Status.FAIL, "pas de connexion HTTPS (${it.javaClass.simpleName})$m") },
        )
    }
}

/**
 * Free space where projects and Linux live. « Réparer » empties Outlaw's own caches (screenshots, attachments, reports)
 * but keeps what may still be in use: the language servers' live logs (`lsp/`), and anything written in the last
 * [keepRecentMs] (the attachments of an unsent « Montre le bug » message, screenshots a live transcript shows).
 */
class StorageProbe(
    private val dir: File,
    private val caches: List<File>,
    private val keepRecentMs: Long = 60 * 60 * 1000L,
    private val now: () -> Long = System::currentTimeMillis,
    private val freeBytes: (File) -> Long = { f -> StatFs(f.absolutePath).availableBytes },
) : Doctor.Probe {
    override val id = "storage"
    override val title = "Stockage"
    override val usesNetwork = false // local only
    override val repairLabel = "Vider les caches d’Outlaw"

    override suspend fun check(): Doctor.Result {
        val free = withContext(Dispatchers.IO) { freeBytes(dir) }
        val gb = free / 1e9
        val text = com.jarves.mh.outlaw.ux.EngineTexts.current.let { t -> t.fmt(t.diskFree, gb) }
        return when {
            free < 500L * 1024 * 1024 -> Doctor.Result(id, title, Doctor.Status.FAIL, "$text — les builds vont échouer")
            free < 2L * 1024 * 1024 * 1024 -> Doctor.Result(id, title, Doctor.Status.WARN, text)
            else -> Doctor.Result(id, title, Doctor.Status.OK, text)
        }
    }

    override suspend fun repair(): Doctor.RepairOutcome = withContext(Dispatchers.IO) {
        var freed = 0L
        val cutoff = now() - keepRecentMs
        caches.forEach { c ->
            c.walkTopDown().onEnter { d -> d == c || d.name !in KEEP_DIRS }.toList().asReversed().forEach { f ->
                if (f.isFile) {
                    if (f.lastModified() < cutoff) { val n = f.length(); if (f.delete()) freed += n }
                } else if (f != c) {
                    f.delete() // only succeeds when empty
                }
            }
        }
        Doctor.RepairOutcome(true, com.jarves.mh.outlaw.ux.EngineTexts.current.let { t -> t.fmt(t.diskFreed, freed / 1e6) })
    }

    companion object {
        /** Live state, never emptied by « Réparer »: the language servers' stdout logs. */
        val KEEP_DIRS = setOf("lsp")
    }
}

/** RAM: a 4 GB phone runs at most one CLI engine beside a native run (NATIVE_HARNESS §12). « Réparer » frees Outlaw's own memory. */
class MemoryProbe(private val read: () -> Snapshot, private val release: () -> Unit) : Doctor.Probe {
    data class Snapshot(val availBytes: Long, val totalBytes: Long, val low: Boolean)

    override val id = "memory"
    override val usesNetwork = false // local only
    override val title = "Mémoire"
    override val repairLabel = "Libérer de la mémoire"

    override suspend fun check(): Doctor.Result {
        val s = read()
        val text = com.jarves.mh.outlaw.ux.EngineTexts.current.let { t -> t.fmt(t.diskFreeOf, s.availBytes / 1e9, s.totalBytes / 1e9) }
        return when {
            s.low -> Doctor.Result(id, title, Doctor.Status.FAIL, "$text — Android manque de mémoire")
            s.availBytes < 700L * 1024 * 1024 -> Doctor.Result(id, title, Doctor.Status.WARN, "$text — évite deux moteurs CLI à la fois")
            else -> Doctor.Result(id, title, Doctor.Status.OK, text)
        }
    }

    override suspend fun repair(): Doctor.RepairOutcome {
        release()
        return Doctor.RepairOutcome(true, "index, serveurs de langage et navigateur hors écran libérés")
    }
}

/** git / node / python / ripgrep / gh inside Linux. « Réparer » installs what is missing with apt (one tap, the person's yes). */
class ToolchainProbe(
    private val exec: LinuxExec,
    private val tools: Map<String, String> = linkedMapOf("git" to "git", "rg" to "ripgrep", "node" to "nodejs", "python3" to "python3", "gh" to "gh"),
    private val required: Set<String> = setOf("git"),
    private val installTimeoutMs: Long = 600_000,
) : Doctor.Probe {
    override val id = "toolchain"
    override val title = "Outils dans Linux"
    override val usesNetwork = false // local only
    override val repairLabel = "Installer ce qui manque"

    private suspend fun missing(): List<String>? {
        if (!exec.available()) return null
        val script = tools.keys.joinToString("; ") { "command -v $it >/dev/null 2>&1 || echo MISSING:$it" }
        val r = exec.run(listOf("sh", "-c", script), exec.toolsDir(), timeoutMs = 10_000)
        return Regex("MISSING:(\\S+)").findAll(r.output).map { it.groupValues[1] }.toList()
    }

    override suspend fun check(): Doctor.Result {
        val m = missing() ?: return Doctor.Result(id, title, Doctor.Status.SKIPPED, "Linux pas installé")
        return when {
            m.isEmpty() -> Doctor.Result(id, title, Doctor.Status.OK, tools.keys.joinToString(", "))
            m.any { it in required } -> Doctor.Result(id, title, Doctor.Status.FAIL, "manque : ${m.joinToString()}")
            else -> Doctor.Result(id, title, Doctor.Status.WARN, "manque : ${m.joinToString()}")
        }
    }

    override suspend fun repair(): Doctor.RepairOutcome {
        val m = missing() ?: return Doctor.RepairOutcome(false, "Linux pas installé")
        if (m.isEmpty()) return Doctor.RepairOutcome(true, "rien ne manque")
        val pkgs = m.mapNotNull { tools[it] }.distinct().joinToString(" ")
        val r = exec.run(listOf("sh", "-c", "DEBIAN_FRONTEND=noninteractive apt-get update -qq && DEBIAN_FRONTEND=noninteractive apt-get install -y -qq $pkgs"), exec.toolsDir(), timeoutMs = installTimeoutMs)
        return if (r.ok) Doctor.RepairOutcome(true, "installé : $pkgs") else Doctor.RepairOutcome(false, "apt a échoué (code ${r.exitCode}) : ${r.output.trim().takeLast(200)}")
    }
}

/** A line from a callback (provider keys, engines): the UI lanes add theirs without editing this file. */
class CallbackProbe(
    override val id: String,
    override val title: String,
    private val checkFn: suspend () -> Pair<Doctor.Status, String>,
    override val repairLabel: String? = null,
    private val repairFn: (suspend () -> Doctor.RepairOutcome)? = null,
    /** Fail-closed: a callback is assumed to reach the network unless its owner says it does not. */
    override val usesNetwork: Boolean = true,
) : Doctor.Probe {
    override suspend fun check(): Doctor.Result = checkFn().let { (s, d) -> Doctor.Result(id, title, s, d) }
    override suspend fun repair(): Doctor.RepairOutcome = repairFn?.invoke() ?: Doctor.RepairOutcome(false, "rien à réparer ici")
}

/**
 * doctor (READ): the agent reads the install's health (no repair: « Réparer » is the person's tap). Nothing leaves the
 * phone: the network probes (DNS lookups, the HTTPS round trip) are skipped here — the Docteur screen runs them on the
 * person's tap — and Linux's DNS is checked from resolv.conf only.
 */
class DoctorTool(private val doctor: Doctor) : Tool {
    override val spec = ToolSpec(
        NAME,
        "Check the phone's setup (Linux env, its DNS config, storage, memory, toolchain). Use it when a command fails " +
            "for environment reasons (DNS, missing tool, no space) before retrying. It changes nothing and sends nothing " +
            "over the network (the person runs the network tests in Réglages › Docteur).",
        objectSchema(emptyList()),
        ToolAccess.READ,
    )

    override suspend fun preview(call: ToolCall, context: ToolContext) = ApprovalPreview(ApprovalKind.OTHER, "Docteur", NAME)

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val results = doctor.runAll(network = false)
        val bad = results.count { it.status == Doctor.Status.FAIL }
        val warn = results.count { it.status == Doctor.Status.WARN }
        return ToolOutcome(
            results.joinToString("\n") { Doctor.line(it) } + if (bad + warn > 0) "\n(The person can fix the marked lines with « Réparer » in Réglages › Docteur.)" else "",
            if (bad + warn == 0) "docteur : tout va bien" else "docteur : $bad rouge, $warn orange",
        )
    }

    companion object { const val NAME = "doctor" }
}
