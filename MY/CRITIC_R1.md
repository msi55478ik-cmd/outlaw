# v2k warm sessions: CODE + SECURITY critic, round 1

Scope: `git diff 7d31356f..HEAD` on v2k (fb3056cb), read in the worktree. Read-only: I ran no build or Gradle and made no edits. Line numbers are at HEAD.

## Scores /10

| Criterion | Score | Why, in one line |
|---|---|---|
| Correctness | 7 | Pool locking is sound (take/park/expire all run under the pool lock, so a taken session is never idle-killed). But a turn can park a session after a shutdown event, and the Claude liveness check accepts any JSON line. |
| Guest's spec | 7 | Key, idle, trim, Libérer, engine switch, verdicts and stop-before-spawn are all there. « Never outlives key delete » is false for mid-turn deletes and for Coffre/connector secrets. |
| Robustness | 6 | Deleting the developer cache unlinks a parked session's output file. A fresh cold PRoot start over 30 s counts as a false strike. Synchronous stdin writes can block. A kept-alive Claude turn can hang. |
| Code quality | 7.5 | Clean shared pool and good KDoc. Some dead offset logic, a gateway built for nothing on every warm turn, disk reads on every `warmUnsupported`. No compile warning spotted by reading. |
| Honesty | 7 | « UNVERIFIED on a real phone » is stated everywhere. But « agy untouched » hides a behaviour change for agy (see S9), and the tests re-implement the bridge instead of driving it. |
| SECURITY | 6 | Good: no secret in argv, logs or the key; kills go through our own process group (`kill(-pid)`, pocket_spawn.c:144); a parked ACP agent's permissions are refused, never allowed. Bad: two paths where a warm CLI outlives a deleted secret (M1, M2), and allow_always now lasts across messages (S6). |

## MUST

**M1. A warm session outlives a key delete, sign-out, engine switch or « Libérer » that lands during a turn.**
- Where: CliWarmPool.kt:105-120 (`park`), :168-171 (`shutdown`). Callers: ClaudeRuntimeBridge.kt:391, DshRuntimeBridge.kt:217, AcpRuntimeBridge.kt:208.
- What happens: `shutdown()`, `shutdownAllCli()` and `shutdownAll()` only end the *parked* session. During a turn the session has been taken out of the pool (or is a fresh process not yet parked), so the event finds nothing. The turn then finishes and `park()`s a process started with the deleted key or token. It stays alive up to 5 min, with its OpenRouter/format gateway, which holds the secret. The same race exists between the turn's last check and `park()`.
- Fix: add an epoch (AtomicLong) to `CliWarmPool`, bumped by `shutdown()` / `shutdownIfIdleFor()` and by every `WarmCliSessions.shutdownAll*`. Each session records the epoch at `take()` or at fresh spawn. `park()` shuts the session down if the epoch moved.
- Test: start a turn, call `removeApiKey` mid-turn, end the turn, then assert the process is dead and nothing is parked.

**M2. Deleting a secret in the Coffre or Connecteurs does not end the warm CLIs.**
- Where: VaultScreen.kt:205 and :216 (`vault.remove`); ConnectorsRoute.kt:112 and :155 (MCP connector tokens). Also re-keying paths with no hook: MainViewModel.kt:939 (`addApiKey`) and :1339 (`finishOnboarding`).
- What happens:
  - Claude's warm key hashes the `--mcp-config` text, and ACP's hashes `sessionServers`. So a deleted connector token is only noticed at the *next* turn's `take()`.
  - Until then the parked Claude or ACP agent keeps the MCP server it spawned, with the old token in its env.
  - Only the hooks in MainViewModel.kt:948/956 and AcpAuthController.kt were added.
- Fix: put the hook in one place, the vault itself: `remove` / `put` / `add` / `activate` on the secret vault call `WarmCliSessions.shutdownAllCli()`. That covers every present and future path. Add a wiring test for a Coffre delete and a connector delete.

**M3. « Vider le cache » deletes the output file of a parked session that is still in use.**
- Where: DiagnosticsController.kt:189-198 (`clearDeveloperRuntimeCache`).
- What happens:
  - The guard is `agentBusy`, which is false while a session is parked. The cleanup deletes every `runtime-output-*`, including the parked Claude, dsh, ACP (and agy) files.
  - The CLI keeps writing to the unlinked inode. But every reader reopens the file by path: `CliWarmPool.awaitLine` (:216/:219), `AcpFileTailTransport.readLine` (:40-42) and the bridges' output loops. They see `length()==0`.
  - Result: the next warm turn's liveness check times out, `recordSilence()` turns warm off and counts a strike for that CLI version (2 such clears in 2 app runs disable warm for the version), and the turn is delayed 30 s.
