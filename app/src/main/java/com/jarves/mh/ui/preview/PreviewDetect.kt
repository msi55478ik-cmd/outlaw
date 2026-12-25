package com.jarves.mh.ui.preview

/**
 * Outlaw 0.2 « Lovable dans ta poche », item 1: the local address of a dev server the agent started, read from what the
 * agent ran (its command) or what it printed. Always this phone's own loopback (the preview never opens the internet).
 */
object PreviewDetect {
    private val LOOPBACK = Regex("""https?://(?:localhost|127\.0\.0\.1|0\.0\.0\.0|\[::1\]):(\d{2,5})(?=[/\s"'),]|$)""")
    private val HTTP_SERVER = Regex("""\bpython(?:3)?\s+-m\s+http\.server(?:\s+(\d+))?""")
    private val PHP = Regex("""\bphp\s+-S\s+[^\s:]+:(\d+)""")
    private val PORT_ENV = Regex("""(?:^|[\s;&])PORT=(\d+)\s""")
    private val PORT_FLAG = Regex("""\s(?:--port|--listen|-p|-l)(?:=|\s+)(\d+)\b""")
    /** A server program, and the port it takes when none is named (null = only an explicit port counts). */
    private val SERVERS = listOf(
        Regex("""\bhttp-server\b""") to 8080,
        Regex("""\blive-server\b""") to 8080,
        Regex("""\bserve\b""") to 3000,
        Regex("""\bvite\b""") to 5173,
        Regex("""\bnext\s+dev\b""") to 3000,
        Regex("""\b(?:node|deno|bun|astro|parcel)\b""") to null,
    )

    /** The last loopback address in [text] (« Local: http://localhost:5173/ »), as http://127.0.0.1:<port>/. */
    fun fromText(text: String): String? = LOOPBACK.findAll(text).lastOrNull()?.let { address(it.groupValues[1]) }

    /** The address a well-known server command listens on (« python3 -m http.server 8080 », « npx serve -l 4000 »). */
    fun fromCommand(command: String): String? {
        val c = " " + command.trim() + " "
        HTTP_SERVER.find(c)?.let { return address(it.groupValues[1].ifEmpty { "8000" }) }
        PHP.find(c)?.let { return address(it.groupValues[1]) }
        val server = SERVERS.firstOrNull { (r, _) -> r.containsMatchIn(c) } ?: return null
        PORT_ENV.find(c)?.let { return address(it.groupValues[1]) }
        PORT_FLAG.find(c)?.let { return address(it.groupValues[1]) }
        return server.second?.let { address(it.toString()) }
    }

    private fun address(port: String): String? = port.toIntOrNull()?.takeIf { it in 1..65535 }?.let { "http://127.0.0.1:$it/" }
}
