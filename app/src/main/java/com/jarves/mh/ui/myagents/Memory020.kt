package com.jarves.mh.ui.myagents

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.agents.AgentLibrary
import com.jarves.mh.outlaw.agents.LibraryItem
import com.jarves.mh.outlaw.agents.MemoryImport
import com.jarves.mh.outlaw.agents.MemoryTidy
import com.jarves.mh.outlaw.agents.SharedFacts
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.ios.InsetGroupedRow
import com.jarves.mh.ui.design.ios.InsetGroupedSection
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.theme.OutlawTheme

const val MEMORY_IMPORT_TAG = "v020-memory-import"
const val MEMORY_IMPORT_FILE_TAG = "v020-memory-import-file"
const val MEMORY_TIDY_TAG = "v020-memory-tidy"
const val SHARED_FACTS_TAG = "v020-shared-facts"
const val LIBRARY_TAG = "v020-library"
const val LIBRARY_PINNED_TAG = "v020-library-pinned"
const val LIBRARY_PIN_TAG = "v020-library-pin-"
const val KEEP_LINE_TAG = "v020-keep-line"

/** 0.2.0 AD3: the shared facts, on the phone (the first name the person gives; zone and language from the phone). */
object SharedFactsStore {
    private const val PREFS = "outlaw_shared_facts"
    fun firstName(context: Context): String? = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("firstName", null)?.takeIf { it.isNotBlank() }
    fun setFirstName(context: Context, name: String) { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("firstName", name.trim().take(40)).apply() }
    fun facts(context: Context): SharedFacts.Facts {
        val locale = java.util.Locale.getDefault()
        return SharedFacts.Facts(firstName(context), java.time.ZoneId.systemDefault().id, locale.getDisplayLanguage(locale))
    }
    /** The line every agent's brief carries. */
    fun briefLine(context: Context): String = runCatching { SharedFacts.line(facts(context)) }.getOrDefault("")
}

/** 0.2.0 AD2: the nightly tidy — once a day, each agent's Mémoire loses its duplicates; the last result per agent is kept. */
object MemoryTidyRunner {
    private const val PREFS = "outlaw_memory_tidy"

    fun runIfDue(context: Context, now: Long = System.currentTimeMillis()) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val today = java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toEpochDay()
        if (!MemoryTidy.due(p.getLong("day", -1), today)) return
        val store = agentStore(context.filesDir)
        val e = p.edit().putLong("day", today)
        store.all().forEach { a ->
            val r = MemoryTidy.tidy(store.memory(a.id))
            if (r.merged > 0) { store.setMemory(a.id, r.text); e.putString(a.id, "$now|${r.merged}") }
        }
        e.apply()
    }

    /** (when, how many merged) of the agent's last tidy that merged something, or null. */
    fun last(context: Context, agentId: String): Pair<Long, Int>? = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(agentId, null)
        ?.split('|')?.takeIf { it.size == 2 }?.let { (a, b) -> a.toLongOrNull()?.let { t -> b.toIntOrNull()?.let { t to it } } }
}

/** 0.2.0 AD4: the store and agent a keep block in the chat belongs to (null = not an agent chat: nothing is drawn). */
class LibrarySink(val library: AgentLibrary, val agentId: String)

val LocalLibrarySink = staticCompositionLocalOf<LibrarySink?> { null }