- Fix: call `antigravityRuntime.shutdownWarmSession()` + `WarmCliSessions.shutdownAll()` before the delete, or skip files owned by a live session. Test: park, clear the cache, take, and assert no strike.

## SHOULD

**S1. The Claude liveness answer is « any JSON line », and the turn accepts a `result` that comes before its own replay.**
- Where: ClaudeCliInvocation.kt:75-79 (`isEvent`), ClaudeRuntimeBridge.kt:462, :340-353.
- What happens: a late line from the previous turn written after `baseline` passes as liveness. A late `result` from the previous turn would end the new turn at once with no reply (leftovers).
- Fix: liveness = `type=="user"` with `isReplay==true` (the pinned binary sets it), or the exact text replayed. In the output loop, ignore `result` / `assistant` lines until the replay has been seen.
- Same idea for dsh: check that turn/end and message updates are tied to this prompt's `messageId`, not just to the session.

**S2. A fresh cold start counts as a « silent warm » strike.**
- Where: ClaudeRuntimeBridge.kt:300-316 (`mayCloseFreshStdin` with the 30 s `firstAnswerTimeoutMillis`).
- What happens: a fresh PRoot + Claude Code on Guest's phone can take more than 30 s before its first line (the ACP code itself allows 120 s for this, AcpClient `HANDSHAKE_TIMEOUT_MS`). Each slow cold start strikes the version, and 2 slow mornings disable warm for good.
- Fix: start the silence clock at the first byte of output, or use 120 s for a fresh process. If events arrive after the stdin close, the CLI does support stream-json: call `markWorks()` and don't keep the strike.

**S3. The warm prompt is written to stdin synchronously, before any timeout starts.**
- Where: ClaudeRuntimeBridge.kt:454-466 (`sendToWarm`), DshRuntimeBridge.kt:500-503.
- What happens: a prompt over 64 KB (pasted file) sent to a CLI that is wedged and not reading blocks forever. « Arrêter » can't break it: `activeProcess` is still null and the session is not in the pool.
- Fix: write on a daemon thread, as `writePrompt` does. `awaitLine` bounds the wait; on stop or timeout, `destroy()` the process, which unblocks the write.

**S4. A kept-alive Claude turn can hang forever.**
- Where: ClaudeRuntimeBridge.kt:304-325.
- What happens: before v2k, stdin EOF made `claude -p` exit after the turn. Now stdin stays open, so an error path that prints to stderr and goes back to reading input (no `result`, no `end_turn`) leaves the loop spinning until « Arrêter ».
- Fix: if `keepAliveTurn` and there is no output for N seconds (e.g. 120 s) with no approval pending, close stdin. That falls back to the pre-v2k exit behaviour.

**S5. `--max-turns 25` may count across the whole stream-json session.**
- Where: ClaudeCliInvocation.kt:50-51.
- What happens: in stream-json input mode the whole stdin stream may be one query. A warm chat could then hit `error_max_turns` after about 25 tool turns spread over several messages. Unverified either way.
- Fix: check this in the 2.1.263 binary or the SDK source. If it is cumulative, retire the session after its turn count nears the cap, or drop the flag for warm processes and enforce it per message.

