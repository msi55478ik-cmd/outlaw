# CRITIC R3 — v21-warm (HEAD d1de1e6e), code + security, read-only

Read: CRITIC_R1/R2, GAUNTLET_V21WARM.md, v21warm_r3.diff, and in the worktree ClaudeRuntimeBridge.kt (startSession whole, consumeClaudeEvent text paths), CliWarmPool.kt (pool, ProcessWarmSession.shutdown, WarmCliSessions), ApiKeyVault.kt, every caller of shutdownAll/shutdownAllCli, every ApiKeyVault write site (KeystoreSecretVault, McpOAuthAndroid, AcpAuthController, AgyKeyController, VmSessionHost.rotateApiKey), the 7 new strings, FakeCliProcess, V21ClaudeWarmTurnTest, V21AgyLaunchShapeGuardTest.
Run facts seen at read time (not mine): green3.log on d1de1e6e ends `BUILD SUCCESSFUL … rc=0`, no `w:` lines, no FAILED (GAUNTLET: 411 tests, 0 failures, V21ClaudeWarmTurnTest 14/14). str3 (string guards) was still waiting for memory when I read, so its result is unknown.

## Scores
| Criterion | /10 |
|---|---|
| Correctness | 9 |
| Guest's spec | 9 |
| Robustness | 9 |
| Code quality | 9 |
| Honesty | 8.5 |
| SECURITY | 9.5 |
| UX | n/a |

No MUST.

