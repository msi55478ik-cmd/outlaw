# v2k warm sessions: CODE + SECURITY critic, round 2

Scope: R1 → R2 diff `377e6854..b681b58b` plus the touched code at HEAD b681b58b. Read-only: I ran no build or Gradle and edited nothing. Line numbers are at HEAD.

## Scores /10 (R1 → R2)

| Criterion | R1 | R2 | Why, in one line |
|---|---|---|---|
| Correctness | 7 | 6 | The epoch logic is sound, but the commit deletes `ApiKeyInfo` / `ApiKeyCredential`, so main will not compile (M1). Once that is restored: 8. |
| Guest's spec | 7 | 8 | Vault-wide hook, epoch, cache clear: done. Still open: a narrow window where a turn parks a process started with a just-deleted key (S2), and the 10-round retire leaves warm unused for real coding turns (S4). |
| Robustness | 6 | 7 | Replay anchor, async write and the 90 s cold start are good. A taken warm session that is not re-parked leaks its gateway and output file (S1). Long silent tools lose warm (S5). |
| Code quality | 7.5 | 6.5 | The compile break, one useless-cast warning (S3), and weak S9 / bridge tests. The rest is clean, with good KDoc. |
| Honesty | 7 | 7.5 | « Not compiled yet » is stated, and so is « UNVERIFIED on a real phone ». But S9 quietly changes the spec from one warm process on the phone to one warm CLI plus agy (N5). |
| SECURITY | 6 | 7.5 | M1/M2 are closed at the right places; I listed and checked every secret-store path. S6 is verified (allow_once only). Left: the epoch read comes after the secret read (S2), and a secret-holding gateway is leaked when a warm turn is not re-parked (S1). |

## Checked and OK

- **Epoch (R1 M1):**
  - `park()` re-checks `epoch` under the pool lock before it sets `parked`, and `shutdown()` bumps under the same lock (CliWarmPool.kt:120-147, :199-206).
  - Every ordering is covered: shutdown before `take`, between `take` and `park`, or after `park`.
  - `shutdownIfIdleFor` does not bump, which is right: it only ends a parked session.
  - No path parks after a bump.
- **Vault hook (R1 M2):** every secret store goes through `ApiKeyVault`, and every write method calls `changed()`:
  - `KeystoreSecretVault` → `ApiKeyVaultBackend`, used by Connectors.kt:208, CustomConnectors.kt:144, OAuthStore, BuiltinMcp and McpOAuthAndroid;
  - VaultProviderKeyStore:204;
  - AcpAuthController;
  - AgyKeyController.
  - The write methods: `put`, `add`, `activate`, `remove(id,key)`, `remove(id)`.
  - `onChange` runs under the vault monitor, but `ProcessWarmSession.shutdown` is non-blocking (CliWarmPool.kt:352-358), so there is no main-thread wait and no lock inversion (the pool never calls the vault).
  - In removeApiKey, the hook now also fires AFTER the delete. Before, it fired only before it.
- **`turnStarting`** is really wired: ChatSession.kt:378, before `startSession`.
- **R1 S6 rejection is correct:** AcpPermissionGate.kt:50/60 only ever selects `ALLOW_ONCE`, and AUTO is the only path with no prompt.
- **Kotlin:**
  - `return@synchronized null` with `stale` (park) is valid. The lambda type is S?.
  - The non-local `return`s in `expireIfIdle` / `shutdownIfIdleFor` / `awaitLineEnd.scan().let{}` are inside inline lambdas, so they are legal.
  - `ByteArrayOutputStream.toString(String)` is fine on API 28.
- **Tests:**
  - The S1 test discriminates: the old `isEvent` answer would have let "late" into `rest`.
  - The Robolectric vault test does not reach the Keystore: `remove(providerId)` → `ensurePool` → empty pool, so there is no `getOrCreateKey`.
  - `register(it, owner)` resolves to the 2-arg overload.
  - The clock-injected Android 14 test is deterministic: 59 s kept, 60 s shut, matching `<` in shutdownIfIdleFor:191.

