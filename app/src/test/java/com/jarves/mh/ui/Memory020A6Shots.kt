package com.jarves.mh.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextReplacement
import com.jarves.mh.ui.myagents.IDENTITY_SOUL_EDITOR_TAG
import com.jarves.mh.ui.myagents.SOUL_MAX_CHARS
import com.jarves.mh.ui.myagents.AgentIdentityTab
import com.jarves.mh.ui.myagents.AgentPageTab
import com.jarves.mh.ui.myagents.AgentPageTabs
import com.jarves.mh.ui.myagents.IdentityEditorScreen
import com.jarves.mh.ui.myagents.MemoryView
import com.jarves.mh.ui.theme.OutlawTheme
import org.junit.Test
import org.robolectric.annotation.Config

/** 0.2.0 A6 goldens: the Mémoire tab (Liste, Graphe) and the full-screen editor — fr light, fr dark, Arabic RTL. */
abstract class Memory020A6Shots(private val variant: String, private val dark: Boolean, private val tag: String = "") : ScreenshotBase() {
    private fun n(s: String) = "${variant}_v020m_$tag$s"
    private fun golden(name: String, content: @Composable () -> Unit) {
        shot(name, dark, content = content)
        compose.onRoot().captureRoboImage("src/test/screenshots/$name.png")
    }

    private val ar = tag.isNotEmpty()
    private val memory = if (!ar) """
        ## Personnes
        - @Awa, ta sœur, vit à Abidjan.
        - @Koffi relit les contrats le vendredi.

        ## Projets
        - **Outlaw** : l’appli Android, sortie 0.2.0.
        - Le site du restaurant, en HTML.

        ## Préférences
        - Préfère les réponses courtes.
        - Écrit en français, tutoie.
    """.trimIndent() else """
        ## الأشخاص
        - @عائشة أختك، تعيش في أبيدجان.
        - @كوفي يراجع العقود يوم الجمعة.

        ## المشاريع
        - **Outlaw**: تطبيق أندرويد.
        - موقع المطعم.

        ## التفضيلات
        - يفضل الإجابات القصيرة.
        - يكتب بالعربية.
    """.trimIndent()
    private val soul = if (!ar) "Calme et bref, un peu d’humour. Dit « je ne sais pas » plutôt que d’inventer." else "هادئ ومختصر، مع قليل من الدعابة."

    @Composable
    private fun Tab(view: MemoryView) {
        Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background).verticalScroll(rememberScrollState())) {
            AgentPageTabs(AgentPageTab.MEMORY) {}
            AgentIdentityTab("a1", if (ar) "جول" else "Jules", soul, memory, onSavePersonality = {}, onSaveMemory = {}, initialView = view)
        }
    }

    @Test fun memoryList() = golden(n("memory_list")) { Tab(MemoryView.LIST) }

    @Test fun memoryGraph() = golden(n("memory_graph")) { Tab(MemoryView.GRAPH) }

    /** The « Âme » editor once something changed: « Enregistrer » in emerald. */
    @Test fun memoryEditor() {
        val name = n("memory_editor")
        shot(name, dark) {
            IdentityEditorScreen(
                title = androidx.compose.ui.res.stringResource(com.jarves.mh.R.string.v020m_soul), initial = soul,
                placeholder = "", fieldTag = IDENTITY_SOUL_EDITOR_TAG, maxChars = SOUL_MAX_CHARS, onCancel = {}, onSave = {},
            )
        }
        compose.onNodeWithTag(IDENTITY_SOUL_EDITOR_TAG).performTextReplacement(soul + if (ar) " يتحدث بالعربية." else " Tutoie, écrit en français.")
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("src/test/screenshots/$name.png")
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class Memory020A6ShotsFrLight : Memory020A6Shots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class Memory020A6ShotsFrDark : Memory020A6Shots("fr_dark", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class Memory020A6ShotsArDark : Memory020A6Shots("fr_dark", true, "ar_")
