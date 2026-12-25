#!/usr/bin/env bash
# Outlaw 1.0 (ci.outlaw.harness) — signed release APK.
# The app identity (applicationId, versionCode, versionName, update channel
# https://outlaw.sites.tab.bot/app/update.json) lives in brand.properties and
# app/build.gradle.kts: this script passes NO -PappVersionCode / -PappVersionName /
# -PhciUpdateManifestUrl override. It signs only with the 1.0 release key named by
# OUTLAW_KEYSTORE_PROPERTIES (storeFile, storePassword, keyAlias, keyPassword); the
# 0.4.x key (HCI_KEYSTORE_PROPERTIES) is never read by the build.
#
# Usage: OUTLAW_KEYSTORE_PROPERTIES=/path/outlaw-harness-keystore.properties \
#          scripts/build-outlaw-release.sh [extra gradle args...]
# Env:   OUTLAW_FLAVOR=online|offline (default online: runtime downloaded at first run)
#        OUTLAW_RELEASE_OUT=<dir>      (default dist/release)
#        OUTLAW_GRADLE_XMX=<heap>      (default 1536m)
# Prints the APK path and its sha256. Never prints a password.
set -euo pipefail

project_dir="$(cd "$(dirname "$0")/.." && pwd)"
cd "$project_dir"

props="${OUTLAW_KEYSTORE_PROPERTIES:-}"
if [[ -z "$props" || ! -f "$props" ]]; then
  echo "OUTLAW_KEYSTORE_PROPERTIES must name the 1.0 release keystore.properties (got: '${props}')." >&2
  echo "Refusing to build: an unsigned or debug-signed APK is never a release." >&2
  exit 2
fi
for key in storeFile storePassword keyAlias keyPassword; do
  if ! grep -Eq "^[[:space:]]*${key}[[:space:]]*[=:][[:space:]]*[^[:space:]]" "$props"; then
    echo "$props has no non-empty '${key}' entry." >&2
    exit 2
  fi
done
store_file="$(grep -E '^[[:space:]]*storeFile[[:space:]]*[=:]' "$props" | head -1 | sed -E 's/^[^=:]*[=:][[:space:]]*//; s/[[:space:]]*$//')"
case "$store_file" in /*) ;; *) store_file="$project_dir/app/$store_file" ;; esac
if [[ ! -f "$store_file" ]]; then
  echo "Keystore file named by storeFile does not exist: $store_file" >&2
  exit 2
fi
if git -C "$project_dir" ls-files --error-unmatch "$store_file" "$props" >/dev/null 2>&1; then
  echo "The release key or its properties file is tracked by git; refusing." >&2
  exit 2
fi
export OUTLAW_KEYSTORE_PROPERTIES="$props"
unset HCI_KEYSTORE_PROPERTIES MH_UPLOAD_STORE_FILE MH_UPLOAD_STORE_PASSWORD MH_UPLOAD_KEY_ALIAS MH_UPLOAD_KEY_PASSWORD || true

# Native PRoot loader + shmem are git submodules (third_party/proot carries Outlaw's own
# patches, branch outlaw-patches): a fresh worktree must have them checked out.
for sub in third_party/proot third_party/libandroid-shmem; do
  if [[ ! -e "$project_dir/$sub/.git" ]]; then
    echo "Submodule $sub is not checked out: run 'git submodule update --init' (proot's pinned commit" >&2
    echo "is Outlaw's patched one; clone it from an existing checkout if upstream lacks it)." >&2
    exit 2
  fi
done

flavor="${OUTLAW_FLAVOR:-online}"
case "$flavor" in online|offline) ;; *) echo "OUTLAW_FLAVOR must be online or offline." >&2; exit 2 ;; esac
Flavor="$(tr '[:lower:]' '[:upper:]' <<<"${flavor:0:1}")${flavor:1}"
version_name="$(sed -nE 's/^[[:space:]]*versionName = "([^"]+)".*/\1/p' app/build.gradle.kts | head -1)"
app_id="$(sed -nE 's/^applicationId=(.*)$/\1/p' brand.properties | head -1)"
out_dir="${OUTLAW_RELEASE_OUT:-$project_dir/dist/release}"

./gradlew --no-daemon --console=plain --max-workers=1 \
  -Dorg.gradle.jvmargs="-Xmx${OUTLAW_GRADLE_XMX:-1536m} -XX:+UseParallelGC" \
  -Pkotlin.compiler.execution.strategy=in-process \
  "assemble${Flavor}Release" "$@"

apk="app/build/outputs/apk/${flavor}/release/app-${flavor}-release.apk"
if [[ ! -f "$apk" ]]; then
  echo "Expected APK not found: $apk (an unsigned build is named *-unsigned.apk)." >&2
  exit 3
fi
mkdir -p "$out_dir"
suffix=""; [[ "$flavor" == offline ]] && suffix="-offline"
dest="$out_dir/${app_id}-${version_name}${suffix}.apk"
cp "$apk" "$dest"
mapping="app/build/outputs/mapping/${flavor}Release/mapping.txt"
[[ -f "$mapping" ]] && gzip -9c "$mapping" > "${dest%.apk}-mapping.txt.gz"
( cd "$out_dir" && sha256sum "$(basename "$dest")" > "$(basename "$dest").sha256" )
echo "APK: $dest"
echo "SHA256: $(cut -d' ' -f1 "$dest.sha256")"
echo "SIZE_BYTES: $(stat -c %s "$dest")"
