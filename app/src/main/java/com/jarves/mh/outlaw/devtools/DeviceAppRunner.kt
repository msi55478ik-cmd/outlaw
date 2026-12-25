package com.jarves.mh.outlaw.devtools

import android.content.Context
import android.graphics.BitmapFactory
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.CallAccess
import com.jarves.mh.outlaw.tool.OutputClip
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.outlaw.tool.fs.Args
import com.jarves.mh.outlaw.tool.fs.Workspace
import com.jarves.mh.outlaw.tool.fs.badArgs
import com.jarves.mh.outlaw.tool.fs.boolProp
import com.jarves.mh.outlaw.tool.fs.enumProp
import com.jarves.mh.outlaw.tool.fs.intProp
import com.jarves.mh.outlaw.tool.fs.objectSchema
import com.jarves.mh.outlaw.tool.fs.stringProp
import com.jarves.mh.outlaw.tool.fs.toolError
import com.jarves.mh.runtime.AndroidAppInstaller
import com.jarves.mh.tools.ApprovalKind
import com.jarves.mh.tools.impl.LinuxExec
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** What the phone lets Outlaw do with an APK it built (no ADB needed): the package manager's install and launch. */
interface AppPlatform {
    fun packageName(apk: File): String?
    fun isInstalled(packageName: String): Boolean
    fun installedMatches(apk: File): Boolean
    /** Starts the install (Android shows its own confirmation for a new app) and waits for the result; null on timeout. */
    suspend fun install(apk: File, launchAfter: Boolean, timeoutMs: Long): InstallResult?
    fun launch(packageName: String): Boolean

    data class InstallResult(val success: Boolean, val launched: Boolean, val message: String?)
}

/** [AppPlatform] over the app's existing [AndroidAppInstaller] (PackageInstaller session + result receiver). */
class AndroidAppPlatform(private val context: Context) : AppPlatform {
    override fun packageName(apk: File) = AndroidAppInstaller.packageName(context, apk)
    override fun isInstalled(packageName: String) = AndroidAppInstaller.isInstalled(context, packageName)
    override fun installedMatches(apk: File) = AndroidAppInstaller.installedMatches(context, apk)
    override fun launch(packageName: String) = AndroidAppInstaller.launch(context, packageName)

    override suspend fun install(apk: File, launchAfter: Boolean, timeoutMs: Long): AppPlatform.InstallResult? = coroutineScope {
        val op = UUID.randomUUID().toString()
        // Subscribe before starting: the result event is not replayed.
        val result = async(start = CoroutineStart.UNDISPATCHED) { withTimeoutOrNull(timeoutMs) { AndroidAppInstaller.events.first { it.operationId == op } } }
        withContext(Dispatchers.IO) { AndroidAppInstaller.install(context, apk, launchAfter, op) }
        result.await()?.let { AppPlatform.InstallResult(it.success, it.launched, it.message) }
    }
}

/**
 * Optional wider hands (HARNESS_ALL 59, « where Android allows »): when `adb` is installed in Linux and the phone is paired
 * to itself over Android's wireless debugging (`adb pair`/`adb connect localhost:…`, done once by the person), Outlaw can
 * take a real screenshot of the app being tested and read ITS logcat. Without that pairing, Android gives no app the
 * screen or another app's log, and [DeviceAppRunner] says so plainly.
 */
class AdbBridge(private val exec: LinuxExec, private val timeoutMs: Long = 20_000) {
    /** The serial of a connected device in state "device", or null. */
    suspend fun device(): String? {
        if (!exec.available()) return null
        val r = exec.run(listOf("sh", "-c", "command -v adb >/dev/null 2>&1 && adb devices"), exec.toolsDir(), timeoutMs = timeoutMs)
        if (!r.ok) return null
        return parseDevices(r.output).firstOrNull()
    }

    suspend fun screencap(serial: String, out: File): Boolean {
        val home = exec.guestHome() ?: return false
        val name = ".outlaw-screencap-${System.nanoTime()}.png"
        val r = exec.run(listOf("sh", "-c", "adb -s '$serial' exec-out screencap -p > \"\$HOME/$name\""), exec.toolsDir(), timeoutMs = timeoutMs)
        val png = File(home, name)
        try {
            if (!r.ok || !png.isFile || png.length() == 0L) return false
            val bmp = BitmapFactory.decodeFile(png.absolutePath) ?: return false
            try {
                val bytes = ImageBudget.jpeg(bmp) ?: return false
                out.parentFile?.mkdirs()
                out.writeBytes(bytes)
                return true
            } finally {
                bmp.recycle()
            }
        } finally {
            png.delete()
        }
    }

    suspend fun logcat(serial: String, packageName: String, lines: Int): String? {
        require(PACKAGE.matches(packageName)) { "bad package name" }
        val script = "pid=\$(adb -s '$serial' shell pidof $packageName | tr -d '\\r'); " +
            "if [ -n \"\$pid\" ]; then adb -s '$serial' logcat -d -t $lines --pid=\$pid -v threadtime; " +
            "else echo '(app not running; last crash buffer:)'; adb -s '$serial' logcat -d -b crash -t $lines -v threadtime | grep -F '$packageName' ; fi"
        val r = exec.run(listOf("sh", "-c", script), exec.toolsDir(), timeoutMs = timeoutMs)
        return if (r.exitCode == 127) null else r.output
    }

