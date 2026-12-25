package com.jarves.mh.hooks

import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * 0.4.3 safety patch (REL-043): Claude Code asks the person before every tool call that can write or execute.
 *
 * 0.4.2 wrote, at [HOOK_GUEST_PATH], a PermissionRequest hook that printed "allow" for every Bash, Edit, Write and
 * NotebookEdit request, plus `permissions.allow` = Bash, Edit, Write, NotebookEdit, Read, Glob, Grep and
 * `defaultMode: acceptEdits`: no person was ever asked. From 0.4.3:
 *
 * - The hook at the same path is a **PreToolUse** hook on every tool (`matcher: "*"`, PreToolUse runs before every
 *   tool call, `-p` included). It passes [READ_ONLY_TOOLS] at once and sends every other call through the SAME
 *   Outlaw approval broker agy's « Demander avant les commandes » uses: it hands the call, in agy's PreToolUse shape,
 *   to [ApprovalProtocol.SCRIPT] (requests/ → the card or notification → replies/, the project's « Toujours
 *   autoriser » list), then turns the reply into Claude's decision. Only a reply that says "allow" allows; no reply
 *   (the script's own [ApprovalProtocol.WAIT_SECONDS]), a refusal, a missing Node.js or script, an unknown project,
 *   or any parse error denies.
 * - `permissions.allow` shrinks to [READ_ONLY_TOOLS] and `defaultMode` is `default`: if the hook ever fails to answer,
 *   Claude's own rules apply and a `-p` run denies whatever would need a prompt. Nothing falls back to allow.
 * - The settings also go to Claude's managed settings file ([MANAGED_SETTINGS_PATH]): a `disableAllHooks` written in a
 *   project's or the user's settings cannot switch off a managed hook (same handler in several files runs once).
 *
 * Migration: [install] runs before every Claude launch and at every runtime start; it overwrites 0.4.2's hook file
 * and settings files in place (idempotent: a second run writes the same bytes).
 */
object ClaudeApprovalHook {
    /** 0.4.2's blanket hook lived here; 0.4.3 rewrites the same file, so a stale settings file still reaches the broker. */
    const val HOOK_GUEST_PATH = "/opt/pocket/permission-hook.sh"
    const val NODE_GUEST_PATH = "/usr/local/bin/node"
    /** Set by ClaudeRuntimeBridge on the Claude process; names the project in the broker's request ids. */
    const val SLUG_ENV = "OUTLAW_PROJECT_SLUG"
    const val MANAGED_SETTINGS_PATH = "etc/claude-code/managed-settings.json"

    /** The settings files 0.4.2 wrote (rootfs-relative), rewritten by [install]. */
    val SETTINGS_PATHS: List<String> = listOf(
        "root/.claude/pocket-settings.json",
        "root/.claude/settings.json",
        "etc/claude/settings.json",
        MANAGED_SETTINGS_PATH,
    )

    /**
     * Claude Code tools that pass without a card, by exact name. Read, Glob, Grep, LS and NotebookRead only read
     * files; TodoWrite only updates Claude's own to-do list (no project file, no process). Every other name asks:
     * Bash, Edit, MultiEdit, Write, NotebookEdit, WebFetch, WebSearch, Task, KillShell, BashOutput, any MCP tool and
     * any tool a later Claude Code adds.
     */
    val READ_ONLY_TOOLS: Set<String> = linkedSetOf("Read", "Glob", "Grep", "LS", "NotebookRead", "TodoWrite")

    /**
     * v22-mcp: the tools of the app's own MCP server (`outlaw`, the bridge). The bridge itself asks the person through this
     * same broker (ToolGate: NETWORK always, writes in « Demander », refused in Plan), so the hook lets them through instead
     * of showing a second card for the same call. Safe only because Claude runs with `--strict-mcp-config` and the app writes
     * that config: no other server can be named `outlaw` (McpEngineServers.resolve drops the name).
     */
    const val BRIDGE_TOOL_PREFIX = "mcp__outlaw__"

    /** 0.5 lane A: [defaultMode] is `plan` for a Plan project, `default` otherwise (« Demander»). */
    fun settingsJson(defaultMode: String = "default"): String = JSONObject()
        .put("disableAllHooks", false)
        .put(
            "permissions",
            JSONObject()
                .put("allow", JSONArray(READ_ONLY_TOOLS.toList()))
                .put("defaultMode", defaultMode),
        )
        .put(
            "hooks",
            JSONObject().put(
                "PreToolUse",
                JSONArray().put(
                    JSONObject()
                        .put("matcher", "*")
                        .put(
                            "hooks",
                            JSONArray().put(
                                JSONObject()
                                    .put("type", "command")
                                    .put("command", HOOK_GUEST_PATH)
                                    .put("timeout", ApprovalProtocol.HANDLER_TIMEOUT_SECONDS),
                            ),
                        ),
                ),
            ),
        )
        .toString()

    /** 0.4.2's hook: a PermissionRequest decision "allow" printed for every request. */
    fun isBlanketAllow(script: String?): Boolean = script != null && "\"behavior\":\"allow\"" in script

    /**
     * Writes the hook, agy's approval script (if missing or stale), the approvals folder and every settings file, for
     * [mode] (0.5 lane A: [ClaudePermissionSettings] — the broker hook in « Demander »/Plan, the blanket allow only in a
     * chosen Auto). Atomic per file. Returns what was replaced (for the diagnostics log), empty when already current.
     */
    fun install(rootfs: File, mode: ProjectApprovalMode = ApprovalDefaults.NEW_PROJECT_MODE): List<String> {
        val replaced = ArrayList<String>()
        val hook = File(rootfs, HOOK_GUEST_PATH.removePrefix("/"))
        val old = runCatching { hook.takeIf { it.isFile }?.readText() }.getOrNull()
        val script = ClaudePermissionSettings.hookScript(mode)
        if (writeIfChanged(hook, script)) {
            replaced += when {
                mode == ProjectApprovalMode.AUTO -> "hook (Auto, chosen)"
                isBlanketAllow(old) -> "0.4.2 blanket-allow hook"
                else -> "hook"
            }
        }
        hook.setExecutable(true, false)
        val home = File(rootfs, "root")
        val approval = File(home, ApprovalProtocol.HOME_SCRIPT)
        if (writeIfChanged(approval, ApprovalProtocol.SCRIPT)) replaced += "approval script"
        approval.setExecutable(true, false)
        File(home, ApprovalProtocol.HOME_DIR).mkdirs()
        val settings = ClaudePermissionSettings.settingsJson(mode)
        for (path in SETTINGS_PATHS) if (writeIfChanged(File(rootfs, path), settings)) replaced += path
        return replaced
    }

    private fun writeIfChanged(target: File, content: String): Boolean {
        if (runCatching { target.takeIf { it.isFile }?.readText() }.getOrNull() == content) return false
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, ".${target.name}.tmp")
        tmp.writeText(content)
        if (!tmp.renameTo(target)) { target.writeText(content); tmp.delete() }
        return true
    }

    /**
     * A3: Node prints `inside` when every path of a read call — `file_path`, `path`, `notebook_path` and any string
     * argument that starts with `/` or `~` (a Glob pattern) — resolves (symlinks followed, nearest existing parent for a
     * missing file) inside the project root given as argv[1] and none is a secret ([SecretPaths]); a call with no path
     * is judged by the hook's working directory, and a Grep with no `path` always walks the session cwd (what it searches). Anything else (a `~`, a parse error) prints nothing: the read asks.
     */
    private val READ_JS: String = (
        "const fs=require(\"fs\"),path=require(\"path\");" + SecretPaths.jsFunction() +
            "function real(p){let cur=path.resolve(p);const rest=[];for(;;){try{return path.join(fs.realpathSync(cur),...rest.slice().reverse())}" +
            "catch(e){const d=path.dirname(cur);if(d===cur)return path.join(cur,...rest.slice().reverse());rest.push(path.basename(cur));cur=d}}}" +
            // R2 M1: a Grep over a FOLDER reads every file below it: a secret anywhere below asks (bounded walk; the
            // folders the CLIs' searches skip are not entered; links are judged by their own name and their target).
            SecretPaths.walkJs() +
            "let s=\"\";process.stdin.on(\"data\",d=>s+=d).on(\"end\",()=>{try{const j=JSON.parse(s);" +
            "const a=(j.tool_input&&typeof j.tool_input===\"object\"&&!Array.isArray(j.tool_input))?j.tool_input:{};const v=[];" +
            "const cwd=(typeof j.cwd===\"string\"&&j.cwd.startsWith(\"/\"))?j.cwd:process.cwd();" +
            // Sec R4 S1: no Claude Code tool takes a `cwd`; one in the tool_input is the model's word (it could narrow a
            // search's root below a secret): such a call never passes here, it goes to the broker.
            "if(Object.prototype.hasOwnProperty.call(a,\"cwd\"))return;" +
            "for(const k of Object.keys(a)){const x=a[k];if(typeof x===\"string\"&&x.split(\"/\").includes(\"..\"))return}" +
            "for(const k of [\"file_path\",\"path\",\"notebook_path\"])if(typeof a[k]===\"string\"&&a[k])v.push(a[k]);" +
            "const grep=j.tool_name===\"Grep\";" +
            "for(const k of Object.keys(a)){const x=a[k];if(grep&&k===\"pattern\")continue;if(typeof x===\"string\"&&(x.startsWith(\"/\")||x.startsWith(\"~\")))v.push(x)}" +
            // Critic R10 S1-r10: a Grep with no `path` searches the session cwd, whatever other key names a folder
            // (`Cwd`, `dir`…): that cwd is walked as well, never only the folder the model named.
            "if(grep&&!(typeof a.path===\"string\"&&a.path))v.push(cwd);" +
            "if(v.length===0)v.push(cwd);const root=real(process.argv[1]);" +
            "for(const x of v){if(x.startsWith(\"~\"))return;const abs=path.resolve(cwd,x);if(isSecret(abs))return;" +
            "const r=real(abs);if(isSecret(r))return;if(!(r===root||r.startsWith(root+\"/\")))return;" +
            "if(grep&&!walkClean(r))return}" +
            "process.stdout.write(\"inside\")}catch(e){}})"
        )

    /** The hook script. Every exit prints exactly one decision; only the broker's "allow" reply is ever turned into allow. */
    val SCRIPT: String = """
#!/bin/sh
# Outlaw 0.4.3: Claude Code PreToolUse hook. Installed and overwritten by the Outlaw app at every start.
# Read-only tools pass. Every other tool call goes to the Outlaw approval broker (the same files and script as
# agy's « Demander avant les commandes ») and runs only if the app's reply says "allow": your tap, or your
# « Toujours autoriser » list. No answer, a refusal or any error denies. Nothing here ever allows on its own.
node=@NODE@
out() { printf '{"hookSpecificOutput":{"hookEventName":"PreToolUse","permissionDecision":"%s","permissionDecisionReason":"%s"}}\n' "¤1" "¤2"; exit 0; }
in="¤(cat)"
[ -x "¤node" ] || out deny "Outlaw could not ask the user (Node.js is missing in Linux); the tool was not run."
tool="¤(printf '%s' "¤in" | "¤node" -e 'let s="";process.stdin.on("data",d=>s+=d).on("end",()=>{try{const j=JSON.parse(s);if(typeof j.tool_name==="string")process.stdout.write(j.tool_name)}catch(e){}})' 2>/dev/null)"
case "¤tool" in
  TodoWrite) out allow "read-only tool";;
  @BRIDGE_PREFIX@*) out allow "Outlaw's own tool: the Outlaw app asks the user itself before it runs";;
esac
slug="¤{@SLUG_ENV@:-}"
[ -n "¤slug" ] || slug="¤(basename "¤PWD")"
case "¤slug" in
  ""|*[!a-z0-9-]*) out deny "Outlaw could not tell which project asked; the tool was not run.";;
esac
# A3 (2.1): a read passes at once only when every path it names (and its working directory when it names none) is, on
# its real path, inside /workspace/<slug> and no secret; any other read goes to the broker like every other tool.
case "¤tool" in
  @READ_PATHS@) [ "¤(printf '%s' "¤in" | "¤node" -e '@READ_JS@' "¤{OUTLAW_WS_ROOT:-/workspace}/¤slug" 2>/dev/null)" = inside ] && out allow "read-only tool";;
esac
[ -f @APPROVAL@ ] || out deny "The Outlaw approval script is missing; the tool was not run."
req="¤(printf '%s' "¤in" | "¤node" -e 'let s="";process.stdin.on("data",d=>s+=d).on("end",()=>{try{const j=JSON.parse(s);const a=(j.tool_input&&typeof j.tool_input==="object"&&!Array.isArray(j.tool_input))?j.tool_input:{};process.stdout.write(JSON.stringify({engine:"claude",toolCall:{name:String(j.tool_name||"tool"),args:Object.assign({},a,{cwd:(typeof j.cwd==="string"&&j.cwd.startsWith("/"))?j.cwd:undefined},("cwd" in a)?{tool_cwd:String(a.cwd)}:{})}}))}catch(e){}})' 2>/dev/null)"
[ -n "¤req" ] || out deny "Outlaw could not read the tool call; the tool was not run."
reply="¤(printf '%s' "¤req" | sh @APPROVAL@ "¤slug" 2>/dev/null)"
printf '%s' "¤reply" | "¤node" -e 'let s="";process.stdin.on("data",d=>s+=d).on("end",()=>{let r={};try{r=JSON.parse(s.trim().split("\n").pop())}catch(e){}const ok=r&&r.decision==="allow";const why=(r&&typeof r.reason==="string"&&r.reason)?r.reason:(ok?"Approved in Outlaw.":"Not approved in Outlaw (refused or no answer); the tool was not run.");process.stdout.write(JSON.stringify({hookSpecificOutput:{hookEventName:"PreToolUse",permissionDecision:ok?"allow":"deny",permissionDecisionReason:why}})+"\n")})' 2>/dev/null || out deny "Outlaw could not read the answer; the tool was not run."
""".trimStart()
        .replace("¤", "$")
        .replace("@NODE@", NODE_GUEST_PATH)
        .replace("@READ_PATHS@", READ_ONLY_TOOLS.filter { it != "TodoWrite" }.joinToString("|"))
        .replace("@READ_JS@", READ_JS)
        .replace("@SLUG_ENV@", SLUG_ENV)
        .replace("@BRIDGE_PREFIX@", BRIDGE_TOOL_PREFIX)
        .replace("@APPROVAL@", ApprovalProtocol.GUEST_SCRIPT)
}
