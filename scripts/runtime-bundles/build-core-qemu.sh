#!/usr/bin/env bash
# Build Outlaw's own Core rootfs bundle (Ubuntu 24.04.5 LTS arm64 + Git + Node.js) on an x86_64 Linux box,
# no phone needed: the app's own Termux proot (third_party/proot) built for the host + qemu-aarch64-static.
# Output: <out>/outlaw-core-arm64-<version>.tar.zst (+ .sha256), same layout as the upstream core bundle
# (a "./"-rooted tar of the whole rootfs, root-owned, deterministic order), which RuntimeInstaller unpacks.
# Usage: scripts/runtime-bundles/build-core-qemu.sh <workdir> <outdir>
set -euo pipefail
VERSION="${VERSION:-2026.10.1}"
WORK="${1:?workdir}"; OUT="${2:?outdir}"
HERE="$(cd "$(dirname "$0")" && pwd)"; REPO="$(cd "$HERE/../.." && pwd)"
BASE_FILE="ubuntu-base-24.04.5-base-arm64.tar.gz"
BASE_URL="https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/$BASE_FILE"
BASE_SHA256="a91d5a93010193712d346d761372b7c9db6dfcf093893161c64ca107f05914f2"
NODE_VERSION="v24.19.0"; NODE_FILE="node-$NODE_VERSION-linux-arm64.tar.gz"
QEMU="$(command -v qemu-aarch64-static)"
mkdir -p "$WORK" "$OUT"; ROOT="$WORK/rootfs"; rm -rf "$ROOT"; mkdir -p "$ROOT"

# 1. the app's own proot, for the host (faccessat2/statx/clone3 handled like on the phone)
if [[ ! -x "$WORK/proot" ]]; then
  rm -rf "$WORK/proot-src"; cp -r "$REPO/third_party/proot/src" "$WORK/proot-src"
  make -C "$WORK/proot-src" -j4 proot >/dev/null; cp "$WORK/proot-src/proot" "$WORK/proot"; rm -rf "$WORK/proot-src"
fi

# 2. Ubuntu Base, pinned
curl -fsSL --retry 3 -o "$WORK/$BASE_FILE" "$BASE_URL"
echo "$BASE_SHA256  $WORK/$BASE_FILE" | sha256sum -c -
tar -xzf "$WORK/$BASE_FILE" -C "$ROOT" --no-same-owner --exclude='./dev/*'
rm -f "$WORK/$BASE_FILE"
rm -f "$ROOT/etc/resolv.conf"; printf 'nameserver 1.1.1.1\nnameserver 8.8.8.8\n' > "$ROOT/etc/resolv.conf"
# AGY2: the base tarball's /etc/hosts is empty (outlaw-core-arm64-2026.10.1 shipped it 0 bytes): agy asks DNS for "localhost" and dies
rm -f "$ROOT/etc/hosts"; printf '127.0.0.1\tlocalhost\n::1\tlocalhost ip6-localhost ip6-loopback\n' > "$ROOT/etc/hosts"