    companion object {
        val PACKAGE = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")

        fun parseDevices(output: String): List<String> = output.lines()
            .map { it.trim() }
            .filter { !it.startsWith("List of devices") && !it.startsWith("*") }
            .mapNotNull { Regex("^(\\S+)\\s+device$").find(it)?.groupValues?.get(1) }
    }
}

/**
 * Runs the Android app being built on this same phone (HARNESS_ALL 59): find the APK the build produced, install it
 * (Android's own installer), launch it, and — when [adb] is paired — screenshot it and read its logcat.
 */
class DeviceAppRunner(private val platform: AppPlatform, private val adb: AdbBridge? = null) {
    data class Apk(val path: String, val file: File, val packageName: String?, val sizeBytes: Long, val modified: Long)

    /** Package names of APKs found in a project's build outputs (this process): the only logs the agent reads freely. */
    private val built = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    fun isProjectPackage(packageName: String): Boolean = packageName in built

    /** APKs under `build/outputs/apk/` (the newest first), project-relative. */
    fun findApks(root: File, limit: Int = 10): List<Apk> {
        val out = ArrayList<File>()
        fun walk(dir: File, depth: Int) {
            if (depth > 10 || out.size > 200) return
            val kids = dir.listFiles() ?: return
            for (k in kids) {
                if (java.nio.file.Files.isSymbolicLink(k.toPath())) continue
                if (k.isDirectory) {
                    if (k.name in setOf(".git", "node_modules", ".gradle", "intermediates", "tmp")) continue
                    walk(k, depth + 1)
                } else if (k.name.endsWith(".apk") && k.path.replace('\\', '/').contains("/build/outputs/apk/")) {
                    out += k
                }
            }
        }
        walk(root, 0)
        return out.sortedByDescending { it.lastModified() }.take(limit).map { f ->
            Apk(f.relativeTo(root).invariantSeparatorsPath, f, runCatching { platform.packageName(f) }.getOrNull(), f.length(), f.lastModified())
        }.onEach { apk -> apk.packageName?.let { built += it } }
    }

    fun platform(): AppPlatform = platform

    suspend fun adbDevice(): String? = adb?.device()

    fun adbBridge(): AdbBridge? = adb
}

/**
 * device_app: the APK the project built, on this phone. list (READ), status (READ), logcat (READ for the package of an
 * APK the project built — the default — EXEC for any other app's log, which may hold someone else's data; needs the adb
 * pairing), install (EXEC: asks in « Demander »; Android also asks for a new app), launch (EXEC), screenshot (EXEC: the
 * screen can show anything, so it asks; needs the adb pairing).
 */
class DeviceAppTool(private val runner: DeviceAppRunner, private val shotsDir: File, private val installTimeoutMs: Long = 180_000) : Tool, CallAccess {
    override val spec = ToolSpec(
        NAME,
        "Test the Android app this project builds, on this phone: list (built APKs), install (path, launch), launch " +
            "(package), status, screenshot (you get the image), logcat (package, lines). Build first (e.g. ./gradlew assembleDebug).",
        objectSchema(
            listOf(
                "action" to enumProp("What to do", ACTIONS),
                "path" to stringProp("install: project-relative APK path (default: the newest built APK)"),
                "package" to stringProp("launch / logcat / status: the app's package name (default: the newest APK's)"),
                "launch" to boolProp("install: open the app once installed (default true)"),
                "lines" to intProp("logcat: how many last lines (default 300)"),
            ),
            listOf("action"),
        ),
        ToolAccess.EXEC,
    )

    override fun accessFor(call: ToolCall): ToolAccess {
        val a = Args.parse(call.argumentsJson)
        return when (a?.str("action")) {
            "list", "status" -> ToolAccess.READ
            "logcat" -> a.str("package")?.trim()?.let { if (runner.isProjectPackage(it)) ToolAccess.READ else ToolAccess.EXEC } ?: ToolAccess.READ
            else -> ToolAccess.EXEC
        }
    }

