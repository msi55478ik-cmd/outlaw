# SPDX-License-Identifier: MIT
# Outlaw Godot Bridge — lets the Outlaw app drive a headless Godot (CLI, no editor UI) over 127.0.0.1.
# Copyright (c) 2026 Outlaw contributors. MIT licence (see the end of this file). Our own code; no third-party code copied.
#
# Run (Outlaw does this inside its Ubuntu, on demand):
#   OUTLAW_GODOT_TOKEN=<secret> godot --headless --path <project> -s outlaw_godot_bridge.gd -- --port 9877 --idle-min 10
# Same protocol as the Blender bridge (outlaw_bridge.py): one JSON object per line, UTF-8, on 127.0.0.1:<port>.
#   Request : {"id": 1, "token": "<secret>", "cmd": "ping", "params": {}}
#   Response: {"id": 1, "ok": true, "result": {...}}  or  {"id": 1, "ok": false, "error": "<code>", "message": "..."}
# Needs Godot 4.5+ (Logger); tested on 4.7.2-stable.
# Commands: ping, project_info, scene_tree, create_scene, open_scene, save_scene, add_node, remove_node,
#   set_property, rename_node, move_node, write_file, read_file, attach_script, import_gltf, set_main_scene,
#   run_scene, screenshot, read_output, undo, redo, export, export_status, shutdown.
#
# Security, honestly:
# - The server binds 127.0.0.1 only. Every request carries the token Outlaw passed in OUTLAW_GODOT_TOKEN (read once,
#   then removed from the environment so child processes never see it); constant-time compare; after 10 wrong tokens
#   the bridge exits (Outlaw restarts it with a new token).
# - Files: writes go inside res:// only (no "..", no hidden folders, no symlinks, never the bridge's own folder);
#   anything else comes back "needs_approval" unless Outlaw sends "approved": true with that exact content (write_file
#   only: the card showed the whole file and the person said yes on it in Outlaw).
# - Scripts and scenes the agent writes or opens are scanned (after normalisation: chat-app marks removed, line
#   continuations joined, comments dropped; non-ASCII identifiers ask) for process / environment / network / files
#   outside res:// / native / dynamic APIs, with OS as an allowlist; a hit comes back "needs_approval". This is a GUARD,
#   NOT A SANDBOX: a determined script can still hide a call from a text scan. What contains Godot is Outlaw's Android
#   app sandbox around its Ubuntu.
# - The bridge never compiles a script before that check, and never compiles a written script in its own process at all:
#   on Godot 4.7.2 every compile (GDScript.reload, --check-only, even --editor) runs static initialisers, so the parse
#   check runs in a throwaway child (no token, killed after 20 s).
# - Opening a scene instantiates it outside the scene tree: scripts' static initialisers and _init() run in this
#   process (only code that passed the scan or the person's yes), _ready()/_process() do not. run_scene and screenshot
#   run the scene for real, in a separate short-lived Godot process; run, preview and export first re-scan the project.
# - Flagged project code (run, preview, export, open_scene, add_node, attach_script, set_property) is approved only with
#   the approval_id of the card that showed it: approval_preview returns every flagged file whole and an id bound to
#   their paths and bytes; a yes approves only if the files flagged at that moment are all on that card, unchanged.
# - The person's yes for flagged code is then remembered per exact content, keyed with the approval key (see
#   _initialize: how it reaches this process, and who else could read it), so a game run cannot approve code by
#   rewriting the list.
# - hello (the one request without a token) answers HMAC-SHA256(token, "outlaw-hello:" + port + ":" + nonce): Outlaw
#   checks it before it sends the token on a connection, so a process squatting the port never sees the token. (ping
#   with a token still answers its older proof; Outlaw no longer relies on it.)
extends SceneTree

const VERSION := "1.0.0"
const PROTOCOL := 1
const HOST := "127.0.0.1"
const DEFAULT_PORT := 9877
const MAX_LINE := 1048576
const MAX_CONNECTIONS := 4
const IDLE_CONN_MS := 120000
const MAX_BAD_TOKENS := 10
const BAD_TOKEN_DELAY_MS := 1000
const OUTPUT_KEEP := 400
const PNG_CAP := 3 * 1024 * 1024
const READ_CAP := 262144
const PREVIEW_DEFAULT := 480
const PREVIEW_MIN := 64
const PREVIEW_MAX := 1024
const RUN_MAX_S := 60.0
const SHOT_TIMEOUT_MS := 90000
const EXPORT_TIMEOUT_MS := 900000
const WRITE_EXT := ["gd", "gdshader", "gdshaderinc", "tscn", "tres", "json", "txt", "md", "cfg", "csv"]
const SCAN_EXT := ["gd", "tscn", "tres"]
const SCENE_EXT := ["tscn", "scn"]
const BRIDGE_DIR := "res://addons/outlaw_bridge"
const PROTECTED_FILES := ["res://project.godot", "res://export_presets.cfg", "res://override.cfg"]

# ------------------------------------------------------------------------------------------- state
var mode := "server"
var server: TCPServer = null
var port := DEFAULT_PORT
var token := ""
var bad_tokens := 0
var requests := 0
var peers: Array = []
var idle_limit_ms := 0
var last_request_ms := 0
var exe := ""
var project_dir := ""
var work_dir := ""
var render_ok := false            # set when Outlaw says a display (Xvfb) is there for screenshots
var scene_root: Node = null
var scene_path := ""
var undo := UndoRedo.new()
var output: Array = []           # [{seq, kind, text}]
var out_seq := 0
var jobs := {}                    # id -> job dictionary (child processes)
var job_seq := 0
var quitting := false
const PEER_IDLE_MS := 600000
var autosaved := false
var ready_file := ""

# shot mode
var shot := {}
var capture: OutLog = null

## Godot 4.5+ Logger: errors (parse errors included) and prints of this process land in read_output.
class OutLog extends Logger:
	var mutex := Mutex.new()
	var pending: Array = []
	func _log_message(message: String, error: bool) -> void:
		_push("error" if error else "print", message)
	func _log_error(function: String, file: String, line: int, code: String, rationale: String, editor_notify: bool,
			error_type: int, script_backtraces: Array[ScriptBacktrace]) -> void:
		var what := rationale if rationale != "" else code
		_push("warning" if error_type == ERROR_TYPE_WARNING else "error", "%s (%s:%d)" % [what, file.get_file(), line])
	func _push(kind: String, text: String) -> void:
		mutex.lock()
		if pending.size() < 1000:
			pending.append([kind, text.strip_edges()])
		mutex.unlock()
	func take() -> Array:
		mutex.lock()
		var out := pending
		pending = []
		mutex.unlock()
		return out

func _log(msg: String) -> void:
	# Never logs the token or a script.
	print("[Outlaw Godot Bridge] " + msg)

func _drain_capture() -> void:
	if capture == null:
		return
	for e in capture.take():
		if e[1].begins_with("[Outlaw Godot Bridge]"):
			continue
		_out(e[0], e[1])

func _out(kind: String, text: String) -> void:
	out_seq += 1
	output.append({"seq": out_seq, "kind": kind, "text": text.substr(0, 2000)})
	while output.size() > OUTPUT_KEEP:
		output.pop_front()

# ------------------------------------------------------------------------------------- lifecycle
func _initialize() -> void:
	var args := OS.get_cmdline_user_args()
	var opts := {}
	for a in args:
		if a.begins_with("--"):
			var kv: PackedStringArray = a.substr(2).split("=", true, 1)
			opts[kv[0]] = kv[1] if kv.size() > 1 else "1"
	exe = OS.get_executable_path()
	project_dir = ProjectSettings.globalize_path("res://").rstrip("/")
	if opts.has("outlaw-shot"):
		mode = "shot"
		_shot_init(opts)
		return
	work_dir = project_dir.path_join(".outlaw/godot")
	DirAccess.make_dir_recursive_absolute(work_dir)
	token = OS.get_environment("OUTLAW_GODOT_TOKEN")
	OS.unset_environment("OUTLAW_GODOT_TOKEN")
	var env_key := OS.get_environment("OUTLAW_GODOT_APPROVAL_KEY").strip_edges()
	OS.unset_environment("OUTLAW_GODOT_APPROVAL_KEY")
	if env_key.length() == 64:
		approval_key = env_key.hex_decode()
	if opts.has("token-file"):
		# Same lifecycle as the Blender bridge: Outlaw writes the token (line 1) and the approval key (line 2) to an
		# owner-only file, the bridge reads it once and deletes it. Honest limit (round-3 S2): inside the Linux every
		# process runs as the same user, so anything already running there during those few seconds could read both;
		# with the key it could add entries to the remembered-approvals list (.outlaw/godot), though not mint a card id
		# (ids live only in this process's memory). The key never leaves the phone otherwise.
		var tf: String = opts["token-file"]
		var f := FileAccess.open(tf, FileAccess.READ)
		if f != null:
			var lines := f.get_as_text().strip_edges().split("\n", false)
			f.close()
			if lines.size() > 0:
				token = lines[0].strip_edges()
			if lines.size() > 1 and lines[1].strip_edges().length() == 64:
				approval_key = lines[1].strip_edges().hex_decode()
			# R6 (one card, not two): lines 3+ are the autoload files the person said yes to on Outlaw's card,
			# « a <res path> <sha256> »; they are remembered below only where the bytes still match.
			for i in range(2, mini(lines.size(), 2 + AUTOLOAD_YES_LINES_MAX)):
				var ln := lines[i].strip_edges()
				var cut := ln.rfind(" ")
				if ln.begins_with("a ") and cut > 2:
					autoload_yes.append([ln.substr(2, cut - 2), ln.substr(cut + 1)])
		DirAccess.remove_absolute(tf)
	if approval_key.size() != 32:
		approval_key = Crypto.new().generate_random_bytes(32)   # no key from Outlaw: approvals last this launch only
	_remember_autoload_yes()
	ready_file = opts.get("ready-file", "")
	if token.length() < 6 or token.length() > 256:
		_log("no token: start me from Outlaw (OUTLAW_GODOT_TOKEN)")
		quit(2)
		return
	port = int(opts.get("port", str(DEFAULT_PORT)))
	if port < 1024 or port > 65535:
		_log("bad port")
		quit(2)
		return
	idle_limit_ms = int(float(opts.get("idle-min", "10")) * 60000.0)
	render_ok = opts.get("render", "0") == "1" and OS.get_environment("DISPLAY") != ""
	undo.max_steps = 100
	capture = OutLog.new()
	OS.add_logger(capture)
	# Battery: a CLI server needs no 60 fps loop. Sleep between iterations.
	OS.low_processor_usage_mode = true
	OS.low_processor_usage_mode_sleep_usec = 20000
	server = TCPServer.new()
	var err := server.listen(port, HOST)
	if err != OK:
		_log("port %d already taken or not available (error %d)" % [port, err])
		print("OUTLAW_BRIDGE_ERROR port_taken")
		if ready_file != "":
			var rf := FileAccess.open(ready_file, FileAccess.WRITE)
			if rf != null:
				rf.store_string(JSON.stringify({"ok": false, "error": "port_taken", "port": port}))
				rf.close()
		quit(4)
		return
	last_request_ms = Time.get_ticks_msec()
	_log("listening on %s:%d" % [HOST, port])
	print("OUTLAW_BRIDGE_READY %d" % port)
	if ready_file != "":
		var rf := FileAccess.open(ready_file, FileAccess.WRITE)
		if rf != null:
			rf.store_string(JSON.stringify({"ok": true, "port": port, "godot": Engine.get_version_info()["string"],
				"addon": VERSION, "pid": OS.get_process_id()}))
			rf.close()

func _process(_delta: float) -> bool:
	if mode == "shot":
		return _shot_process()
	if quitting:
		return true
	_drain_capture()
	_poll_server()
	_poll_jobs()
	# Idle = no request for the set minutes and nothing running. An open but silent connection does not keep Godot up
	# (a client that vanished without closing would otherwise block the idle stop forever).
	if idle_limit_ms > 0 and not _any_pending_peer() and _running_jobs() == 0 and Time.get_ticks_msec() - last_request_ms > idle_limit_ms:
		_log("idle: stopping")
		_shutdown()
		return true
	return false

func _finalize() -> void:
	if mode == "server":
		_shutdown()
		if capture != null:
			OS.remove_logger(capture)
			capture = null

func _shutdown() -> void:
	for id in jobs:
		var j: Dictionary = jobs[id]
		if j.get("pid", -1) > 0 and OS.is_process_running(j["pid"]):
			OS.kill(j["pid"])
	for p in peers:
		p["tcp"].disconnect_from_host()
	peers.clear()
	if server != null:
		server.stop()
		server = null
	if scene_root != null and is_instance_valid(scene_root):
		# Idle stop, shutdown or quit: the open scene is saved first, so an agent's edits survive (critic r1 MUST-4).
		if scene_path != "" and not autosaved:
			autosaved = true
			var sv := _save_to(scene_path)
			_log("autosave " + scene_path + (" ok" if sv["ok"] else " failed: " + str(sv.get("message", ""))))
		scene_root.free()
	scene_root = null
	undo.clear_history(false)

# ---------------------------------------------------------------------------------------- server
func _poll_server() -> void:
	if server == null:
		return
	while server.is_connection_available():
		var tcp: StreamPeerTCP = server.take_connection()
		if tcp == null:
			break
		if tcp.get_connected_host() != HOST:
			tcp.disconnect_from_host()
			continue
		if peers.size() >= MAX_CONNECTIONS:
			_send_raw(tcp, {"ok": false, "error": "busy", "message": "too many connections"})
			tcp.disconnect_from_host()
			continue
		tcp.set_no_delay(true)
		peers.append({"tcp": tcp, "buf": PackedByteArray(), "last": Time.get_ticks_msec(), "pending": null,
			"pending_id": null, "pending_deadline": 0, "close_at": 0, "delayed": null})
	var now := Time.get_ticks_msec()
	var keep: Array = []
	for p in peers:
		if _poll_peer(p, now):
			keep.append(p)
		else:
			p["tcp"].disconnect_from_host()
	peers = keep

func _any_pending_peer() -> bool:
	for p in peers:
		if p["pending"] != null:
			return true
	return false

func _poll_peer(p: Dictionary, now: int) -> bool:
	var tcp: StreamPeerTCP = p["tcp"]
	tcp.poll()
	if tcp.get_status() != StreamPeerTCP.STATUS_CONNECTED:
		return false
	if p["pending"] == null and p["close_at"] == 0 and now - p["last"] > PEER_IDLE_MS:
		return false   # a silent connection is closed after a while (frees one of the 4 slots)
	# a wrong-token reply waits a second (slows guessing), then the connection closes
	if p["close_at"] > 0:
		if now >= p["close_at"]:
			_send_raw(tcp, p["delayed"])
			return false
		return true
	# a command still running (child process): answer when done or at its deadline
	if p["pending"] != null:
		var job: Dictionary = p["pending"]
		if job.get("done", false):
			var reply: Dictionary = job["reply"]
			reply["id"] = p["pending_id"]
			_send_raw(tcp, reply)
			p["pending"] = null
			p["last"] = now
		elif now > p["pending_deadline"]:
			_kill_job(job)
			_send_raw(tcp, {"id": p["pending_id"], "ok": false, "error": "timeout", "message": "took too long"})
			p["pending"] = null
			p["last"] = now
		else:
			return true
	var n := tcp.get_available_bytes()
	if n > 0:
		var got: Array = tcp.get_data(n)
		if got[0] != OK:
			return false
		p["buf"].append_array(got[1])
		p["last"] = now
	var buf: PackedByteArray = p["buf"]
	while true:
		var nl := buf.find(10)
		if nl < 0:
			if buf.size() > MAX_LINE:
				_send_raw(tcp, {"ok": false, "error": "too_large", "message": "request over 1 MB"})
				return false
			break
		if nl > MAX_LINE:
			_send_raw(tcp, {"ok": false, "error": "too_large", "message": "request over 1 MB"})
			return false
		var line := buf.slice(0, nl).get_string_from_utf8().strip_edges()
		buf = buf.slice(nl + 1)
		p["buf"] = buf
		if line == "":
			continue
		var res: Array = _handle_line(line)
		var reply = res[0]
		if res[1] == "close":
			p["close_at"] = now + BAD_TOKEN_DELAY_MS
			p["delayed"] = reply
			p["buf"] = PackedByteArray()
			return true
		if reply is Dictionary and reply.has("_job"):
			p["pending"] = reply["_job"]
			p["pending_id"] = reply.get("id")
			p["pending_deadline"] = now + int(reply.get("_wait_ms", 60000))
			return true
		_send_raw(tcp, reply)
	if now - p["last"] > IDLE_CONN_MS:
		return false
	return true

func _send_raw(tcp: StreamPeerTCP, obj) -> void:
	var data := (JSON.stringify(obj) + "\n").to_utf8_buffer()
	tcp.put_data(data)

