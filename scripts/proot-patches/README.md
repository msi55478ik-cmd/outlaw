# Outlaw patches on top of termux/proot

third_party/proot points at a LOCAL commit on branch `outlaw-patches` (upstream 61681c6 + the patches here, in order).
From a fresh clone the submodule commit does not exist upstream: check out 61681c6 and `git am` these files.

Since beta 4.6 Salons is no longer in the app, and no Outlaw launch passes `--loopback-bind`, `--loopback-only` or
`--sysvipc`: patches 0002–0005 stay in the shipped PRoot as inert opt-in options (their host checks still run:
S1LoopbackBindTest, S3aLoopbackOnlyTest, S46RealProotLoopbackTest). The notes below are their history.

- 0001: clone3(2) answers ENOSYS unless PROOT_ALLOW_CLONE3 is set. Ubuntu 24.04's glibc 2.39 then falls back
  to clone(2) for threads/posix_spawn; Android's app seccomp policy may otherwise kill the process (SIGSYS).
- 0002: `--loopback-bind` (S1, Salons): a bind(2) to 0.0.0.0 or :: becomes 127.0.0.1 or ::1 before the kernel sees it.
  The Salons relay hard-codes the wildcard for its health and metrics listeners; with this option nothing it runs is
  reachable from the network the phone is on. Opt-in: only the Salons processes pass it (ProotLaunchOptions); the
  engines' launch is unchanged. Proven on an x86 host build under arm64 emulation (ss showed 127.0.0.1 for all three
  listeners), not yet on a phone.
- 0003: `--loopback-bind` also rewrites the IPv4-mapped wildcard (::ffff:0.0.0.0 → ::ffff:127.0.0.1), and fails closed:
  if its extension cannot start, PRoot refuses to launch the guest (before, it warned and ran without the rewrite).
  The rewrite is a header (loopback_bind_rewrite.h) compiled and run on the host by S1LoopbackBindTest. Only bind(2)
  is covered: a socket that calls listen(2) without bind autobinds to the wildcard (none of the Salons processes does).
- 0004: `--loopback-only` (S3a, Salons network lock): connect(2), sendto(2), sendmsg(2) and sendmmsg(2) may only reach
  this device (127.0.0.0/8, ::1, ::ffff:127.0.0.0/8, Unix, netlink, AF_UNSPEC); anything else fails with ENETUNREACH
  (EACCES for another family), an unreadable address is refused, io_uring answers ENOSYS. Fails closed like 0003. Every
  Salons process passes it (SalonsLaunch). Why: the relay's routines have a call_webhook action that would reach the
  internet outside Outlaw's approvals. Proven on an x86 host build under arm64 emulation: the same routine calling
  https://1.1.1.1/ completed with the option off and failed with it on; bash /dev/tcp reached 127.0.0.1 only. Not yet
  on a phone. The check is a header (loopback_only_check.h) compiled and run on the host by S3aLoopbackOnlyTest.
- 0005: `--loopback-only` hardening (4.6 code review): a send (sendto/sendmsg/sendmmsg) to an AF_UNSPEC destination is
  refused (only connect(AF_UNSPEC), a disconnect, goes); AF_UNIX paths under /dev/socket/ (Android's netd, DNS proxy)
  are refused; the extension sets PROOT_NO_SECCOMP=1 itself so io_uring always reaches the check. Known limit: the
  address is read from the tracee before the kernel reads it again (TOCTOU under ptrace) — the lock stops a guest's
  configured or accidental reach, not a hostile multi-threaded guest.
