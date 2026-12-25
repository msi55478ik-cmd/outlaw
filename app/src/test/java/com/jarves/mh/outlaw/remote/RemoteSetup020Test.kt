package com.jarves.mh.outlaw.remote

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** OUTLAW 0.2.0 lot K1 « Connecter un serveur » (fake SSH; nothing leaves the build box). */
class RemoteSetup020Test {
    private class FakeSsh(var key: String? = "ssh-ed25519 AAAAhost1", val exits: MutableMap<String, Int> = mutableMapOf(), var auth: Boolean = false) : SshRunner {
        val ran = mutableListOf<String>()
        override suspend fun hostKey(target: RemoteTarget) = key
        override suspend fun run(target: RemoteTarget, pinned: String, command: String): SshResult {
            ran += command
            return SshResult(exits[command] ?: 0, authFailed = auth)
        }
    }

    private val t = RemoteTarget.parse("ubuntu@203.0.113.7")!!

    @Test fun runsEveryStepInOrderEachAfterItsOwnApproval() = runBlocking {
        val ssh = FakeSsh(); val asked = mutableListOf<RemoteStep>()
        val states = RemoteSetup(ssh, MemoryHostKeyPins()) { asked += it; true }.run(t)
        assertEquals(RemoteStep.entries, asked)
        assertEquals(RemoteStep.entries.map { RemoteCommands.commands.getValue(it) }, ssh.ran)
        assertTrue(states.all { it.status == StepStatus.DONE })
    }

    @Test fun aRefusalStopsThereAndRunsNothing() = runBlocking {
        val ssh = FakeSsh()
        val states = RemoteSetup(ssh, MemoryHostKeyPins()) { it != RemoteStep.TOOLS }.run(t)
        assertEquals(2, ssh.ran.size)
        assertEquals(StepStatus.REFUSED, states[RemoteStep.TOOLS.ordinal].status)
        assertEquals(StepStatus.PENDING, states[RemoteStep.SPEED.ordinal].status)
    }

    @Test fun aChangedHostKeyBlocksBeforeAnyCommand() = runBlocking {
        val pins = MemoryHostKeyPins().apply { put(t, "ssh-ed25519 AAAAold") }
        val ssh = FakeSsh(key = "ssh-ed25519 AAAAnew")
        val states = RemoteSetup(ssh, pins) { true }.run(t)
        assertTrue(ssh.ran.isEmpty())
        assertEquals(RemoteFailure.HOST_KEY_CHANGED, states[0].failure)
        assertEquals("ssh-ed25519 AAAAold", pins.get(t))
    }

    @Test fun theFirstKeyIsPinned() = runBlocking {
        val pins = MemoryHostKeyPins()
        RemoteSetup(FakeSsh(), pins) { true }.run(t)
        assertEquals("ssh-ed25519 AAAAhost1", pins.get(t))
    }

    @Test fun failuresAreKindsNotServerOutput() = runBlocking {
        assertEquals(RemoteFailure.UNREACHABLE, RemoteSetup(FakeSsh(key = null), MemoryHostKeyPins()) { true }.run(t)[0].failure)
        assertEquals(RemoteFailure.KEY_NOT_ACCEPTED, RemoteSetup(FakeSsh(auth = true), MemoryHostKeyPins()) { true }.run(t)[0].failure)
    }

    @Test fun retryResumesAtTheFailedStep() = runBlocking {
        val tools = RemoteCommands.commands.getValue(RemoteStep.TOOLS)
        val ssh = FakeSsh(exits = mutableMapOf(tools to 100)); val pins = MemoryHostKeyPins()
        val first = RemoteSetup(ssh, pins) { true }.run(t)
        assertEquals(RemoteFailure.COMMAND_FAILED, first[RemoteStep.TOOLS.ordinal].failure)
        ssh.exits.clear(); ssh.ran.clear(); val asked = mutableListOf<RemoteStep>()
        val second = RemoteSetup(ssh, pins) { asked += it; true }.run(t, RemoteStep.TOOLS)
        assertEquals(listOf(RemoteStep.TOOLS, RemoteStep.SPEED, RemoteStep.SWAP), asked)
        assertTrue(second.all { it.status == StepStatus.DONE })
    }

    @Test fun targetParsingRefusesAnythingButUserAtHost() {
        assertEquals(RemoteTarget("root", "example.com", 2222), RemoteTarget.parse(" root@example.com:2222 "))
        listOf("example.com", "root@-oProxyCommand=x", "root@host; rm -rf /", "Root@host", "a b@host", "root@host:0", "root@host:70000").forEach {
            assertNull(it, RemoteTarget.parse(it))
        }
    }

    @Test fun theOneLineOnlyAppendsAnEd25519Key() {
        val line = RemoteKey.oneLine("ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIExampleKeyExampleKey outlaw")
        assertTrue(line.contains(">> ~/.ssh/authorized_keys"))
        assertFalse(runCatching { RemoteKey.oneLine("ssh-ed25519 AAAA'; rm -rf ~; echo '") }.isSuccess)
    }

    @Test fun sshIsPinnedAndNeverAsksAnything() {
        val argv = ProotSshRunner.sshArgv(t, "true")
        assertTrue(argv.contains("StrictHostKeyChecking=yes"))
        assertTrue(argv.contains("BatchMode=yes"))
        assertTrue(argv.contains("UserKnownHostsFile=${ProotSshRunner.KNOWN_HOSTS}"))
        assertEquals("[h.example]:2222 ssh-ed25519 AAAA", ProotSshRunner.knownHostsLine(RemoteTarget("u", "h.example", 2222), "ssh-ed25519 AAAA"))
        assertEquals("ssh-ed25519 AAAAkey", ProotSshRunner.parseKeyscan("# h:22 SSH-2.0\nh ssh-rsa AAAArsa\nh ssh-ed25519 AAAAkey\n"))
        assertTrue(ProotSshRunner.isAuthFailure(255, "ubuntu@h: Permission denied (publickey)."))
        assertFalse(ProotSshRunner.isAuthFailure(1, "Permission denied"))
    }
}