/** AD4: a keep block — one quiet line in the thread, the item filed in the agent's Bibliothèque. */
@Composable
fun AgentKeepLine(item: LibraryItem, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    val sink = LocalLibrarySink.current ?: return
    LaunchedEffect(item.key) { runCatching { sink.library.keep(sink.agentId, item) } }
    Row(
        modifier.fillMaxWidth().wrapContentWidth(Alignment.CenterHorizontally).padding(vertical = 4.dp)
            .clip(CircleShape).background(c.textPrimary.copy(alpha = 0.06f)).padding(horizontal = 12.dp, vertical = 8.dp).testTag(KEEP_LINE_TAG),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(item.kind.icon(), null, tint = c.textSecondary, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        Text(stringResource(R.string.v020_keep_line, item.title), style = IosType.footnote, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private fun LibraryItem.Kind.icon() = when (this) {
    LibraryItem.Kind.FILE -> OutlawIcons.FileText
    LibraryItem.Kind.PAGE -> OutlawIcons.Globe
    LibraryItem.Kind.LINK -> OutlawIcons.Link
}

/**
 * The Mémoire tab's extras under the agent's own Mémoire: AD1 « Importer ma mémoire », AD2 the last tidy, AD3 the shared
 * facts, AD4 the Bibliothèque (« Épinglés » first).
 */
@Composable
fun AgentMemoryExtras(
    agentId: String,
    memory: String,
    onSave: (String) -> Unit,
    library: List<LibraryItem>,
    onPin: (LibraryItem, Boolean) -> Unit,
    onOpenItem: (LibraryItem) -> Unit,
    tidy: Pair<Long, Int>? = null,
    facts: SharedFacts.Facts? = null,
    onFirstName: (String) -> Unit = {},
) {
    val c = OutlawTheme.colors
    var importing by rememberSaveable(agentId) { mutableStateOf(false) }
    InsetGroupedSection {
        InsetGroupedRow(title = stringResource(R.string.v020_memory_import), chevron = true, divider = tidy != null, onClick = { importing = true }, modifier = Modifier.testTag(MEMORY_IMPORT_TAG))
        if (tidy != null) {
            // 0.2.2 polish A1: « Hier », « mardi », « 31 oct. » — never « 31/10/2026 ».
            val timeWords = com.jarves.mh.ui.design.relativeWords()
            val clockNow = LocalAgentClock.current
            InsetGroupedRow(
                title = stringResource(R.string.v020_memory_tidied, tidy.second),
                value = com.jarves.mh.ui.design.RelativeTime.format(tidy.first, clockNow(), timeWords),
                divider = false,
                modifier = Modifier.testTag(MEMORY_TIDY_TAG),
            )
        }
    }
    if (facts != null) {
        var editing by rememberSaveable { mutableStateOf(false) }
        InsetGroupedSection(header = stringResource(R.string.v020_shared_facts), modifier = Modifier.testTag(SHARED_FACTS_TAG)) {
            InsetGroupedRow(title = stringResource(R.string.v020_fact_first_name), value = facts.firstName ?: stringResource(R.string.v020_fact_add), onClick = { editing = true })
            InsetGroupedRow(title = stringResource(R.string.v020_fact_zone), value = facts.zone)
            InsetGroupedRow(title = stringResource(R.string.v020_fact_language), value = facts.language, divider = false)
        }
        if (editing) {
            var name by rememberSaveable { mutableStateOf(facts.firstName.orEmpty()) }
            com.jarves.mh.ui.settings.SettingsGlassDialog(
                title = stringResource(R.string.v020_fact_first_name),
                confirm = stringResource(R.string.action_save),
                onConfirm = { onFirstName(name); editing = false },
                dismissLabel = stringResource(R.string.action_cancel),
                onDismiss = { editing = false },
            ) {
                OutlinedTextField(name, { name = it.take(40) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        }
    }
    if (library.isNotEmpty()) {
        val pinned = library.filter { it.pinned }
        val rest = library.filterNot { it.pinned }
        if (pinned.isNotEmpty()) InsetGroupedSection(header = stringResource(R.string.v020_library_pinned), modifier = Modifier.testTag(LIBRARY_PINNED_TAG)) {
            pinned.forEachIndexed { i, it -> LibraryRow(it, i < pinned.lastIndex, onPin, onOpenItem) }
        }
        if (rest.isNotEmpty()) InsetGroupedSection(header = stringResource(R.string.v020_library), modifier = Modifier.testTag(LIBRARY_TAG)) {
            rest.forEachIndexed { i, it -> LibraryRow(it, i < rest.lastIndex, onPin, onOpenItem) }
        }
    }
    if (importing) {
        com.jarves.mh.ui.design.ios.OutlawSheet(onDismiss = { importing = false }, mediumDetent = false) {
            MemoryImportSheet { picked -> onSave(MemoryImport.file(memory, picked)); importing = false }
        }
    }
}

@Composable
private fun LibraryRow(item: LibraryItem, divider: Boolean, onPin: (LibraryItem, Boolean) -> Unit, onOpen: (LibraryItem) -> Unit) {
    val c = OutlawTheme.colors
    val pinLabel = stringResource(if (item.pinned) R.string.v020_unpin else R.string.v020_pin)
    InsetGroupedRow(
        title = item.title,
        below = {
            val sub = if (item.kind == LibraryItem.Kind.FILE) item.target else runCatching { java.net.URI(item.target).host }.getOrNull().orEmpty()
            Text(sub, style = IosType.footnote, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        leading = { Icon(item.kind.icon(), null, tint = c.textSecondary, modifier = Modifier.size(18.dp)) },
        trailing = {
            Box(
                Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Switch, onClickLabel = pinLabel) { onPin(item, !item.pinned) }
                    .semantics { contentDescription = pinLabel }.testTag(LIBRARY_PIN_TAG + item.key),
                contentAlignment = Alignment.Center,
            ) { Icon(OutlawIcons.Pin, null, tint = if (item.pinned) c.accent else c.textTertiary, modifier = Modifier.size(18.dp)) }
        },
        divider = divider,
        onClick = { onOpen(item) },
    )
}

/** AD1: paste the export of another assistant → tick what to keep → « Ranger ». */
@Composable
fun MemoryImportSheet(initial: String = "", onFile: (List<String>) -> Unit) {
    val c = OutlawTheme.colors
    var text by rememberSaveable { mutableStateOf(initial) }
    var read by rememberSaveable { mutableStateOf(false) }
    val items = remember(text, read) { if (read) MemoryImport.items(text) else emptyList() }
    var off by remember(items) { mutableStateOf(setOf<Int>()) }
    Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.v020_memory_import), style = IosType.title3, color = c.textPrimary)
        if (!read) {
            Text(stringResource(R.string.v020_memory_import_hint), style = IosType.footnote, color = c.textSecondary)
            OutlinedTextField(text, { text = it.take(40_000) }, minLines = 5, maxLines = 10, modifier = Modifier.fillMaxWidth())
            CardCapsule(stringResource(R.string.v020_memory_import_read), filled = true, modifier = Modifier.fillMaxWidth()) { if (text.isNotBlank()) read = true }
        } else {
            if (items.isEmpty()) Text(stringResource(R.string.v020_memory_import_none), style = IosType.callout, color = c.textSecondary)
            items.forEachIndexed { i, s ->
                val on = i !in off
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
                        .clickable(role = Role.Checkbox) { off = if (on) off + i else off - i }
                        .semantics { stateDescription = if (on) "✓" else "" }.padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(22.dp).clip(CircleShape).background(if (on) c.accent else c.textPrimary.copy(alpha = 0.10f)), contentAlignment = Alignment.Center) {
                        if (on) Icon(OutlawIcons.Check, null, tint = c.onAccent, modifier = Modifier.size(14.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(s, style = IosType.callout, color = c.textPrimary, modifier = Modifier.weight(1f))
                }
            }
            if (items.isNotEmpty()) CardCapsule(stringResource(R.string.v020_memory_import_file, items.size - off.size), filled = true, modifier = Modifier.fillMaxWidth().testTag(MEMORY_IMPORT_FILE_TAG)) {
                onFile(items.filterIndexed { i, _ -> i !in off })
            }
        }
    }
}
