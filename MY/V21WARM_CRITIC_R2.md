# CRITIC R2 — v21-warm (code + security), read-only

Reviewed: `git diff 17287fbf..6451ca1b` (f6ee4734 red tests + 6451ca1b fixes), read against the whole ClaudeRuntimeBridge turn body (start, warm take, read loop, re-run, end path, onFailure, finally), CliWarmPool / WarmCliSessions, ClaudeCliInvocation, NativeSpawnProcess, FakeCliProcess, both guard tests, and every caller of the pool shutdowns in src/main. I built and ran nothing. green2's result is not known to me; red2.log on disk shows the 4 expected failures (V21ClaudeWarmTurnTest :295, :342, :359, :470).

## Scores

| Criterion | Score | Why |
|---|---|---|
| Correctness | 8.5 | M1, S1 and S2 are really closed in the code, not only in their tests. The new gate uses the pool epoch, and that epoch also moves for events that are not a key change (S1 below). In those cases the re-run is refused, and the person sees the max-turns failure that S3 was meant to hide. |
| Guest's spec | 9 | Every R1 item is answered. agy is untouched: no Agy*/Antigravity* main file appears in the branch's diffstat. |
| Robustness | 8.5 | No hang and no leak on the new check() path. The 2 s wait is bounded. The re-run's gateways and the warm handle are closed on every exit. Left: S1, and the check() branch has no test (S2). |
| Code quality | 9 | The changes are small and well placed. One `isSubagentLine`, used by both the stream and the assistant branch. One MAX_TURNS constant. I spotted no Kotlin warning (`assertNotEquals` is used at :380, and `warmProcess` is used). |
| Honesty | 8.5 | The comments match the code. The check() text says « the engine's key or session changed », but a memory trim or another engine's turn also trips it (S1). |
| SECURITY | 9.5 | After a key delete during the warm turn, no new process and no new gateway start. That holds at the max-turns line and again after the wait. The resume id read from the CLI is validated by `isSessionId` before it becomes a file name, so there is no path traversal into `root/.claude/projects`. The only new logs are counts and booleans; no prompt, key or id. Kills target our own handles only. The seam guard holds. |
| UX/visual | n/a | No UI change. |

## R1 items: verified closed

- **M1: closed on both windows.**
  - Window 1, a shutdown before the max-turns line. The gate at ClaudeRuntimeBridge.kt:392 does not set `rerunFresh`. The line falls through to `consumeClaudeEvent`. `"result"` with `is_error` throws (:803-805), so onFailure sends SessionFailed. `keepAliveTurn` is still true, so the still-live warm process is terminated (:559-563). The finally block shuts `takenWarm`, which closes its gateway. Nothing is spawned.
  - Window 2, a shutdown during the retire and the 2 s wait. The `check()` at :432 throws before `startGatewaysAndLaunch()`.
    - What the person sees: `friendlyError`, then `message.take(500)`, so SessionFailed carries « Claude Code stopped: the engine's key or session changed during this message ». A Stop during the wait gives « Stopped by user » instead (:548).
    - Cleanup: the warm handle was already shut and nulled. `activeProcess` is null. `formatGateway`/`openRouterGateway` are null, because they were closed when the warm process answered (:251-256). So the finally block has nothing left to leak, and nothing can hang.
- **S1: closed.** `resumeId = warmWireSession?.takeIf { guestSessionExists(...) }` (:443-445). `null` makes `plan()` send `contextPrompt`. `guestSessionExists` checks `isSessionId(id)` first (ClaudeCliInvocation.kt:252-254), so a crafted id from the CLI stream cannot steer the file lookup.
- **S2: closed, and safe for the main loop.**
  - The check is `has("parent_tool_use_id") && !isNull(...)` (:698). A field that is absent, or present as JSON null, counts as main loop and is shown. So an older Claude Code that omits the field, or one that writes `null` on main-loop lines, can never lose the answer. It fails open: an old CLI that omits the field on subagent lines would show the subagent text, as before v21.
  - The stream_event check reads the OUTER line, which is where the field lives. The inner `event` has none.
  - `streamedText` is no longer touched by subagent lines (neither appended through stream_event nor cleared at :779). The main loop's « emit text only if nothing was streamed » logic is therefore exactly what it was for main-loop lines. A subagent cannot interleave between a main message's stream and its own `assistant` line, because the Task tool only runs after that line.