## MUST

**M1. Main will not compile: the commit deleted `data class ApiKeyInfo` and `data class ApiKeyCredential`.**
- Where: the end of data/ApiKeyVault.kt. The diff removes the last 4 lines, and no other file defines them (`grep -rn "class ApiKeyInfo"` finds nothing).
- Impact: they are used in ApiKeyVault.kt itself (:39, :56, :63, :148…) and in 12 other main files: MainViewModel, SettingsScreen, EnginesScreen, ProviderEngineSection, EngineLabels, DiagnosticsController, GitController, TerminalController, AndroidBuildController, ProjectImportController, RuntimeToolsController and WorkspaceFilesController.
- Fix: restore both lines after the class's closing brace, unchanged:
  `data class ApiKeyInfo(val id: String, val name: String, val isActive: Boolean = false)`
  `data class ApiKeyCredential(val id: String, val name: String, val secret: String, val isActive: Boolean)`
  The baseline profile references them too, so they must keep their package and names.

## SHOULD

**S1. A taken warm session that is not parked again leaks its gateway (which holds the key) and its output file.**
- Where: ClaudeRuntimeBridge.kt:390-416 and :458-464; DshRuntimeBridge.kt:223-227; AcpRuntimeBridge.kt:211-213.
- When `warm != null` and the turn does not re-park, only the process is ended (`terminateActiveProcessGracefully` / `destroy` / `stopProcess`). This happens on a stop, a failure, an exception, the S4 silence, the S5 retire (≥ 10 rounds), or an end_turn grace with no result. `warm.resources` is never closed: the LocalFormatGateway / OpenRouterRoutingGateway from the first spawn and the runtime-output file (N4).
- The gateway is a 127.0.0.1 server holding the key. It requires the same key as its credential, so this is not an open proxy. But its thread, socket and secret live until the app dies, even after the key is deleted from the Coffre. That is a « warm thing outlives the secret » case R1 missed.
- Fix: in each bridge, keep a `parkedThisTurn` flag and add at the end `if (warm != null && !parkedThisTurn) runCatching { warm.shutdown() }`. `ProcessWarmSession.shutdown` is safe on a dead process. Do the same for AcpWarmSession (link plus files).
- Test: take a warm session with a fake `AutoCloseable` resource, end the turn without parking (stop), and assert the resource was closed.

**S2. The epoch is read after the secret, so a key deleted in between still parks a process started with it.**
- Where: Claude reads the secret at ClaudeRuntimeBridge.kt:143 and the epoch at :245, after the gateway start, the MCP config and the launch build. dsh reads them at DshRuntimeBridge.kt:92 and :156; ACP at AcpRuntimeBridge.kt:108 (token) and :136.
- A delete in that window bumps the epoch before `turnEpoch()` reads it. The fresh process then parks with the old key and lives up to 5 min.
- The next turn's `take()` would end it, but if the key was deleted (not replaced), the next turn fails at « no key » before `take`.
- Fix: make `val warmEpoch = warmPool.turnEpoch()` the first statement of `startSession`, before `secretFor` / `tokenFor`.

**S3. A Kotlin warning breaks the 0-warning gate.**
- Where: DshRuntimeBridge.kt:211, `(process as NativeSpawnProcess)`. `process` is a local `val`, already cast in the previous argument (:205), so it is smart-cast here and the compiler reports « No cast needed ».
- Fix: add `val log = (process as NativeSpawnProcess).outputFile` before the constructor, and use `outputFile = log` and `AutoCloseable { log.delete() }`.

**S4. The S5 retire after 10 rounds makes warm Claude rare for real coding turns.**
- Where: ClaudeRuntimeBridge.kt:389-390 and WARM_MAX_ROUNDS = 10 at :1245.
- A normal Claude Code coding turn (read, edit, run tests) often uses 10-25 model round-trips. So the first such message already retires the process, and warm only helps short Q&A chats.
- The author's own evidence (sdk.d.ts: per turn) says the cumulative risk is unlikely.
- Fix: retire on evidence, not a guess. Count the `assistant` messages seen in this turn. If a result's `num_turns` is greater than that count, the CLI counts across the stream, so retire (and log it once). Otherwise never retire on rounds, or use a high cap such as 200.
- Test: two results, num_turns 3 then 3 → kept; 3 then 6 → retired.