func token_ok(given) -> bool:
	if token == "" or typeof(given) != TYPE_STRING or given.length() > 256:
		return false
	var a: PackedByteArray = given.to_utf8_buffer()
	var b: PackedByteArray = token.to_utf8_buffer()
	var diff := a.size() ^ b.size()
	for i in range(maxi(a.size(), b.size())):
		var x: int = a[i] if i < a.size() else 0
		var y: int = b[i] if i < b.size() else 0
		diff = diff | (x ^ y)
	return diff == 0

func _handle_line(line: String) -> Array:
	var j := JSON.new()
	if j.parse(line) != OK or typeof(j.data) != TYPE_DICTIONARY:
		return [{"ok": false, "error": "bad_json", "message": "one JSON object per line"}, ""]
	var req: Dictionary = j.data
	var rid = req.get("id")
	if typeof(rid) == TYPE_FLOAT and rid == floor(rid):
		rid = int(rid)
	# Round-3 S1: a token-less hello proves this process holds the token BEFORE Outlaw sends it anywhere: it answers
	# HMAC(token, "outlaw-hello:" + the port it listens on + ":" + Outlaw's nonce). A squatter on the port cannot answer
	# it, and one relaying to a bridge on another port gets a proof for that other port. It changes nothing, reads
	# nothing, and is not a wrong token (no lockout).
	if req.get("cmd") == "hello" and not req.has("token"):
		var hp = req.get("params")
		var nonce = hp.get("nonce") if typeof(hp) == TYPE_DICTIONARY else null
		if typeof(nonce) != TYPE_STRING or nonce.length() < 16 or nonce.length() > 128:
			return [{"id": rid, "ok": false, "error": "bad_nonce", "message": "hello needs a nonce of 16 to 128 characters"}, ""]
		var proof := Crypto.new().hmac_digest(HashingContext.HASH_SHA256, token.to_utf8_buffer(),
			("outlaw-hello:%d:%s" % [port, nonce]).to_utf8_buffer()).hex_encode()
		return [{"id": rid, "ok": true, "result": {"proof": proof, "protocol": PROTOCOL}}, ""]
	if not token_ok(req.get("token")):
		bad_tokens += 1
		_log("refused a request with a wrong token (%d so far)" % bad_tokens)
		if bad_tokens >= MAX_BAD_TOKENS:
			_log("too many wrong tokens: stopping (Outlaw restarts me with a new one)")
			print("OUTLAW_BRIDGE_ERROR lockout")
			quitting = true
		return [{"id": rid, "ok": false, "error": "bad_token", "message": "wrong pairing code"}, "close"]
	var cmd = req.get("cmd")
	var params = req.get("params", {})
	if params == null:
		params = {}
	if typeof(cmd) != TYPE_STRING or not COMMANDS.has(cmd) or typeof(params) != TYPE_DICTIONARY:
		return [{"id": rid, "ok": false, "error": "unknown_cmd", "message": "commands: " + ", ".join(COMMANDS)}, ""]
	requests += 1
	last_request_ms = Time.get_ticks_msec()
	var reply = call("_cmd_" + cmd, params)
	if reply == null or typeof(reply) != TYPE_DICTIONARY:
		reply = {"ok": false, "error": "internal", "message": "the bridge hit an error; see read_output"}
	reply["id"] = rid
	return [reply, ""]

const COMMANDS := ["ping", "project_info", "scene_tree", "create_scene", "open_scene", "save_scene", "add_node",
	"remove_node", "set_property", "rename_node", "move_node", "write_file", "read_file", "attach_script",
	"import_gltf", "set_main_scene", "run_scene", "screenshot", "read_output", "undo", "redo", "export",
	"export_status", "shutdown", "approval_preview"]

func _ok(result: Dictionary) -> Dictionary:
	return {"ok": true, "result": result}

func _err(code: String, message: String, extra: Dictionary = {}) -> Dictionary:
	var d := {"ok": false, "error": code, "message": message}
	d.merge(extra)
	return d

func _approval(kinds: Array, matches: Array, message: String, files: Array = []) -> Dictionary:
	return _err("needs_approval", message, {"kinds": kinds, "matches": matches, "files": files.slice(0, 20)})

## The project files a res:// value would load (for a resource the scan flagged), as the approval card lists them.
func _resource_files(value) -> Array:
	var rp := res_path(value)
	if rp == "":
		return []
	var sr := _scan_scene(rp)
	return sr.get("files", [])

# ----------------------------------------------------------------------------------- path guard
## A clean res:// path inside the project, or "" (outside, "..", hidden part, backslash, colon, symlink).
## (Godot strings cannot carry NUL: its UTF-8 decoder replaces it with U+FFFD.)
func res_path(p) -> String:
	if typeof(p) != TYPE_STRING or not p.begins_with("res://"):
		return ""
	var rest: String = p.substr(6)
	if rest.contains("\\") or rest.contains(":") or rest.contains("\n") or rest.contains("\r"):
		return ""
	var parts := rest.split("/", false)
	if parts.is_empty():
		return ""
	var acc := project_dir
	for part in parts:
		if part == ".." or part == "." or part.begins_with("."):
			return ""
		acc = acc.path_join(part)
		if _is_link(acc):
			return ""
	return "res://" + "/".join(parts)

func _is_link(abs_path: String) -> bool:
	var base := abs_path.get_base_dir()
	var d := DirAccess.open(base)
	if d == null:
		return false
	return d.is_link(abs_path.get_file())

func _protected(rp: String) -> bool:
	return rp == BRIDGE_DIR or rp.begins_with(BRIDGE_DIR + "/")

# --------------------------------------------------------------------------------- danger scan
## Each rule: [kind, pattern, where]. where = "all" scans the raw text AND the normalised text (continuations joined,
## comments dropped); "code" scans the normalised text with string contents blanked (rules that would misfire on prose).
## OS is allowlisted: any OS.<method> outside OS_SAFE asks, and so does OS used as a value (an alias hides the receiver).
const OS_SAFE := "get_name|get_distribution_name|get_version|get_version_alias|get_model_name|get_locale|get_locale_language|get_processor_count|get_processor_name|get_static_memory_usage|get_static_memory_peak_usage|get_memory_info|get_ticks_msec|get_ticks_usec|delay_msec|delay_usec|has_feature|is_debug_build|is_stdout_verbose|get_process_id|get_thread_caller_id|get_main_thread_id|low_processor_usage_mode|low_processor_usage_mode_sleep_usec|is_userfs_persistent|get_video_adapter_driver_info|get_keycode_string|find_keycode_from_string|is_keycode_unicode|get_connected_midi_inputs|open_midi_inputs|close_midi_inputs|is_sandboxed|get_granted_permissions|set_thread_name|print_error"
const OS_COVERED := "execute|execute_with_pipe|create_process|create_instance|shell_open|shell_show_in_file_manager|kill|move_to_trash|set_restart_on_exit|crash|call|callv|call_deferred"
const DANGER_NAMES := "execute|execute_with_pipe|create_process|create_instance|shell_open|shell_show_in_file_manager|move_to_trash|get_environment|set_environment|unset_environment|set_restart_on_exit"
var SCAN_RULES := [
	["process", "\\bOS\\s*\\.\\s*(execute|execute_with_pipe|create_process|create_instance|shell_open|shell_show_in_file_manager|kill|move_to_trash|set_restart_on_exit|crash)\\b|\\b(execute_with_pipe|create_process|shell_open|shell_show_in_file_manager|move_to_trash)\\b", "all"],
	["process", "&?[\"'](" + DANGER_NAMES + ")[\"']|\\b(call|callv|call_deferred)\\s*\\(\\s*&?[\"'](kill|crash)[\"']", "all"],
	["system", "\\bOS\\s*\\.\\s*(?!(?:" + OS_SAFE + "|" + OS_COVERED + ")\\b)[A-Za-z_]\\w*", "all"],
	["system", "\\bOS\\b(?!\\s*\\.)", "code"],
	["network", "\\b(HTTPRequest|HTTPClient|StreamPeerTCP|TCPServer|PacketPeerUDP|UDPServer|WebSocketPeer|WebSocketMultiplayerPeer|ENetConnection|ENetMultiplayerPeer|ENetPacketPeer|WebRTCPeerConnection|WebRTCMultiplayerPeer|WebRTCDataChannel|StreamPeerTLS|DTLSServer|PacketPeerDTLS|JavaScriptBridge|JavaScriptObject|resolve_hostname|resolve_hostname_async|resolve_hostname_addresses|request_permission|request_permissions)\\b", "all"],
	["files", "\\b(DirAccess|globalize_path|get_executable_path|get_user_data_dir|get_data_dir|get_system_dir|get_cache_dir|get_config_dir)\\b", "all"],
	# R5 (critic R4 MUST 4): a FileAccess call on a plain literal res:// or user:// path without ".." stays automatic.
	["files", "\\bFileAccess\\s*\\.\\s*(open\\w*|get_file_as_\\w+|get_\\w*_permissions|set_\\w+)\\s*\\(\\s*(?![\"'](?:res|user)://(?:[^\"'\\n.]|\\.(?!\\.))*[\"'])", "all"],
	["files", "\\b(load|preload|ResourceLoader\\s*\\.\\s*load\\w*|load_threaded_request|ResourceSaver\\s*\\.\\s*save)\\s*\\(\\s*(\\w+\\s*,\\s*)?[rR]?(?>\"{3}|'{3}|[\"'])(?!res://|uid://)|[\"']file:", "all"],
	# Round-3 S3: writes into the project (or saved settings) and ".." in a res:// path ask: a game that rewrites its own
	# scripts would run code the person never saw on the next start.
	["files", "\\bResourceSaver\\b|\\bProjectSettings\\s*\\.\\s*save\\w*|\\.\\s*store_\\w+\\s*\\(|\\bFileAccess\\s*\\.\\s*(WRITE|READ_WRITE|WRITE_READ)\\b", "all"],
	["files", "[\"']res://[^\"'\\n]*\\.\\.", "all"],
	# R5 (critic R4 MUST 4, Guest wants fewer approvals): ".." asks only inside a file-path call (FileAccess, DirAccess,
	# ResourceLoader, ResourceSaver, load, preload, OS), never in a NodePath, get_node or $"../HUD"; a save asks only through
	# ResourceSaver and the FileAccess write modes above (config.save(SAVE_PATH) and save_game(slot) stay quiet).
	["files", "\\b(load|preload|FileAccess\\s*\\.\\s*\\w+|DirAccess\\s*\\.\\s*\\w+|ResourceLoader\\s*\\.\\s*\\w+|ResourceSaver\\s*\\.\\s*\\w+|OS\\s*\\.\\s*\\w+)\\s*\\([^\\n]*\\.\\.", "all"],
	# A save straight into the project by literal path (c.save("res://override.cfg"), which Godot reads at start) asks.
	["files", "\\.\\s*save\\w*\\s*\\(\\s*[\"']res://", "all"],
	["native", "\\b(GDExtension|GDExtensionManager|load_library|ClassDB|load_resource_pack)\\b|\\.(so|dll|dylib)[\"']", "all"],
	["dynamic", "\\b(callv|Expression|str_to_var|str2var|bytes2var|bytes_to_var_with_objects|bytes2var_with_objects|dict_to_inst|dict2inst|get_singleton|source_code|set_script|GDScript|_static_init)\\b", "all"],
	# R2 NIT: variants decoded with objects allowed can carry a script.
	["dynamic", "\\bbase64_to_variant\\b|\\bto_native\\s*\\([^)]*\\btrue\\b", "all"],
	["dynamic", "\\b(call|call_deferred|callable_mp|Callable)\\s*\\(\\s*([^\"'&)\\s]|&?[\"'][^\"']*[\"']\\s*\\+)", "all"],
	["editor", "@tool\\b|\\b(EditorInterface|EditorPlugin|EditorScript)\\b", "all"],
]
var _scan_res: Array = []

## The code as the scan reads it (critic r1 MUST-1, steer « after normalisation »): chat-app marks removed, line
## continuations joined, comments dropped; "code" also has string contents blanked. non_ascii = a character outside
## ASCII outside strings and comments (a look-alike identifier — GDScript has no NFKC, so the bridge asks instead).
func normalize_code(text: String) -> Dictionary:
	var s := sanitize_code(text)
	var n := s.length()
	var keep := PackedStringArray()
	var code := PackedStringArray()
	var start := 0
	var i := 0
	var quote := 0
	var triple := false
	var non_ascii := false
	var str_start := 0
	while i < n:
		var c := s.unicode_at(i)
		if quote != 0:
			if c == 92:
				i += 2
				continue
			if c == quote and (not triple or (i + 2 < n and s.unicode_at(i + 1) == quote and s.unicode_at(i + 2) == quote)):
				var close_len := 3 if triple else 1
				code.append(s.substr(start, str_start - start))
				code.append(String.chr(quote).repeat(2 * close_len))
				i += close_len
				keep.append(s.substr(start, i - start))
				start = i
				quote = 0
				triple = false
				continue
			i += 1
			continue
		if c == 34 or c == 39:
			triple = i + 2 < n and s.unicode_at(i + 1) == c and s.unicode_at(i + 2) == c
			str_start = i
			quote = c
			i += 3 if triple else 1
			continue
		if c == 35:
			keep.append(s.substr(start, i - start))
			code.append(s.substr(start, i - start))
			var nl := s.find("\n", i)
			i = n if nl < 0 else nl
			start = i
			continue
		if c == 92 and i + 1 < n and (s.unicode_at(i + 1) == 10 or s.unicode_at(i + 1) == 13):
			keep.append(s.substr(start, i - start))
			code.append(s.substr(start, i - start))
			i += 2
			if i < n and s.unicode_at(i - 1) == 13 and s.unicode_at(i) == 10:
				i += 1
			start = i
			continue
		if c > 127:
			non_ascii = true
		i += 1
	keep.append(s.substr(start, n - start))
	code.append(s.substr(start, n - start) if quote == 0 else s.substr(start, str_start - start))
	return {"text": "".join(keep), "code": "".join(code), "non_ascii": non_ascii}

## A matched line for the card, cut at [n] characters with « … » when cut (the same as GodotScriptRisk).
func _cut(t: String, n: int) -> String:
	return t if t.length() <= n else t.substr(0, n - 1) + "…"

func scan_source(text: String) -> Dictionary:
	var kinds: Array = []
	var matches: Array = []
	if _scan_res.is_empty():
		for rule in SCAN_RULES:
			var re := RegEx.new()
			re.compile(rule[1])
			_scan_res.append(re)
	var norm := normalize_code(text)
	for idx in SCAN_RULES.size():
		var rule: Array = SCAN_RULES[idx]
		var re: RegEx = _scan_res[idx]
		var hay: Array = [norm["code"]] if rule[2] == "code" else [text, norm["text"]]
		for h in hay:
			var m := re.search(h)
			if m == null:
				continue
			if not kinds.has(rule[0]):
				kinds.append(rule[0])
			if matches.size() < 6:
				var line_no: int = h.substr(0, m.get_start()).count("\n") + 1
				matches.append({"kind": rule[0], "line": line_no, "text": _cut(m.get_string(), 80)})
			break
	if norm["non_ascii"]:
		kinds.append("unicode")
		matches.append({"kind": "unicode", "line": 0, "text": "a character outside ASCII outside strings and comments"})
	kinds.sort()
	return {"kinds": kinds, "matches": matches}

## Contents the person already said yes to, kept in <project>/.outlaw/approved_scripts.json — a folder the godot_*
## tools cannot write (hidden paths are refused). Each entry is HMAC-SHA256(approval key, content): the key comes from
## Outlaw's token file (2nd line, kept in Outlaw's private storage outside the Linux) or is random per launch, so a game
## run or any other child process that rewrites the file cannot approve code by itself (round-2 fixer).
var approved_hashes: Dictionary = {}
var approved_loaded := false
var approval_key := PackedByteArray()

func _approved_file() -> String:
	return project_dir.path_join(".outlaw/approved_scripts.json")

func _approval_id(text: String) -> String:
	return Crypto.new().hmac_digest(HashingContext.HASH_SHA256, approval_key, text.to_utf8_buffer()).hex_encode()

func _load_approved() -> void:
	if approved_loaded:
		return
	approved_loaded = true
	var f := FileAccess.open(_approved_file(), FileAccess.READ)
	if f == null:
		return
	var d = JSON.parse_string(f.get_as_text())
	f.close()
	if typeof(d) == TYPE_DICTIONARY:
		approved_hashes = d

func _remember_approved(text: String) -> void:
	_load_approved()
	approved_hashes[_approval_id(text)] = true
	DirAccess.make_dir_recursive_absolute(_approved_file().get_base_dir())
	var f := FileAccess.open(_approved_file(), FileAccess.WRITE)
	if f != null:
		f.store_string(JSON.stringify(approved_hashes))
		f.close()

