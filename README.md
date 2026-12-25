# Outlaw

> **I never had a computer.** I'm Sam, a high-school student in Côte d'Ivoire. My only machine is a budget Android phone — so I built a coding agent that lives inside the phone. No laptop, no server: just a phone, turned into a machine that can code.
>
> Built on the open-source Mobile Harness foundation — credit where it's due — then rebuilt into my own agent, my own approvals, my own machine.
>
> **Download:** [Outlaw 0.2.7 release](https://github.com/msi55478ik-cmd/outlaw/releases/tag/v0.2.7) · MIT license · Android 9+, ARM64
>
> If you believe a phone should be enough to start building, a ⭐ helps more people find it.

<img src="assets/readme/terminal.png" width="280" alt="Outlaw Linux terminal (Ubuntu 24.04, PRoot) running on an Android phone">

Outlaw is an autonomous coding agent harness for Android phones. It runs its own native agent (your own API keys,
Gemini first, plus the other labs' model-native profiles), a real Linux environment (PRoot) for builds and commands,
and optional external CLI engines (Claude Code, DeepSeek Harness, Antigravity, Cursor, Copilot). In « Demander » mode every
tool call that can write or execute waits for your approval on screen — except DeepSeek Harness, which has no approval
channel: it acts without asking, so Outlaw runs it only in projects you set to « Auto » (« Auto uniquement ») and refuses it elsewhere.

- Application id: `ci.outlaw.harness` (1.0 is a new app; it installs beside Outlaw 0.4.x and does not update it).
- Updates: `https://outlaw.sites.tab.bot/app/update.json` (signed APKs, sha256-verified before install).
- Privacy: https://outlaw.sites.tab.bot/confidentialite.html
- Requirements: Android 9+, ARM64.

## Build

```
./gradlew assembleOnlineDebug
```

Release builds are signed with Outlaw's own release key, read from a local properties file
(`storeFile`, `storePassword`, `keyAlias`, `keyPassword`) named by the `OUTLAW_KEYSTORE_PROPERTIES` environment
variable. The key never lives in this repository.

## Licences

Outlaw is MIT-licensed (see `LICENSE`). It started from Mobile Harness (MIT, © Mobile Harness Contributors), whose
notice is kept in `LICENSE`. The bundled PRoot (GPL-2.0) and talloc (LGPL-3.0) keep their own notices; their source,
including Outlaw's PRoot patch, is published with each release. Third-party code reused from open-source harnesses is
listed in `THIRD_PARTY_NOTICES` and on the in-app licences screen.
