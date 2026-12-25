package com.jarves.mh.mcp

import com.jarves.mh.tools.McpScope
import com.jarves.mh.tools.McpServer
import com.jarves.mh.tools.McpTransport
import java.io.File

/**
 * v22-mcp: for an ACP engine that takes only stdio MCP servers, a tiny stdio ↔ HTTP relay to the app's bridge (Node, the
 * guest's own, which those engines run on). The URL and the token reach it in its environment (the session/new request),
 * never in a file. One line in → one POST → the answer's line(s) out; a 202 (notification) writes nothing.
 */
object OutlawBridgeRelay {
    const val SCRIPT = "outlaw-bridge-relay.cjs"
    const val URL_ENV = "OUTLAW_BRIDGE_URL"
    const val TOKEN_ENV = "OUTLAW_BRIDGE_TOKEN"

    val guestScript: String get() = "${McpEngineServers.GUEST_HOME}/${McpEngineServers.CLAUDE_CONFIG_DIR}/$SCRIPT"

    /** The stdio form of [bridge] (its script written under [guestHome]), or null when the script cannot be written. */
    fun stdio(guestHome: File, bridge: McpServer): McpServer? {
        val token = bridge.headers["Authorization"]?.removePrefix("Bearer ")?.trim().orEmpty()
        if (token.isEmpty() || bridge.url.isBlank()) return null
        val ok = runCatching {
            val dir = File(guestHome, McpEngineServers.CLAUDE_CONFIG_DIR).apply { mkdirs() }
            val f = File(dir, SCRIPT)
            if (!f.isFile || f.readText() != SOURCE) f.writeText(SOURCE)
            true
        }.getOrDefault(false)
        if (!ok) return null
        val sig = bridge.headers[AgentToolSet.SIGNATURE_HEADER].orEmpty()
        return McpServer(
            id = AgentToolSet.BRIDGE, name = AgentToolSet.BRIDGE, transport = McpTransport.STDIO, command = "node",
            args = listOf(guestScript), env = linkedMapOf(URL_ENV to bridge.url, TOKEN_ENV to token, "OUTLAW_BRIDGE_TOOLS" to sig), scope = McpScope.USER,
        )
    }

    val SOURCE: String = """
        |#!/usr/bin/env node
        |// Outlaw (v22-mcp): stdio <-> HTTP relay to the Outlaw app's own MCP server on 127.0.0.1. No dependency.
        |'use strict';
        |const http = require('http');
        |const target = new URL(process.env.OUTLAW_BRIDGE_URL || '');
        |const token = process.env.OUTLAW_BRIDGE_TOKEN || '';
        |const rl = require('readline').createInterface({ input: process.stdin });
        |const out = (s) => { const t = String(s).trim(); if (!t) return; if (t[0] === '[') { try { for (const m of JSON.parse(t)) process.stdout.write(JSON.stringify(m) + '\n'); } catch (e) {} } else process.stdout.write(t.replace(/\n/g, ' ') + '\n'); };
        |rl.on('line', (line) => {
        |  if (!line.trim()) return;
        |  let id = null;
        |  try { const m = JSON.parse(line); if (m && m.id !== undefined && m.method) id = m.id; } catch (e) { return; }
        |  const body = Buffer.from(line, 'utf8');
        |  const req = http.request({ hostname: target.hostname, port: target.port, path: target.pathname, method: 'POST',
        |    headers: { 'Content-Type': 'application/json', 'Accept': 'application/json', 'Content-Length': body.length, 'Authorization': 'Bearer ' + token } }, (res) => {
        |    let data = '';
        |    res.setEncoding('utf8');
        |    res.on('data', (c) => { data += c; });
        |    res.on('end', () => {
        |      if (res.statusCode === 202 || res.statusCode === 204) return;
        |      if (res.statusCode !== 200) { if (id !== null) out(JSON.stringify({ jsonrpc: '2.0', id, error: { code: -32000, message: 'Outlaw bridge HTTP ' + res.statusCode } })); return; }
        |      out(data);
        |    });
        |  });
        |  req.on('error', (e) => { if (id !== null) out(JSON.stringify({ jsonrpc: '2.0', id, error: { code: -32000, message: 'Outlaw bridge unreachable' } })); });
        |  req.end(body);
        |});
        |""".trimMargin()
}
