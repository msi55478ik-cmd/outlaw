package com.jarves.mh.mcp

import com.jarves.mh.tools.McpScope
import com.jarves.mh.tools.McpServer
import com.jarves.mh.tools.McpTransport
import java.io.File

/**
 * v2f: Outlaw's built-in `send_file` for the CLI engines (Claude Code and the ACP engines that take per-session MCP
 * servers), the twin of the native SendFileTool. A tiny stdio MCP server in Node (the guest's own Node, which those engines
 * already run on) written under /root/.outlaw/mcp before each turn: `send_file(path, caption?)` checks that the file exists
 * and answers « sent to the person: <path> »; the chat reads the call (ChatMediaB2.sentFilePath) and shows the file as a
 * card under the answer. It changes nothing; the engines' own approval path (Claude's PreToolUse hook, the ACP gate)
 * still sees the call like any MCP tool.
 */
object OutlawFilesMcp {
    const val NAME = "outlaw-files"
    const val SCRIPT = "outlaw-files-mcp.cjs"

    /** The guest path of the script ([McpEngineServers.GUEST_HOME]/.outlaw/mcp/…). */
    val guestScript: String get() = "${McpEngineServers.GUEST_HOME}/${McpEngineServers.CLAUDE_CONFIG_DIR}/$SCRIPT"

    val server: McpServer
        get() = McpServer(id = NAME, name = NAME, transport = McpTransport.STDIO, command = "node", args = listOf(guestScript), scope = McpScope.USER)

    /** [servers] plus this one (its script written under [guestHome]); unchanged when the script cannot be written. */
    fun with(guestHome: File, servers: List<McpServer>): List<McpServer> {
        if (servers.any { it.name == NAME }) return servers
        val ok = runCatching {
            val dir = File(guestHome, McpEngineServers.CLAUDE_CONFIG_DIR).apply { mkdirs() }
            val f = File(dir, SCRIPT)
            if (!f.isFile || f.readText() != SOURCE) f.writeText(SOURCE)
            true
        }.getOrDefault(false)
        return if (ok) servers + server else servers
    }

    /** The server (CommonJS, no dependency). Newline-delimited JSON-RPC 2.0 on stdio, MCP tools/list + tools/call. */
    val SOURCE: String = """
        |#!/usr/bin/env node
        |// Outlaw built-in MCP server (v2f): send_file hands a project file to the person as a card in the chat.
        |'use strict';
        |const fs = require('fs');
        |const path = require('path');
        |const rl = require('readline').createInterface({ input: process.stdin });
        |const send = (m) => process.stdout.write(JSON.stringify(m) + '\n');
        |const tool = {
        |  name: 'send_file',
        |  description: 'Give the person a file from the project: it appears in the Outlaw chat as a card they can open, share or save (image, video, audio, PDF, archive, APK...). Use it for deliverables you made. path: relative to the project or absolute. caption: one short line, optional.',
        |  inputSchema: { type: 'object', properties: { path: { type: 'string' }, caption: { type: 'string' } }, required: ['path'], additionalProperties: false },
        |};
        |rl.on('line', (line) => {
        |  let m;
        |  try { m = JSON.parse(line); } catch (e) { return; }
        |  if (m === null || typeof m !== 'object' || m.id === undefined) return;
        |  const ok = (result) => send({ jsonrpc: '2.0', id: m.id, result });
        |  const p = m.params || {};
        |  switch (m.method) {
        |    case 'initialize':
        |      return ok({ protocolVersion: p.protocolVersion || '2025-06-18', capabilities: { tools: { listChanged: false } }, serverInfo: { name: 'outlaw-files', version: '1.0.0' } });
        |    case 'ping': return ok({});
        |    case 'tools/list': return ok({ tools: [tool] });
        |    case 'tools/call': {
        |      const a = p.arguments || {};
        |      if (p.name !== 'send_file') return ok({ content: [{ type: 'text', text: 'error: unknown tool ' + p.name }], isError: true });
        |      const target = path.resolve(process.cwd(), String(a.path || ''));
        |      let st = null;
        |      try { st = fs.statSync(target); } catch (e) { st = null; }
        |      if (!a.path || st === null || !st.isFile()) return ok({ content: [{ type: 'text', text: 'error: not a file: ' + target }], isError: true });
        |      const caption = a.caption ? ' - ' + String(a.caption).slice(0, 200) : '';
        |      return ok({ content: [{ type: 'text', text: 'sent to the person: ' + target + ' (' + st.size + ' bytes)' + caption }], isError: false });
        |    }
        |    default:
        |      return send({ jsonrpc: '2.0', id: m.id, error: { code: -32601, message: 'Method not found' } });
        |  }
        |});
        |""".trimMargin()
}
