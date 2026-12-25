package com.jarves.mh.ui

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import com.jarves.mh.ui.design.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.jarves.mh.R
import com.jarves.mh.ui.design.Radius
import com.jarves.mh.ui.design.Space
import com.jarves.mh.ui.design.forMessage
import com.jarves.mh.ui.theme.OutlawTheme

/**
 * Project memory (0.3): the AGENTS.md at the project root. agy reads it automatically on every
 * request (with GEMINI.md and .agents/rules/<name>.md), so what is written here is what the agent
 * always knows about this project: stack, conventions, commands, things to never do.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProjectMemoryScreen(
    projectName: String,
    initialText: String,
    onSave: (String) -> Unit,
    onClose: () -> Unit,
    /** v25: the project whose learned facts are shown under its AGENTS.md (null: none shown). */
    projectId: String? = null,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val store = androidx.compose.runtime.remember { com.jarves.mh.outlaw.economy.EconomyStore.forApp(context.filesDir) }
    var facts by androidx.compose.runtime.remember(projectId) { mutableStateOf(emptyList<com.jarves.mh.outlaw.economy.EnvFacts.Fact>()) }
    var reads by androidx.compose.runtime.remember(projectId) { androidx.compose.runtime.mutableIntStateOf(0) }
    androidx.compose.runtime.LaunchedEffect(projectId, reads) {
        facts = if (projectId == null) emptyList() else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { store.learned(projectId) }
    }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        ProjectMemoryContent(
            projectName, initialText, onSave, onClose,
            learned = facts.mapNotNull { LearnedFactRow.of(it) },
            onForget = { id ->
                if (projectId != null) scope.launch { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { store.forget(projectId, id) }; reads++ }
            },
        )
    }
}

/**
 * v25: one fact Outlaw learned on the phone for this project, as the Mémoire shows it: a command that works here instead
 * of one that fails ([working], [failing]), or a value the code needs ([working] = its name, [value], or [private]).
 */
internal data class LearnedFactRow(val id: String, val working: String, val failing: String? = null, val private: Boolean = false, val value: String? = null) {
    companion object {
        fun of(f: com.jarves.mh.outlaw.economy.EnvFacts.Fact): LearnedFactRow? = when (f.family) {
            "form_repair" -> f.workingForm()?.takeIf { it.isNotBlank() }?.let { w -> LearnedFactRow(f.id, w, f.params.optString("a").takeIf { it.isNotBlank() }) }
            else -> f.params.optString("var").takeIf { it.isNotBlank() }?.let { v ->
                val secret = f.params.optBoolean("secret")
                val good = if (secret) null else com.jarves.mh.outlaw.economy.EnvFacts.best(f.params.optJSONObject("good"))?.let { com.jarves.mh.outlaw.vault.VaultMask.scrub(it) }
                LearnedFactRow(f.id, v, private = secret, value = good)
            }
        }
    }
}

const val LEARNED_FACTS_TAG = "v25-learned-facts"
const val LEARNED_FACT_FORGET_TAG = "v25-learned-fact-forget"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProjectMemoryContent(
    projectName: String,
    initialText: String,
    onSave: (String) -> Unit,
    onClose: () -> Unit,
    learned: List<LearnedFactRow> = emptyList(),
    onForget: (String) -> Unit = {},
) {
    val colors = OutlawTheme.colors
    var text by rememberSaveable(initialText) { mutableStateOf(initialText) }
    Scaffold(
        containerColor = colors.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(stringResource(R.string.memory_title), style = MaterialTheme.typography.titleMedium)
                        Text(projectName, style = MaterialTheme.typography.labelMedium, color = colors.textTertiary)
                    }
                },
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, stringResource(R.string.hci_close)) } },
                actions = {
                    TextButton(onClick = { onSave(text); onClose() }, enabled = text != initialText) {
                        Text(stringResource(R.string.memory_save))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.background),
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().padding(horizontal = Space.screen),
            verticalArrangement = Arrangement.spacedBy(Space.s2),
        ) {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                placeholder = { Text(stringResource(R.string.memory_placeholder), color = colors.textTertiary) },
                // AGENTS.md is the user's own text: it follows its own direction (French/Markdown stays LTR in the ar UI).
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = com.jarves.mh.ui.design.JetBrainsMono).forMessage(),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                shape = Radius.shapeM,
                modifier = Modifier.fillMaxWidth().weight(1f).padding(bottom = if (learned.isEmpty()) Space.s3 else 0.dp),
            )
            if (learned.isNotEmpty()) LearnedFacts(learned, onForget)
        }
    }
}

/**
 * v25: « Appris sur ce téléphone » — what Outlaw learned about this phone for this project (a command that fails here and
 * the one that works, a value the code needs), each one a title and a 48 dp forget action. Kept in the app's files,
 * never in the project; a forgotten fact is never learned again.
 */
@Composable
private fun LearnedFacts(rows: List<LearnedFactRow>, onForget: (String) -> Unit) {
    val colors = OutlawTheme.colors
    val forget = stringResource(R.string.v25_forget)
    Column(Modifier.fillMaxWidth().heightIn(max = 240.dp).verticalScroll(rememberScrollState()).padding(bottom = Space.s3).testTag(LEARNED_FACTS_TAG)) {
        Text(
            stringResource(R.string.v25_learned_here), style = com.jarves.mh.ui.obsidian.ObsidianType.caption, color = colors.textSecondary,
            modifier = Modifier.padding(vertical = Space.s2).semantics { heading() },
        )
        rows.forEach { r ->
            // Design review MUST 1: commands and names are isolated (FSI … PDI) so an Arabic line keeps its own order.
            fun iso(s: String) = "\u2068$s\u2069"
            val title = when {
                r.failing != null -> stringResource(R.string.v25_fact_use, iso(r.working), iso(r.failing))
                r.private -> stringResource(R.string.v25_fact_private, iso(r.working))
                r.value != null -> stringResource(R.string.v25_fact_value, iso(r.working), iso(r.value))
                else -> r.working
            }
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title, style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                com.jarves.mh.ui.myagents.ForgetButton(forget, title, LEARNED_FACT_FORGET_TAG) { onForget(r.id) }
            }
        }
    }
}