func _is_approved(text: String) -> bool:
	_load_approved()
	return approved_hashes.has(_approval_id(text))

## Binary scenes/resources (.scn/.res): approved by their exact bytes — a scene the bridge itself saved (glTF import,
## save_scene to .scn) or one the person said yes to. Any other binary file asks: the text scan cannot read it.
func _bytes_id(b: PackedByteArray) -> String:
	return "b:" + Crypto.new().hmac_digest(HashingContext.HASH_SHA256, approval_key, b).hex_encode()

func _binary_approved(rp: String) -> bool:
	_load_approved()
	return approved_hashes.has(_bytes_id(FileAccess.get_file_as_bytes(rp)))

func _remember_binary(rp: String) -> void:
	_load_approved()
	approved_hashes[_bytes_id(FileAccess.get_file_as_bytes(rp))] = true
	DirAccess.make_dir_recursive_absolute(_approved_file().get_base_dir())
	var f := FileAccess.open(_approved_file(), FileAccess.WRITE)
	if f != null:
		f.store_string(JSON.stringify(approved_hashes))
		f.close()

## S4 (round 3): file types Godot can load that the text scan does not read; filled in by the S4 commit.
## Round-3 S4: fail closed on file types Godot can load that the text scan cannot read (a binary .material or
## .translation can carry a script; .gdc is compiled script; .gdextension loads a native library). They ask, and the
## card cannot show them, so they are never approved by a yes (the bridge's own binary saves stay approved by bytes).
## Plain data (images, sounds, fonts, json, csv, gettext) stays automatic. res://.godot/ is Godot's own cache: it is
## written by imports and exports and is not scanned (an honest gap, named in the review).
const TEXT_SCANNED := ["gd", "tscn", "tres", "gdshader", "gdshaderinc", "cfg"]
const DATA_ONLY := ["png", "jpg", "jpeg", "webp", "svg", "bmp", "tga", "hdr", "exr", "ktx", "ktx2", "dds",
	"ctex", "ctexarray", "ccube", "ccubearray", "ctex3d", "image", "wav", "ogg", "mp3", "oggvorbisstr", "mp3str", "sample",
	"ttf", "otf", "woff", "woff2", "pfb", "pfm", "fnt", "font", "fontdata", "json", "csv", "txt", "po", "pot", "mo"]
var _loadable: PackedStringArray = PackedStringArray()

func _unscanned_type(rp: String) -> bool:
	if rp.begins_with("res://.godot/"):
		return false
	if _loadable.is_empty():
		_loadable = ResourceLoader.get_recognized_extensions_for_type("Resource")
		_loadable.append_array(["gdc", "gde", "gdextension", "scn", "res"])
	var ext := rp.get_extension().to_lower()
	if ext in TEXT_SCANNED or ext in DATA_ONLY or ext in ["scn", "res"]:
		return false   # scn/res: _is_binary_res; text types: scanned
	return _loadable.has(ext)

func _is_binary_res(rp: String) -> bool:
	return rp.get_extension().to_lower() in ["scn", "res"] and not rp.begins_with("res://.godot/")

## Round-3 MUST 3: a yes is tied to what the card showed. Outlaw asks approval_preview for the card; the bridge names the
## files it flags and returns their full text (or says they cannot be shown: binary, too long), and an approval_id =
## HMAC(approval key, "outlaw-approve" + sorted path + SHA-256 of the bytes). Outlaw shows every file whole and sends
## the id back with the person's yes. A gate approves only when every file it flags NOW is in that card's set with the
## same bytes; then it remembers exactly those bytes (the ones it hashed). One id serves one yes; ids live in memory
## only (a restarted bridge asks again). There is no shared per-project cache of flagged lines any more.
const APPROVAL_SHOW_MAX := 12000
const APPROVAL_PENDING_MAX := 16
const APPROVAL_TTL_MS := 1800000
var pending_approvals: Dictionary = {}

func _sha256(b: PackedByteArray) -> String:
	var h := HashingContext.new()
	h.start(HashingContext.HASH_SHA256)
	h.update(b)
	return h.finish().hex_encode()

## [entries]: res:// files the scan flagged, or "node:<Class>" for a node type that needs the person's OK.
func _bundle(entries: Array) -> Dictionary:
	var keys := []
	for e in entries:
		if typeof(e) == TYPE_STRING and not keys.has(e):
			keys.append(e)
	keys.sort()
	var hashes := {}
	var shown := []
	var payload := "outlaw-approve\n"
	var chars := 0
	var showable := not keys.is_empty()
	for k in keys:
		if k.begins_with("node:"):
			hashes[k] = "node"
			payload += k + "\nnode\n"
			shown.append({"path": k, "text": ""})
			continue
		if _ref_path(k) == "" or _has_link(k):
			# Round-3 critic MUST 1: a path the check cannot follow, or one through a link: never approvable.
			hashes[k] = "unfollowable"
			payload += k + "\nunfollowable\n"
			shown.append({"path": k, "unshowable": "not_followable"})
			showable = false
			continue
		if not FileAccess.file_exists(k):
			# A folder (the scan bound) or a file gone meanwhile: nothing a card can show, so nothing to approve.
			hashes[k] = "missing"
			payload += k + "\nmissing\n"
			shown.append({"path": k, "unshowable": "not_a_file"})
			showable = false
			continue
		var b := FileAccess.get_file_as_bytes(k)
		var h := _sha256(b)
		hashes[k] = h
		payload += k + "\n" + h + "\n"
		if _is_binary_res(k) or _unscanned_type(k):
			shown.append({"path": k, "unshowable": "binary"})
			showable = false
			continue
		var t := b.get_string_from_utf8()
		chars += t.length()
		shown.append({"path": k, "text": t})
	if chars > APPROVAL_SHOW_MAX:
		showable = false
		for e in shown:
			e.erase("text")
			if not e.has("unshowable"):
				e["unshowable"] = "too_long"
	var id := Crypto.new().hmac_digest(HashingContext.HASH_SHA256, approval_key, payload.to_utf8_buffer()).hex_encode()
	if showable:
		var now := Time.get_ticks_msec()
		for old in pending_approvals.keys():
			if now - int(pending_approvals[old]["at"]) > APPROVAL_TTL_MS:
				pending_approvals.erase(old)
		while pending_approvals.size() >= APPROVAL_PENDING_MAX:
			var oldest = pending_approvals.keys()[0]
			for kk in pending_approvals:
				if int(pending_approvals[kk]["at"]) < int(pending_approvals[oldest]["at"]):
					oldest = kk
			pending_approvals.erase(oldest)
		pending_approvals[id] = {"files": hashes, "at": now}
	return {"approval_id": id if showable else "", "files": shown, "showable": showable, "chars": chars}

## True when p["approved_id"] is a card this bridge described and every entry flagged now is in it with the same bytes.
## Then those exact bytes are remembered as approved and the id is spent.
func _approve_by_id(p: Dictionary, entries: Array) -> bool:
	var id = p.get("approved_id")
	if typeof(id) != TYPE_STRING or not pending_approvals.has(id) or entries.is_empty():
		return false
	var want: Dictionary = pending_approvals[id]["files"]
	var now_bytes := {}
	for k in entries:
		if typeof(k) != TYPE_STRING or not want.has(k):
			return false
		if k.begins_with("node:"):
			continue
		if not FileAccess.file_exists(k):
			return false
		var b := FileAccess.get_file_as_bytes(k)
		if _sha256(b) != want[k]:
			return false
		now_bytes[k] = b
	pending_approvals.erase(id)
	for k in now_bytes:
		var b: PackedByteArray = now_bytes[k]
		if _is_binary_res(k) or _unscanned_type(k):
			_remember_id(_bytes_id(b))
		else:
			_remember_id(_approval_id(b.get_string_from_utf8()))
	return true

## R6: the autoload card Outlaw showed before the start covers these exact bytes (path + SHA-256, checked again here):
## they count as approved, so the project scan of run/preview/export does not put a second card in front of the person.
## A file whose bytes changed since the card, or a path outside res://, stays as it was (the scan asks).
const AUTOLOAD_YES_LINES_MAX := 256
var autoload_yes: Array = []

func _remember_autoload_yes() -> void:
	for e in autoload_yes:
		var rp: String = e[0]
		var want: String = e[1]
		if not rp.begins_with("res://") or rp.contains("..") or want.length() != 64 or not FileAccess.file_exists(rp):
			continue
		var b := FileAccess.get_file_as_bytes(rp)
		if _sha256(b) != want:
			continue
		if _is_binary_res(rp) or _unscanned_type(rp):
			_remember_id(_bytes_id(b))
		else:
			_remember_id(_approval_id(b.get_string_from_utf8()))
	autoload_yes.clear()

func _remember_id(aid: String) -> void:
	_load_approved()
	approved_hashes[aid] = true
	DirAccess.make_dir_recursive_absolute(_approved_file().get_base_dir())
	var f := FileAccess.open(_approved_file(), FileAccess.WRITE)
	if f != null:
		f.store_string(JSON.stringify(approved_hashes))
		f.close()

func _scan_file(rp: String) -> Dictionary:
	var f := FileAccess.open(rp, FileAccess.READ)
	if f == null:
		return {"kinds": [], "matches": []}
	var t := f.get_as_text()
	f.close()
	if _is_approved(t):
		return {"kinds": [], "matches": [], "approved": true}
	var r := scan_source(t)
	for m in r["matches"]:
		m["file"] = rp
	return r

## True when [rp] or any folder between res:// and it is a symbolic link (Godot follows links; the scan must not trust them).
func _has_link(rp: String) -> bool:
	var rel := rp.trim_prefix("res://")
	var cur := "res://"
	for part in rel.split("/", false):
		var d := DirAccess.open(cur)
		if d == null:
			return false
		d.include_hidden = true
		if d.is_link(part):
			return true
		cur = cur.path_join(part)
	return false

## Round-5 (critic R4 MUST 3) / round 6 (critic R5 MUST 2): every file Godot would load next to [cur], as written
## (raw strings, checked by _ref_path):
## - what Godot itself names: ResourceLoader.get_dependencies() for scenes and resources (it reads the header only and
##   runs nothing; a "uid://…::Type::res://…" entry gives both the uid, resolved through ResourceUID, and its path);
## - every path=, uid= and instance_placeholder= inside a [ext_resource]/[node]/[gd_scene]/[gd_resource]/[sub_resource]
##   tag (spaces around '=', line breaks, an array value inside the tag), and on every [ext_resource line on its own;
## - the code of every script built into a scene or resource (script/source, un-escaped), read like a .gd file;
## - in GDScript: extends / preload / load / ResourceLoader.load* / load_threaded_request with a literal in any spelling
##   Godot 4.7.2 accepts ("…", '…', r"…", R'…', triple quotes), preload(NAME) through a same-file `const NAME = <one
##   literal>`, and every identifier that names a class_name global (ProjectSettings' class list: what Godot itself
##   resolves at run time). Any other preload argument comes back as "preload(…)": it cannot be followed (preload compiles
##   its target as soon as the script loads), so it asks with nothing a card can approve. A computed load(…) runs only
##   when called and is not followed: the honest limit of a text check.
## A uid in a tag that Godot cannot resolve is skipped (the tag's path= is followed instead); anywhere else it asks.
## The REF_* patterns are the same strings as GodotAutoloads.kt (parity test GodotR6RefsTest).
const REF_HEAD := "\\bextends\\s+|\\b(?:preload|load|ResourceLoader\\s*\\.\\s*load\\w*|load_threaded_request)\\s*\\(\\s*"
const REF_LIT := "[rR]?(?:\"{3}[\\s\\S]*?\"{3}|'{3}[\\s\\S]*?'{3}|\"(?:[^\"\\\\\\n]|\\\\[\\s\\S])*\"|'(?:[^'\\\\\\n]|\\\\[\\s\\S])*')"
const REF_CALL_END := "\\s*[,)]"
const REF_PRELOAD := "\\bpreload\\s*\\(\\s*(?:([rR]?(?:\"{6}|'{6}|\"\"|''))\\s*\\)|([A-Za-z_]\\w*)\\s*\\)|)"
const REF_CONST_TAIL := "[ \\t]*(?:[;\\r\\n]|$)"
const REF_EMBED := "\\bscript/source\\s*=\\s*\"((?:[^\"\\\\]|\\\\[\\s\\S])*)\""
const REF_TAG := "\\[\\s*(?:ext_resource|gd_scene|gd_resource|node|sub_resource)\\b(?:[^\\[\\]\"]|\"(?:[^\"\\\\]|\\\\[\\s\\S])*\"|\\[(?:[^\\[\\]\"]|\"(?:[^\"\\\\]|\\\\[\\s\\S])*\")*\\])*\\]"
const REF_EXT_LINE := "(?m)^[ \\t]*\\[ext_resource\\b[^\\n]*"
const REF_ATTR := "\\b(path|uid|instance_placeholder)\\s*=\\s*\"((?:[^\"\\\\]|\\\\[\\s\\S])*)\""
## R7 (critic R6 MUST 1): what Godot's Variant parser loads or builds while it reads a value of project.godot,
## override.cfg or an .import file: Resource("…") loads that file, Object(…, "script": …) builds an object with a
## script. Strings are consumed whole, so these words inside a string never count.
const REF_VALUE := "\\bResource\\s*\\(\\s*(?:\"((?:[^\"\\\\]|\\\\[\\s\\S])*)\"(?:\\s*,\\s*\"((?:[^\"\\\\]|\\\\[\\s\\S])*)\")?)?|\\b(?:Ext|Sub)Resource\\s*\\(|\\bObject\\s*\\(|(\"script\"\\s*:)\\s*(null\\b)?|\"(?:[^\"\\\\]|\\\\[\\s\\S])*\""
## R7 (critic R6 MUST 2): each Godot 4.7.2 data importer and the extension it writes under res://.godot/imported/.
const REF_IMPORTER_OUT := "texture=ctex texture_2d_array=ctexarray texture_3d=ctex3d cubemap_texture=ccube cubemap_array_texture=ccubearray image=image font_data_dynamic=fontdata font_data_bmfont=fontdata font_data_image=fontdata wav=sample oggvorbisstr=oggvorbisstr mp3=mp3str"
var _ref_re := {}

func _re(name: String) -> RegEx:
	if not _ref_re.has(name):
		var pat: String = {"REF_HEAD": REF_HEAD, "REF_LIT": "\\G" + REF_LIT, "REF_CALL_END": "\\G" + REF_CALL_END,
			"REF_PRELOAD": REF_PRELOAD, "REF_CONST_TAIL": "\\G" + REF_CONST_TAIL, "REF_EMBED": REF_EMBED, "REF_TAG": REF_TAG,
			"REF_EXT_LINE": REF_EXT_LINE, "REF_ATTR": REF_ATTR, "REF_VALUE": REF_VALUE, "IDENT": "[A-Za-z_][A-Za-z0-9_]*",
			"SECTION": "^\\[([A-Za-z0-9_./:@-]+)\\]$", "KEYVAL": "^([A-Za-z0-9_./:@-]+)=(.*)$",
				"INPUT_KEYVAL": "^\"((?:[^\"\\\\]|\\\\[\\s\\S])*)\"=(.*)$",
			"QUOTED": "^\"((?:[^\"\\\\]|\\\\[\\s\\S])*)\"$"}[name]
		_ref_re[name] = RegEx.create_from_string(pat)
	return _ref_re[name]

## Do not silently turn a Godot Unicode escape into a different file. The pre-flight decodes it;
## in the bridge retaining the slash makes _ref_path refuse the path (safe if Unicode appears in a run).
func _safe_unescape(raw: String) -> String:
	if raw.contains("\\u") or raw.contains("\\U"):
		return raw
	return raw.c_unescape()

## The literal at [i] in GDScript text: [value (escapes applied unless raw), index after it], or [] when there is none.
func _literal_at(t: String, i: int) -> Array:
	var m := _re("REF_LIT").search(t, i)
	if m == null or m.get_start() != i:
		return []
	var s := m.get_string()
	var raw := s.begins_with("r") or s.begins_with("R")
	if raw:
		s = s.substr(1)
	var q := 3 if (s.begins_with("\"\"\"") or s.begins_with("'''")) else 1
	var inner := s.substr(q, s.length() - 2 * q)
	return [inner if raw else _safe_unescape(inner), m.get_end()]

func _at(name: String, t: String, i: int) -> bool:
	var m := _re(name).search(t, i)
	return m != null and m.get_start() == i

## The value of `const NAME = <one literal>` in [t], or "" when it is anything else.
func _const_literal(t: String, name: String) -> String:
	var d := RegEx.create_from_string("\\bconst\\s+" + name + "\\b[^=\\n]*=\\s*").search(t)
	if d == null:
		return ""
	var lit := _literal_at(t, d.get_end())
	if lit.is_empty() or not _at("REF_CONST_TAIL", t, lit[1]):
		return ""
	return lit[0]

