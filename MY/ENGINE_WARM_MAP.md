# Engine warm-session map (v2k, base v2 7d31356f)

Step 1 of the v2k brief: where each engine starts its process, whether that happens per message, and whether the CLI
has a mode that keeps one process across messages. Line numbers are at 7d31356f (before v2k's changes).
"Verified" below means read in the pinned CLI's own published files on 2026-10-25 (npm tarballs fetched on the build
box); none of it has run on a phone.

| Engine | Spawn (file:line) | Per message today? | Persistent mode in the pinned CLI | v2k decision |
|---|---|---|---|---|
| Antigravity (agy) | runtime/AntigravityRuntimeBridge.kt:633 (`warmPool.freshUnlessStopped { installer.process(...) }`) | No since PERF127: warm agy per chat (AgyWarmPool) | stdin stream-json (PERF127) | Unchanged. Its own pool stays as is (v2j is changing agy restart/resume). |
| Claude Code 2.1.263 | runtime/ClaudeRuntimeBridge.kt:217 (`installer.process`), args from ClaudeCliInvocation.plan:21 | Yes: new PRoot + `claude -p` per message (PERF127 only added `--resume`) | Yes. `--input-format stream-json` + `--replay-user-messages` are in the pinned arm64 binary (strings of claude-code-linux-arm64-2.1.263; Claude's own SDK launches it this way). One user JSON line per message, a `result` line per turn; the replayed user line is the liveness answer. | **Warm** (CliWarmPool). |
| DeepSeek Harness (dsh 0.1.2-rc.1) | runtime/DshRuntimeBridge.kt:144 (`dsh --profile sdk`) | Yes: new PRoot + dsh per message; the bridge sends `shutdown` after `turn/end` (:264) | Yes. `@deepseek-ai/dsh-sdk-jsonrpc-server@0.1.2-rc.1` README: "opens one session per `sessionId`, queues user prompts … independent requests may enqueue more work on the same session"; sessions live until shutdown; the prompt answer `{messageId}` comes at once. | **Warm** (CliWarmPool). |
| Cursor (`agent acp`) | runtime/AcpRuntimeBridge.kt:97 | Yes: new PRoot + agent per message (initialize → session/new → prompt → kill) | Yes: ACP itself (one session, many `session/prompt`). Liveness: any JSON-RPC answer (an unknown method gets -32601). | **Warm** (CliWarmPool, ACP link). |
| GitHub Copilot (`copilot --acp --stdio`) | runtime/AcpRuntimeBridge.kt:97 | Yes | Yes: ACP | **Warm** (same code). |
| Hermes Agent (`hermes acp`) | runtime/AcpRuntimeBridge.kt:97 | Yes | Yes: ACP | **Warm** (same code). |
| OpenClaw (`openclaw acp` via launcher) | runtime/AcpRuntimeBridge.kt:97 (launcher runtime/acp/AcpEnginesB2.kt:72) | Yes (its Gateway is already long-lived: started once with nohup by the launcher) | Yes: ACP | **Warm** (same code). |
| OpenCode | runtime/OpenCodeWebServer.kt:95 | No: a long-lived web server (WebView tab), started once per project, stopped in background/memory pressure | It *is* a server | Not a chat engine; nothing to do. |
| DeepSeek Harness web UI | runtime/DshWebServer.kt:107 | No: long-lived `dsh web` | It is a server | Nothing to do. |
| MausBot | runtime/mausbot/MausBotServer.kt:87 | No: long-lived server | It is a server | Nothing to do. |
| Codync | ui/MainViewModel.kt:3299 (`openCodyncInTerminal`, TUI typed into Outlaw's terminal) | No: the person starts it in the terminal | TUI | Nothing to do (not a chat engine). |
| Outlaw (native) | outlaw/agent/OutlawRuntimeBridge.kt:75 | No process (Kotlin in the app) | n/a | Nothing to do. |

## Rules every warm engine follows (same as agy)
- One session per chat + model + effort + mode + environment (key = sha-256, no raw value kept); the chat is the
  fingerprint of the user side (ClaudeCliInvocation.fingerprint, message ids included), so « Modifier »/« Renvoyer »
  never reuse a session that holds the replaced message.
- One warm process on the phone at a time across these engines; idle shutdown after 5 min.
- Shut on engine switch, sign-out / token or key delete, « Libérer », memory trim (same TrimLevels as agy, incl. the
  Android 14 BACKGROUND idle ≥ 60 s rule).
- Warm turn: liveness answer within 30 s of the CLI's own time (the person's approval wait does not count), else the
  warm process is shut down and the message runs in a fresh process, exactly as before. A per-engine-version
  « silent warm » verdict (2 strikes in 2 app runs) switches warm off for that version; a new version tries again.
- « Arrêter » during the warm wait: no fresh process is spawned.

## Engines with no persistent mode
None among the chat CLIs. Keeping the PRoot itself warm (one long-lived PRoot shell that spawns CLIs) is only a
proposal in the report, not implemented.

## Proposal (not implemented, needs the root's OK): a warm PRoot
What the warm sessions above do not save: the first message of a chat (and every message of an engine that went
cold) still pays PRoot's own start (`RuntimeInstaller.process`, RuntimeInstaller.kt:1985: libproot.so binds the Ubuntu
rootfs, then `bash -lc` sources the login profile) before the CLI itself starts.

Idea: one long-lived `proot … /bin/bash` per rootfs, started on the first engine message, that receives spawn
requests over a private pipe/FIFO in the app's files dir and execs each CLI as its child; idle shutdown after 5 min
and on the same trim/Libérer/sign-out events.

Why I did not build it without an OK:
- Every engine would run under one PRoot tracer: one crash or a ptrace stall takes down every engine at once, and
  agy's « restart for a fresh connection » (v2j) kills by process tree, which would then include other engines.
- Environment separation: each CLI today gets only its own key in its own env; a shared shell must build each child's
  env from scratch (`env -i`) or one engine could read another's key.
- Kill scope: idle/stop kills must target the child pid only, never the shared PRoot, and v2j's reaper would need to
  know the new tree.
- Gain unmeasured: PRoot's start cost on Guest's phone is not in any log we have; it is worth measuring
  (one `RuntimeInstaller.process` timing line) before building.
