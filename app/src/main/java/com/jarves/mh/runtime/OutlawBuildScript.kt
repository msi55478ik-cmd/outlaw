package com.jarves.mh.runtime

import java.io.File

/**
 * AGYCUT2 (1.4.2, Guest's zero-config Gradle): `/usr/local/bin/outlaw-build` in the guest, one command for the debug
 * APK with Outlaw's flags. When `app/build/outputs/apk/debug/` already holds an APK it builds `--offline` under a
 * 5-minute timeout and, only on a missing cached dependency, retries once online; otherwise it builds online under 15
 * minutes. Written (only when its bytes differ) next to the managed gradle.properties before every guest process.
 */
internal object OutlawBuildScript {
    /** Guest audit v3: the script's name; [ALIAS_PATH] (`outlaw-build`) runs the same script. */
    const val GUEST_PATH = "/usr/local/bin/outlaw-apk-build"
    const val ALIAS_PATH = "/usr/local/bin/outlaw-build"

    /** `outlaw-build` = `outlaw-apk-build` (a tiny wrapper: a symlink is not reliable on every PRoot rootfs). */
    val ALIAS: String = "#!/bin/sh\n# outlaw-build: alias of outlaw-apk-build. Installed and overwritten by the Outlaw app.\nexec $GUEST_PATH \"${'$'}@\"\n"

    val SCRIPT: String = """
#!/bin/bash
# outlaw-apk-build (alias: outlaw-build): Outlaw's zero-config Android debug build. Installed and overwritten by the Outlaw app.
# Usage: outlaw-apk-build [assembleDebug] [gradle flags...]   (run inside the project, or below it)
set -u
dir="${'$'}PWD"
while [ "${'$'}dir" != "/" ] && [ ! -f "${'$'}dir/settings.gradle" ] && [ ! -f "${'$'}dir/settings.gradle.kts" ]; do dir="${'$'}(dirname "${'$'}dir")"; done
[ "${'$'}dir" = "/" ] && { echo "outlaw-build: no settings.gradle here or above (run it inside the Android project)" >&2; exit 2; }
cd "${'$'}dir" || exit 2
if [ -f ./gradlew ]; then launcher="bash ./gradlew"; else launcher="gradle"; fi
tasks=()
flags=()
for a in "${'$'}@"; do case "${'$'}a" in -*) flags+=("${'$'}a");; *) tasks+=("${'$'}a");; esac; done
[ ${'$'}{#tasks[@]} -eq 0 ] && tasks=(assembleDebug)
common=(-Dorg.gradle.jvmargs= --no-daemon --max-workers=2 --init-script /root/.gradle/init.d/outlaw-android.gradle -Pandroid.aapt2FromMavenOverride=/root/android-sdk/build-tools/35.0.0/aapt2 --console=plain)
log="${'$'}(mktemp /tmp/outlaw-build.XXXXXX)"
trap 'rm -f "${'$'}log"' EXIT
run() { # $1 = timeout, rest = extra flags
  local t="${'$'}1"; shift
  echo "outlaw-build: ${'$'}launcher ${'$'}* ${'$'}{tasks[*]} (timeout ${'$'}t)"
  timeout -k 10 "${'$'}t" ${'$'}launcher "${'$'}{common[@]}" "${'$'}@" "${'$'}{flags[@]}" "${'$'}{tasks[@]}" 2>&1 | tee "${'$'}log"
  return "${'$'}{PIPESTATUS[0]}"
}
if ls app/build/outputs/apk/debug/*.apk >/dev/null 2>&1; then
  run "${'$'}{OUTLAW_BUILD_OFFLINE_TIMEOUT:-5m}" --offline; rc=${'$'}?
  if [ ${'$'}rc -ne 0 ] && [ ${'$'}rc -ne 124 ] && [ ${'$'}rc -ne 137 ] && grep -qiE "No cached version|available for offline|offline mode|Could not resolve|Could not download" "${'$'}log"; then
    echo "outlaw-build: a dependency is missing from the cache, retrying once online"
    run "${'$'}{OUTLAW_BUILD_ONLINE_TIMEOUT:-15m}"; rc=${'$'}?
  fi
else
  run "${'$'}{OUTLAW_BUILD_ONLINE_TIMEOUT:-15m}"; rc=${'$'}?
fi
[ ${'$'}rc -eq 124 ] && echo "outlaw-build: timed out" >&2
ls app/build/outputs/apk/debug/*.apk 2>/dev/null | head -n 1 | sed 's/^/outlaw-build: APK /'
exit ${'$'}rc
""".trimStart()

    /** Writes [SCRIPT] and [ALIAS] under [rootfs] (the guest's `/` on the host) when missing or different. False on any I/O error. */
    fun ensure(rootfs: File): Boolean = write(rootfs, GUEST_PATH, SCRIPT) && write(rootfs, ALIAS_PATH, ALIAS)

    private fun write(rootfs: File, guestPath: String, text: String): Boolean = runCatching {
        val target = File(rootfs, guestPath.removePrefix("/"))
        if (!(target.isFile && target.readText() == text)) {
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, ".${target.name}.tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(target)) { target.writeText(text); tmp.delete() }
        }
        target.setExecutable(true, false) && target.setReadable(true, false)
    }.getOrDefault(false)
}