func _code_refs(src: String, classes: Dictionary, out: Array) -> void:
	var norm := normalize_code(src)
	var t: String = norm["text"]
	for h in _re("REF_HEAD").search_all(t):
		var lit := _literal_at(t, h.get_end())
		if lit.is_empty():
			continue
		if not h.get_string().begins_with("extends") and not _at("REF_CALL_END", t, lit[1]):
			continue
		out.append([lit[0], false])
	for m in _re("REF_PRELOAD").search_all(norm["code"]):
		if m.get_string(1) != "":
			continue
		var name := m.get_string(2)
		var v := _const_literal(t, name) if name != "" else ""
		out.append([v if v != "" else "preload(" + (name if name != "" else "…") + ")", false])
	if not classes.is_empty():
		var words := {}
		for m in _re("IDENT").search_all(norm["code"]):
			words[m.get_string()] = true
		for w in words:
			if classes.has(w):
				out.append([classes[w], false])

func _deps_of(cur: String, ext: String, t: String, classes: Dictionary) -> Array:
	var out: Array = []   # [raw, soft]: soft = an unresolvable uid is not a finding (the tag's path= stands for it)
	if ext in ["tscn", "tres", "scn", "res"]:
		for d in ResourceLoader.get_dependencies(cur):
			var parts: PackedStringArray = str(d).split("::")
			if parts.size() >= 2 and parts[0].begins_with("uid://"):
				out.append([parts[0], true])
				out.append([parts[parts.size() - 1], false])
			else:
				out.append([parts[0], false])
	if ext in ["tscn", "tres"]:
		var tags: Array = _re("REF_TAG").search_all(t)
		tags.append_array(_re("REF_EXT_LINE").search_all(t))
		for tag in tags:
			for m in _re("REF_ATTR").search_all(tag.get_string()):
				out.append([_safe_unescape(m.get_string(2)), m.get_string(1) == "uid"])
		for m in _re("REF_EMBED").search_all(t):
			_code_refs(_safe_unescape(m.get_string(1)), classes, out)
	elif ext == "gd":
		_code_refs(t, classes, out)
	return out

## class_name -> script path, as Godot resolves them at run time.
func _global_classes() -> Dictionary:
	var out := {}
	for c in ProjectSettings.get_global_class_list():
		if typeof(c) == TYPE_DICTIONARY and c.has("class") and c.has("path"):
			out[str(c["class"])] = str(c["path"])
	return out

## A raw reference -> the clean res:// path to walk, or "" when the check cannot follow it: relative, user://, an
## absolute or file: path, "..", ".", ":", "\\", or Godot's own cache res://.godot/. A uid resolves through ResourceUID
## ([soft] = an unknown uid is skipped, "-" is returned for it).
func _resolve_ref(raw: String, soft: bool) -> String:
	if raw.begins_with("uid://"):
		var id := ResourceUID.text_to_id(raw)
		if id == ResourceUID.INVALID_ID or not ResourceUID.has_id(id):
			return "-" if soft else ""
		raw = ResourceUID.get_id_path(id)
	return _ref_path(raw)

## Like res_path, but hidden parts are allowed (they are scanned, never trusted); "" for "..", ".", ":", "\\".
func _ref_path(raw: String) -> String:
	if not raw.begins_with("res://"):
		return ""
	var rest := raw.substr(6)
	if rest.contains("\\") or rest.contains(":") or rest.contains("\n") or rest.contains("\r"):
		return ""
	var parts := rest.split("/", false)
	if parts.is_empty():
		return ""
	for part in parts:
		if part == ".." or part == ".":
			return ""
	if parts[0] == ".godot":
		return ""   # R5 MUST 3: Godot's own cache is never a dependency the person can see; it asks
	return "res://" + "/".join(parts)

## Round-5 (critic R4 MUST 1): the dependency graph is walked with a visited set, never cut at a depth: forty nested
## scenes are forty files checked, and a cycle ends because a file is opened once. Past DEP_WALK_MAX files the walk
## stops and ASKS (a flag no card can approve), so a bound never turns into a silent pass.
const DEP_WALK_MAX := 4000

func _scan_scene(rp: String) -> Dictionary:
	var acc := {"kinds": [], "matches": [], "links": [], "files": []}
	var seen := {}
	var classes := {}
	var todo: Array = [rp]
	while not todo.is_empty():
		var cur: String = todo.pop_back()
		if seen.has(cur):
			continue
		seen[cur] = true
		if seen.size() > DEP_WALK_MAX:
			_flag(acc, rp.get_base_dir(), "dynamic", "more than %d dependencies: not all could be checked" % DEP_WALK_MAX)
			break
		if _has_link(cur):
			acc["links"].append(cur)
			_flag(acc, cur, "files", "symbolic link")
			continue
		var ext := cur.get_extension().to_lower()
		if _is_binary_res(cur) or _unscanned_type(cur):
			if not _binary_approved(cur):
				_flag(acc, cur, "dynamic", "binary or unscanned file Godot can load (its code cannot be read)")
			if _is_binary_res(cur) and FileAccess.file_exists(cur):
				for dep in _deps_of(cur, ext, "", {}):   # a binary scene the bridge saved still names its scripts
					var bsub := _resolve_ref(dep[0], dep[1])
					if bsub == "":
						_flag(acc, dep[0], "files", "a reference the check cannot follow: " + _cut(dep[0], 80))
					elif bsub != "-":
						todo.append(bsub)
			continue
		if not FileAccess.file_exists(cur):
			continue
		var r := _scan_file(cur)
		if not r["kinds"].is_empty():
			_merge(acc, r, cur)
		if not (ext in ["tscn", "tres", "gd"]):
			continue
		var f := FileAccess.open(cur, FileAccess.READ)
		if f == null:
			continue
		var t := f.get_as_text()
		f.close()
		if classes.is_empty():
			classes = _global_classes()
			if classes.is_empty():
				classes = {"": ""}   # looked up once; nothing to match
		for dep in _deps_of(cur, ext, t, classes):
			# Round-3 critic MUST 1 / round-5 MUST 3: no reference is ever skipped. A hidden folder is scanned like any
			# other, a linked part is refused, and a path the check cannot follow asks with nothing a card can show.
			var raw: String = dep[0]
			if raw == "":
				continue
			var sub := _resolve_ref(raw, dep[1])
			if sub == "-":
				continue
			if sub == "":
				_flag(acc, raw, "files", "a reference the check cannot follow: " + _cut(raw, 80))
				continue
			var sext := sub.get_extension().to_lower()
			if sext in ["tscn", "tres", "scn", "res", "gd", "gdshader"] or _unscanned_type(sub):
				todo.append(sub)
	acc["kinds"].sort()
	return acc

func _merge(acc: Dictionary, r: Dictionary, fp: String) -> void:
	if not acc["files"].has(fp):
		acc["files"].append(fp)
	for k in r["kinds"]:
		if not acc["kinds"].has(k):
			acc["kinds"].append(k)
	for mm in r["matches"]:
		if acc["matches"].size() < 6:
			acc["matches"].append(mm)

## R7 (critic R6 MUST 1): every "section/key" -> value of a settings-style text (project.godot, override.cfg, an .import
## file), values running over several lines joined: the same reading as GodotAutoloads.settings. Never ConfigFile: its
## parser would itself load the Resource(…) it meets, inside the bridge.
func _settings_values(text: String, import_file: bool = false) -> Variant:
	var out: Array = []
	var section := ""
	var has_section := false
	var paths := {}
	var lines := text.split("\n")
	var i := 0
	while i < lines.size():
		var line: String = lines[i].trim_suffix("\r")
		i += 1
		var t := line.strip_edges()
		if t.is_empty() or t.begins_with(";"):
			continue
		var sec := _re("SECTION").search(t)
		if sec != null and line == t:
			section = sec.get_string(1)
			has_section = true
			continue
		var kv := _re("KEYVAL").search(line)
		var q := _re("INPUT_KEYVAL").search(line) if kv == null and section == "input" and not import_file else null
		if (kv == null and q == null) or (import_file and not has_section):
			return null
		var key: String = kv.get_string(1) if kv != null else ""
		if q != null:
			var encoded := q.get_string(1)
			var ci := 0
			while ci < encoded.length():
				if encoded[ci] == "\\":
					if ci + 1 >= encoded.length() or (encoded[ci + 1] != "\\" and encoded[ci + 1] != "\""):
						return null
					ci += 1
				ci += 1
			var decoded := encoded.c_unescape()
			if decoded.is_empty() or encoded != decoded.replace("\\", "\\\\").replace("\"", "\\\""):
				return null
			var needs_quote := false
			for ch in decoded:
				var code := ch.unicode_at(0)
				if code < 33 or code > 126 or ch in "=\";[]":
					needs_quote = true
			if not needs_quote: return null
			key = decoded
		if import_file and section == "remap" and (key == "path" or key.begins_with("path.")):
			if paths.has(key):
				return null
			paths[key] = true
		var value := kv.get_string(2) if kv != null else q.get_string(2)
		if value.is_empty():
			return null
		var state := _variant_state(value)
		while state == 0 and i < lines.size():
			value += "\n" + lines[i].trim_suffix("\r")
			i += 1
			state = _variant_state(value)
		if state != 1:
			return null
		out.append([key if section == "" else section + "/" + key, value.strip_edges()])
	return out

## -1 invalid, 0 only an open string/compound may continue, 1 one complete Variant.
func _variant_state(s: String) -> int:
	var stack: Array = []
	var quoted := false
	var start := true
	var ended := false
	var i := 0
	while i < s.length():
		var c := s[i]
		if quoted:
			if c == "\\":
				if i + 1 >= s.length():
					return 0
				i += 2
				continue
			if c == "\"":
				quoted = false
				if stack.is_empty():
					ended = true
			i += 1
			continue
		if ended:
			if c == ";":
				return 1
			if not (c == " " or c == "\t" or c == "\r" or c == "\n"):
				return -1
			i += 1
			continue
		if c == "\"":
			quoted = true
			start = false
			i += 1
			continue
		# Godot comments inside compounds too; editor-generated values do not, so refuse to avoid a split read.
		if c == ";":
			return 1 if stack.is_empty() and not start else -1
		if c == "(" or c == "[" or c == "{":
			stack.append(")" if c == "(" else (']' if c == "[" else "}"))
			start = false
			i += 1
			continue
		if c == ")" or c == "]" or c == "}":
			if stack.is_empty() or stack.pop_back() != c:
				return -1
			if stack.is_empty():
				ended = true
			i += 1
			continue
		if stack.is_empty() and (c == " " or c == "\t" or c == "\r" or c == "\n"):
			if not start:
				ended = true
			i += 1
			continue
		if c.unicode_at(0) < 0x20 and c != "\n" and c != "\t":
			return -1
		start = false
		i += 1
	return 0 if quoted or not stack.is_empty() else (-1 if start else 1)

## R7 (critic R6 MUST 1): what one value makes Godot load (Resource paths) and what cannot be followed, as
## GodotAutoloads.valueRefs (same REF_VALUE pattern, parity test).
func _value_refs(value: String) -> Dictionary:
	var paths: Array = []
	var cannot: Array = []
	var obj := false
	var scripted := false
	for m in _re("REF_VALUE").search_all(value):
		var s := m.get_string()
		if s.begins_with("Resource"):
			if m.get_start(1) < 0:
				cannot.append("Resource(…)")
			else:
				paths.append(_safe_unescape(m.get_string(1)))
				if m.get_start(2) >= 0:
					paths.append(_safe_unescape(m.get_string(2)))
		elif s.begins_with("ExtResource") or s.begins_with("SubResource"):
			cannot.append(s.get_slice("(", 0) + "(…)")
		elif s.begins_with("Object"):
			obj = true
		elif m.get_start(3) >= 0 and m.get_start(4) < 0:
			scripted = true
	if obj and scripted:
		cannot.append("Object(… \"script\": …)")
	return {"paths": paths, "cannot": cannot}

var _importer_out := {}

## A remap target that is Godot's own imported data for [importer]: in res://.godot/imported/, its importer's extension.
func _imported_data(importer: String, target: String) -> bool:
	if _importer_out.is_empty():
		for pair in REF_IMPORTER_OUT.split(" ", false):
			_importer_out[pair.get_slice("=", 0)] = pair.get_slice("=", 1)
	if not _importer_out.has(importer) or not target.begins_with("res://.godot/imported/"):
		return false
	var rest := target.substr("res://.godot/imported/".length())
	if rest.is_empty() or rest.contains("/") or rest.contains("\\") or rest.contains(".."):
		return false
	for ch in rest:
		if ch.unicode_at(0) < 0x20:
			return false
	if rest.get_extension().to_lower() != _importer_out[importer]:
		return false
	if rest.get_extension().to_lower() in ["fontdata", "sample", "oggvorbisstr", "mp3str", "translation"]:
		return _safe_binary_import(target, importer)
	return true

## R8: inspect binary resource headers and actual property boundaries. The string table contains "script" even in
## editor-made WAV, font and translation files; its NIL property is harmless, a non-NIL value or Script dependency is not.
## Do not ResourceLoader.load here: parsing a resource would itself execute a script before the guard.
const RSRC_MAX := 67108864
func _rb_has(f: FileAccess, n: int) -> bool:
	return n >= 0 and n <= f.get_length() - f.get_position()

func _rb_u32(f: FileAccess) -> int:
	return f.get_32() if _rb_has(f, 4) else -1

func _rb_str(f: FileAccess) -> Variant:
	var n := _rb_u32(f)
	if n < 0 or n > 1048576 or not _rb_has(f, n):
		return null
	return f.get_buffer(n).get_string_from_utf8().trim_suffix(String.chr(0))

func _rb_skip(f: FileAccess, n: int) -> bool:
	if not _rb_has(f, n):
		return false
	f.seek(f.get_position() + n)
	return true

func _rb_name(f: FileAccess, names: Array) -> Variant:
	var id := _rb_u32(f)
	if id < 0:
		return null
	if id & 0x80000000 != 0:
		var n := id & 0x7fffffff
		if n > 1048576 or not _rb_has(f, n):
			return null
		return f.get_buffer(n).get_string_from_utf8().trim_suffix(String.chr(0))
	return names[id] if id < names.size() else null

func _rb_variant(f: FileAccess, names: Array, fmt: int, real_size: int, depth: int, current_index: int) -> bool:
	if depth > 32:
		return false
	var t := _rb_u32(f)
	match t:
		1, 42, 43: return true
		2, 3, 23: return _rb_skip(f, 4)
		4: return _rb_skip(f, real_size)
		5, 44: return _rb_str(f) != null
		10: return _rb_skip(f, 2 * real_size)
		11, 50: return _rb_skip(f, 4 * real_size)
		12: return _rb_skip(f, 3 * real_size)
		13, 14: return _rb_skip(f, 4 * real_size) # Plane.d / Quaternion.w
		15, 18: return _rb_skip(f, 6 * real_size)
		16: return _rb_skip(f, 9 * real_size)
		17: return _rb_skip(f, 12 * real_size)
		52: return _rb_skip(f, 16 * real_size)
		20: return _rb_skip(f, 16)
		40, 41, 45: return _rb_skip(f, 8)
		46, 51: return _rb_skip(f, 16)
		47: return _rb_skip(f, 12)
		22:
			var n := _rb_u32(f)
			if n < 0: return false
			var amount := (n & 0xffff) + ((n >> 16) & 0x7fff) + (1 if fmt < 3 else 0)
			if amount > 100000: return false
			for j in range(amount):
				if _rb_name(f, names) == null: return false
			return true
		24:
			match _rb_u32(f):
				0: return true
				2:
					var idx := _rb_u32(f)
					return idx >= 0 and idx < current_index
				1, 3: return false # inline/indexed external refs, even if external table count was zero
				_: return false
		26, 30:
			var n := _rb_u32(f)
			if n < 0 or (n & 0x7fffffff) > 100000: return false
			for j in range((n & 0x7fffffff) * (2 if t == 26 else 1)):
				if not _rb_variant(f, names, fmt, real_size, depth + 1, current_index): return false
			return true
		31:
			var n := _rb_u32(f)
			return n >= 0 and _rb_skip(f, n + ((4 - n % 4) % 4))
		32, 33, 36, 48, 49:
			var n := _rb_u32(f)
			var unit := 16 if t == 36 else (8 if t == 48 or t == 49 else 4)
			return n >= 0 and _rb_skip(f, n * unit)
		35, 37, 53:
			var n := _rb_u32(f)
			var unit := 3 if t == 35 else (2 if t == 37 else 4)
			return n >= 0 and _rb_skip(f, n * unit * real_size)
		34:
			var n := _rb_u32(f)
			if n < 0 or n > 100000: return false
			for j in range(n):
				if _rb_str(f) == null: return false
			return true
		_: return false