# 3. keep the bundle and later apt runs small (slow, paid 4G): no translations, no docs/man, locales C + fr only
mkdir -p "$ROOT/etc/apt/apt.conf.d" "$ROOT/etc/dpkg/dpkg.cfg.d"
cat > "$ROOT/etc/apt/apt.conf.d/99outlaw" <<'EOF'
Acquire::Languages "none";
Acquire::GzipIndexes "true";
Acquire::CompressionTypes::Order:: "gz";
APT::Install-Suggests "false";
EOF
cat > "$ROOT/etc/dpkg/dpkg.cfg.d/99outlaw-nodoc" <<'EOF'
path-exclude=/usr/share/doc/*
path-include=/usr/share/doc/*/copyright
path-exclude=/usr/share/man/*
path-exclude=/usr/share/info/*
path-exclude=/usr/share/lintian/*
path-exclude=/usr/share/locale/*
path-include=/usr/share/locale/fr/*
path-include=/usr/share/locale/locale.alias
EOF

guest() {
  PROOT_NO_SECCOMP=1 PROOT_TMP_DIR="$WORK" "$WORK/proot" -0 -q "$QEMU" -r "$ROOT" -b /dev -b /proc -b /sys -w /root \
    /usr/bin/env -i HOME=/root USER=root LANG=C.UTF-8 TERM=dumb DEBIAN_FRONTEND=noninteractive \
    GLIBC_TUNABLES=glibc.pthread.rseq=0 PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin \
    /bin/bash -lc "$1"
}
guest "apt-get update && apt-get -y upgrade && apt-get install -y git ca-certificates curl wget unzip zip xz-utils zstd"

# 4. Node.js, same version as the 20.04 bundle (global npm packages carry over)
curl -fsSL --retry 3 -o "$WORK/$NODE_FILE" "https://nodejs.org/dist/$NODE_VERSION/$NODE_FILE"
curl -fsSL "https://nodejs.org/dist/$NODE_VERSION/SHASUMS256.txt" | grep "  $NODE_FILE\$" | (cd "$WORK" && sha256sum -c -)
mkdir -p "$ROOT/usr/local/lib/nodejs"; tar -xzf "$WORK/$NODE_FILE" -C "$ROOT/usr/local/lib/nodejs" --no-same-owner; rm -f "$WORK/$NODE_FILE"
rm -rf "$ROOT/usr/local/lib/nodejs/node-$NODE_VERSION-linux-arm64/share/doc" "$ROOT/usr/local/lib/nodejs/node-$NODE_VERSION-linux-arm64/share/man"
ln -sfn "/usr/local/lib/nodejs/node-$NODE_VERSION-linux-arm64" "$ROOT/usr/local/lib/nodejs/current"
for b in node npm npx corepack; do ln -sfn "/usr/local/lib/nodejs/current/bin/$b" "$ROOT/usr/local/bin/$b"; done
guest "node --version && npm --version && git --version"

# 5. markers + cleanup
mkdir -p "$ROOT/workspace" "$ROOT/opt/pocketdev" "$ROOT/root/.gradle/init.d"
printf 'ubuntu-24.04.5-arm64\n' > "$ROOT/.pocket-rootfs-version"
printf 'core-bundle-%s\n' "$VERSION" > "$ROOT/.pocket-core-tools-version"
printf 'core-bundle-%s\n' "$VERSION" > "$ROOT/.pocket-runtime-ready"
printf 'ubuntu-maintenance-v2\n' > "$ROOT/.pocket-system-upgrade-version"
printf '{"WEB":true,"PYTHON":false,"CPP":false,"PHP":false,"ANDROID":false}\n' > "$ROOT/.pocket-dev-stacks.json"
guest "apt-get clean; rm -rf /var/lib/apt/lists/* /var/cache/apt/* /tmp/* /var/tmp/* /root/.cache /root/.npm; find /var/log -type f -delete; rm -f /etc/machine-id /var/lib/dbus/machine-id /root/.bash_history"
find "$ROOT/usr/share/doc" -type f ! -name copyright -delete 2>/dev/null || true
find "$ROOT/usr/share/man" "$ROOT/usr/share/info" -mindepth 1 -delete 2>/dev/null || true
find "$ROOT/usr/share/locale" -mindepth 1 -maxdepth 1 ! -name 'fr' ! -name 'locale.alias' -exec rm -rf {} + 2>/dev/null || true
rm -rf "$ROOT/.proot-"* "$ROOT/proc"/* 2>/dev/null || true
mkdir -p "$ROOT/dev" "$ROOT/proc" "$ROOT/sys" "$ROOT/tmp"; chmod 1777 "$ROOT/tmp"
du -sh "$ROOT"

# 6. deterministic tar ("./"-rooted like upstream) + zstd -19 (default window, safe for zstd-jni)
TAR="$OUT/outlaw-core-arm64-$VERSION.tar"
(cd "$ROOT" && tar --sort=name --mtime=2026-10-01T00:00:00Z --owner=0 --group=0 --numeric-owner -cf "$TAR" .)
du -b "$TAR" | cut -f1 > "$OUT/uncompressed_bytes"
zstd -19 -T0 -q --rm "$TAR" -o "$TAR.zst"
(cd "$OUT" && sha256sum "$(basename "$TAR.zst")" > "$(basename "$TAR.zst").sha256")
ls -l "$TAR.zst"; cat "$TAR.zst.sha256"
