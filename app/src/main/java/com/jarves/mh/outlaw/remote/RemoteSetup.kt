package com.jarves.mh.outlaw.remote

/**
 * OUTLAW 0.2.0 lot K1 « Connecter un serveur » (Dot cloud computer): the person's own server, reached over SSH from the
 * Ubuntu on the phone. The key pair is made there (ed25519, never shown); the person pastes ONE line on the server
 * ([RemoteKey.oneLine]); then the setup runs in steps, each one a network action behind its own approval (never
 * remembered): connect (the server's host key is pinned the first time; a changed key stops everything), secure it,
 * install the tools, measure the speed, add swap. A failed step says one plain sentence (never the server's raw output)
 * and « Réessayer » resumes at that step.
 */
enum class RemoteStep { CONNECT, SECURE, TOOLS, SPEED, SWAP }

enum class StepStatus { PENDING, RUNNING, DONE, FAILED, REFUSED }

/** Why a step failed, as a plain sentence key (the UI maps it to words; no stderr ever reaches the screen). */
enum class RemoteFailure { UNREACHABLE, KEY_NOT_ACCEPTED, HOST_KEY_CHANGED, COMMAND_FAILED }

data class StepState(val step: RemoteStep, val status: StepStatus = StepStatus.PENDING, val failure: RemoteFailure? = null)

/** The SSH side, behind an interface: the phone runs `ssh` in the Ubuntu; tests use a fake. */
interface SshRunner {
    /** The server's host key (« ssh-ed25519 AAAA… »), or null when it cannot be reached. */
    suspend fun hostKey(target: RemoteTarget): String?
    /** Runs [command] on the server, the host key pinned to [pinned]; exit code and nothing else the UI needs. */
    suspend fun run(target: RemoteTarget, pinned: String, command: String): SshResult
}

data class SshResult(val exit: Int, val authFailed: Boolean = false)

/** user@host[:port] as the person typed it. */
data class RemoteTarget(val user: String, val host: String, val port: Int = 22) {
    override fun toString(): String = "$user@$host" + if (port != 22) ":$port" else ""

    companion object {
        private val SHAPE = Regex("^([a-z_][a-z0-9_-]{0,31})@([A-Za-z0-9.-]{1,253}|\\[[0-9a-fA-F:]+\\])(?::(\\d{1,5}))?$")

        /** null for anything that is not plainly user@host[:port] (no spaces, no options, no shell). */
        fun parse(text: String): RemoteTarget? {
            val m = SHAPE.matchEntire(text.trim()) ?: return null
            val port = m.groupValues[3].takeIf { it.isNotEmpty() }?.toIntOrNull() ?: 22
            if (port !in 1..65535 || m.groupValues[2].startsWith("-")) return null
            return RemoteTarget(m.groupValues[1], m.groupValues[2], port)
        }
    }
}

/** The first-seen host key of each server (pinned); a different key later blocks the setup. */
interface HostKeyPins {
    fun get(target: RemoteTarget): String?
    fun put(target: RemoteTarget, key: String)
}

/** Pins kept in the app's private preferences (host:port → key; a key is public, nothing secret here). */
class PrefsHostKeyPins(context: android.content.Context) : HostKeyPins {
    private val p = context.getSharedPreferences("outlaw_remote_pins", android.content.Context.MODE_PRIVATE)
    override fun get(target: RemoteTarget): String? = p.getString(target.host + ":" + target.port, null)
    override fun put(target: RemoteTarget, key: String) { p.edit().putString(target.host + ":" + target.port, key).apply() }
}

class MemoryHostKeyPins : HostKeyPins {
    private val m = HashMap<String, String>()
    override fun get(target: RemoteTarget) = m[target.host + ":" + target.port]
    override fun put(target: RemoteTarget, key: String) { m[target.host + ":" + target.port] = key }
}

object RemoteKey {
    /** Where the Ubuntu keeps the key pair (the private half never leaves it). */
    const val PATH = "/root/.ssh/outlaw_remote"