func _safe_binary_import(path: String, importer: String) -> bool:
	var allowed: Array = []
	match importer:
		"font_data_dynamic", "font_data_bmfont", "font_data_image": allowed = ["FontFile"]
		"wav": allowed = ["AudioStreamWAV"]
		"oggvorbisstr": allowed = ["AudioStreamOggVorbis"]
		"mp3": allowed = ["AudioStreamMP3"]
		"csv_translation": allowed = ["Translation", "OptimizedTranslation"]
	if allowed.is_empty() or _has_link(path) or not FileAccess.file_exists(path):
		return false
	var raw := FileAccess.open(path, FileAccess.READ)
	if raw == null or raw.get_length() < 100 or raw.get_length() > RSRC_MAX:
		return false
	var magic := raw.get_buffer(4).get_string_from_ascii()
	if magic == "RSRC":
		return _safe_binary_stream(raw, allowed)
	if magic != "RSCC":
		return false
	# FileAccess.open_compressed expects GCPF, whereas ResourceLoader uses RSCC. Make a private magic-only
	# wrapper copy and read it as a stream; never ResourceLoader.load the untrusted bytes.
	raw.seek(0)
	var bytes := raw.get_buffer(raw.get_length())
	if bytes.size() < 24 or bytes.decode_u32(4) != 2 or bytes.decode_u32(8) != 4096:
		return false
	var total := bytes.decode_u32(12)
	if total < 4 or total > RSRC_MAX:
		return false
	var count := total / 4096 + 1
	if count > (bytes.size() - 20) / 4:
		return false
	var end := 16 + count * 4
	for i in range(count):
		var size := bytes.decode_u32(16 + i * 4)
		if size <= 0 or size > bytes.size() - end: return false
		end += size
	if end != bytes.size() - 4 or bytes.slice(end).get_string_from_ascii() != "RSCC":
		return false
	for i in range(4):
		bytes[i] = [71, 67, 80, 70][i]  # GCPF
		bytes[end + i] = [71, 67, 80, 70][i]
	var tmp := "user://.outlaw-rsrc-check-" + str(Time.get_ticks_usec()) + "-" + str(randi()) + ".tmp"
	var writer := FileAccess.open(tmp, FileAccess.WRITE)
	if writer == null: return false
	writer.store_buffer(bytes)
	writer.close()
	var f := FileAccess.open_compressed(tmp, FileAccess.READ, FileAccess.COMPRESSION_ZSTD)
	var result := f != null and _safe_binary_stream(f, allowed)
	f = null
	DirAccess.remove_absolute(ProjectSettings.globalize_path(tmp))
	return result

func _safe_binary_stream(f: FileAccess, allowed: Array) -> bool:
	if f.get_length() > RSRC_MAX or _rb_u32(f) != 0 or _rb_u32(f) > 1:
		return false
	var major := _rb_u32(f)
	var minor := _rb_u32(f)
	var fmt := _rb_u32(f)
	if major != 4 or minor < 0 or fmt < 1 or fmt > 6: return false
	if not (_rb_str(f) in allowed): return false
	if not _rb_has(f, 8) or f.get_64() != 0: return false # imported subset has no metadata block
	var flags := _rb_u32(f)
	if flags < 0 or flags & 0xfffffff8 != 0: return false # script class / unknown flags
	if not _rb_skip(f, 8 + 11 * 4): return false # uid + reserved fields
	var count := _rb_u32(f)
	if count < 0 or count > 65536: return false
	var names: Array = []
	for i in range(count):
		var name = _rb_str(f)
		if name == null: return false
		names.append(name)
	if _rb_u32(f) != 0: return false # external resources
	var internal := _rb_u32(f)
	if internal <= 0 or internal > 4096: return false
	var offsets: Array = []
	for i in range(internal):
		if _rb_str(f) == null or not _rb_has(f, 8): return false
		var ofs := f.get_64()
		if ofs < 0 or ofs >= f.get_length(): return false
		offsets.append(ofs)
	var footer := f.get_length() - 4
	if footer < 0: return false
	var at := f.get_position()
	f.seek(footer)
	var footer_ok := f.get_buffer(4).get_string_from_ascii() == "RSRC"
	f.seek(at)
	if not footer_ok: return false
	for index in range(offsets.size()):
		if offsets[index] >= footer or (index > 0 and offsets[index] <= offsets[index - 1]): return false
	var allowed_sub: Array = ["OggPacketSequence"] if allowed == ["AudioStreamOggVorbis"] else []
	for index in range(offsets.size()):
		f.seek(offsets[index])
		var kind = _rb_str(f)
		if kind == null or not (kind in (allowed if index == offsets.size() - 1 else allowed_sub)): return false
		var n := _rb_u32(f)
		if n < 0 or n > 100000: return false
		for j in range(n):
			var prop = _rb_name(f, names)
			if prop == null or not _rb_has(f, 4): return false
			var pos := f.get_position()
			var tag := f.get_32()
			f.seek(pos)
			if prop == "script" and tag != 1: return false
			if not _rb_variant(f, names, fmt, 8 if flags & 4 != 0 else 4, 0, index): return false
		if f.get_position() != (offsets[index + 1] if index + 1 < offsets.size() else footer): return false
	return true

## R7 (critic R6 MUSTs 1 and 2): project.godot, override.cfg and every .import file. A Resource(…) value the scan cannot
## follow, an Object(…) with a script, and an .import remap that is neither Godot's own imported data nor a file in the
## project (which the project scan reads anyway) ask, with nothing a card can approve (the flagged name is not a file).
func _scan_values(acc: Dictionary, fp: String) -> void:
	var text := FileAccess.get_file_as_string(fp)
	var importer := ""
	var targets: Array = []
	var values: Variant = _settings_values(text, fp.ends_with(".import"))
	if values == null:
		_flag(acc, "!cannot:" + fp, "dynamic", "settings syntax cannot be checked")
		return
	for kv in values:
		var r := _value_refs(kv[1])
		for p in r["paths"]:
			if _resolve_ref(p, false) == "":
				_flag(acc, fp + " → Resource(" + _cut(p, 60) + ")", "files", "a value Godot loads that the check cannot follow: " + _cut(p, 80))
		for c in r["cannot"]:
			_flag(acc, fp + " → " + c, "dynamic", "a value that makes Godot load or build code: " + c)
		if fp.ends_with(".import"):
			var q := _re("QUOTED").search(kv[1])
			var plain: bool = q != null
			var val: String = _safe_unescape(q.get_string(1)) if plain else ""
			if kv[0] == "remap/importer":
				importer = val
			elif kv[0] == "remap/path" or kv[0].begins_with("remap/path."):
				targets.append(val if plain else "")
	for t in targets:
		if t != "" and _imported_data(importer, t):
			continue
		if t == "" or _resolve_ref(t, false) == "":
			_flag(acc, fp + " → " + _cut(t, 60), "files", "an import remap the check cannot follow: " + _cut(t, 80))

## Everything a run or an export can execute: every script, scene and resource text in the project (autoloads, plugins
## and scenes loaded at run time included), minus the bridge's own folder and Godot's cache. A flagged file asks once;
## after the person's yes its exact content is remembered (critic r1 MUST-3).
const PROJECT_SCAN_MAX := 3000

func _scan_project() -> Dictionary:
	var acc := {"kinds": [], "matches": [], "files": [], "links": []}
	var stack: Array = ["res://"]
	var seen := 0
	while not stack.is_empty():
		var dir: String = stack.pop_back()
		var d := DirAccess.open(dir)
		if d == null:
			continue
		# Hidden folders and files are scanned too: a scene can load res://.x/evil.gd (r2 critic).
		d.include_hidden = true
		for sub in d.get_directories():
			var sp := dir.path_join(sub)
			if _protected(sp):
				continue
			if d.is_link(sub):
				acc["links"].append(sp)   # Godot follows links; the scan never does: refused outright (r2 critic MUST)
				continue
			stack.append(sp)
		for fn in d.get_files():
			var fp := dir.path_join(fn)
			if d.is_link(fn):
				acc["links"].append(fp)
				continue
			var ext := fn.get_extension().to_lower()
			if fp == "res://project.godot" or fp == "res://override.cfg" or ext == "import":
				_scan_values(acc, fp)
			if ext == "translation":
				seen += 1
				if not _safe_binary_import(fp, "csv_translation"):
					_flag(acc, "!cannot:" + fp, "dynamic", "translation resource cannot be checked")
				continue
			if ext in ["fontdata", "sample", "oggvorbisstr", "mp3str"]:
				seen += 1
				var imp_kind: String = {"fontdata": "font_data_dynamic", "sample": "wav", "oggvorbisstr": "oggvorbisstr", "mp3str": "mp3"}[ext]
				if not _safe_binary_import(fp, imp_kind):
					_flag(acc, "!cannot:" + fp, "dynamic", "imported resource cannot be checked")
				continue
			if _is_binary_res(fp) or _unscanned_type(fp):
				# Binary scenes/resources and other loadable types the text scan cannot read (S4) can carry code: they
				# ask, unless the bridge saved these exact bytes itself.
				seen += 1
				if not _binary_approved(fp):
					_flag(acc, fp, "dynamic", "binary or unscanned file Godot can load (its code cannot be read)")
				continue
			if not (ext in TEXT_SCANNED):
				continue
			seen += 1
			if seen > PROJECT_SCAN_MAX:
				# Fail closed: past the bound, ask rather than run files nobody scanned.
				_flag(acc, dir, "dynamic", "more than %d files: not all could be checked" % PROJECT_SCAN_MAX)
				stack.clear()
				break
			if fp == "res://export_presets.cfg":
				continue
			if ext in ["tscn", "tres", "gd"]:
				# R5 MUST 3: a project file that names something outside the project (user://, an absolute or relative
				# path, res://.godot/, "..") would load it at run time without it ever being scanned: it asks.
				var ft := FileAccess.get_file_as_string(fp)
				for dep in _deps_of(fp, ext, ft, {}):
					if dep[0] != "" and _resolve_ref(dep[0], dep[1]) == "":
						_flag(acc, dep[0], "files", "a reference the check cannot follow: " + _cut(dep[0], 80))
			var r := _scan_file(fp)
			if r["kinds"].is_empty():
				continue
			acc["files"].append(fp)
			for k in r["kinds"]:
				if not acc["kinds"].has(k):
					acc["kinds"].append(k)
			for m in r["matches"]:
				if acc["matches"].size() < 8:
					acc["matches"].append(m)
	acc["kinds"].sort()
	return acc

func _flag(acc: Dictionary, fp: String, kind: String, text: String) -> void:
	if not acc["files"].has(fp):
		acc["files"].append(fp)
	if not acc["kinds"].has(kind):
		acc["kinds"].append(kind)
	if acc["matches"].size() < 8:
		acc["matches"].append({"kind": kind, "line": 0, "text": text, "file": fp})

## Before a run, a preview or an export: refuse flagged code until the person says yes; their yes is remembered.
## A symbolic link anywhere in the project is refused even after a yes: the scan cannot vouch for what it points at.
func _guard_project(p: Dictionary, what: String) -> Dictionary:
	var sr := _scan_project()
	if not sr["links"].is_empty():
		return _err("unsafe_path", what + " refused: the project holds symbolic links (" + ", ".join(sr["links"].slice(0, 5)) + "); remove them first")
	if sr["kinds"].is_empty():
		return {}
	if _approve_by_id(p, sr["files"]):
		return {}
	return _approval(sr["kinds"], sr["matches"], what + " runs project code that needs your OK (" + ", ".join(sr["files"].slice(0, 5)) + ")", sr["files"])

## Invisible marks a chat app slips into code (U+200B–U+200F, U+2060, U+FEFF), NBSP, curly quotes.
func sanitize_code(code: String) -> String:
	var out := code
	for c in [0x200B, 0x200C, 0x200D, 0x200E, 0x200F, 0x2060, 0xFEFF]:
		out = out.replace(char(c), "")
	out = out.replace(char(0x00A0), " ")
	out = out.replace(char(0x201C), "\"").replace(char(0x201D), "\"")
	out = out.replace(char(0x2018), "'").replace(char(0x2019), "'")
	return out

## Parse-checks GDScript in a THROWAWAY child process, never in this one (critic r1 MUST-1). Measured on Godot 4.7.2:
## every compile — GDScript.reload(), --check-only, even with --editor — runs static initialisers (_static_init,
## static var = f()), so a compile in the bridge would run agent code next to the token. The child gets no token
## (environment cleared, token file deleted), only the project; it is killed at PARSE_TIMEOUT_MS. It only ever sees
## code that passed the scan or the person's yes. class_name is blanked in the copy (it would clash with the file).
const PARSE_TIMEOUT_MS := 20000

func parse_check(code: String) -> Dictionary:
	var re := RegEx.new()
	re.compile("(?m)^class_name\\s+\\w+.*$")
	job_seq += 1
	var tmp := work_dir.path_join("parse-%d.gd" % job_seq)
	var logp := work_dir.path_join("parse-%d.log" % job_seq)
	var f := FileAccess.open(tmp, FileAccess.WRITE)
	if f == null:
		return {"ok": false, "errors": ["could not write the parse copy"]}
	f.store_string(re.sub(code, "", true))
	f.close()
	var pid := OS.create_process(exe, PackedStringArray(["--headless", "--path", project_dir, "--log-file", logp,
		"--check-only", "--script", tmp]))
	if pid <= 0:
		DirAccess.remove_absolute(tmp)
		return {"ok": false, "errors": ["could not start the parse check"]}
	var deadline := Time.get_ticks_msec() + PARSE_TIMEOUT_MS
	while OS.is_process_running(pid) and Time.get_ticks_msec() < deadline:
		OS.delay_msec(25)
	var timed_out := OS.is_process_running(pid)
	if timed_out:
		OS.kill(pid)
	var code_rc := -1 if timed_out else OS.get_process_exit_code(pid)
	var errs: Array = []
	var lf := FileAccess.open(logp, FileAccess.READ)
	if lf != null:
		for l in lf.get_as_text().split("\n", false):
			var t := l.strip_edges()
			if t.begins_with("SCRIPT ERROR") or t.contains("Parse Error") or (t.begins_with("ERROR") and not t.contains("leaked")):
				errs.append(t.replace(tmp, "<script>").substr(0, 300))
		lf.close()
	DirAccess.remove_absolute(tmp)
	DirAccess.remove_absolute(logp)
	if timed_out:
		errs.append("the parse check took longer than %d s (an endless loop in a static initialiser?)" % (PARSE_TIMEOUT_MS / 1000))
	for e in errs.slice(0, 20):
		_out("error", "[parse] " + e)
	return {"ok": code_rc == 0 and not timed_out, "errors": errs.slice(0, 20)}

# --------------------------------------------------------------------------------------- helpers
func _need_scene() -> String:
	if scene_root == null or not is_instance_valid(scene_root):
		return "no scene open: open_scene or create_scene first"
	return ""

func _node(p) -> Node:
	if scene_root == null:
		return null
	if p == null or (typeof(p) == TYPE_STRING and (p == "" or p == ".")):
		return scene_root
	if typeof(p) != TYPE_STRING:
		return null
	if p.begins_with("/"):
		return null
	return scene_root.get_node_or_null(NodePath(p))

func _rel(n: Node) -> String:
	return "." if n == scene_root else str(scene_root.get_path_to(n))

func _node_class_ok(t) -> String:
	if typeof(t) != TYPE_STRING or not ClassDB.class_exists(t):
		return "unknown class"
	if not ClassDB.is_parent_class(t, "Node") or not ClassDB.can_instantiate(t):
		return "not a node class that can be created"
	if t.begins_with("Editor"):
		return "editor classes are not available here"
	return ""

func _set_owner_rec(n: Node, owner_node: Node) -> void:
	for c in n.get_children():
		if c.owner == null:
			c.owner = owner_node
		if c.scene_file_path == "":
			_set_owner_rec(c, owner_node)

func _vec(v) -> Variant:
	match typeof(v):
		TYPE_VECTOR2, TYPE_VECTOR2I:
			return [v.x, v.y]
		TYPE_VECTOR3, TYPE_VECTOR3I:
			return [snappedf(v.x, 0.0001), snappedf(v.y, 0.0001), snappedf(v.z, 0.0001)]
	return null

## Round-5 (critic R4 MUST 2): agent text never reaches str_to_var unchecked. str_to_var builds objects
## (Resource("res://…") loads a file, Object(…) can set a script), so a text value is first read token by token:
## only numbers, quoted strings, &"names", true/false/null/inf/nan, the plain math types below and [ ] { } , : ( ) pass;
## any other word (Resource, Object, ExtResource, NodePath, a class name…) and any other mark refuse the value. What
## str_to_var then returns is checked again: no Object anywhere inside it.
const PLAIN_WORDS := ["true", "false", "null", "inf", "inf_neg", "nan", "Vector2", "Vector2i", "Vector3", "Vector3i",
	"Vector4", "Vector4i", "Rect2", "Rect2i", "Color", "Quaternion", "Plane", "AABB", "Basis", "Transform2D", "Transform3D"]
