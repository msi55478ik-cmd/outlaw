# HANDOFF-027 — Outlaw 0.2.7 builder (3rd start, 2026-11-09 19:10Z)
Brief: /home/user/tab/files/inspi/BRIEF_027.md (complete; 3 Guest steers).
Repo worktree: /home/user/tab/tasks/836e98bb-d049-4b05-aa94-b12c3a0b140f/work/v027 (branch v027 from v026 04522941c). No version bump (vc59 only when asked).

## Plan (in order)
S0. Steer 1 FIRST: remove per-bubble time + « A travaillé 28 s » in agent chats/rooms; time on long-press / gap>1h separator. Red test first.
A.  Truth audit (≤30 min) -> table below (loop + Buzz A–L + Hermes items + OpenClaw/Hermes capability rows).
1.  Real agent loop (plan→act→observe→continue, live steps, 3-strike, stop/steer, durable, summary) + real tools in PRoot (shell, files, web fetch/search, browser, memory). Fake 5-step engine test.
2.  Buzz reactions 👀→✅/❌/✋, emoji/GIF content, avatar on tap in rooms.
3.  Fix STUB/UI-ONLY items, one commit each.
4.  (time permitting) resume sessions / live voice.
Sheets -> /home/user/tab/files/inspi/v027/ (light/dark/Arabic, ours next to reference).

## Progress log
- 19:10Z handoff created.