**S6. An ACP « allow always » now lasts across messages, which changes what « Demander » means.**
- Where: AcpWarmLink / AcpPermissionGate, AcpTurnRunner.kt:146.
- What happens: before v2k each message was a new ACP session, so an agent-side allow_always lasted one message. A warm session keeps it for every later message of the chat (up to 5 min idle, or longer while in use). Commands then run with no ask in Demander.
- Fix: in Demander, when keepAlive, answer with allow_once whenever the person picks allow_always (or don't offer it). Or document it and pin it with a test.

**S7. Every turn start, even with no process, kills the other warm engines.**
- Where: ChatSession.kt:378 (`WarmCliSessions.turnStarting(request.runtime)` runs for every runtime).
- What happens: an Outlaw-native or OpenCode turn, which spawns nothing, kills agy's warm session and any parked CLI. In group chats and agent runs that happens constantly.
- Fix: call it only for the bridges registered in `WarmCliSessions` (agy, Claude, dsh, ACP).

**S8. The tests would pass with the bridges' warm paths broken.**
- `V2kCliWarmPoolTest.claudeSend` (:71-78) re-implements `ClaudeRuntimeBridge.sendToWarm`. No test drives ClaudeRuntimeBridge or DshRuntimeBridge through a warm turn, so the output-loop `result` break, the offset/baseline handling and the park conditions are untested.
- Missing tests: mid-turn shutdown then park (M1), a Coffre/connector delete (M2), a cache clear (M3), a leftover `result` before the replay (S1), and the Android 14 « idle ≥ 60 s IS shut » side (only the « < 60 s kept » side is tested, V2kWarmEngineWiringTest.kt:113-119; the pool takes a `clock`, so inject it).
- `var stop` (V2kCliWarmPoolTest.kt:146) is written from another thread and is not `@Volatile`/atomic, so the test can be flaky.
- The wiring tests reach private fields `warmPool` by reflection (:42-43, :55-59), which breaks on any rename. Add an `@VisibleForTesting internal` accessor.

**S9. Honesty: agy's behaviour did change.**
- `AgyWarmPool.kt` is untouched, but agy is now registered (MainViewModel.kt:525-533). A parked Claude/dsh/ACP session or any other turn (see S7) kills agy's warm session.
- That is a reasonable memory rule, but the brief asked for agy « behaviour-identical ». Say it plainly in the report and get the root's OK, or exempt agy from `shutdownOthers`.

## NIT

- **N1.** ClaudeRuntimeBridge.kt:183-189 starts `formatGateway`/`openRouterGateway` (a localhost listener holding the secret) on every turn, then throws it away on a warm turn (:249). Build it only when `warm == null`.
- **N2.** ClaudeRuntimeBridge.kt:371-383: `session.offset = outputOffset - unread` is dead (`sendToWarm` overwrites it with `baseline`, :466). The comment saying the bytes past the result « belong to the next turn » contradicts the code, which discards them. Remove the computation or make the two agree. `Utf8ChunkDecoder`'s held partial bytes also make it inexact.
- **N3.** `warmUnsupported` → `installer.installedAgentVersions()` (ClaudeRuntimeBridge.kt:98; RuntimeInstaller.kt:568 also runs `migrateLegacyClaudeMarker`) does disk I/O several times per turn. Read the version once per turn.
- **N4.** `ProcessWarmSession.shutdown` (CliWarmPool.kt:286-292) never deletes its `runtime-output-*.log`; the ACP session does. Delete it after `shutdownProcess`.
- **N5.** The key is an unsalted SHA-256 over the secret (CliWarmPool.kt:179-189). It can't be reversed, but it can be compared across runs. Use HMAC-SHA256 with a random per-process key, since the hash is never persisted.
- **N6.** `park()` schedules a new timer task each time and never cancels the previous one (CliWarmPool.kt:119). Keep the `ScheduledFuture` and cancel it in `take()`/`shutdown()`.
- **N7.** Claude and dsh pass `effort = ""` to the key (ClaudeRuntimeBridge.kt:235, DshRuntimeBridge.kt:151). State in the KDoc that effort reaches the key through the environment, or pass it.
- **N8.** `shutdownAllCli()` on a Cursor/Copilot token change also kills a warm dsh or Claude (AcpAuthController.kt:57/65/73). Safe but over-broad; per-engine shutdown is enough there (keep the « all » for provider keys).
- **N9.** `AcpWarmSession.onTaken` (AcpRuntimeBridge.kt:376): the reader may still sleep 250 ms, which adds latency to the ping. Fine, but worth a comment.

## Checked and OK

- argv: flags, model, the MCP config path and a UUID-validated `--resume` (ClaudeCliInvocation.kt:108-112). The prompt goes on stdin only. No shell string is built.
- Logs: the new `Log.d`/`Log.w` lines carry sizes, route name, model and flags only. No env and no key.
- Kills: `AgyWarmPool.shutdownProcess` → `NativeSpawnProcess.destroy` → `kill(-pid)` on our own spawned group. No name matching.
- Between turns, ACP permissions go to `REFUSE` → reject_once / reject_always / Cancelled, never an allow (AcpClient.kt:23-26, AcpWarmLink.kt:61).
- Parked processes write stdout and stderr to a file, not a pipe, so nothing fills while parked. Lines are capped at 4 MB (awaitLine) / 8 MB (ACP).
- Stop during the warm wait: `awaitLine`/`pingWarm` return on `userStopRequested`, `confirm(stopped=true)` records no strike, and `freshUnlessStopped` throws. Correct in all three bridges.
- « Modifier »/« Renvoyer »: the fingerprint holds message ids and text, and `take()` removes the session from the pool. A resend gets a mismatch and a fresh process.
- minSdk 28: no new API-level call spotted. Kotlin: `catch (_: …)` is already used in AgyWarmPool.kt:284, so it compiles in this toolchain.