## R2 items
| R2 | Status | Evidence |
|---|---|---|
| S1 gate on pool epoch | **fixed** | `credentialEpoch` read at ClaudeRuntimeBridge.kt:137, before `secretFor` at :161. Compared at :399, :439, :462. It is bumped only in `WarmCliSessions.shutdownAllCli` (CliWarmPool.kt:435-438). Trim, « Libérer », engine switch and cache clear call `shutdownAll()` (MainViewModel.kt:1484/3401/3416, DiagnosticsController.kt:198), and none of them moves it. The trim test proves the re-run still runs. |
| S2 check() window untested + raw English | **fixed** | All three refusals are `ProviderSessionException(keyChangedMessage())`. `friendlyError` passes that class through verbatim (:1251). The retire-window test (`aKeyDeletedWhileTheWarmProcessIsRetiredForTheReRunStartsNothing`) asserts the localized reason, 1 spawn and nothing parked. |
| N1 rely on is_error | **fixed** | Throws at :399 whatever the line's `is_error`. The test asserts the exact localized reason. |
| N2 no paragraph break | **fixed** (see N1 below for one edge) | :441, `answerShown` set at :753 and :774 only on main-loop text, reset at :158. |
| N3 spawn race | **fixed as far as it can be** | :462-465 run after `spawnFresh` and before `writePrompt`. That process never receives the message and is `destroyForcibly`'d. Its gateways are closed by the common tail (:574-575), since `keepAliveTurn` was already false. A bump after :462 is the ordinary in-flight case: any per-message turn already running keeps its key until it ends. That was true before v2k and is acceptable. |
| N4 argv-list false pass | **fixed** | V21AgyLaunchShapeGuardTest.kt:51 requires `previousCode.endsWith(",")`. The new cases (after `+`, as a wrapper's only argument) are classified as not-argv, and a positive case still classifies ARGV_HEAD_LIST. |

## What I checked and found sound
- **Throw at the max-turns line while the warm process is alive (:399).** It leaves `coroutineScope`/`runCatching`, and `onFailure` emits the localized failure once. The tail sees `keepAliveTurn == true`, so it closes stdin and terminates `activeProcess` (the warm process) gracefully. `takenWarm.shutdown()` then closes the warm session's gateways and output (CliWarmPool.kt:363-368). `park()` and `resumeStore.save()` sit only on the success path (:520-544), so nothing is parked and no resume entry is saved. `activeSessionId` and `stopAction` are cleared. No hang: the graceful terminate is the same pre-existing path a failed warm turn uses.
- **Throw after the retire (:439).** `activeProcess` and `takenWarm` are already null and `formatGateway` was closed when the warm process answered, so the tail has nothing left to kill. The 2 s `waitFor` is bounded.
- **credentialEpoch ordering against the vault writes.** `activateApiKey`, `removeApiKey` and `AcpAuthController.saveToken/forgetToken/startLogin` bump before the write, and `ApiKeyVault.changed()` bumps again after it. Consider a turn that reads the epoch between the first bump and the write: it holds the old secret, and the post-write bump still makes it mismatch. The Claude subscription token lives in the same vault under `CLAUDE` (`finishOnboarding`, add/activate/remove), so it is covered. The key rotation in `VmSessionHost.rotateApiKey` goes through `vault.activate` and is covered too. A provider or model switch is not a credential change: the re-run reuses this turn's own captured provider and secret, which the person has not revoked. That is correct.
- **answerShown** is `@Volatile`, written and read on the turn's read loop, and reset per turn. Subagent text never sets it. Concurrent turns on one bridge are not a new concern: all the per-turn fields are already bridge-singletons.
- **The onStdinClose test is safe and deterministic.** The bridge thread blocks inside `ProcessWarmSession.shutdown()` → `outputStream.close()` (synchronous on the caller, :364), holding the fake stdin's monitor. The only other actor is the test thread's `shutdownAllCli()`, and it does not reach that session: the session was taken out of the pool (`parked == null`), so nothing contends for the monitor. Ordering is strict: max-turns check passed → close held → bump → release → `waitFor` → check :439 → refusal. Every latch has a 10–30 s timeout. The epoch is a static AtomicLong, but each turn compares against its own start value, so leakage between tests cannot flip a result.
- **Strings.** `rt_claude_key_changed_mid_turn` is in all 7 locales at strings_runtime.xml:147. No placeholders and no straight apostrophe. French uses ’ and tutoiement (« Renvoie le message »).
- **Warnings and agy.** green3 shows 0 Kotlin warnings. agy is behaviour-identical: the branch touches no agy source (only V21AgyLaunchShapeGuardTest), and `shutdownAllCli` still filters `it.cli`.
- **Security.** The key is still only in env and gateway, never in argv or logs (the log lines print lengths and counts). Every new path fails closed: refuse and kill, never start.

## MUST
None.

## SHOULD
**S1. `credentialEpoch` moves on every vault write, not only on a provider key, token or sign-out, so the person can be told something false.**
- Where: CliWarmPool.kt:428-438, ApiKeyVault.kt:18-20/201, strings_runtime.xml:147 (×7).
- What happens: `ApiKeyVault.changed()` → `onChange` → `shutdownAllCli()` fires on every `put/add/activate/remove` of every namespace. `KeystoreSecretVault` stores every Coffre, connector, built-in MCP and MCP OAuth secret through `ApiKeyVaultBackend` → `ApiKeyVault.add/remove` (SecretVault.kt:113-115, McpOAuthAndroid.kt:42-45). That includes the OAuth PKCE verifier at connect time and every access/refresh-token store (OAuthStore.kt:75/99-100). The agy key (AgyKeyController.kt:94/157) and a Cursor/Copilot token behave the same.
- The effect: a Claude warm turn that needs the S3 re-run gets refused with « La clé a changé pendant ce message… » after something like an MCP token refresh by the Outlaw engine in another chat, or an agy key save. Claude's key did not change. This is the R2 S1 class again, narrower.
- It still fails safe, so this is not a security issue. But the KDoc (« moves … on nothing else ») and GAUNTLET (« key delete/change, sign-out ») claim a precision the code doesn't have.
- **Fix:** bump only for namespaces a CLI is launched with. One option: in ApiKeyVault, `private fun changed(ns: String) { if (ns != KeystoreSecretVault.BACKEND_NS) onChange?.invoke() }`, passing `providerId` from each writer. Another: keep `shutdownAllCli()` for every write, but give it a `credential: Boolean` flag that only the provider-key paths set.
- Minimum if this is not done: reword the 7 strings to « Une clé ou un jeton enregistré a changé pendant ce message… » and the KDoc to « every vault write ».

## NIT
- **N1. A dangling blank paragraph.** ClaudeRuntimeBridge.kt:441 emits `"\n\n"` before the third check (:462) and before the re-run has said anything. A refusal at :464, a spawn failure or a re-run that fails silently all leave the bubble ending in a blank paragraph above the failure. Fix: set `paragraphPending = answerShown` at :441, and emit `"\n\n"` just before the first main-loop `AssistantDelta` (:753/:774) once it's true.
- **N2. The third check is untested.** :462-465 has no test, and one is cheap and deterministic: build the spawner with `{ index -> if (index == 1) WarmCliSessions.shutdownAllCli(); if (index == 0) warmThenMaxTurns() else perMessage("never") }`. The script factory runs inside `seam.spawn`, after the pre-spawn check. Then assert: 2 spawned, `spawned[1].received.isEmpty()`, `!spawned[1].isAlive` (eventually), the reason equals `keyChanged()`, and nothing parked.
- **N3. A trap for future tests.** `FakeCliProcess.onStdinClose` (FakeCliProcess.kt:61) runs inside the `@Synchronized close()`. A future test whose hook waits on something that itself closes or writes the same stdin will deadlock until the latch timeout. Fix: add one line to the KDoc (« runs holding the stdin lock; never touch this process's stdin from the hook's waiters »), or invoke the hook before `synchronized`.

## Verdict
All R2 items are closed in code, not just in their tests, and the new throw paths clean up fully: no parking, no resume entry, gateways closed, the warm process ended. No MUST, 0 warnings, agy untouched. S1 is the one real gap: the « key changed » refusal fires on any vault write. It is fail-safe but can tell Guest something untrue. Fix it with the namespace filter (≈5 lines), or at least the honest rewording, before merge.
