package com.jarves.mh.ui.v022

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarves.mh.R
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.Radius
import com.jarves.mh.ui.design.Space
import com.jarves.mh.ui.theme.OutlawTheme
import com.valentinilk.shimmer.shimmer

/**
 * 0.2.2 item 2 (builder #3) — search cards, Muse + Hark. While a web search runs: a soft rounded card, « Recherche… »
 * and the query, a gentle shimmer (still under reduce-motion); at most 3 sources (favicon, site, title) and « +N
 * sources ». Once the turn is done it folds to « A cherché · N sources › ». Never a raw URL or a tool name.
 */
object SearchSources {
    data class Source(val host: String, val title: String?)
    data class Search(val query: String?, val sources: List<Source>, val running: Boolean)

    private val MD_LINK = Regex("\\[([^\\]]{2,200})\\]\\((https?://[^)\\s]+)\\)")
    private val JSON_PAIR = Regex("\"title\"\\s*:\\s*\"([^\"]{2,200})\"[^{}]*?\"(?:url|link)\"\\s*:\\s*\"(https?://[^\"]+)\"|\"(?:url|link)\"\\s*:\\s*\"(https?://[^\"]+)\"[^{}]*?\"title\"\\s*:\\s*\"([^\"]{2,200})\"")
    private val URL = Regex("https?://[^\\s)\"'<>\\]]+")

    fun host(url: String): String? = Regex("https?://([^/\\s:?#]+)").find(url)?.groupValues?.get(1)?.lowercase()?.removePrefix("www.")?.removePrefix("m.")

    /** Sources a search printed (markdown links, JSON results, bare URLs with the line above as title), one per site. */
    fun parse(output: String?): List<Source> {
        val o = output.orEmpty()
        if (o.isBlank()) return emptyList()
        // Every candidate with the position of its URL; titled ones (markdown, JSON) first, then bare URLs — in text order.
        val found = mutableListOf<Triple<Int, String, String?>>()
        val taken = HashSet<Int>()
        MD_LINK.findAll(o).forEach { m -> val g = m.groups[2]!!; found += Triple(g.range.first, g.value, m.groupValues[1]); taken += g.range.first }
        JSON_PAIR.findAll(o).forEach { m ->
            val g = m.groups
            if (g[2] != null) { found += Triple(g[2]!!.range.first, g[2]!!.value, g[1]?.value); taken += g[2]!!.range.first }
            else if (g[3] != null) { found += Triple(g[3]!!.range.first, g[3]!!.value, g[4]?.value); taken += g[3]!!.range.first }
        }
        val lines = o.lines()
        var offset = 0
        lines.forEachIndexed { i, l ->
            URL.findAll(l).forEach { u ->
                val pos = offset + u.range.first
                if (pos in taken) return@forEach
                val before = l.substring(0, u.range.first).trim().trimStart('-', '*', '•', ' ').removePrefix("Title").trim().trimStart(':').trim()
                    .trimEnd(':', '-', '–', '—', '(', '[').trim()
                found += Triple(pos, u.value, before.takeIf { it.length >= 3 && !it.contains("](") } ?: lines.getOrNull(i - 1)?.trim()?.takeIf { it.length in 3..200 && URL.find(it) == null && !it.startsWith("{") })
            }
            offset += l.length + 1
        }
        val out = LinkedHashMap<String, Source>()
        found.sortedBy { it.first }.forEach { (_, url, title) ->
            val h = host(url) ?: return@forEach
            val t = title?.trim()?.takeIf { it.isNotBlank() && !it.startsWith("http") }
            val prev = out[h]
            if (prev == null || (prev.title == null && t != null)) out[h] = Source(h, prev?.title ?: t)
        }
        return out.values.toList()
    }

    fun isSearch(item: ActivityItem): Boolean = StepSummary.of(item).kind == StepSummary.Kind.SEARCHED_WEB

    /** The turn's web searches folded into one: the last query, every distinct source, running while the last one is. */
    fun of(items: List<ActivityItem>): Search? {
        val searches = items.filter(::isSearch)
        if (searches.isEmpty()) return null
        val sources = LinkedHashMap<String, Source>()
        items.filter { isSearch(it) || StepSummary.of(it).kind == StepSummary.Kind.FETCHED }
            .flatMap { parse(it.output) }.forEach { s -> if (sources[s.host]?.title == null) sources[s.host] = s }
        val last = searches.last()
        return Search(StepSummary.of(last).arg ?: query(last.detail), sources.values.toList(), running = !last.isComplete)
    }

    private fun query(detail: String): String? =
        Regex("\"(?:query|q|Query|search_query)\"\\s*:\\s*\"([^\"]{1,120})\"").find(detail)?.groupValues?.get(1)
            ?: detail.trim().takeIf { it.isNotBlank() && !it.startsWith("{") && !it.startsWith("http") }?.take(120)
}

