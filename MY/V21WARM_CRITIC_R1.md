# CRITIC R1 — v21-warm (code + security), read-only

Reviewed: `git diff f3c779b1..17287fbf` in work/mh-v21warm (3 commits, 11 files), plus the surrounding code in ClaudeRuntimeBridge, ClaudeCliInvocation, CliWarmPool, AgyProcessReaper. Nothing was built or run by me. Observed on disk: `MY/green1.log` (the V21*/V2k*/Claude*/Dsh*/Acp*/Agy*/Perf127*/Warm*/Fix128*/ArchH* run) ends `BUILD SUCCESSFUL … rc=0` and has 0 `w:` lines. I did not check which commit it ran on.

## Scores

| Criterion | Score | Why |
|---|---|---|
| Correctness | 8 | The re-run state machine is right. It fires at most once (`rerunStarted`). The read-loop state is reset in full: offset, pending, utf8, stdinOpen, eventSeen, silence clocks, resultRounds, maxTurnsHit, roundTrips. `keepAliveTurn`/`claudeResultSeen`/`endTurnSeenAtMillis` are cleared, so the end path takes `waitFor()` and never parks. The warm handle is shut exactly once (it is nulled before the `finally`). The new gateways are closed by the existing `finally`. `cliSessionId` follows the re-run's own lines, so `resumeStore.save` stores the right id. Left: M1. |
| Guest's spec | 8.5 | All four items are delivered: S3 re-run plus the subagent end_turn guard, the S4 seam with one test class per bridge, N1/N2/S1/S2 verified, and the agy guard. agy code is untouched. « The person never sees that failure » holds for the error card, but not for what the abandoned attempt already streamed (S2). |
| Robustness | 7.5 | The re-run trusts that `--resume <warm id>` exists. `resumeMissing` is unused, so a missing session shows the person a different failure (S1). The re-run has no test for a gateway provider and none for a stop (S3). |
| Code quality | 8.5 | Small, readable, well commented. `startGatewaysAndLaunch`/`spawnFresh` are clean local funs. The seam is minimal. `FakeCliProcess` is a good fake. Duplicated 25 (N1). |
| Honesty | 8 | Comments match the code. Two tests are shaped around a leak: `endsWith("answer fresh")` and a last-delta-only assert both accept the subagent's text glued into the answer (S2). |
| SECURITY | 7.5 | No secret in any new log line (counts and lengths only). The fake key is clearly fake. The seam never sets env or argv in the app. Kills target only our own handles. But the re-run starts a new key-holding gateway and process after a key delete (M1). |
| UX/visual | n/a | No UI change. |

## Verified (item 3)

- **N1:** `takenWarm` is a local var in each `StoppableStart` body (Claude :136, Dsh :92, Acp :95).
- **N2:** the idle executor has `removeOnCancelPolicy = true` (CliWarmPool.kt:68-71).
- **S1:** the pool clock is monotonic, `System.nanoTime()/1e6` (CliWarmPool.kt:53).
- **S2:** `warmEpoch` is the first statement (Claude :133). `takenWarm = taken` (:264) comes before `sendToWarm` (:265).

All four are in the code.

**Seam vs app path:** behaviour-identical when `testSeam == null`.
- `NativeSpawnProcess` now implements `FileOutputProcess`, and the casts follow it.
- ACP's `AcpLaunch.withSeparateStderr(profile.launch)` is only hoisted to a local inside the same lambda.
- Dsh keeps the same check order.
- Nothing in src/main assigns `testSeam` (grep: only the 3 declarations and 3 reads).

## MUST

