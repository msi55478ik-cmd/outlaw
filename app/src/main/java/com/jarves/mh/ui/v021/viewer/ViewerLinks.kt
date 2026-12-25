package com.jarves.mh.ui.v021.viewer

import androidx.compose.ui.platform.UriHandler

/**
 * n°19: which links of the thread open in the built-in browser. Only web pages (http, https, with a host) stay in the
 * app; everything else (mailto:, tel:, geo:, intent:, a file, a deep link) keeps the system's behaviour. The same rule
 * decides, inside the browser, which navigations may load there (JavaScript runs only on those).
 */
object ViewerLinks {
    enum class Route { IN_APP, SYSTEM }

    fun route(uri: String): Route {
        val u = uri.trim()
        if (u.isEmpty() || u.any { it.isWhitespace() || it.code < 0x20 }) return Route.SYSTEM
        val lower = u.lowercase()
        val scheme = when {
            lower.startsWith("https://") -> 8
            lower.startsWith("http://") -> 7
            else -> return Route.SYSTEM
        }
        return if (host(u, scheme).isNotEmpty()) Route.IN_APP else Route.SYSTEM
    }

    /** A navigation inside the built-in browser may load there (a web page); anything else leaves to the system. */
    fun staysInBrowser(url: String): Boolean = route(url) == Route.IN_APP

    /** JavaScript is on only for web pages (never for file:, content:, data: or javascript: addresses). */
    fun javaScriptAllowed(url: String): Boolean = route(url) == Route.IN_APP

    private val OUTSIDE = setOf("mailto", "tel", "sms", "smsto", "geo", "market")

    /**
     * From inside the built-in browser, the addresses that may be handed to the phone (mail, phone, a map, the store);
     * never a file, an app's content, a script or an intent:.
     */
    fun leavesToSystem(url: String): Boolean = url.trim().substringBefore(':', "").lowercase() in OUTSIDE

    fun isSecure(url: String): Boolean = url.trim().lowercase().startsWith("https://")

    /** The site's name as people read it: host without « www. », no port, no user info (« fr.wikipedia.org »). */
    fun host(url: String): String {
        val lower = url.trim().lowercase()
        val start = when {
            lower.startsWith("https://") -> 8
            lower.startsWith("http://") -> 7
            else -> return ""
        }
        return host(url.trim(), start)
    }

    private fun host(url: String, start: Int): String {
        val rest = url.substring(start)
        val authority = rest.takeWhile { it != '/' && it != '?' && it != '#' }.substringAfterLast('@')
        val noPort = if (authority.startsWith("[")) authority.substringBefore(']') + "]" else authority.substringBefore(':')
        return noPort.lowercase().removePrefix("www.").trimEnd('.')
    }
}

/**
 * The thread's [UriHandler] (n°19): a web page opens in the built-in browser through [openInApp]; any other address goes
 * to [system], exactly as before. Provided around the conversation by [V021ViewerHost].
 */
class ViewerUriHandler(private val system: UriHandler, private val openInApp: (String) -> Unit) : UriHandler {
    override fun openUri(uri: String) {
        if (ViewerLinks.route(uri) == ViewerLinks.Route.IN_APP) openInApp(uri.trim()) else system.openUri(uri)
    }
}