const PLAIN_TYPES := [TYPE_NIL, TYPE_BOOL, TYPE_INT, TYPE_FLOAT, TYPE_STRING, TYPE_STRING_NAME, TYPE_VECTOR2, TYPE_VECTOR2I,
	TYPE_VECTOR3, TYPE_VECTOR3I, TYPE_VECTOR4, TYPE_VECTOR4I, TYPE_RECT2, TYPE_RECT2I, TYPE_COLOR, TYPE_QUATERNION,
	TYPE_PLANE, TYPE_AABB, TYPE_BASIS, TYPE_TRANSFORM2D, TYPE_TRANSFORM3D]
var _plain_re: RegEx = null

## [value, true] when [text] is a plain value literal (see above), else [null, false]. Never builds an object.
func plain_value(text: String) -> Array:
	if _plain_re == null:
		_plain_re = RegEx.create_from_string("\\G(?:(\\s+)|(&?\"(?:[^\"\\\\]|\\\\.)*\")|([0-9][0-9_]*(?:\\.[0-9_]*)?(?:[eE][-+]?[0-9_]+)?|\\.[0-9][0-9_]*(?:[eE][-+]?[0-9_]+)?|0x[0-9a-fA-F_]+|0b[01_]+)(?![A-Za-z0-9_])|([A-Za-z_][A-Za-z0-9_]*)|([\\[\\]{}(),:+-]))")
	var i := 0
	var n := text.length()
	if n > 65536:
		return [null, false]
	while i < n:
		var m := _plain_re.search(text, i)
		if m == null or m.get_start() != i or m.get_end() <= i:
			return [null, false]
		var word := m.get_string(4)
		if word != "" and not (word in PLAIN_WORDS):
			return [null, false]
		i = m.get_end()
	var v = str_to_var(text)
	if not _is_plain(v):
		return [null, false]
	return [v, true]

func _is_plain(v) -> bool:
	var t := typeof(v)
	if t == TYPE_ARRAY:
		for e in v:
			if not _is_plain(e):
				return false
		return true
	if t == TYPE_DICTIONARY:
		for k in v:
			if not _is_plain(k) or not _is_plain(v[k]):
				return false
		return true
	return t in PLAIN_TYPES

## JSON value -> the property's type. A text value is read by plain_value (above), never by str_to_var alone;
## [x, y(, z, w)] fill vectors/colours; "#rrggbb" is a colour; "res://…" loads a project resource only after its whole
## dependency graph is scanned (_scan_scene); {"new": "BoxMesh", "properties": {...}} creates a resource (Resource
## subclasses only, never a script), its properties coerced by these same rules.
func coerce(old, value) -> Array:
	var t := typeof(old)
	if typeof(value) == TYPE_DICTIONARY and value.has("new"):
		var cls = value["new"]
		if typeof(cls) != TYPE_STRING or not ClassDB.class_exists(cls) or not ClassDB.is_parent_class(cls, "Resource") \
				or not ClassDB.can_instantiate(cls) or cls in ["GDScript", "Script", "GDExtension", "CSharpScript"] or cls.begins_with("Editor"):
			return [null, "cannot create resource " + str(cls)]
		var res: Resource = ClassDB.instantiate(cls)
		var props = value.get("properties", {})
		if typeof(props) == TYPE_DICTIONARY:
			for k in props:
				if str(k) == "script":
					return [null, "script cannot be set this way"]
				var r := coerce(res.get(k), props[k])
				if r[1] != "":
					return r
				res.set(k, r[0])
		return [res, ""]
	if typeof(value) == TYPE_STRING and value.begins_with("res://"):
		if t == TYPE_STRING or t == TYPE_STRING_NAME or t == TYPE_NODE_PATH:
			return [value, ""]
		var rp := res_path(value)
		if rp == "" or not ResourceLoader.exists(rp):
			return [null, "no such resource " + value]
		if rp.get_extension() == "gd":
			return [null, "use attach_script for scripts"]
		var sr := _scan_scene(rp)
		if not sr.get("links", []).is_empty():
			return [null, "unsafe_path: a symbolic link"]
		if not sr["kinds"].is_empty():
			return [null, "needs_approval"]
		return [load(rp), ""]
	if typeof(value) == TYPE_ARRAY:
		var a: Array = value
		match t:
			TYPE_VECTOR2:
				if a.size() >= 2: return [Vector2(a[0], a[1]), ""]
			TYPE_VECTOR2I:
				if a.size() >= 2: return [Vector2i(a[0], a[1]), ""]
			TYPE_VECTOR3:
				if a.size() >= 3: return [Vector3(a[0], a[1], a[2]), ""]
			TYPE_VECTOR3I:
				if a.size() >= 3: return [Vector3i(a[0], a[1], a[2]), ""]
			TYPE_VECTOR4:
				if a.size() >= 4: return [Vector4(a[0], a[1], a[2], a[3]), ""]
			TYPE_COLOR:
				if a.size() >= 3: return [Color(a[0], a[1], a[2], a[3] if a.size() > 3 else 1.0), ""]
			TYPE_QUATERNION:
				if a.size() >= 4: return [Quaternion(a[0], a[1], a[2], a[3]), ""]
		return [value, ""]
	if typeof(value) == TYPE_STRING and t == TYPE_COLOR and value.begins_with("#"):
		return [Color.html(value), ""]
	if typeof(value) == TYPE_STRING and (t == TYPE_STRING or t == TYPE_STRING_NAME):
		# A quoted literal ("Pv2") is read as the text inside the quotes; any other text is the text itself.
		if value.length() >= 2 and value.begins_with("\"") and value.ends_with("\""):
			var q := plain_value(value)
			if q[1] and typeof(q[0]) == TYPE_STRING:
				return [q[0], ""]
		return [value, ""]
	if typeof(value) == TYPE_STRING and t != TYPE_NODE_PATH:
		var pv := plain_value(value)
		if pv[1] and pv[0] != null:
			return [pv[0], ""]
		if t != TYPE_NIL:
			return [null, "only plain values: numbers, true/false, text, Vector2/3/4, Rect2, Color, and lists of them"]
	if t == TYPE_INT and typeof(value) == TYPE_FLOAT:
		return [int(value), ""]
	if t == TYPE_NODE_PATH and typeof(value) == TYPE_STRING:
		return [NodePath(value), ""]
	return [value, ""]

# -------------------------------------------------------------------------------------- commands
## For the approval card (round-3 MUST 3): what a run/preview/export ({scope: "project"}) or an edit ({paths: [res://…],
## nodes: [Class]}) would need the person's OK for, every flagged file in full (or why it cannot be shown), and the
## approval_id the yes must send back. Runs nothing, loads nothing.
func _cmd_approval_preview(p: Dictionary) -> Dictionary:
	var kinds := []
	var files := []
	var links := []
	if p.get("scope", "") == "project":
		var sr := _scan_project()
		links = sr["links"]
		kinds = sr["kinds"]
		files = sr["files"]
	else:
		var paths = p.get("paths", [])
		if typeof(paths) == TYPE_ARRAY:
			for raw in paths:
				var rp := res_path(raw)
				if rp == "" or not FileAccess.file_exists(rp):
					continue
				var sr := _scan_scene(rp)
				links.append_array(sr.get("links", []))
				for k in sr["kinds"]:
					if not kinds.has(k):
						kinds.append(k)
				for f in sr.get("files", []):
					if not files.has(f):
						files.append(f)
		var nodes = p.get("nodes", [])
		if typeof(nodes) == TYPE_ARRAY:
			for t in nodes:
				if str(t) in ["HTTPRequest"]:
					files.append("node:" + str(t))
					if not kinds.has("network"):
						kinds.append("network")
	if not links.is_empty():
		return _err("unsafe_path", "symbolic links in the project (" + ", ".join(links.slice(0, 5)) + "); remove them first")
	if files.is_empty():
		return _ok({"approval_id": "", "files": [], "kinds": [], "showable": false})
	var b := _bundle(files)
	kinds.sort()
	b["kinds"] = kinds
	return _ok(b)

func _cmd_ping(p: Dictionary) -> Dictionary:
	# proof = HMAC-SHA256(token, "outlaw-ping:" + nonce): Outlaw checks it, so a program squatting the port is not trusted.
	var nonce = p.get("nonce", "")
	var proof := ""
	if typeof(nonce) == TYPE_STRING and nonce.length() >= 8 and nonce.length() <= 128:
		proof = Crypto.new().hmac_digest(HashingContext.HASH_SHA256, token.to_utf8_buffer(), ("outlaw-ping:" + nonce).to_utf8_buffer()).hex_encode()
	return _ok({"proof": proof, "godot": Engine.get_version_info()["string"], "addon": VERSION, "protocol": PROTOCOL,
		"mode": "headless", "project": str(ProjectSettings.get_setting("application/config/name", "")),
		"scene": scene_path if scene_root != null else null, "can_screenshot": render_ok,
		"memory_mb": snappedf(OS.get_static_memory_usage() / 1048576.0, 0.1)})

func _cmd_project_info(p: Dictionary) -> Dictionary:
	var files: Array = []
	_walk("res://", files, int(p.get("limit", 300)))
	return _ok({"name": str(ProjectSettings.get_setting("application/config/name", "")),
		"main_scene": str(ProjectSettings.get_setting("application/run/main_scene", "")),
		"renderer": str(ProjectSettings.get_setting("rendering/renderer/rendering_method", "")),
		"godot": Engine.get_version_info()["string"], "scene": scene_path if scene_root != null else null,
		"files": files, "dir": project_dir})

func _walk(dir: String, out: Array, limit: int) -> void:
	var d := DirAccess.open(dir)
	if d == null:
		return
	d.list_dir_begin()
	var name := d.get_next()
	while name != "" and out.size() < limit:
		if not name.begins_with("."):
			var full := dir.path_join(name) if dir != "res://" else "res://" + name
			if d.current_is_dir():
				if full != BRIDGE_DIR and not FileAccess.file_exists(full.path_join(".gdignore")):
					_walk(full, out, limit)
			elif not name.ends_with(".import") and not name.ends_with(".uid"):
				out.append(full)
		name = d.get_next()
	d.list_dir_end()

func _cmd_scene_tree(p: Dictionary) -> Dictionary:
	var e := _need_scene()
	if e != "":
		return _ok({"scene": null, "nodes": []})
	var limit := clampi(int(p.get("limit", 200)), 1, 1000)
	var nodes: Array = []
	_tree(scene_root, 0, nodes, limit)
	return _ok({"scene": scene_path, "nodes": nodes, "truncated": nodes.size() >= limit, "can_undo": undo.has_undo()})

func _tree(n: Node, depth: int, out: Array, limit: int) -> void:
	if out.size() >= limit:
		return
	var item := {"path": _rel(n), "name": str(n.name), "type": n.get_class(), "depth": depth,
		"children": n.get_child_count()}
	var s = n.get_script()
	if s != null:
		item["script"] = s.resource_path
	if n.scene_file_path != "" and n != scene_root:
		item["instance"] = n.scene_file_path
	if n is Node3D:
		item["position"] = _vec(n.position)
	elif n is Node2D:
		item["position"] = _vec(n.position)
	elif n is Control:
		item["position"] = _vec(n.position)
		item["size"] = _vec(n.size)
	out.append(item)
	if n.scene_file_path != "" and n != scene_root:
		return  # an instanced scene: its insides belong to its own file
	for c in n.get_children():
		_tree(c, depth + 1, out, limit)

func _close_scene() -> void:
	if scene_root != null and is_instance_valid(scene_root):
		scene_root.free()
	scene_root = null
	scene_path = ""
	undo.clear_history(false)

func _cmd_create_scene(p: Dictionary) -> Dictionary:
	var rp := res_path(p.get("path"))
	if rp == "" or not (rp.get_extension() in SCENE_EXT):
		return _err("bad_path", "path must be res://…/name.tscn inside the project")
	if _protected(rp):
		return _err("protected", "the bridge's own folder is off limits")
	if FileAccess.file_exists(rp) and not p.get("overwrite", false):
		return _err("exists", "that scene already exists (open_scene, or overwrite: true)")
	var t = p.get("root_type", "Node3D")
	var ce := _node_class_ok(t)
	if ce != "":
		return _err("bad_type", str(t) + ": " + ce)
	var root: Node = ClassDB.instantiate(t)
	root.name = str(p.get("root_name", rp.get_file().get_basename().to_pascal_case()))
	DirAccess.make_dir_recursive_absolute(ProjectSettings.globalize_path(rp.get_base_dir()))
	var ps := PackedScene.new()
	ps.pack(root)
	var err := ResourceSaver.save(ps, rp)
	if err != OK:
		root.free()
		return _err("save_failed", "could not save (error %d): disk full?" % err)
	if _is_binary_res(rp):
		_remember_binary(rp)   # a new empty scene of a built-in type
	_close_scene()
	scene_root = root
	scene_path = rp
	return _ok({"path": rp, "root": str(root.name), "type": t})

func _cmd_open_scene(p: Dictionary) -> Dictionary:
	var rp := res_path(p.get("path"))
	if rp == "" or not (rp.get_extension() in SCENE_EXT) or not FileAccess.file_exists(rp):
		return _err("not_found", "no such scene in the project")
	var sr := _scan_scene(rp)
	if not sr.get("links", []).is_empty():
		return _err("unsafe_path", "this scene uses symbolic links (" + ", ".join(sr["links"].slice(0, 5)) + "); remove them first")
	if not sr["kinds"].is_empty() and not _approve_by_id(p, sr["files"]):
		return _approval(sr["kinds"], sr["matches"], "this scene's scripts use APIs that need your OK", sr["files"])
	var ps = ResourceLoader.load(rp, "PackedScene", ResourceLoader.CACHE_MODE_IGNORE)
	if ps == null or not (ps is PackedScene):
		return _err("load_failed", "Godot could not load it; see read_output")
	var root: Node = ps.instantiate(PackedScene.GEN_EDIT_STATE_INSTANCE)
	if root == null:
		return _err("load_failed", "Godot could not instance it; see read_output")
	_close_scene()
	scene_root = root
	scene_path = rp
	return _ok({"path": rp, "root": str(root.name), "type": root.get_class(), "nodes": _count(root)})

func _count(n: Node) -> int:
	var c := 1
	for k in n.get_children():
		c += _count(k)
	return c

func _cmd_save_scene(p: Dictionary) -> Dictionary:
	var e := _need_scene()
	if e != "":
		return _err("no_scene", e)
	var target := scene_path
	if p.has("path"):
		target = res_path(p.get("path"))
		if target == "" or not (target.get_extension() in SCENE_EXT) or _protected(target):
			return _err("bad_path", "path must be res://…/name.tscn inside the project")
	return _save_to(target)

func _save_to(target: String) -> Dictionary:
	var ps := PackedScene.new()
	var err := ps.pack(scene_root)
	if err != OK:
		return _err("pack_failed", "could not pack the scene (error %d)" % err)
	DirAccess.make_dir_recursive_absolute(ProjectSettings.globalize_path(target.get_base_dir()))
	err = ResourceSaver.save(ps, target)
	if err != OK:
		return _err("save_failed", "could not save (error %d): disk full?" % err)
	if _is_binary_res(target):
		_remember_binary(target)   # the open scene was scanned (or approved) before it was opened
	scene_path = target
	return _ok({"path": target, "nodes": _count(scene_root)})