**M1. The S3 re-run ignores a shutdown that landed during the warm attempt. A deleted key, sign-out or engine switch still gets a NEW gateway and a NEW Claude process with the captured `secret`.**
- Where: ClaudeRuntimeBridge.kt:412-447 (`startGatewaysAndLaunch()` :427, `spawnFresh` :439).
- Why: `WarmCliSessions.shutdownAllCli()` (`ApiKeyVault.onChange`, MainViewModel.kt:534) only bumps the pool epoch and kills the *parked* session. The warm session in use was taken out of the pool, so it runs on. Its turn ends on `error_max_turns`, and the re-run spawns with the key the person just deleted. Before v21, a key delete could only let the running process finish. No code path started a new one after the delete.
- Fix: before line 415, `if (warmPool.turnEpoch() != warmEpoch) { rerunFresh = false; break@readLoop }`. Then end the turn with a plain failure (or let the max-turns line be consumed as the CLI's answer). Optionally also re-read `secretFor(provider)` and refuse when it is blank or changed.
- Test: the S3 scenario with a latch before the `error_max_turns` line. Call `WarmCliSessions.shutdownAllCli()`, release, then assert `spawned.size == 1` and that no 127.0.0.1 gateway accepts (NVIDIA_NIM provider).

## SHOULD

**S1. The re-run resumes without checking that the session exists.**
- Where: ClaudeRuntimeBridge.kt:434 (`resumeId = warmWireSession`).
- Why: `ClaudeCliInvocation.resumeMissing` (:173) is used nowhere. If the guest has no `<id>.jsonl` (another CLI version, a session forked on resume), the person gets « No conversation found with session ID … » instead of an answer.
- Fix: `resumeId = warmWireSession?.takeIf { ClaudeResumeStore.guestSessionExists(File(installed.rootfs, "root/.claude/projects"), it) }`. With `null`, `plan()` already falls back to the full context prompt.

**S2. A Task subagent's text still lands in the person's answer, and two tests accept it.**
- Where: ClaudeRuntimeBridge.kt:739 (`"text"`), the `"thinking"` branch and :758 (`tool_use`). They run for `assistant` lines whose `parent_tool_use_id` is set. Only `stop_reason` is guarded.
- Why: in the S3 test the person sees `"subagent" + "answer fresh"` (V21ClaudeWarmTurnTest.kt:293 asserts only `endsWith`). The subagent test (:348-351) checks only the last delta, while `"sub-result"` was also emitted as the answer. The abandoned warm attempt's `ToolStarted` cards (msg_a/msg_b) never get a `ToolCompleted`.
- Fix: compute `subagent` once at the top of the `"assistant"` branch. Skip text and thinking for subagent lines (or show them as tool progress). Tighten to `assertEquals("answer fresh", text(second))` and `assertEquals("answer 1", text(second))`. Either close the abandoned attempt's open tool cards at the re-run, or state in GAUNTLET.md that they stay.

**S3. Two re-run paths are untested.**
- Gateway restart: S3 uses `ProviderKind.CLAUDE`, so no gateway exists. Add an NVIDIA_NIM variant. Assert the re-run's env gateway URL ≠ the warm one's, the warm port closes after its shutdown, and the re-run port closes when the turn ends.
- Stop during the re-run: cancel (or `RuntimeTaskController.stopAction`) once the 2nd process has spawned. Assert one `SessionFailed("Stopped by user")`, no 3rd spawn, and no resume entry saved.

## NIT

- **N1.** `CLAUDE_MAX_TURNS = 25` (ClaudeRuntimeBridge.kt:1348) and the literal `add("25")` (ClaudeCliInvocation.kt:52) can drift apart, which silently changes the re-run test. Use one shared constant.
- **N2.** « Impossible to reach in the app »: `internal var testSeam` can be set by any app-module code. Today nothing sets it. Add one source-scan assert (same style as the agy guard): no `testSeam =` under src/main.
- **N3.** Guard regexes, V21AgyLaunchShapeGuardTest.kt:46.
  - `listOf\($path[,)]` uses `containsMatchIn`, so `listOf("sh","-c") + listOf(AGY_GUEST_PATH, …)` or `wrap(listOf(AGY_GUEST_PATH))` passes as ARGV_HEAD_LIST although argv[0] is not agy. That is a false pass. Anchor it, e.g. `Regex("(^|=\\s*|return\\s+|\\(\\s*)listOf\\($path[,)]")`, and reject lines with `+ listOf(`.
  - The scan filter (:63) does not look for a bare `"agy"` argv head or a `…/antigravity` path, though `isAgyBinary` treats both as agy. Add those tokens.
  - Multi-line `listOf(\n AGY_GUEST_PATH,` fails the test (safe direction, fine).
- **N4.** Re-run on `--resume` sends `prompt` again. The warm session already holds this message and its partial rounds, so the model sees the user message twice with its own half-done work between them. That is acceptable per the spec (« re-run that one message »), but say so in the comment at :413. The alternative is a short continuation line.
- **N5.** `takenWarm.shutdown()` is async: it closes stdin, then `shutdownProcess` on a thread. So the re-run's `--resume` can start while the old process is still exiting on the same session file. The risk is low (its result is already written), but a bounded wait (≤ 2 s) before `spawnFresh` would remove it.
- **N6.** The stop tests drive the stop through coroutine cancel (`StoppableStart.onStop`), not the Stop button's `RuntimeTaskController.stopAction` (Claude :170). Both set `userStopRequested`, so this is fine. One case through `stopAction` would pin the button path.

## Test flakiness / static state

No real issue found.
- `@After` calls `WarmCliSessions.shutdownAll()` and force-destroys every fake. Each test has its own nanoTime root. Robolectric resets the prefs that hold the warm verdicts.
- Fake threads are daemons and end on the `eof` sentinel.
- `RuntimeTaskController.stopAction` is nulled in the bridge's `finally`.
- `keptWarm()` (synchronous pool check + 300 ms watch) is a sound replacement for `sleep(200)`.
- The stop-during-warm-wait tests depend on the cancel landing inside `FIRST_EVENT_TIMEOUT_MILLIS` after the latch. That is a wide margin.
- `accepts(port)` could in theory hit a port reused by another listener. Negligible.

## Verdict

One MUST (M1: a deleted key reaches a new process through the re-run). It is a three-line fix plus one test. With M1 and S1–S2 done, I would score correctness 9, robustness 8.5, honesty 9, security 9.