    /** Makes the key pair once (no passphrase: it lives only in the phone's Ubuntu). */
    val KEYGEN = listOf("sh", "-c", "mkdir -p /root/.ssh && chmod 700 /root/.ssh && [ -f $PATH ] || ssh-keygen -q -t ed25519 -N '' -C outlaw -f $PATH")

    /** The one line the person pastes on the server: it only appends this phone's public key. */
    fun oneLine(publicKey: String): String {
        val k = publicKey.trim()
        require(Regex("^ssh-ed25519 [A-Za-z0-9+/=]{20,}( [A-Za-z0-9@._-]{1,64})?$").matches(k)) { "not an ed25519 public key" }
        return "mkdir -p ~/.ssh && chmod 700 ~/.ssh && echo '$k' >> ~/.ssh/authorized_keys && chmod 600 ~/.ssh/authorized_keys"
    }
}

/** What each step runs on the server (Debian / Ubuntu servers; every command is idempotent). */
object RemoteCommands {
    val commands: Map<RemoteStep, String> = mapOf(
        RemoteStep.CONNECT to "true",
        RemoteStep.SECURE to "sudo -n sh -c 'apt-get -y -qq install ufw >/dev/null && ufw allow OpenSSH >/dev/null && ufw --force enable >/dev/null && " +
            "sed -i \"s/^#\\?PasswordAuthentication .*/PasswordAuthentication no/\" /etc/ssh/sshd_config && systemctl reload ssh || systemctl reload sshd'",
        RemoteStep.TOOLS to "sudo -n sh -c 'apt-get -qq update && apt-get -y -qq install git curl build-essential python3 python3-pip >/dev/null'",
        RemoteStep.SPEED to "curl -s -o /dev/null -w '%{speed_download}' https://speed.cloudflare.com/__down?bytes=10000000",
        RemoteStep.SWAP to "sudo -n sh -c '[ -f /swapfile ] || (fallocate -l 2G /swapfile && chmod 600 /swapfile && mkswap /swapfile >/dev/null && swapon /swapfile && echo \"/swapfile none swap sw 0 0\" >> /etc/fstab)'",
    )
}

/**
 * Runs the steps from [from] on: each step asks [approve] first (a refusal stops there, nothing runs); a failure stops
 * there too, and calling [run] again with that step resumes. [onChange] sees every state as it happens.
 */
class RemoteSetup(
    private val ssh: SshRunner,
    private val pins: HostKeyPins,
    private val approve: suspend (RemoteStep) -> Boolean,
) {
    suspend fun run(target: RemoteTarget, from: RemoteStep = RemoteStep.CONNECT, onChange: (List<StepState>) -> Unit = {}): List<StepState> {
        val states = RemoteStep.entries.map { StepState(it, if (it.ordinal < from.ordinal) StepStatus.DONE else StepStatus.PENDING) }.toMutableList()
        fun set(s: StepState) { states[s.step.ordinal] = s; onChange(states.toList()) }
        onChange(states.toList())
        for (step in RemoteStep.entries.drop(from.ordinal)) {
            if (!approve(step)) { set(StepState(step, StepStatus.REFUSED)); return states }
            set(StepState(step, StepStatus.RUNNING))
            val seen = ssh.hostKey(target)
            if (seen == null) { set(StepState(step, StepStatus.FAILED, RemoteFailure.UNREACHABLE)); return states }
            val pinned = pins.get(target)
            if (pinned != null && pinned != seen) { set(StepState(step, StepStatus.FAILED, RemoteFailure.HOST_KEY_CHANGED)); return states }
            if (pinned == null) pins.put(target, seen)
            val r = ssh.run(target, seen, RemoteCommands.commands.getValue(step))
            when {
                r.authFailed -> { set(StepState(step, StepStatus.FAILED, RemoteFailure.KEY_NOT_ACCEPTED)); return states }
                r.exit != 0 -> { set(StepState(step, StepStatus.FAILED, RemoteFailure.COMMAND_FAILED)); return states }
                else -> set(StepState(step, StepStatus.DONE))
            }
        }
        return states
    }
}