## ROOT STEER 19:13Z — Guest's screenshot (Jules agent chat, itel P55+, on 0.2.6): /home/user/tab/files/inspi/guest_1109_jules_chat.jpg. LOOK at it. He circled 4 flaws; all go into S0:
1. A time inside every bubble (« 22:59 », « 16:46 »): remove it.
2. « A travaillé 28 s › » above the agent's reply: remove it from the thread (the duration may live hidden in the step list).
3. His own blue bubble « Salut » is CUT OFF at the right edge, and its time overlaps the text (twice: yesterday 16:45, today 18:42). Bubble clipping and overflow bug: fix the right padding and the max width for short bubbles, with RTL too.
4. Bottom of thread: a bubble today at 18:42 with a 👍 reaction pinned over it, the « ↓ » jump button overlapping, a large empty space, and NO agent reply at all to his 18:42 message. Find out why the agent didn't answer (loop bug?); the scroll-to-bottom button must not cover content.
Also: the day separators (« Hier 16:45 », « Aujourd'hui 18:42 ») stay, which is fine and the WhatsApp way.
Before/after of this exact screen on the S0 sheet.
- 19:27Z S0 (steer 1) edits in place, uncommitted: ChatTimeline.separatorStarts/bubbleShowsHour/MenuTime; ChatScreen: no BubbleTime on agent side (user+agent bubble, room meta row), MenuTime atop both long-press menus, WorkSummary headline on agent side = « N étapes » / « A modifié N fichiers » (duration only when opened, trailing). Tests: new V027NoBubbleTimeTest; FinesseV22Beta2Test 2 asserts updated (hour no longer in agent bubble). Run s1 (MY=/home/user/tab/tasks/75b6d875-ddab-4917-bcc2-cf8dea8d23eb/MY, full compile, KEEP=1).

## A. TRUTH AUDIT (19:35Z, code read on v027 = v026 04522941c; not run on a phone)
Path traced: agent chat send → AgentCardsBridge / VmRunHost.runtimeFor(AgentKind) → engine. OUTLAW engine = outlaw/agent/OutlawAgentLoop.kt loop() (L260); HERMES_AGENT / OPENCLAW = the real upstream CLIs in PRoot over ACP (runtime/acp/AcpEnginesB2.kt: Hermes v0.22.5 bf0203a7, OpenClaw 2026.10.7); CLAUDE_CODE/GEMINI/etc = their own CLIs.
| Item | Verdict | Evidence |
|---|---|---|
| Native loop multi-step (model→tools→model, 40 steps/45 min, stop, retry, compaction, steer drain) | REAL | OutlawAgentLoop.loop L260-, tools shell/bash, read/write/edit_file, apply_patch, glob/grep, web_fetch/web_search (outlaw/tool/web/WebTools.kt), browser (outlaw/devtools/BrowserTool.kt), memory, todo, schedule_task (outlaw/run/Schedules.kt), spawn_agent, ask_user |
| Steps VISIBLE in an agent chat while it runs | UI-HIDES IT | ChatScreen LiveWork L~2634: on the agent side only ONE phrase + avatar (0.2.2 « comme grok bot »), no step list; after: folded « A travaillé 28 s ». => from the phone the real loop looks like a single prompt/answer. ROOT CAUSE of « pas digne d'un agent ». |
| 3-strike | PARTIAL | LoopGuards.Strikes counts only malformed/unknown tool calls → RunEnd FAILED. Same tool failing 3× in a row does NOT stop and ASK the user (Hermes turn_tool_validation L134 = partial stop). |
| Steer mid-run / queue / Stop | REAL (0.2.5 handoff says pre-existing; drain_steers port) | Steering.kt |
| Durable in background | REAL code (RunHostImpl journal/resume), untested on phone | |
| Persistent memory | REAL code (memory tool, Memory020/MemoryNotes) | |
| Scheduled jobs + proactive notification | REAL code (Schedules.kt, PersonalAgent.notify) — unverified on phone | |
| Buzz A threads, B 👍/❌ gates + workflows, C canvas, D private msg | REAL code (V025Buzz* tests) ; B webhooks only while app open = PARTIAL | |
| Buzz status reactions 👀 on pickup → ✅/❌/✋ | MISSING | nothing sets a reaction when a run starts/ends |
| Agent emoji reactions (A3) | MODEL-DEPENDENT | AgentReactions: only if the model writes an ```outlaw-react``` block at the END of its reply; nothing automatic |
| GIF / stickers from agents | MISSING | no gif/sticker path in outlaw/agents |
| Reaction avatar on tap in rooms | PARTIAL | ReactionBadge(reaction, reactedBy) shows a name, no per-agent avatar list |
| Hermes / OpenClaw as engines | REAL (upstream binaries) — only if Guest picks them as the agent's engine; « Par défaut » = whatever engine is set in Outlaw |
Plan consequence: item 1 = make the real loop VISIBLE (live step list, Claude Code style, collapsible) + 3-strike-then-ask + summary; item 2 = status reactions (new, real) + GIF; item 3 = webhooks/background, avatar on tap.

## ROOT STEER 19:36Z — Guest 11:34 AM: « enlève ce côté trop rustique, générique, fait par IA et pas pro ; tu montres certains mécanismes, chez les pros ils ne font pas ça ; tu fais trop générique ».
Rule for the whole of 0.2.7: hide the machinery, the way Claude / ChatGPT / Grok do.
- Agent steps: by default ONE quiet line that animates while working (like « Réflexion… » / a shimmer), collapsed. Detail only on tap. No step cards stacked in the thread, no tool names, no durations, no counters.
- Audit every agent / chat screen for exposed mechanisms and remove or hide them: mode chips (« Prudent »), engine or model names, status badges, debug-like labels, raw paths, token or cost info, technical toasts. Keep only what the pros show.
- Kill the "generic AI template" look: no default card grid, no centred hero text, no gratuitous icons or gradients, no uniform rounded boxes. Copy the spacing, type scale and density of the real references (Claude app, ChatGPT, Grok, Buzz) from their open code or screenshots.
- Put this on every sheet: ours next to the pro reference, same screen.
- 19:53Z (uncommitted, all in work/v027): S0 + item 1 UI + item 1 loop + item 2 reactions written; s1 red (compile, V027AgentLoopTest ASK_TITLE/FailStreak missing = red-first for item 1), s2 65 tests / 2 red (ProR3 « no capsule beside live line » = old 0.2.2 rule, updated; « A travaillé » still from ui/v021/turn/TurnWork.kt WorkedLine → agent side now « N étapes »). s3 running.
  * item 1 loop: LoopGuards.FailStreak (same tool fails 3× in a row → run ends DONE on a question to the person, Note « Je te demande »), wired in OutlawAgentLoop after the [Reflect] suffix (Buzz agent.rs step 10 + Hermes turn_tool_validation L134). Test V027AgentLoopTest (5-step scripted run + 3 strikes + reset).
  * item 1 UI: ChatScreen LiveWork agent branch → under the live line, V027_LIVE_STEPS_TAG WorkDisclosure(open) { WorkCards } = live step list (tap folds).
  * item 2: outlaw/agents/AgentStatusReactions.kt — PORT of Buzz @2bbaa06 crates/buzz-acp/src/pool.rs L5054 (👀 seen / 💬 working) + lib.rs L842; ✅/❌/✋ kept at the end per Guest (Buzz clears). Derived from thread (durable). Wired in ChatScreen reactions (agent chat); 0.2.0 F4 « vu » 👍 mark disabled (seenMarkId=null) — it was the 👍 over Guest's last bubble. Test V027StatusReactionsTest.
  * Shots V027Shots (fr light/dark, ar): s0_jules, item1_live_steps, item1_asks → MY/<run>-shots.
  * Guest's « no reply to 18:42 »: cannot reproduce here; code read says a FAILED/empty agent turn renders nothing on the agent side → now the bubble shows ❌ (item 2) so it is never silent. Root cause on phone unknown (needs his log).
- 20:05Z COMMITS: a60e7c3f7 (1a loop 3-strike→ask), 572735a61 (S0 + 1b live steps + 2a Buzz lifecycle reactions). Verified s4: 407 targeted tests, 1 red (SeenMark020, test updated in 572735a61; reconfirm s5).
  Sheets (looked at): /home/user/tab/files/inspi/v027/s0_avant_apres.jpg (Guest's capture vs ours light/dark/ar), /home/user/tab/files/inspi/v027/boucle_etapes.jpg (live steps light/dark/ar + 3-failure ask). Review: ✅ shows on answered msg, 👀/💬 on running; Arabic mirrored; one nit: « error: » prefix in the ask → fixed (uncommitted).
  Uncommitted now: 2b room reactors (GroupReactionPills reactors + tap list with faces, V027RoomReactorsTest), 2c GIF (coil-gif 3.3.0 in app/build.gradle.kts; AnimatedImageDecoder via service loader), ask → ✋ (ASK_PREFIX). s5 running.

## ROOT REVIEW 20:10Z (also sent as a steer)
- boucle_etapes.jpg is REJECTED: it shows step cards, monospace commands, durations and raw errors, against the 19:36Z order. Collapse to one quiet line; on tap, plain human sentences.
- The 3-failure message must use plain words: no tool name, no raw error.
- 👀 badge: in light mode it renders as « ·· », and on boucle it shows « … » plus a speech-bubble icon. Use a real colour emoji at 18–20 sp in a surface chip.
- s0: the « hello » placeholder text must become real sample text.
- s0 was sent to Guest at 12:10 PM with the summary line.
- 20:14Z COMMIT (2b+2c): room reactors tap list with faces; coil-gif (animated GIF); 3-failure question → ✋. Green s6 74/74 (V027* + SeenMark020 + V024ReactionPills + V025LoopGuards + ProR3 + Beta2 + ICU guard).
  Uncommitted: item 3a webhooks with the app closed (BuzzHooks.background/receive, OutlawApplication wiring → fireRoomHook on AppViewModels.mainInBackground), test V027HookBackgroundTest. Next: s7.
- 20:25Z COMMIT 522867937 (3a) webhooks run with the app closed (BuzzHooks.background → fireRoomHook on AppViewModels.mainInBackground). Green s7: 1385 tests (V027*, outlaw.agent.*, outlaw.agents.*, ui *Chat*, Finesse*, V024–V026, V0252 ICU guard), 0 red.
- Uncommitted: ReplyQuote.swipeToReply try/finally reset (defensive guard for Guest's « bubble pushed past the right edge »; cause NOT proven — Robolectric renders the bubbles inside the screen, V027Shots asserts it). s8 running.
- Audit updates: proactive end-of-run notification = REAL code (ui/BackgroundRuns.kt honours PersonalAgent.notify; OutlawEngineWiring runNotifier.ended). Agent sessions list = exists as the agent's tasks (AgentChats); item 4 (live voice, remote computer, per-engine session resume) NOT started.
- Design steer 3 sources used: Buzz block/buzz@2bbaa06 crates/buzz-acp/src/pool.rs L5054-5110, lib.rs L823-842, queue.rs L1339 (reactions); Hermes agent/turn_tool_validation.py L134 + Buzz crates/buzz-agent/src/agent.rs L372 step 10 (3 strikes / reflect, via LOOP_STUDY_025); Coil 3 coil-gif (GIF). Sheets show Guest's own capture next to ours; no Buzz screenshot side-by-side (limit).
- 20:28Z COMMIT (3b) swipeToReply reset guard. Green s8 158/158. Worktree clean. app/build kept (KEEP=1) for incremental successors; /tmp/rb-v027 removed by g.sh; /tmp/src/buzz deleted.
## STATE AT END OF THIS BUILDER: commits a60e7c3f7, 572735a61, bfaf84623, 522867937, (3b). No version bump (still vc58 0.2.6 name). No APK built.
NEXT (not started): item 4 — live voice with an agent; remote computer sessions; Buzz reference screenshots next to ours on the sheets; on-phone check of 👀→✅, live steps, GIF, webhook with app closed, and why Guest's 18:42 message got no reply (needs his phone's log).

## POLISH BUILDER #2 (20:30Z, task e8bc7055) — applies ROOT STEER 19:36Z + ROOT REVIEW 20:10Z
Plan, one commit each, red test first (MY = /home/user/tab/tasks/e8bc7055-8332-43dd-9409-536f450920c7/MY, g.sh → work/v027):
 P1 quiet work line (ui/v027/QuietWork.kt; LiveWork agent branch, WorkSummary + TurnWork.WorkedLine agent side) — test V027QuietWorkTest
 P2 3-failure question in plain words (LoopGuards.FailStreak.ask + PlainAsk; ASK_PREFIX « Je n’arrive pas à », LEGACY kept) — V027PlainAskTest
 P3 reaction badges = bundled Noto Emoji PNGs (res/drawable-nodpi/v027_emoji_*.png, Apache-2.0) in a surface chip + hairline — V027EmojiBadgeTest (pixels read)
 P4 machinery audit (Prudent chip, mode pill, engine toasts, …) — V027NoMachineryTest
 P5 sheets: boucle_etapes.jpg, s0_avant_apres.jpg re-rendered; new pro_vs_nous.jpg
- 20:46Z red r1: 10/10 red as expected (compile stubs only).
- 21:00Z COMMITS f4654654b (P2 plain ask) and P1 (quiet work line) — green g2: 113 tests, only red = V027EmojiBadge* (P3, captureToImage timed out under Robolectric → switching to a Roborazzi node capture read back with ImageIO).
  Uncommitted (P3/P4): ui/v027/EmojiGlyph.kt + res/drawable-nodpi/v027_emoji_*.png (Noto Emoji 2D/png/72, Apache-2.0), ReactionBadge surface chip+hairline; P4 audit edits (AutoModeChip shield icon-only, no level chip / mode pill on agent side, announceAgentEngine silent, loop notes without tool name) + V027NoMachineryTest.
- 21:07Z COMMIT 22cd5a5d6 (P3 colour emoji badges) — green g3 101/101 (V027* incl. EmojiBadge light/dark/ar pixel check, ProR3, Beta2, SeenMark020, ICU, AgentReaction020, V021AutoChip, V024 pills, V025 guards, AgentEngine*, MyAgents*).
- 21:08Z P4 red r4: V027NoMachineryTest 4/4 red on HEAD (files restored from MY/p4save after).
### P4 AUDIT — machinery removed or hidden (agent chat, room, main chat)
 1. « Prudent » approval chip above the composer: gone from an agent's chat and a room (the level lives in the agent's settings); in the main chat the shield stays, icon only (no « Prudent » word; TalkBack still names the level; Auto/Libre warning chip unchanged).
 2. Engine mode pill (« Revue », « Plan ») in the composer: hidden in an agent's chat and a room.
 3. Engine toasts when an agent's chat opens / a task starts (« Claude Code n’est pas installé : cette tâche part sur … », « Moteur … choisi »): removed (announceAgentEngine is silent).
 4. Live terminal card (monospace command + output) under an agent's work line: removed on the agent side; the live browser view only after a tap.
 5. Step cards, commands, « x,x s » durations, « N étapes » counters, « A travaillé 28 s », tool names: replaced by the quiet line + plain sentences (P1).
 6. 3-failure question: no tool name, no raw error (P2).
 7. Loop notes that named the tool (« bash : même échec répété », « bash répété 3 fois »): now « Je change d’approche ».
 8. Native loop tool ids (read_file, edit_file, web_fetch) made the quiet line say « Réfléchit… » for everything: now « Lit un fichier… », « Modifie un fichier… », « Recherche… ».
 Kept on purpose (pros show them too): the main chat's model picker, the web-search sources line (« A cherché · N sources »), the opt-in « détails du chat » setting (model + tokens under answers, off by default), the agent's model choice in its settings.
- 21:14Z COMMITS f1d5af883 (P4 audit), 7b01b7ec3 (P1b native tool phrases + dedup sentences). Green g4 175/175. Worktree clean. Next: P5 sheets from MY/g4-shots.
- 21:20Z P5 SHEETS (looked at, from MY/g4-shots): /home/user/tab/files/inspi/v027/boucle_etapes.jpg (4 states × light/dark/Arabic: folded line, opened sentences, « Ce que j’ai fait » opened, plain 3-failure question), /home/user/tab/files/inspi/v027/s0_avant_apres.jpg (Guest's capture vs ours light/dark/ar with real text + colour badges strip), /home/user/tab/files/inspi/v027/pro_vs_nous.jpg (Claude official Dispatch video frame youtube fVIV-L49eBs = inspi/claude-vid-05; Buzz github.com/block/buzz docs/assets/screenshots/channel-thread.png; ours).
## STATE AT END OF POLISH BUILDER #2: commits f4654654b (P2), d333d9055 (P1), 22cd5a5d6 (P3), f1d5af883 (P4), 7b01b7ec3 (P1b) on v027. Still vc58, no APK. Worktree clean; app/build kept (KEEP=1).
LIMITS: nothing tried on a phone; the 3-failure question is French only (an Arabic or English phone gets French); shimmer animation not visible on still sheets; P1b fixes were written with their tests (not red first).