const val V022_SEARCH_CARD_TAG = "v022_search_card"
const val V022_SEARCH_DONE_TAG = "v022_search_done"
const val V022_SEARCH_SOURCE_TAG = "v022_search_source"

/** The live card (Muse's browser card, Hark's research status): header, query, up to 3 sources, « +N sources ». */
@Composable
fun SearchCard(search: SearchSources.Search, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    val reduced = com.jarves.mh.ui.motion.LocalReducedMotion.current
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.l)).background(c.surfaceRaised)
            .padding(horizontal = Space.s4, vertical = Space.s3).testTag(V022_SEARCH_CARD_TAG)
            .semantics { if (search.running) liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(Space.s2),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.s3)) {
            // The soft motion sits on the round icon (a shimmer sweep), never on the words: they stay fully legible.
            Box(
                Modifier.size(32.dp).clip(CircleShape).background(c.accent.copy(alpha = 0.14f))
                    .then(if (search.running && !reduced) Modifier.shimmer() else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                Icon(OutlawIcons.Search, null, tint = c.accentText, modifier = Modifier.size(16.dp))
            }
            Column(Modifier.weight(1f)) {
                val head = stringResource(if (search.running) R.string.v022c_search_running else R.string.v022c_search_done_title)
                Text(
                    head, style = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold), color = c.textPrimary,
                )
                search.query?.let { q ->
                    Text("« $q »".let { if (androidx.compose.ui.text.intl.Locale.current.language == "fr") it else "\u201C$q\u201D" },
                        style = TextStyle(fontSize = 13.sp, lineHeight = 18.sp), color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        val shown = search.sources.take(3)
        if (shown.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.m)).background(c.background).padding(vertical = Space.s1)) {
                shown.forEach { SourceRow(it) }
            }
        }
        val more = search.sources.size - shown.size
        if (more > 0) Text(pluralStringResource(R.plurals.v022c_more_sources, more, more), style = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium), color = c.textSecondary, modifier = Modifier.padding(start = Space.s1))
    }
}

@Composable
private fun SourceRow(s: SearchSources.Source) {
    val c = OutlawTheme.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = Space.s3).testTag(V022_SEARCH_SOURCE_TAG),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.s3),
    ) {
        Favicon(s.host)
        Column(Modifier.weight(1f)) {
            Text(siteName(s.host), style = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium), color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            s.title?.let { Text(it, style = TextStyle(fontSize = 14.sp, lineHeight = 19.sp), color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

/** « lemonde.fr » → « lemonde.fr »; « fr.wikipedia.org » → « wikipedia.org »: the site, never a URL. */
fun siteName(host: String): String {
    val parts = host.split('.')
    return if (parts.size > 2 && parts.first().length <= 3) parts.drop(1).joinToString(".") else host
}

/** The site's favicon (Coil), over its first letter while it loads or when offline. */
@Composable
private fun Favicon(host: String) {
    val c = OutlawTheme.colors
    Box(Modifier.size(20.dp).clip(CircleShape).background(c.surfaceRaised), contentAlignment = Alignment.Center) {
        Text(siteName(host).take(1).uppercase(), style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold), color = c.textSecondary)
        if (!androidx.compose.ui.platform.LocalInspectionMode.current) {
            coil3.compose.AsyncImage(model = "https://icons.duckduckgo.com/ip3/$host.ico", contentDescription = null, modifier = Modifier.size(20.dp).clip(CircleShape))
        }
    }
}

/** After the turn: « A cherché · 8 sources › »; a tap opens the card again (the sources, static). */
@Composable
fun SearchDoneLine(search: SearchSources.Search, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    var open by rememberSaveable(search.query, search.sources.size) { mutableStateOf(false) }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(Radius.s)).clickable { open = !open }
                .semantics { role = Role.Button }.testTag(V022_SEARCH_DONE_TAG).padding(end = Space.s2),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.s1),
        ) {
            Icon(OutlawIcons.Search, null, tint = com.jarves.mh.ui.obsidian.traceColor(), modifier = Modifier.size(14.dp))
            val n = search.sources.size
            Text(
                if (n > 0) pluralStringResource(R.plurals.v022c_searched_sources, n, n) else stringResource(R.string.v022c_searched),
                style = TextStyle(fontSize = 13.sp, lineHeight = 18.sp), color = com.jarves.mh.ui.obsidian.traceColor(),
            )
            Icon(OutlawIcons.ChevronRight, null, tint = com.jarves.mh.ui.obsidian.traceColor(), modifier = Modifier.size(16.dp).rotate(if (open) (if (rtl) -90f else 90f) else 0f))
        }
        if (com.jarves.mh.ui.motion.LocalReducedMotion.current) { if (open) SearchCard(search.copy(running = false)) }
        else AnimatedVisibility(open) { SearchCard(search.copy(running = false)) }
    }
}