**S5. The S4 stdin close: what it does to a long tool run.**
- What happens: it does not cut the tool. EOF on stdin mid-turn is the same state as before v2k, where stdin was closed right after the prompt. Claude Code finishes the turn and exits. Approvals go through ClaudeApprovalHook (a hook process, not stdin), so a pending card is not broken. The turn then ends on exit, as before.
- Cost: warm is lost after any tool that prints nothing for 3 min (a Gradle or npm build in PRoot on Guest's phone), and after the person takes more than 3 min to answer an approval card.
- Also: this has never been run against the real CLI.
- Fix:
  - stop the clock while an approval request is pending (the broker knows) or while a `tool_use` has no `tool_result` yet;
  - or raise the limit to about 10 min;
  - add a fake-CLI test where stdin closes mid-turn and the result still arrives and ends the turn.

**S6. R1 M3 for agy: not acceptable as is, and the fix is one line that does not touch agy's code.**
- Where: DiagnosticsController.kt:197.
- What happens: « Vider le cache » still deletes the parked agy's runtime-output file. The next agy warm turn reads by path, sees a silence and records a PrefsAgyWarmVerdicts strike. Two clears in two app runs turn warm agy off for that version.
- This is not a regression: before v2k it was the same.
- Fix: call `WarmCliSessions.shutdownAll()` instead of `shutdownAllCli()`. It ends agy through its existing public `antigravityRuntime.shutdownWarmSession()`, exactly as « Libérer » does, so agy's code paths are unchanged. Extend the M3 wiring test with a parked fake agy.

**S7. Tests are still weak where it matters.**
- No test drives `ClaudeRuntimeBridge` or `DshRuntimeBridge` through a real warm turn, so S1, S2 and the park/no-park branches are untested.
- V2kWarmEngineWiringTest.kt:136 (`Thread.sleep(200)` then `agy.isAlive`) proves nothing beyond 200 ms.
- Fix: add one bridge-level test per engine with a fake CLI script, injected through the same `freshUnlessStopped` seam: warm reuse, stop, then « key deleted mid-turn », asserting the process and gateway are both closed.

## NIT

- **N1.** `onChange` fires on every vault write: MCP OAuth refresh and verifier writes (OAuthStore), and the agy key (AgyKeyController). Each ends the warm CLI. That is safe, but warm is lost more often than needed. Optional: skip non-provider namespaces whose secret no warm CLI received.
- **N2.** CliWarmPool.kt:291: `chunk.withIndex()` boxes an IndexedValue per byte, up to 4 MB. Use `for (index in chunk.indices)`.
- **N3.** CliWarmPool.kt:156: `expireIfIdle` returns without rescheduling when the injected clock says not idle yet (a wall-clock jump), so that session is never idle-expired. Reschedule for the remaining time, or use `SystemClock.elapsedRealtime`.
- **N4.** ClaudeCliInvocation.kt:111: `writePrompt` is now async for the non-keepOpen path too. `mayCloseFreshStdin` (after 90 s) could close stdin under a writer that is still blocked. That is harmless, but say so in the KDoc.
- **N5.** S9 changes the rule from « one warm engine process on the phone » to « one warm CLI + agy ». On a 4 GB phone that means two resident runtimes until a trim. State it in GAUNTLET.md and the map. The KDoc of `WarmCliSessions` (:362) still says « one warm engine process at a time ».

## Verdict

M1 is a plain compile break; restore the two lines. After that, the R1 MUSTs are really fixed. S1-S3 are cheap and should go in before merge. S1 and S2 are the last two ways a secret-bearing warm resource outlives a delete. Nothing is verified on a real phone.