func _cmd_add_node(p: Dictionary) -> Dictionary:
	var e := _need_scene()
	if e != "":
		return _err("no_scene", e)
	var parent := _node(p.get("parent", "."))
	if parent == null:
		return _err("not_found", "no such parent node")
	var node: Node = null
	if p.has("scene"):
		var sp := res_path(p.get("scene"))
		if sp == "" or not (sp.get_extension() in SCENE_EXT) or not FileAccess.file_exists(sp):
			return _err("not_found", "no such scene to instance")
		if sp == scene_path:
			return _err("bad_scene", "a scene cannot contain itself")
		var sr := _scan_scene(sp)
		if not sr.get("links", []).is_empty():
			return _err("unsafe_path", "that scene uses symbolic links; remove them first")
		if not sr["kinds"].is_empty() and not _approve_by_id(p, sr["files"]):
			return _approval(sr["kinds"], sr["matches"], "that scene's scripts use APIs that need your OK", sr["files"])
		var ps = ResourceLoader.load(sp, "PackedScene", ResourceLoader.CACHE_MODE_REUSE)
		if ps == null:
			return _err("load_failed", "could not load that scene")
		node = ps.instantiate(PackedScene.GEN_EDIT_STATE_INSTANCE)
	else:
		var t = p.get("type", "Node3D")
		var ce := _node_class_ok(t)
		if ce != "":
			return _err("bad_type", str(t) + ": " + ce)
		if t in ["HTTPRequest"] and not _approve_by_id(p, ["node:" + str(t)]):
			return _approval(["network"], [{"kind": "network", "text": t}], "a network node needs your OK", ["node:" + str(t)])
		node = ClassDB.instantiate(t)
	if p.has("name"):
		node.name = str(p["name"]).validate_node_name()
	var props = p.get("properties", {})
	if typeof(props) == TYPE_DICTIONARY:
		for k in props:
			var r := _apply_prop_direct(node, str(k), props[k])
			if r == "needs_approval":
				var rf := _resource_files(props[k])
				if _approve_by_id(p, rf):
					r = _apply_prop_direct(node, str(k), props[k])   # now approved by its exact bytes: the scan passes
				else:
					node.free()
					return _approval(["files"], [], "that resource needs your OK", rf)
			if r != "":
				node.free()
				return _err("bad_property", str(k) + ": " + r)
	undo.create_action("Outlaw: add " + str(node.name))
	undo.add_do_method(parent.add_child.bind(node, true))
	undo.add_do_method(node.set_owner.bind(scene_root))
	undo.add_do_method(_set_owner_rec.bind(node, scene_root))
	undo.add_do_reference(node)
	undo.add_undo_method(parent.remove_child.bind(node))
	undo.commit_action()
	return _ok({"path": _rel(node), "name": str(node.name), "type": node.get_class()})

func _apply_prop_direct(n: Object, prop: String, value) -> String:
	if prop == "script" or prop.begins_with("script:"):
		return "use attach_script"
	var old = n.get_indexed(NodePath(prop))
	if old == null and not (prop.get_slice(":", 0) in _prop_names(n)):
		return "no such property"
	var r := coerce(old, value)
	if r[1] != "":
		return r[1]
	n.set_indexed(NodePath(prop), r[0])
	return ""

func _prop_names(o: Object) -> Array:
	var out: Array = []
	for d in o.get_property_list():
		out.append(d["name"])
	return out

func _cmd_set_property(p: Dictionary) -> Dictionary:
	var e := _need_scene()
	if e != "":
		return _err("no_scene", e)
	var n := _node(p.get("node", "."))
	if n == null:
		return _err("not_found", "no such node")
	var prop = p.get("property")
	if typeof(prop) != TYPE_STRING or prop == "":
		return _err("bad_property", "property (a string) is required")
	if prop == "script" or prop.begins_with("script:"):
		return _err("bad_property", "use attach_script")
	var np := NodePath(prop)
	var old = n.get_indexed(np)
	if old == null and not (prop.get_slice(":", 0) in _prop_names(n)):
		return _err("bad_property", "no such property on " + n.get_class())
	var r := coerce(old, p.get("value"))
	if r[1] == "needs_approval":
		var rf := _resource_files(p.get("value"))
		if not _approve_by_id(p, rf):
			return _approval(["files"], [], "that resource needs your OK", rf)
		r = coerce(old, p.get("value"))   # approved by its exact bytes: the scan passes and it loads
	if r[1] != "":
		return _err("bad_value", r[1])
	undo.create_action("Outlaw: set " + prop)
	undo.add_do_method(n.set_indexed.bind(np, r[0]))
	undo.add_undo_method(n.set_indexed.bind(np, old))
	undo.commit_action()
	return _ok({"node": _rel(n), "property": prop, "value": var_to_str(n.get_indexed(np)).substr(0, 300)})

func _cmd_remove_node(p: Dictionary) -> Dictionary:
	var e := _need_scene()
	if e != "":
		return _err("no_scene", e)
	var n := _node(p.get("node"))
	if n == null or n == scene_root:
		return _err("not_found", "no such node (the root cannot be removed)")
	var parent := n.get_parent()
	var idx := n.get_index()
	var path := _rel(n)
	undo.create_action("Outlaw: remove " + str(n.name))
	undo.add_do_method(parent.remove_child.bind(n))
	undo.add_undo_method(parent.add_child.bind(n, true))
	undo.add_undo_method(parent.move_child.bind(n, idx))
	undo.add_undo_reference(n)
	undo.commit_action()
	return _ok({"removed": path})

func _cmd_rename_node(p: Dictionary) -> Dictionary:
	var e := _need_scene()
	if e != "":
		return _err("no_scene", e)
	var n := _node(p.get("node"))
	if n == null:
		return _err("not_found", "no such node")
	var new_name := str(p.get("name", "")).validate_node_name()
	if new_name == "":
		return _err("bad_name", "name is required")
	var old := str(n.name)
	undo.create_action("Outlaw: rename")
	undo.add_do_property(n, "name", new_name)
	undo.add_undo_property(n, "name", old)
	undo.commit_action()
	return _ok({"path": _rel(n), "name": str(n.name)})

func _cmd_move_node(p: Dictionary) -> Dictionary:
	var e := _need_scene()
	if e != "":
		return _err("no_scene", e)
	var n := _node(p.get("node"))
	var np := _node(p.get("parent", "."))
	if n == null or np == null or n == scene_root:
		return _err("not_found", "no such node or parent")
	if n == np or n.is_ancestor_of(np):
		return _err("bad_parent", "a node cannot go inside itself")
	var op := n.get_parent()
	var oi := n.get_index()
	undo.create_action("Outlaw: move")
	undo.add_do_method(n.reparent.bind(np, false))
	undo.add_do_method(_reown.bind(n))
	undo.add_undo_method(n.reparent.bind(op, false))
	undo.add_undo_method(op.move_child.bind(n, oi))
	undo.add_undo_method(_reown.bind(n))
	undo.commit_action()
	if p.has("index"):
		np.move_child(n, int(p["index"]))
	return _ok({"path": _rel(n)})

func _reown(n: Node) -> void:
	n.owner = scene_root
	_set_owner_rec(n, scene_root)

func _cmd_write_file(p: Dictionary) -> Dictionary:
	var content = p.get("content")
	if typeof(content) != TYPE_STRING:
		return _err("bad_content", "content (a string) is required")
	if content.length() > MAX_LINE:
		return _err("too_large", "file over 1 MB")
	var raw = p.get("path")
	var rp := res_path(raw)
	var approved: bool = p.get("approved", false)
	if rp == "":
		# outside res:// (user://, absolute, "..", hidden): only with the person's OK
		if not approved:
			return _approval(["outside_project"], [{"kind": "outside_project", "text": str(raw).substr(0, 120)}],
				"writing outside the project needs your OK")
		if typeof(raw) != TYPE_STRING:
			return _err("bad_path", "bad path")
		return _write_text(raw, content, {})
	if _protected(rp):
		return _err("protected", "the bridge's own folder is off limits")
	if _has_link(rp):
		return _err("unsafe_path", "that path goes through a symbolic link; write inside the project's own folders")
	if rp in PROTECTED_FILES and not approved:
		return _approval(["project_settings"], [{"kind": "project_settings", "text": rp}],
			"changing the project settings file needs your OK")
	var ext := rp.get_extension().to_lower()
	if not (ext in WRITE_EXT) and not (rp in PROTECTED_FILES):
		return _err("bad_ext", "text files only: " + ", ".join(WRITE_EXT))
	var info := {}
	# Scan BEFORE any parse: compiling GDScript runs its static initializers (_static_init, static var = f()),
	# so unapproved code must never reach the compiler (critic r1 MUST-1).
	if ext in SCAN_EXT:
		var sr := scan_source(content)
		var sr2 := scan_source(sanitize_code(content))
		for k in sr2["kinds"]:
			if not sr["kinds"].has(k):
				sr["kinds"].append(k)
				sr["matches"].append_array(sr2["matches"])
		if not sr["kinds"].is_empty():
			if not approved:
				return _approval(sr["kinds"], sr["matches"], "this script uses APIs that need your OK")
			_remember_approved(content)
	var pc := {}
	if ext == "gd":
		# Out-of-process parse check (above). A failing script whose chat-app marks (zero-width, curly quotes) explain
		# the failure is written cleaned; otherwise exactly as sent.
		pc = parse_check(content)
		if not pc["ok"]:
			var cleaned := sanitize_code(content)
			if cleaned != content:
				var pc2 := parse_check(cleaned)
				if pc2["ok"]:
					content = cleaned
					pc = pc2
					info["sanitized"] = true
					if approved:
						_remember_approved(content)
	var res := _write_text(rp, content, info)
	if not res["ok"]:
		return res
	if ext == "gd":
		res["result"]["parse"] = "ok" if pc["ok"] else "error"
		if not pc["ok"]:
			res["result"]["errors"] = pc["errors"]
		elif ResourceLoader.has_cached(rp):
			# The open scene uses this script: refresh it (code that passed the scan or the person's yes, and the
			# parse check above).
			ResourceLoader.load(rp, "", ResourceLoader.CACHE_MODE_REPLACE)
	if p.has("attach_to"):
		# The content written above was approved (remembered) or scanned clean: attach_script's own scan passes for it.
		var a := _cmd_attach_script({"node": p["attach_to"], "path": rp})
		res["result"]["attached"] = a["ok"]
		if not a["ok"]:
			res["result"]["attach_error"] = a.get("message", "")
	return res

func _write_text(path: String, content: String, info: Dictionary) -> Dictionary:
	var abs_dir := ProjectSettings.globalize_path(path.get_base_dir())
	DirAccess.make_dir_recursive_absolute(abs_dir)
	var f := FileAccess.open(path, FileAccess.WRITE)
	if f == null:
		return _err("write_failed", "could not write (error %d): disk full or read-only?" % FileAccess.get_open_error())
	f.store_string(content)
	f.close()
	var r := {"path": path, "bytes": content.to_utf8_buffer().size()}
	r.merge(info)
	return _ok(r)

func _since(mark: int) -> Array:
	var out: Array = []
	for o in output:
		if o["seq"] > mark and o["kind"] != "print":
			out.append(o["text"])
	return out

func _cmd_read_file(p: Dictionary) -> Dictionary:
	var raw = p.get("path")
	var rp := res_path(raw)
	if rp == "" and typeof(raw) == TYPE_STRING and raw.begins_with("user://"):
		rp = raw if not raw.contains("..") else ""
	if rp == "" or not FileAccess.file_exists(rp):
		return _err("not_found", "no such file in the project")
	var f := FileAccess.open(rp, FileAccess.READ)
	if f == null:
		return _err("read_failed", "could not read")
	var size := f.get_length()
	var data := f.get_buffer(mini(size, READ_CAP))
	f.close()
	return _ok({"path": rp, "size": size, "truncated": size > READ_CAP, "content": data.get_string_from_utf8()})

func _cmd_attach_script(p: Dictionary) -> Dictionary:
	var e := _need_scene()
	if e != "":
		return _err("no_scene", e)
	var n := _node(p.get("node", "."))
	if n == null:
		return _err("not_found", "no such node")
	var old = n.get_script()
	var s = null
	if p.get("path") != null and p.get("path") != "":
		var rp := res_path(p.get("path"))
		if rp == "" or rp.get_extension() != "gd" or not FileAccess.file_exists(rp):
			return _err("not_found", "no such .gd file in the project")
		if _has_link(rp):
			return _err("unsafe_path", "that script is a symbolic link; remove it first")
		var sr := _scan_file(rp)
		if not sr["kinds"].is_empty() and not _approve_by_id(p, [rp]):
			return _approval(sr["kinds"], sr["matches"], "this script uses APIs that need your OK", [rp])
		_drain_capture()
		var mark := out_seq
		s = ResourceLoader.load(rp, "Script", ResourceLoader.CACHE_MODE_REPLACE)
		_drain_capture()
		if s == null or not s.can_instantiate():
			return _err("parse_error", "the script does not compile", {"errors": _since(mark)})
	undo.create_action("Outlaw: attach script")
	undo.add_do_method(n.set_script.bind(s))
	undo.add_undo_method(n.set_script.bind(old))
	undo.commit_action()
	return _ok({"node": _rel(n), "script": s.resource_path if s != null else null})

func _cmd_import_gltf(p: Dictionary) -> Dictionary:
	# Blender -> Godot hand-off: Outlaw's Blender leaves .glb files in <project>/asset_handoff/ (LocalEngine.HANDOFF_DIR);
	# a .glb/.gltf anywhere in the project becomes res://assets/<name>.scn (Godot's runtime glTF loader, no editor import).
	var raw = p.get("path")
	if typeof(raw) == TYPE_STRING and not raw.begins_with("res://"):
		raw = "res://" + raw
	var rp := res_path(raw)
	if rp == "":
		return _err("bad_path", "a .glb/.gltf inside the project, e.g. asset_handoff/model.glb")
	var src := ProjectSettings.globalize_path(rp)
	if not (src.get_extension().to_lower() in ["glb", "gltf"]) or not FileAccess.file_exists(src):
		return _err("not_found", "no such .glb/.gltf")
	var doc := GLTFDocument.new()
	var state := GLTFState.new()
	var err := doc.append_from_file(src, state)
	if err != OK:
		return _err("import_failed", "the glTF did not load (error %d)" % err)
	var root: Node = doc.generate_scene(state)
	if root == null:
		return _err("import_failed", "the glTF has no scene")
	var name := str(p.get("name", src.get_file().get_basename())).validate_filename()
	var out := res_path(p.get("as", "res://assets/" + name + ".scn"))
	if out == "" or not (out.get_extension() in SCENE_EXT) or _protected(out):
		root.free()
		return _err("bad_path", "as must be res://…/name.scn")
	_set_owner_rec(root, root)
	var ps := PackedScene.new()
	ps.pack(root)
	var meshes := root.find_children("*", "MeshInstance3D", true, false).size()
	root.free()
	DirAccess.make_dir_recursive_absolute(ProjectSettings.globalize_path(out.get_base_dir()))
	err = ResourceSaver.save(ps, out)
	if err != OK:
		return _err("save_failed", "could not save (error %d)" % err)
	_remember_binary(out)   # made here from a glTF (no scripts in a glTF): its bytes need no card
	var res := {"scene": out, "meshes": meshes}
	if p.get("add", true) and scene_root != null:
		# Remembered by its exact bytes just above (_remember_binary): add_node's scan passes for it.
		var a := _cmd_add_node({"scene": out, "parent": p.get("parent", "."), "name": name})
		res["added"] = a["result"]["path"] if a["ok"] else null
	return _ok(res)

func _cmd_set_main_scene(p: Dictionary) -> Dictionary:
	var rp := res_path(p.get("path"))
	if rp == "" or not (rp.get_extension() in SCENE_EXT) or not FileAccess.file_exists(rp):
		return _err("not_found", "no such scene")
	ProjectSettings.set_setting("application/run/main_scene", rp)
	var err := ProjectSettings.save()
	if err != OK:
		return _err("save_failed", "could not save project.godot (error %d)" % err)
	return _ok({"main_scene": rp})

func _cmd_undo(_p: Dictionary) -> Dictionary:
	if not undo.has_undo():
		return _ok({"undone": false, "action": null})
	var name := undo.get_current_action_name()
	undo.undo()
	return _ok({"undone": true, "action": name})

func _cmd_redo(_p: Dictionary) -> Dictionary:
	if not undo.has_redo():
		return _ok({"redone": false})
	undo.redo()
	return _ok({"redone": true, "action": undo.get_current_action_name()})

func _cmd_read_output(p: Dictionary) -> Dictionary:
	var since := int(p.get("since", 0))
	var errors_only: bool = p.get("errors_only", false)
	var lines: Array = []
	for o in output:
		if o["seq"] > since and (not errors_only or o["kind"] != "print"):
			lines.append(o)
	var mx := clampi(int(p.get("max", 200)), 1, OUTPUT_KEEP)
	if lines.size() > mx:
		lines = lines.slice(lines.size() - mx)
	return _ok({"lines": lines, "next": out_seq})

func _cmd_shutdown(_p: Dictionary) -> Dictionary:
	quitting = true
	return _ok({"stopping": true})

# ------------------------------------------------------------------------ child processes (jobs)
func _new_job(kind: String, log_path: String) -> Dictionary:
	job_seq += 1
	if log_path == "":
		log_path = work_dir.path_join("%s-%d.log" % [kind, job_seq])   # one log per job: concurrent jobs never share one
	var j := {"id": job_seq, "kind": kind, "pid": -1, "log": log_path, "log_pos": 0, "done": false, "reply": {},
		"started": Time.get_ticks_msec(), "deadline": 0}
	jobs[job_seq] = j
	return j

func _running_jobs() -> int:
	var n := 0
	for id in jobs:
		if not jobs[id]["done"]:
			n += 1
	return n

func _kill_job(j: Dictionary) -> void:
	if j.get("pid", -1) > 0 and OS.is_process_running(j["pid"]):
		OS.kill(j["pid"])
	j["done"] = true
	j["reply"] = {"ok": false, "error": "timeout", "message": "took too long"}