- **N1: done.** ClaudeCliInvocation.MAX_TURNS is used in the argv and in CLAUDE_MAX_TURNS.
- **N2: done.** V21TestSeamGuardTest catches `testSeam =`, `.apply { testSeam = … }`, reflection by name, and a `CliBridgeTestSeam(` construction. It pins exactly 3 declarations and 3 reads.
- **N3: done.** I re-ran the guard's classifier on today's src/main: 15 uses, all classified (DEFINITION 2, PATH_CHECK 6, ARGV_HEAD_LIST 2, ARGV_HEAD_BUILD 2, SHELL_SCRIPT_HEAD 2, MCP_AGY_PATH 1). There is no false fail on the current code. The new bad cases (5-8) are rejected.
- **N4: done** (the comment at :419-420).
- **N5: done.**
  - FakeCliProcess overrides `waitFor(timeout, unit)`.
  - NativeSpawnProcess relies on `Process`'s default polling waitFor. Its `exitValue()` throws IllegalThreadStateException while running (:34-39), which is exactly what that default expects. The default exists on API 26+, and minSdk is 28.
  - The wait blocks an IO thread for at most 2 s and is not interrupted by a coroutine cancel. A Stop in that window still ends correctly: `spawnFresh` → `freshUnlessStopped` refuses.
- **N6: not done.** The rationale in GAUNTLET is acceptable: both paths set `userStopRequested`.

## MUST

None.

## SHOULD

**S1. The new gate refuses the re-run for events that are not a key change, and then shows the max-turns failure.**
- Where: ClaudeRuntimeBridge.kt:392 and :432, both `warmPool.turnEpoch() == warmEpoch`.
- Why: the pool epoch is bumped by every `CliWarmPool.shutdown()` (CliWarmPool.kt:211-213). That method is called by:
  - `WarmCliSessions.turnStarting(owner)`: another CLI engine's turn starting (ChatSession.kt:380), through `shutdownOthers`;
  - `WarmCliSessions.parked(owner)`: another CLI engine parking;
  - `shutdownAll()` from `onTrimMemory` (MainViewModel.kt:3414-3416, RUNNING_LOW and up, and BACKGROUND on Android ≤ 13);
  - `shutdownAll()` from « Libérer » (MainViewModel.kt:3401) and Diagnostics (DiagnosticsController.kt:198).
- So on Guest's Android 13 itel, a person who switches away during a long Claude turn (trim BACKGROUND), or who runs a dsh/ACP message in another chat meanwhile, gets « error_max_turns » or the check() text instead of the re-run. That text also claims « key or session changed », which is false in these cases.
- Not a MUST: it only falls back to the pre-S3 visible failure, with no leak and no security hole.
- Fix: gate on credentials, not on the pool epoch.
  - Add `WarmCliSessions.credentialEpoch: AtomicLong`, bumped first thing in `shutdownAllCli()`. That is the key delete/activate path (MainViewModel.kt:534, :960, :968) and the ACP auth sign-out (AcpAuthController.kt:57/65/73).
  - Capture it next to `warmEpoch` at :133, and compare that value at :392 and :432.
  - Keep `warmEpoch` for `park()` as it is.
- Test: the S3 scenario with `WarmCliSessions.shutdownAll()` (a trim) mid-turn. Assert 2 spawns and `text == "answer fresh"`. The existing key-delete test still proves the refusal.

