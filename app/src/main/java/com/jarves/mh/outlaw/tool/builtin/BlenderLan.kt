package com.jarves.mh.outlaw.tool.builtin

import com.jarves.mh.tools.McpScope
import com.jarves.mh.tools.McpServer
import com.jarves.mh.tools.McpTransport

/**
 * MCPX-B (plan §0.2 / §1.3): « Blender (PC) » — the person's PC runs Blender's MCP server behind mcp-proxy on the
 * LAN; the phone connects to `http://<host>:<port>/mcp`. OFF by default. Blender tools can run Python on the PC, so
 * the entry is a streamable-HTTP server: NETWORK, every call asks in « Demander » in every mode (never auto-approved).
 */
object BlenderLan {
    const val ID = "blender"
    const val SERVER = "outlaw-blender"
    const val DEFAULT_PORT = 8765
    const val ADDON_SETUP = "uvx mcp-for-blender setup"
    /**
     * A6 (2.1 security audit): mcp-proxy has no authentication, so it listens on the PC's loopback only;
     * never `--host 0.0.0.0`, which let anyone on the same Wi-Fi drive Blender's Python outside Outlaw's approval cards.
     */
    const val PROXY_COMMAND = "BLENDER_MCP_SAFE_MODE=1 uvx mcp-proxy --host 127.0.0.1 --port 8765 --pass-environment -- uvx mcp-for-blender"

    /**
     * A6: the one door to it is Tailscale — `tailscale serve` forwards [DEFAULT_PORT] on the PC's tailnet address (inside
     * tailscaled, so no clash with the loopback listener on the same port) to the loopback bridge, so only devices on the person's tailnet (their own, plus any node they shared or their ACLs allow) reach it, over Tailscale's encrypted link.
     */
    const val TAILSCALE_COMMAND = "tailscale serve --bg --tcp=8765 tcp://127.0.0.1:8765"

    private val HOSTNAME = Regex("[A-Za-z0-9](?:[A-Za-z0-9-]{0,62})(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,62}))*")
    private val IPV6 = Regex("[0-9A-Fa-f:]{2,39}")

    /** A bare host (name, IPv4, IPv6): no scheme, path, port or space. */
    fun validHost(host: String): Boolean {
        val h = host.trim()
        if (h.isEmpty() || h.length > 253) return false
        return HOSTNAME.matches(h) || (h.contains(':') && IPV6.matches(h))
    }

    fun validPort(port: Int): Boolean = port in 1..65535

    fun url(host: String, port: Int): String {
        val h = host.trim()
        return "http://" + (if (h.contains(':')) "[$h]" else h) + ":$port/mcp"
    }

    fun server(host: String, port: Int): McpServer =
        McpServer(id = SERVER, name = SERVER, transport = McpTransport.HTTP, url = url(host, port), scope = McpScope.USER)

    /** The server to connect now: only when switched on and a valid host/port is saved. */
    fun serverFor(s: BuiltinMcpSettings): McpServer? {
        if (!s.remoteOn(ID)) return null
        val host = s.blenderHost()?.takeIf(::validHost) ?: return null
        val port = s.blenderPort().takeIf(::validPort) ?: return null
        return server(host, port)
    }
}