    override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview {
        val a = Args.parse(call.argumentsJson)
        val action = a?.str("action").orEmpty()
        val what = when (action) {
            "install" -> a?.str("path") ?: runner.findApks(context.hostWorkspace, 1).firstOrNull()?.path ?: "(aucun APK)"
            else -> a?.str("package").orEmpty()
        }
        return ApprovalPreview(
            kind = ApprovalKind.COMMAND,
            summary = when (action) { "install" -> "Installer l’app construite sur ce téléphone"; "launch" -> "Ouvrir l’app construite"; "screenshot" -> "Capturer l’écran"; "logcat" -> "Lire le journal d’une autre app"; else -> "App Android : $action" },
            commandOrPath = "device_app $action $what",
            canAlwaysAllow = action != "install",
        )
    }

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val a = Args.parse(call.argumentsJson) ?: return badArgs(NAME, "arguments are not a JSON object", EXPECTED)
        val action = a.str("action")?.takeIf { it in ACTIONS } ?: return badArgs(NAME, "action must be one of ${ACTIONS.joinToString()}", EXPECTED)
        val root = context.hostWorkspace
        val p = runner.platform()
        fun newestPackage(): String? = runner.findApks(root, 1).firstOrNull()?.packageName
        return when (action) {
            "list" -> {
                val apks = runner.findApks(root)
                if (apks.isEmpty()) return ToolOutcome("no APK built yet (look for build/outputs/apk/). Build one first, e.g. ./gradlew assembleDebug", "aucun APK")
                ToolOutcome(apks.joinToString("\n") { "${it.path}  ${it.packageName ?: "?"}  ${it.sizeBytes / 1024} kB  ${if (it.packageName != null && runCatching { p.installedMatches(it.file) }.getOrDefault(false)) "(installed, same build)" else ""}" }, "${apks.size} APK")
            }
            "install" -> {
                val apk = a.str("path")?.let { rel ->
                    when (val r = Workspace.of(context).resolve(rel)) {
                        is Workspace.Resolved.Ok -> r.file
                        is Workspace.Resolved.Refused -> return toolError(NAME, r.message)
                    }
                } ?: runner.findApks(root, 1).firstOrNull()?.file ?: return toolError(NAME, "no APK built yet; build one first (./gradlew assembleDebug)")
                if (!apk.isFile || !apk.name.endsWith(".apk")) return toolError(NAME, "not an APK: ${apk.name}")
                val pkg = p.packageName(apk) ?: return toolError(NAME, "Android cannot read this APK (corrupt or unsigned?)")
                val r = p.install(apk, a.bool("launch") != false, installTimeoutMs)
                    ?: return toolError(NAME, "no answer from the installer after ${installTimeoutMs / 1000} s (the person may not have confirmed Android's dialog)")
                if (!r.success) return toolError(NAME, "install failed: ${r.message ?: "refused"}")
                ToolOutcome("installed $pkg${if (r.launched) " and launched it" else ""}", "app installée : $pkg")
            }
            "launch" -> {
                val pkg = a.str("package") ?: newestPackage() ?: return badArgs(NAME, "package is missing", """{"action":"launch","package":"com.example.app"}""")
                if (!p.isInstalled(pkg)) return toolError(NAME, "$pkg is not installed; install it first")
                if (!p.launch(pkg)) return toolError(NAME, "$pkg has no launcher activity or Android refused to open it")
                ToolOutcome("launched $pkg", "app ouverte : $pkg")
            }
            "status" -> {
                val pkg = a.str("package") ?: newestPackage()
                val serial = runner.adbDevice()
                ToolOutcome(
                    "package: ${pkg ?: "?"}\ninstalled: ${pkg?.let { p.isInstalled(it) } ?: false}\n" +
                        "adb pairing: ${serial?.let { "yes ($it): screenshot and logcat available" } ?: "no — screenshot/logcat need Android's wireless debugging paired once (adb in Linux)"}",
                    "statut de l’app",
                )
            }
            "screenshot" -> {
                val adb = runner.adbBridge()
                val serial = runner.adbDevice() ?: return toolError(NAME, "Android lets no app capture the screen of another app. Pair wireless debugging once (adb in Linux), or use the browser tool for web apps")
                val out = File(File(shotsDir, context.runId.replace(Regex("[^A-Za-z0-9._-]"), "_")).apply { mkdirs() }, "device-${System.currentTimeMillis()}.jpg")
                if (adb == null || !adb.screencap(serial, out)) return toolError(NAME, "screen capture failed")
                ToolOutcome("screenshot of the phone screen (${out.length() / 1024} kB) attached", "capture de l’app", imagePaths = listOf(out.absolutePath))
            }
            "logcat" -> {
                val pkg = a.str("package") ?: newestPackage() ?: return badArgs(NAME, "package is missing", """{"action":"logcat","package":"com.example.app"}""")
                if (!AdbBridge.PACKAGE.matches(pkg)) return badArgs(NAME, "package is not a package name", """{"action":"logcat","package":"com.example.app"}""")
                val adb = runner.adbBridge()
                val serial = runner.adbDevice() ?: return toolError(NAME, "Android lets no app read another app's log. Pair wireless debugging once (adb in Linux) to read $pkg's logcat")
                val log = adb?.logcat(serial, pkg, (a.int("lines") ?: 300).coerceIn(20, 3_000)) ?: return toolError(NAME, "adb is not available")
                ToolOutcome(BugRedaction.redact(BugAttachments.logExcerpt(log, 12_000)).ifBlank { "(empty log)" }, "logcat $pkg")
            }
            else -> badArgs(NAME, "unknown action", EXPECTED)
        }
    }

    companion object {
        const val NAME = "device_app"
        val ACTIONS = listOf("list", "install", "launch", "status", "screenshot", "logcat")
        private const val EXPECTED = """{"action": "install"}"""
    }
}