func _spawn(j: Dictionary, args: PackedStringArray) -> bool:
	if FileAccess.file_exists(j["log"]):
		DirAccess.remove_absolute(j["log"])
	var pid := OS.create_process(exe, args)
	j["pid"] = pid
	return pid > 0

func _drain_log(j: Dictionary) -> Array:
	var lines: Array = []
	var f := FileAccess.open(j["log"], FileAccess.READ)
	if f == null:
		return lines
	var size := f.get_length()
	if size > j["log_pos"]:
		f.seek(j["log_pos"])
		var chunk := f.get_buffer(mini(size - j["log_pos"], 262144)).get_string_from_utf8()
		var last_nl := chunk.rfind("\n")
		if last_nl >= 0 or not OS.is_process_running(j["pid"]):
			var whole := chunk if last_nl < 0 else chunk.substr(0, last_nl + 1)
			j["log_pos"] += whole.to_utf8_buffer().size()
			for l in whole.split("\n", false):
				var kind := "print"
				var s := l.strip_edges()
				if s.begins_with("ERROR") or s.begins_with("SCRIPT ERROR") or s.begins_with("USER ERROR") or s.contains("Parse Error"):
					kind = "error"
				elif s.begins_with("WARNING") or s.begins_with("USER WARNING"):
					kind = "warning"
				if s.begins_with("Godot Engine v"):
					continue
				var tag: String = "[" + j["kind"] + "] "
				_out(kind, tag + l)
				lines.append({"kind": kind, "text": l})
	f.close()
	return lines

func _poll_jobs() -> void:
	for id in jobs.keys():
		var j: Dictionary = jobs[id]
		if j["done"]:
			if Time.get_ticks_msec() - j["started"] > 3600000:
				jobs.erase(id)
			continue
		var lines := _drain_log(j)
		j["lines"] = (j.get("lines", []) + lines).slice(-200)
		var running: bool = j["pid"] > 0 and OS.is_process_running(j["pid"])
		if not running:
			_drain_log(j)
			j["exit"] = OS.get_process_exit_code(j["pid"]) if j["pid"] > 0 else -1
			call("_finish_" + j["kind"], j)
			j["done"] = true
		elif j["deadline"] > 0 and Time.get_ticks_msec() > j["deadline"]:
			_kill_job(j)

func _errors_of(j: Dictionary) -> Array:
	var out: Array = []
	for l in j.get("lines", []):
		if l["kind"] != "print":
			out.append(l["text"])
	return out.slice(-30)

func _scene_arg(p: Dictionary) -> String:
	if p.has("path"):
		return res_path(p.get("path"))
	if scene_root != null:
		return scene_path
	return str(ProjectSettings.get_setting("application/run/main_scene", ""))

func _cmd_run_scene(p: Dictionary) -> Dictionary:
	# A headless test run in a separate Godot process: the scene really runs (scripts, physics) for N seconds,
	# its prints and errors come back. Fixed 60 fps, not real time: 5 s of game take a fraction of that.
	var target := _scene_arg(p)
	if target == "" or not FileAccess.file_exists(target):
		return _err("not_found", "no scene to run (open one, give path, or set_main_scene)")
	if target == scene_path and scene_root != null and p.get("save", true):
		var s := _save_to(scene_path)
		if not s["ok"]:
			return s
	var g := _guard_project(p, "running the game")
	if not g.is_empty():
		return g
	var secs := clampf(float(p.get("seconds", 3.0)), 0.1, RUN_MAX_S)
	var j := _new_job("run", "")
	var args := PackedStringArray(["--headless", "--path", project_dir, "--log-file", j["log"],
		"--fixed-fps", "60", "--quit-after", str(int(secs * 60.0)), target])
	if not _spawn(j, args):
		return _err("spawn_failed", "could not start Godot")
	j["deadline"] = Time.get_ticks_msec() + int(secs * 1000.0) + 60000
	j["scene"] = target
	return {"_job": j, "_wait_ms": int(secs * 1000.0) + 65000}

func _finish_run(j: Dictionary) -> void:
	var errs := _errors_of(j)
	var prints: Array = []
	for l in j.get("lines", []):
		if l["kind"] == "print":
			prints.append(l["text"])
	j["reply"] = _ok({"scene": j["scene"], "exit_code": j["exit"], "errors": errs, "output": prints.slice(-40),
		"seconds": snappedf((Time.get_ticks_msec() - j["started"]) / 1000.0, 0.01)})

func _cmd_screenshot(p: Dictionary) -> Dictionary:
	if not render_ok:
		return _err("no_renderer", "headless Godot has no renderer: Outlaw must start the display (Xvfb) first; " +
			"use the Web preview to see the game")
	var target := _scene_arg(p)
	if target == "" or not FileAccess.file_exists(target):
		return _err("not_found", "no scene to show")
	if target == scene_path and scene_root != null:
		var s := _save_to(scene_path)   # the preview process reads the file: save first (also a crash-safe copy)
		if not s["ok"]:
			return s
	var g := _guard_project(p, "the preview")
	if not g.is_empty():
		return g
	var size := clampi(int(p.get("size", PREVIEW_DEFAULT)), PREVIEW_MIN, PREVIEW_MAX)
	var frames := clampi(int(p.get("frames", 6)), 1, 600)
	var j := _new_job("shot", "")
	j["png"] = work_dir.path_join("shot-%d.png" % j["id"])
	if FileAccess.file_exists(j["png"]):
		DirAccess.remove_absolute(j["png"])
	var w := size
	var h := int(size * 9 / 16) if p.get("aspect", "16:9") == "16:9" else size
	if p.get("aspect", "16:9") == "9:16":
		w = int(size * 9 / 16)
		h = size
	var script_path: String = get_script().resource_path
	if script_path == "" or not script_path.begins_with("res://"):
		script_path = get_script().get_path()
	var args := PackedStringArray(["--path", project_dir, "--rendering-driver", "opengl3", "--audio-driver", "Dummy",
		"--resolution", "%dx%d" % [w, h], "--log-file", j["log"], "--fixed-fps", "60",
		"-s", ProjectSettings.globalize_path(script_path) if script_path.begins_with("res://") else script_path,
		"--", "--outlaw-shot", "--scene=" + target, "--out=" + j["png"], "--frames=" + str(frames), "--size=" + str(size)])
	if not _spawn(j, args):
		return _err("spawn_failed", "could not start Godot")
	j["deadline"] = Time.get_ticks_msec() + SHOT_TIMEOUT_MS
	j["scene"] = target
	return {"_job": j, "_wait_ms": SHOT_TIMEOUT_MS + 5000}

func _finish_shot(j: Dictionary) -> void:
	if not FileAccess.file_exists(j["png"]):
		j["reply"] = _err("render_failed", "no image came back", {"errors": _errors_of(j)})
		return
	var bytes := FileAccess.get_file_as_bytes(j["png"])
	if bytes.size() > PNG_CAP:
		j["reply"] = _err("too_large", "image over 3 MB")
		return
	var img := Image.new()
	img.load_png_from_buffer(bytes)
	j["reply"] = _ok({"scene": j["scene"], "png_base64": Marshalls.raw_to_base64(bytes), "width": img.get_width(),
		"height": img.get_height(), "errors": _errors_of(j),
		"seconds": snappedf((Time.get_ticks_msec() - j["started"]) / 1000.0, 0.01)})

func _cmd_export(p: Dictionary) -> Dictionary:
	# Web (the in-app « Jouer » preview) or Android. Runs `godot --headless --export-release` in a separate process
	# (the editor loads for the export: ~600 MB RAM for its duration). Needs the export template already installed.
	var platform := str(p.get("platform", "web")).to_lower()
	if not (platform in ["web", "android"]):
		return _err("bad_platform", "web or android")
	var g := _guard_project(p, "the export")
	if not g.is_empty():
		return g
	if scene_root != null:
		var s := _save_to(scene_path)
		if not s["ok"]:
			return s
	if str(ProjectSettings.get_setting("application/run/main_scene", "")) == "":
		if scene_path == "":
			return _err("no_main_scene", "set_main_scene first")
		ProjectSettings.set_setting("application/run/main_scene", scene_path)
		ProjectSettings.save()
	var debug: bool = p.get("debug", false)
	var ks_env := "GODOT_ANDROID_KEYSTORE_DEBUG_PATH" if debug else "GODOT_ANDROID_KEYSTORE_RELEASE_PATH"
	# Signed by Godot only when Outlaw passed a keystore (and Java is there); otherwise the APK comes out
	# unsigned + zip-aligned and Outlaw signs it in the app (no Java needed in Ubuntu).
	var signed: bool = platform == "android" and OS.get_environment(ks_env) != "" and p.get("signed", true)
	var preset := _ensure_preset(platform, signed, str(p.get("name", "")))
	if preset == "":
		return _err("preset_failed", "could not write export_presets.cfg")
	var out_dir := project_dir.path_join(".outlaw/export/" + platform)
	DirAccess.make_dir_recursive_absolute(out_dir)
	var out_file := out_dir.path_join("index.html" if platform == "web" else "game.apk")
	var j := _new_job("export", "")
	var args := PackedStringArray(["--headless", "--path", project_dir, "--log-file", j["log"],
		"--export-debug" if debug else "--export-release", preset, out_file])
	if not _spawn(j, args):
		return _err("spawn_failed", "could not start Godot")
	j["deadline"] = Time.get_ticks_msec() + EXPORT_TIMEOUT_MS
	j["out"] = out_file
	j["platform"] = platform
	j["signed"] = signed
	if p.get("wait", false):
		return {"_job": j, "_wait_ms": EXPORT_TIMEOUT_MS + 5000}
	return _ok({"job": j["id"], "started": true, "out": out_file})

func _finish_export(j: Dictionary) -> void:
	var ok: bool = FileAccess.file_exists(j["out"]) and j["exit"] == 0
	var size := 0
	if FileAccess.file_exists(j["out"]):
		var f := FileAccess.open(j["out"], FileAccess.READ)
		size = f.get_length()
		f.close()
	if ok:
		j["reply"] = _ok({"job": j["id"], "done": true, "out": j["out"], "bytes": size, "platform": j["platform"],
			"signed": j.get("signed", false),
			"seconds": snappedf((Time.get_ticks_msec() - j["started"]) / 1000.0, 0.1), "errors": _errors_of(j)})
	else:
		j["reply"] = _err("export_failed", "the export did not finish (missing template?)", {"job": j["id"],
			"exit_code": j["exit"], "errors": _errors_of(j)})

func _cmd_export_status(p: Dictionary) -> Dictionary:
	var id := int(p.get("job", job_seq))
	if not jobs.has(id) or jobs[id]["kind"] != "export":
		return _err("not_found", "no such export")
	var j: Dictionary = jobs[id]
	if not j["done"]:
		return _ok({"job": id, "done": false, "seconds": snappedf((Time.get_ticks_msec() - j["started"]) / 1000.0, 0.1),
			"last": (j.get("lines", []).slice(-3))})
	return j["reply"]

func _ensure_preset(platform: String, signed: bool = false, app_name: String = "") -> String:
	var name := "Outlaw Web" if platform == "web" else "Outlaw Android"
	var cfg := ConfigFile.new()
	var path := "res://export_presets.cfg"
	if FileAccess.file_exists(path):
		if cfg.load(path) != OK:
			return ""
	var n := 0
	for sec in cfg.get_sections():
		if sec.begins_with("preset.") and not sec.ends_with(".options"):
			if cfg.get_value(sec, "name", "") == name:
				if platform == "android":
					cfg.set_value(sec + ".options", "package/signed", signed)
					if cfg.save(path) != OK:
						return ""
				return name
			n += 1
	var sec := "preset.%d" % n
	cfg.set_value(sec, "name", name)
	cfg.set_value(sec, "platform", "Web" if platform == "web" else "Android")
	cfg.set_value(sec, "runnable", true)
	cfg.set_value(sec, "export_filter", "all_resources")
	cfg.set_value(sec, "include_filter", "")
	cfg.set_value(sec, "exclude_filter", ".outlaw/*, asset_handoff/*")
	if platform == "web":
		# single-threaded build: no SharedArrayBuffer/COOP/COEP needed, works in an Android WebView
		cfg.set_value(sec + ".options", "variant/thread_support", false)
		cfg.set_value(sec + ".options", "html/canvas_resize_policy", 2)
		cfg.set_value(sec + ".options", "progressive_web_app/enabled", false)
	else:
		cfg.set_value(sec + ".options", "gradle_build/use_gradle_build", false)
		cfg.set_value(sec + ".options", "architectures/arm64-v8a", true)
		cfg.set_value(sec + ".options", "architectures/armeabi-v7a", false)
		var slug := str(ProjectSettings.get_setting("application/config/name", "game")).to_lower()
		var clean := ""
		for ch in slug:
			if (ch >= "a" and ch <= "z") or (ch >= "0" and ch <= "9"):
				clean += ch
		if clean == "" or (clean[0] >= "0" and clean[0] <= "9"):
			clean = "game" + clean
		cfg.set_value(sec + ".options", "package/unique_name", "org.outlaw." + clean)
		cfg.set_value(sec + ".options", "package/signed", signed)
		if app_name != "":
			cfg.set_value(sec + ".options", "package/name", app_name)
	if cfg.save(path) != OK:
		return ""
	return name

# ------------------------------------------------------------------------- screenshot process mode
func _shot_init(opts: Dictionary) -> void:
	shot = {"scene": opts.get("scene", ""), "out": opts.get("out", ""), "frames": int(opts.get("frames", "6")),
		"size": int(opts.get("size", str(PREVIEW_DEFAULT))), "n": 0}
	var ps = load(shot["scene"]) if shot["scene"] != "" else null
	if ps == null or not (ps is PackedScene):
		printerr("outlaw_shot: cannot load the scene")
		shot["fail"] = true
		return
	var inst: Node = ps.instantiate()
	root.add_child(inst)
	shot["inst"] = inst

func _frame_3d(inst: Node3D) -> void:
	if root.get_camera_3d() == null:
		var box := AABB()
		var first := true
		for vi in inst.find_children("*", "VisualInstance3D", true, false):
			var b: AABB = vi.global_transform * vi.get_aabb()
			box = b if first else box.merge(b)
			first = false
		if first:
			box = AABB(Vector3(-1, -1, -1), Vector3(2, 2, 2))
		var c := box.get_center()
		var r := maxf(box.size.length() * 0.5, 0.5)
		var eye := c + Vector3(0.9, 0.7, 1.2).normalized() * r * 2.6
		var cam := Camera3D.new()
		cam.transform = Transform3D(Basis.looking_at(c - eye, Vector3.UP), eye)
		root.add_child(cam)
		cam.current = true
	if inst.find_children("*", "Light3D", true, false).is_empty():
		var sun := DirectionalLight3D.new()
		sun.rotation_degrees = Vector3(-50, -35, 0)
		root.add_child(sun)
	if inst.find_children("*", "WorldEnvironment", true, false).is_empty():
		var we := WorldEnvironment.new()
		var env := Environment.new()
		env.background_mode = Environment.BG_COLOR
		env.background_color = Color(0.16, 0.17, 0.19)
		env.ambient_light_source = Environment.AMBIENT_SOURCE_COLOR
		env.ambient_light_color = Color(0.55, 0.57, 0.6)
		we.environment = env
		root.add_child(we)

func _shot_process() -> bool:
	if shot.get("fail", false):
		quit(3)
		return true
	shot["n"] += 1
	if shot["n"] == 1 and shot["inst"] is Node3D:
		_frame_3d(shot["inst"])   # after one frame: global transforms are known
	if shot["n"] < shot["frames"] + 1:
		return false
	var img := root.get_texture().get_image()
	if img == null or img.is_empty():
		printerr("outlaw_shot: the renderer gave no image")
		quit(3)
		return true
	var size: int = clampi(shot["size"], PREVIEW_MIN, PREVIEW_MAX)
	var k := float(size) / float(maxi(img.get_width(), img.get_height()))
	if k < 1.0:
		img.resize(maxi(16, int(img.get_width() * k)), maxi(16, int(img.get_height() * k)), Image.INTERPOLATE_LANCZOS)
	img.convert(Image.FORMAT_RGB8)
	var err := img.save_png(shot["out"])
	if err != OK:
		printerr("outlaw_shot: could not save the image")
	quit(0 if err == OK else 3)
	return true

# MIT License
#
# Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated
# documentation files (the "Software"), to deal in the Software without restriction, including without limitation
# the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and
# to permit persons to whom the Software is furnished to do so, subject to the following conditions:
#
# The above copyright notice and this permission notice shall be included in all copies or substantial portions of
# the Software.
#
# THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO
# THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
# AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF
# CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS
# IN THE SOFTWARE.
