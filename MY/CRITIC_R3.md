# v2k warm sessions: CODE + SECURITY critic, round 3 (final)

Scope: the R2 → R3 diff `b681b58b..c5b5d1c3`, re-read against the code at HEAD c5b5d1c3 (worktree mh-v2k). Read-only: I ran no build or Gradle and edited nothing. Line numbers are at HEAD. I took the compile result (0 Kotlin warnings) and the 454-test targeted run from the brief and from MY/c3.log (`BUILD SUCCESSFUL`, rc=0).

## Scores /10 (R1 → R2 → R3)

| Criterion | R1 | R2 | R3 | Why, in one line |
|---|---|---|---|---|
| Correctness | 7 | 6 | 8.5 | It compiles, and every R2 item is in the code. Left: a small leak window before `takenWarm` is set (S2), and an S4 heuristic that can stay blind (S3). |
| Guest's spec | 7 | 8 | 9 | Every rule in the brief holds in the code. The only deviation is agy + one CLI resident, and it is documented (N5 is done). |
| Robustness | 6 | 7 | 8 | The taken-session cleanup is right on every exit path. Left: the wall clock in the idle logic (S1), and S4 counts subagent ids (S3). |
| Code quality | 7.5 | 6.5 | 8 | Clean, 0 warnings, good KDoc. `takenWarm` is a field where a local var would do (N1), and the bridge-level warm tests are still missing (S4). |
| Honesty | 7 | 7.5 | 8.5 | GAUNTLET.md lists what is still open, including the missing bridge test and that nothing was run on a phone. The « no spawn seam » reason is only half true (S4). The commit title still says « compile pending » (N4). |
| SECURITY | 6 | 7.5 | 9 | R2 S1 and S2 are closed. A secret-holding gateway or process no longer outlives a delete, a stop or a retire on any normal path. Left: the narrow exception window in S2. No secret in logs or argv, and ACP is allow_once only. |

## R2 items: verified

- **M1 fixed.** `ApiKeyInfo` / `ApiKeyCredential` are back unchanged after the class (ApiKeyVault.kt:223-225), and it compiles.
- **S1 fixed, on all three bridges:** Claude :96/:254/:430/:486, Dsh :69/:163/:229/:281, Acp :60/:143/:215/:247.
  - `takenWarm` is cleared right before `park()`, on the same thread and in the same turn. So the finally-equivalent shutdown can never hit a re-parked object.
  - A stale `park()` shuts the session itself (CliWarmPool.kt:120-147).
  - The cleanup runs after `runCatching{}.onFailure{}`, so stops, failures, the S5 silence, the retire and the end_turn grace all reach it.
  - `ProcessWarmSession.shutdown` (:361-367) closes the gateway and deletes the log even when the process is dead (new test).
  - Double shutdowns are harmless: the ACP else-branch does `kept.close` + `stopProcess`, and then `takenWarm.shutdown()` runs.
- **Race with a concurrent turn or stop: checked, not an issue.**
  - ChatSessionManager.kt:139 `busyFor = anyBusy` allows one turn app-wide.
  - StoppableStart runs the body `NonCancellable` to the end, so `startSession` returns only after its own cleanup. Turn N's cleanup cannot see turn N+1's `takenWarm`.
  - A stop sets `userStopRequested` and destroys `activeProcess`. The cleanup then shuts `takenWarm`.
  - A pool `shutdown()` mid-turn (vault hook, Stop, engine switch) bumps the epoch, so the turn never parks.
- **S2 fixed.** `warmEpoch` is the first statement of every body (Claude :131, Dsh :87, Acp :90), before `secretFor` / `tokenFor` and the gateway start.
- **S3 fixed.** Dsh builds the session from `outputFile.let { log -> … }` (:207-219), with 0 warnings.
- **S4 done as asked.** The retire only happens after `countsAcrossTurns(num_turns, distinct assistant ids)` is seen on a warm turn (ClaudeRuntimeBridge.kt:399-404, ClaudeCliInvocation.kt:108-118).
  - No false positive on per-turn CLIs:
    - `assistantId` needs `type == assistant` and a non-empty `message.id`;
    - Claude repeats one id per content block, which the Set dedupes;
    - LocalFormatGateway.kt:170 mints `msg_<uuid>` when the upstream has none, so ids stay distinct per round-trip;
    - the one-round slack absorbs a stray count.
  - See S3 for the blind side.
- **S5 done.** KEEPALIVE_SILENCE_MILLIS = 600_000 (:1266, used at :334).
- **S6 fixed.** `clearDeveloperRuntimeCache` calls `WarmCliSessions.shutdownAll()` (CliWarmPool.kt:422), which ends agy through its own public shutdown. agy's code is untouched. The wiring test asserts the parked fake agy dies.
- **N2 done** (`chunk.indices`, :299). **N4 done** (KDoc at ClaudeCliInvocation.kt:127). **N5 done** (KDoc :40/:371 and GAUNTLET.md). **N3 partly done:** see S1.
- **Rescheduled idle timer leak.** The rescheduled future is stored in `idleTimer`, so `take` / `park` / `shutdown` / `shutdownIfIdleFor` cancel it, and it returns at once when `parked !== session`. There is no unbounded chain. The open problem is its length (S1).

## MUST

None.

## SHOULD