**S2. The check() window (:432) has no test, and its message is a raw English sentence.**
- Why it matters:
  - The only M1 test shuts the pool BEFORE the max-turns line, so only the :392 gate is exercised. Deleting the `check()` keeps every test green.
  - The text reaches the person verbatim through `friendlyError`'s `else -> message.take(500)`. The person is French, and the rest of the turn's chrome is localized through AppStrings.
- Fix (test): give the warm fake a latch on stdin close. In `FakeCliProcess`, let `stdin.close()` signal a latch and wait for a release before `end()`. In the test:
  1. wait for that close (it happens at the re-run's `takenWarm.shutdown()`);
  2. call `WarmCliSessions.shutdownAllCli()`;
  3. release.
  Then assert `spawned.size == 1` and a single SessionFailed.
- Fix (message): throw `ProviderSessionException(AppStrings.get(context, R.string.…))` with a localized sentence (7 locales), and use the same sentence on the :392 path. With S1 fixed, the sentence can truthfully say « la clé a changé pendant ce message ».

## NIT

- **N1. Fake vs real `is_error` on `error_max_turns`.**
  - Where: V21ClaudeWarmTurnTest.kt:73-74 sets `is_error = subtype != "success"`.
  - Why: if a real Claude Code build writes `is_error: false` on `error_max_turns`, the stale-epoch path at :392 takes the `"result"` success branch (:807-813). The person then gets a silently cut answer marked completed, and a resume entry is saved (:530-533). The M1 test would still pass, because the fake differs.
  - Fix: in the `isMaxTurns` block, when the re-run is refused, throw explicitly (the S2 sentence) instead of relying on `is_error`. Or pin the real line from a captured stream-json in a test fixture.
- **N2. The abandoned warm attempt's main-loop text is glued to the re-run's text with no separator** (for example « Je lis les fichiers…Voici… »). Its open ToolStarted cards stay, which GAUNTLET states. Fix: when the warm attempt emitted any AssistantDelta, emit one `AssistantDelta(sessionId, "\n\n")` before the re-run's first text, or a RuntimeLog « relancé ».
- **N3. A sub-millisecond race remains** between the `check()` (:432) and `spawnFresh` (:448), across the gateway start: a key delete in that window still starts the re-run process. Fix: after `activeProcess = process`, `if (credentialEpoch changed) { process.destroyForcibly(); error(...) }`.
- **N4. One false pass left in ARGV_HEAD_LIST** (V21AgyLaunchShapeGuardTest.kt:49). A whole line `listOf(AGY_GUEST_PATH),` passes even when it is an argument of a non-argv multi-line call (`wrap(\n listOf(AGY),\n)`) or the right side of `+` on the previous line (`listOf("sh","-c") +\n listOf(AGY),`). Fix: also reject when `previousCode` ends with `+` or with a `(` other than a known launcher (`process(`, `installer.process(`).

## Test flakiness / static state

No real issue.
- The new tests reuse R1's harness: `@After` shutdowns, daemon fake threads, `eventually {}` around every async assert, and a 20-30 s latch budget.
- The stop-during-re-run test cancels only after the 2nd spawn is observed, so its timing is not tight.
- The gateway test's `accepts(port)` is loopback with a 200 ms connect. A port reused by another listener in the same JVM between close and check is theoretically possible and negligible under `--max-workers=1`.
- `WarmCliSessions.shutdownAllCli()` is static, but each test's bridge registers its own pool and `@After` clears.

## Verdict

R1 is genuinely closed: M1 on both windows, S1, S2, N1-N5. There is no MUST. The one thing worth doing before 9 everywhere is S1: gate the re-run on a credential epoch instead of the pool epoch. As it stands, an app switch on Android 13 or a second engine's turn brings back the very failure S3 hides, under a message that wrongly blames the key. With S1 and S2 done: correctness 9.5, robustness 9, honesty 9.5.
