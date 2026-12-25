package com.jarves.mh.outlaw.remote

import com.jarves.mh.tools.impl.LinuxExec

/**
 * OUTLAW 0.2.0 lot K1: [SshRunner] over the Ubuntu on the phone (`ssh` / `ssh-keyscan` / `ssh-keygen` from openssh-client).
 * The host key is pinned: every command runs with `StrictHostKeyChecking=yes` against a known_hosts file written from the
 * pin only. Nothing the server prints ever reaches the screen — the setup only reads exit codes ([SshResult]).
 */
class ProotSshRunner(private val exec: LinuxExec, private val timeoutMs: Long = 15 * 60_000L) : SshRunner {

    /** This phone's public key (made once in the Ubuntu), or null when the Ubuntu cannot make it. */
    suspend fun publicKey(): String? {
        if (!exec.available()) return null
        val made = exec.run(RemoteKey.KEYGEN, exec.toolsDir(), timeoutMs = 30_000)
        if (!made.ok) return null
        val r = exec.run(listOf("cat", RemoteKey.PATH + ".pub"), exec.toolsDir(), timeoutMs = 10_000)
        return r.output.trim().takeIf { r.ok && it.startsWith("ssh-ed25519 ") }
    }

    override suspend fun hostKey(target: RemoteTarget): String? {
        if (!exec.available()) return null
        val r = exec.run(keyscanArgv(target), exec.toolsDir(), timeoutMs = 20_000)
        return if (r.ok) parseKeyscan(r.output) else null
    }

    override suspend fun run(target: RemoteTarget, pinned: String, command: String): SshResult {
        val write = exec.run(listOf("sh", "-c", "mkdir -p /root/.ssh && chmod 700 /root/.ssh && cat > $KNOWN_HOSTS"), exec.toolsDir(), stdin = knownHostsLine(target, pinned) + "\n", timeoutMs = 10_000)
        if (!write.ok) return SshResult(exit = 255)
        val r = exec.run(sshArgv(target, command), exec.toolsDir(), timeoutMs = timeoutMs)
        if (r.timedOut) return SshResult(exit = 124)
        return SshResult(exit = r.exitCode, authFailed = isAuthFailure(r.exitCode, r.output + "\n" + r.stderr))
    }

    companion object {
        const val KNOWN_HOSTS = "/root/.ssh/outlaw_known_hosts"

        fun keyscanArgv(t: RemoteTarget): List<String> = listOf("ssh-keyscan", "-T", "10", "-t", "ed25519", "-p", t.port.toString(), "--", t.host)

        /** « host ssh-ed25519 AAAA… » → « ssh-ed25519 AAAA… » (comment lines and other key types ignored). */
        fun parseKeyscan(output: String): String? = output.lineSequence().map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .mapNotNull { line -> line.split(Regex("\\s+")).takeIf { it.size >= 3 && it[1] == "ssh-ed25519" }?.let { it[1] + " " + it[2] } }
            .firstOrNull()

        fun knownHostsLine(t: RemoteTarget, key: String): String = (if (t.port == 22) t.host else "[${t.host}]:${t.port}") + " " + key.trim()

        fun sshArgv(t: RemoteTarget, command: String): List<String> = listOf(
            "ssh", "-i", RemoteKey.PATH, "-p", t.port.toString(),
            "-o", "StrictHostKeyChecking=yes", "-o", "UserKnownHostsFile=$KNOWN_HOSTS", "-o", "GlobalKnownHostsFile=/dev/null",
            "-o", "BatchMode=yes", "-o", "ConnectTimeout=15", "-o", "IdentitiesOnly=yes",
            "${t.user}@${t.host}", "--", command,
        )

        /** ssh exits 255 for its own failures; « Permission denied » there means the one line was not pasted (or not for this user). */
        fun isAuthFailure(exit: Int, output: String): Boolean = exit == 255 && output.contains("Permission denied")
    }
}