**S1. The idle logic runs on the wall clock: a backward clock change keeps a warm process (and its key-holding gateway) alive far past 5 min, and blocks the Android 14 trim.**
- Where: CliWarmPool.kt:52 (`clock = System::currentTimeMillis`), :156-162 (reschedule), :199 (`shutdownIfIdleFor`).
- After a clock change of -D (manual change, NTP or network time, a time-zone-less RTC fix), `idleFor` is negative. The reschedule delay `idleTimeoutMillis - idleFor` is then 5 min + D, which can be hours.
- `shutdownIfIdleFor(60 s)` also says « not idle » for that whole time.
- Fix: default the clock to a monotonic one, `{ android.os.SystemClock.elapsedRealtime() }`, or `System.nanoTime() / 1_000_000` for JVM tests. Tests already inject `clock`. As a belt, cap the delay: `(idleTimeoutMillis - idleFor).coerceIn(1L, idleTimeoutMillis)`.

**S2. A session taken from the pool is untracked until `sendToWarm` / `pingWarm` returns. An exception there leaks it, with its process, gateway and log, unparked and unowned.**
- Where: ClaudeRuntimeBridge.kt:252-254, DshRuntimeBridge.kt:161-163, AcpRuntimeBridge.kt:141-143.
- `takenWarm = warm` runs only after `takeIf { sendToWarm(...) }`. `confirm()` covers a silence, but not a throw:
  - an IOException from `outputFile.length()` / `awaitLineEnd` reading a file deleted under it;
  - a JSONException building the dsh frame;
  - anything thrown in `ping`.
- It is narrow, but it is exactly the « warm thing outlives the secret » class.
- Fix: track the session before the check:
  ```kotlin
  val taken = warmPool.take(...)
  takenWarm = taken
  val warm = taken?.takeIf { sendToWarm(it, prompt) }
  if (warm == null) takenWarm = null
  ```
  `confirm()` has already shut a rejected one; shutdown is idempotent.

**S3. S4 detection is blinded by subagent turns, and does not catch the case it exists for.**
- Where: ClaudeRuntimeBridge.kt:367, :399. ClaudeCliInvocation.kt:108-118.
- (a) Assistant lines from a Task-tool subagent carry `parent_tool_use_id` and their own message ids. They inflate `roundTrips`, but they are not in the main loop's `num_turns`. A subagent-heavy chat may never be detected. The direction is safe (no false retire), but the guard stays off.
- (b) If the CLI does count across the stream, a warm turn can hit `--max-turns 25` before any detection. Example: turn 1 with 1 round-trip, then a warm turn with 24. The result is `error_max_turns` with `num_turns 25`, and `25 > 24 + 1` is false, so the person sees a failed turn.
- Fix:
  - count only `assistant` lines whose `parent_tool_use_id` is null/absent;
  - also set `roundsCountAcrossTurns = true` when a warm turn's result has subtype `error_max_turns` while its own round-trips are < 25. Optionally re-run that message once in a fresh `--resume` process.

**S4. Still no bridge-level warm-turn test (R2 S7), and « no spawn seam » is only half true.**
- The pool-level tests prove the pool. Nothing proves the bridges, which is where every R2 fix lives:
  - `takenWarm` cleanup;
  - the epoch read before the secret;
  - the retire;
  - the not-parked branches.
- All three bridges already route the spawn through `warmPool.freshUnlessStopped(stopped) { spawn }`. An `internal var spawnOverride: ((List<String>, Map<String,String>) -> Process)?` on each bridge, used inside that lambda and set only by tests, is a ~5-line seam.
- Fix: one test per bridge with a fake stream-json / JSON-RPC script. Cover warm reuse; key deleted mid-turn (the process and the gateway both closed, nothing parked); a stop during the warm wait (no fresh spawn); and the retire.
- Also: V2kWarmEngineWiringTest.kt:103/118/136/142 still assert after a bare `Thread.sleep(200)`. The negative ones (« agy stays alive ») prove only 200 ms.

## NIT

- **N1.** ClaudeRuntimeBridge.kt:96, DshRuntimeBridge.kt:69, AcpRuntimeBridge.kt:60. `takenWarm` is a bridge field. It is safe today only because of the app-wide one-turn gate (ChatSessionManager.kt:139). A `var taken: CliWarmHandle? = null` declared at the top of the `StoppableStart` body is enough, and it removes that hidden dependency. (The same holds for `activeProcess`, but that one is pre-existing.)
- **N2.** CliWarmPool.kt:66-67. `cancel(false)` on a `ScheduledThreadPoolExecutor` leaves the task queued until its time, and its lambda holds the shut session (process, file, gateway refs). Call `(timer as ScheduledThreadPoolExecutor).removeOnCancelPolicy = true`, or build the executor with `ScheduledThreadPoolExecutor(1, factory).apply { removeOnCancelPolicy = true }`.
- **N3.** ClaudeRuntimeBridge.kt:403. When not cross-counting, `roundsSoFar` is stored in `session.rounds` but never read for any decision. Drop it, or comment that it is diagnostics only.
- **N4.** The commit title c5b5d1c3 says « compile pending ». It has compiled since then (c3, rc=0). Say so in GAUNTLET.md's builder column, which still reads « compile + tests pending (c3) ».
- **Carried, accepted as safe:** R1 N1/N3/N8 and R2 N1 (every vault write ends the warm CLI). They cost warm hits, not safety.

## Verdict

No MUST. Every R2 MUST and SHOULD is really in the code, and the R2 fixes broke nothing I could find:
- no re-parked object gets shut;
- no race between `takenWarm` and a stop or a pool shutdown, given the one-turn gate;
- no false S4 retire on per-turn CLIs;
- no idle-timer chain.

S1 (monotonic clock) and S2 (track the session before the liveness check) are a few lines each, and worth doing before merge; both close the last ways a key-holding warm resource can outlive its 5 min. S3 and S4 can follow in 2.1. Nothing is verified on a real phone or against the real Claude, dsh or ACP CLIs.
