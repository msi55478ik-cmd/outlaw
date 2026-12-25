package com.jarves.mh.ui.obsidian

import com.jarves.mh.harness.AgentInternalPaths
import com.jarves.mh.harness.AgyMode
import com.jarves.mh.harness.FileChangeKind
import com.jarves.mh.harness.TurnChanges
import com.jarves.mh.harness.TurnFileChange
import com.jarves.mh.harness.forPerson
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.ui.MarkdownBlock
import com.jarves.mh.ui.hasPersonChanges
import com.jarves.mh.ui.isAppOnlyCard
import com.jarves.mh.ui.parseMarkdown
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * v22-dupimg (Guest 2026-10-26 10:34, beta 2, Antigravity « Argon 4 », « Génère l'image d'un chien »): one image drawn
 * three times (the generated `brain/…/chien_1793035860458.jpg`, its workspace copy `chien.jpg`, the diff card's
 * `chien.jpg`), and a « 20 fichiers modifiés » card listing the harness's own `.agents/hooks.json`, `HISTORY.md`.
 *
 * Every media a turn draws goes through [TurnMediaRegistry]; a content (SHA-256 of the bytes) is drawn ONCE per turn
 * whatever its name. One test per render path, one per engine sharing the renderer, and Guest's transcript itself.
 */
@RunWith(RobolectricTestRunner::class)
class V22DupImgTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var project: File
    private lateinit var rootfs: File
    private val dog = ByteArray(48_000) { i -> ((i * 31 + 7) % 251).toByte() }
    private val cat = ByteArray(40_000) { i -> ((i * 17 + 3) % 241).toByte() }

    private val brain = "/root/.gemini/antigravity-cli/brain/7f3c"
    private val generated = "$brain/chien_1793035860458.jpg"

    @Before fun files() {
        project = tmp.newFolder("demo")
        rootfs = tmp.newFolder("rootfs")
        guestFile(generated).writeBytes(dog)
        File(project, "chien.jpg").writeBytes(dog)
    }

    /** PRoot: /workspace/demo/… is the project folder, everything else lives under the rootfs. */
    private fun guestFile(guest: String): File {
        val f = if (guest.startsWith("/workspace/demo/")) File(project, guest.removePrefix("/workspace/demo/")) else File(rootfs, guest.removePrefix("/"))
        f.parentFile?.mkdirs()
        return f
    }

    private val bridge: (String) -> File? = { g -> guestFile(g).takeIf { it.isFile } }
    private fun keys() = TurnMediaRegistry.fileKeys(bridge, project)

    private fun change(path: String, kind: FileChangeKind = FileChangeKind.ADDED, binary: Boolean = true, add: Int = 0) =
        TurnFileChange(path, kind, add, 0, null, "s-$path", binary = binary)

    private fun card(vararg files: TurnFileChange) = ChatMessage(fromUser = false, text = "", changes = TurnChanges("b", "a", AgyMode.AUTO, files.toList()))
    private fun step(tool: String, detail: String, isCommand: Boolean = false, output: String? = null) =
        ActivityItem(tool, detail, kind = ActivityKind.TOOL, tool = tool, isCommand = isCommand, output = output, durationMillis = 900L)

    /** Guest's turn as AgentTurnReducer lays it out, from his video (frames f01–f05). */
    private fun guestTurn(answer: String): List<ChatMessage> = listOf(
        ChatMessage(fromUser = true, text = "Génère l'image d'un chien"),
        ChatMessage(fromUser = false, text = "Je suis en train de générer l’image d’un chien pour vous. Je vous préviens dès qu’elle est prête !"),
        ChatMessage(
            fromUser = false, text = "", workedMillis = 200_000L,
            workItems = listOf(
                step("Generate image", "{\"ImageName\":\"chien\",\"Prompt\":\"un chien\"}", output = generated),
                step("Bash", "cp $generated /workspace/demo/chien.jpg", isCommand = true),
            ),
        ),
        ChatMessage(fromUser = false, text = answer),
        ChatMessage(fromUser = false, text = "", workedMillis = 216_000L),
        card(
            change("chien.jpg"),
            // critic R1 M1: the Studio folder the app rewrites in the running project (`.outlaw-harness/`, HISTORY.md
            // « nouveau » right after `.agents/hooks.json` in his frame) and the app's chat state. (The managed approval
            // hook is dropped when the turn is recorded — atelier/V22StudioHarnessFilesTest.)
            change(".outlaw-harness/HISTORY.md", binary = false, add = 12),
            change(".outlaw-harness/MANIFEST.md", binary = false, add = 60),
            change(".outlaw-harness/STATUS.md", binary = false, add = 4),
            change(".outlaw-harness/bin/outlaw-run", binary = false, add = 40),
            change(".outlaw-harness/live/theme.json", binary = false, add = 30),
            change(".outlaw/state/chat.json", binary = false, add = 80),
        ),
    )

    private val markdownAnswer = "Voici l'image d'un chien que j'ai générée :\n\n![chien]($generated)\n\n" +
        "Elle a également été enregistrée dans votre espace de travail : /workspace/demo/chien.jpg"
    private val bareAnswer = "Voici l'image d'un chien que j'ai générée : $generated\n\n" +
        "Elle a également été enregistrée dans votre espace de travail : /workspace/demo/chien.jpg"

    /** Every media the chat draws for [messages], in reading order, as (source, path). Step previews included. */
    private fun drawn(messages: List<ChatMessage>, plan: TurnMediaRegistry.Plan = TurnMediaRegistry.plan(messages, ChatMediaB2.inputsOf(messages), keys())): List<Pair<TurnMediaRegistry.Source, String>> {
        val out = ArrayList<Pair<TurnMediaRegistry.Source, String>>()
        messages.forEach { m ->
            val media = plan[m.id]
            if (m.changes != null) { media.cardFiles.forEach { out += TurnMediaRegistry.Source.CHANGES_CARD to it }; return@forEach }
            if (!m.fromUser && m.text.isNotBlank()) {
                // critic R1 M2: what MarkdownText really draws inline — the renderer's own parser (image-only lines, every
                // `![…](…)` form), every image numbered in reading order, the chat-media ones drawn large unless skipped.
                // critic R2 S-F(b): the text exactly as AssistantMessage hands it to MarkdownText (ChatScreen: the plan card's
                // planBodyWithoutTitle, then shortGuestPaths), so a src the shortening rewrote or an ordinal it shifted fails here.
                val shown = ProotBridge.shortGuestPaths(if (m.planMode) com.jarves.mh.ui.planBodyWithoutTitle(m.text) else m.text)
                parseMarkdown(shown).filterIsInstance<MarkdownBlock.Images>().flatMap { b -> b.images.map { it.src } }
                    .forEachIndexed { i, src -> if (ProotBridge.isChatMedia(src) && i !in media.skipInline) out += TurnMediaRegistry.Source.MARKDOWN_INLINE to src }
                media.strip.forEach { out += (if (it in media.stripFiles) TurnMediaRegistry.Source.TOOL_OUTPUT else TurnMediaRegistry.Source.TEXT_REFERENCE) to it }
            }
            media.stepPreviews.forEach { out += TurnMediaRegistry.Source.STEP_PREVIEW to it }
        }
        return out
    }

    /** How many times each content is drawn (by the bytes the test wrote). */
    private fun timesDrawn(messages: List<ChatMessage>, bytes: ByteArray): Int =
        drawn(messages).count { (_, p) -> resolve(p)?.readBytes()?.contentEquals(bytes) == true }

    private fun resolve(p: String): File? = if (p.startsWith("/")) bridge(ChatMediaB2.plainPath(p)) else File(project, ChatMediaB2.plainPath(p)).takeIf { it.isFile }

    // ---- Guest's transcript ----

    @Test fun guestsDogIsDrawnOnceWhenTheAnswerShowsItInline() {
        val turn = guestTurn(markdownAnswer)
        assertEquals("drawn: ${drawn(turn)}", 1, timesDrawn(turn, dog))
        // The one the person sees first stays: the generated image inside the answer.
        assertEquals(TurnMediaRegistry.Source.MARKDOWN_INLINE to generated, drawn(turn).single())
    }

    @Test fun guestsDogIsDrawnOnceWhenTheAnswerNamesBothPaths() {
        val turn = guestTurn(bareAnswer)
        assertEquals("drawn: ${drawn(turn)}", 1, timesDrawn(turn, dog))
        assertEquals(TurnMediaRegistry.Source.TEXT_REFERENCE to generated, drawn(turn).single())
    }

    @Test fun guestsCardListsOnlyHisFileAndRedrawsNothing() {
        val turn = guestTurn(markdownAnswer)
        val changes = turn.last().changes!!
        assertEquals(listOf("chien.jpg"), changes.forPerson().files.map { it.path })
        assertEquals(1, changes.forPerson().files.size)
        val plan = TurnMediaRegistry.plan(turn, emptySet(), keys())
        assertEquals(emptyList<String>(), plan[turn.last().id].cardFiles)
    }

    @Test fun aTurnThatOnlyTouchedHarnessFilesHasNoCardRows() {
        val c = card(change(".outlaw-harness/HISTORY.md", binary = false), change(".outlaw-harness/STATUS.md", binary = false), change(".outlaw/attachments/c1/a.png")).changes!!
        assertTrue(c.forPerson().files.isEmpty())
    }

    @Test fun harnessPathsAreRecognisedAndUserFilesAreNot() {
        // critic R1 S7: only what the app writes; the person's rule files, hooks and engine settings stay reviewable.
        listOf(".outlaw/attachments/c/a.png", "app/.outlaw/x", ".outlaw-harness/HISTORY.md", "./.outlaw-harness/bin/outlaw-run").forEach {
            assertTrue(it, AgentInternalPaths.isInternal(it))
        }
        listOf("chien.jpg", "HISTORY.md", "AGENTS.md", "MEMORY.md", "GEMINI.md", "hooks.json", ".agents/hooks.json", ".agents/skills/x/SKILL.md",
            ".gemini/settings.json", ".codex/config.toml", "docs/HISTORY.md", "agents/hooks.json", "app/src/main.kt", ".gitignore", "README.md").forEach {
            assertFalse(it, AgentInternalPaths.isInternal(it))
        }
    }

    // ---- one test per render path ----

    /** Path 1, tool output: a file a step handed over (send_file) and the same bytes named again in prose under another name. */
    @Test fun toolOutputThenATextReferenceToACopy() {
        guestFile("/workspace/demo/out/logo.png").writeBytes(cat)
        guestFile("/workspace/demo/out/logo-copie.png").writeBytes(cat)
        val turn = listOf(
            ChatMessage(fromUser = true, text = "Fais un logo"),
            ChatMessage(fromUser = false, text = "Voici le logo. Copie : /workspace/demo/out/logo-copie.png",
                workItems = listOf(step("send_file", "{\"path\":\"/workspace/demo/out/logo.png\"}"))),
        )
        assertEquals("drawn: ${drawn(turn)}", 1, timesDrawn(turn, cat))
    }

    /** Path 2, markdown inline: the same picture as two `![…]()` under two names, in two answers of the turn. */
    @Test fun markdownInlineTwiceUnderTwoNames() {
        guestFile("/workspace/demo/out/a.png").writeBytes(cat)
        guestFile("/workspace/demo/out/b.png").writeBytes(cat)
        val turn = listOf(
            ChatMessage(fromUser = true, text = "Montre"),
            ChatMessage(fromUser = false, text = "Le rendu :\n\n![a](/workspace/demo/out/a.png)"),
            ChatMessage(fromUser = false, text = "Je l’ai aussi mis là :\n\n![b](/workspace/demo/out/b.png)\n\nFin."),
        )
        assertEquals("drawn: ${drawn(turn)}", 1, timesDrawn(turn, cat))
        val plan = TurnMediaRegistry.plan(turn, emptySet(), keys())
        assertEquals("the renderer skips the answer's first inline image, the text is left as written", setOf(0), plan[turn[2].id].skipInline)
    }

    // ---- critic R1 S2 / S4 / S5: the first frame ----

    @Test fun theFirstFrameReadsNoDiskAndKeepsTheInlineImageTheStreamShowed() {
        val turn = guestTurn(markdownAnswer)
        val quickKey = TurnMediaRegistry.quickKeys(emptyMap())
        assertEquals("nothing known yet = pending, without touching the file", TurnMediaRegistry.PENDING, quickKey("/workspace/demo/chien.jpg"))
        val quick = TurnMediaRegistry.plan(turn, emptySet(), quickKey)
        // The inline dog the streaming bubble already showed stays; the copies wait for their bytes (no flash of a duplicate).
        assertEquals(listOf(TurnMediaRegistry.Source.MARKDOWN_INLINE to generated), drawn(turn, quick))
    }

    @Test fun theFullPlansKeysMakeTheNextFirstFrameIdentical() {
        val turn = guestTurn(markdownAnswer)
        val full = TurnMediaRegistry.plan(turn, emptySet(), keys())
        val again = TurnMediaRegistry.plan(turn, emptySet(), TurnMediaRegistry.quickKeys(full.keys))
        assertEquals("same decisions = no recomposition, no flicker", full, again)
        assertEquals(full.hashCode(), again.hashCode())
    }

    // ---- critic R1 S3 / S8: the live turn and plans ----

    @Test fun aLiveWriteStepDoesNotPreviewTheFileItsStreamingAnswerShows() {
        val named = TurnMediaRegistry.mediaNamedIn("Voilà :\n\n![logo](/workspace/demo/out/logo.png)")
        assertFalse(TurnMediaRegistry.notNamed("/workspace/demo/out/logo.png", named))
        assertFalse("a relative name of the same file", TurnMediaRegistry.notNamed("out/logo.png", named))
        assertTrue(TurnMediaRegistry.notNamed("/workspace/demo/out/autre.png", named))
        assertTrue("nothing streamed yet", TurnMediaRegistry.notNamed("/workspace/demo/out/logo.png", TurnMediaRegistry.mediaNamedIn("")))
    }

    @Test fun aPlanDrawsItsInlineImagesThroughThePlanAndClaimsNoStrip() {
        guestFile("/workspace/demo/out/maquette.png").writeBytes(cat)
        guestFile("/workspace/demo/out/maquette-copie.png").writeBytes(cat)
        val turn = listOf(
            ChatMessage(fromUser = true, text = "Propose un plan"),
            ChatMessage(fromUser = false, text = "Plan\n\n![m](/workspace/demo/out/maquette.png)\n\n1. Faire /workspace/demo/out/autre.png", planMode = true),
            ChatMessage(fromUser = false, text = "La même :\n\n![c](/workspace/demo/out/maquette-copie.png)"),
        )
        val plan = TurnMediaRegistry.plan(turn, emptySet(), keys())
        assertEquals("a plan has no strip", emptyList<String>(), plan[turn[1].id].strip)
        assertEquals("the plan drew it, the answer's copy is skipped", setOf(0), plan[turn[2].id].skipInline)
    }

    // ---- critic R1 M2 / S1: the inline images are the renderer's, every markdown form ----

    private fun oneAnswer(text: String) = listOf(ChatMessage(fromUser = true, text = "Montre"), ChatMessage(fromUser = false, text = text))

    @Test fun anImageInTheMiddleOfASentenceIsDrawnOnceUnderTheAnswer() {
        guestFile("/workspace/demo/out/chart.png").writeBytes(cat)
        val turn = oneAnswer("Voilà ![chart](/workspace/demo/out/chart.png). Version finale.")
        assertEquals("drawn: ${drawn(turn)}", 1, timesDrawn(turn, cat))
        assertEquals(TurnMediaRegistry.Source.TEXT_REFERENCE, drawn(turn).single().first)
    }

    @Test fun anImageInACodeBlockIsDrawnAtMostOnce() {
        guestFile("/workspace/demo/out/f.png").writeBytes(cat)
        val turn = oneAnswer("Le code :\n\n```md\n![f](/workspace/demo/out/f.png)\n```\n\nEt voilà : /workspace/demo/out/f.png")
        assertEquals("drawn: ${drawn(turn)}", 1, timesDrawn(turn, cat))
    }

    @Test fun theTitleFormIsDrawnOnceInline() {
        val turn = oneAnswer("Le chien :\n\n![chien](/workspace/demo/chien.jpg \"Chien\")\n\nIl est dans /workspace/demo/chien.jpg")
        assertEquals("drawn: ${drawn(turn)}", 1, timesDrawn(turn, dog))
        assertEquals(TurnMediaRegistry.Source.MARKDOWN_INLINE, drawn(turn).single().first)
    }

    @Test fun theAngleBracketFormIsDrawnOnceInline() {
        val turn = oneAnswer("Le chien :\n\n![chien](</workspace/demo/chien.jpg>)\n\nCopie : /workspace/demo/chien.jpg")
        assertEquals("drawn: ${drawn(turn)}", 1, timesDrawn(turn, dog))
        assertEquals(TurnMediaRegistry.Source.MARKDOWN_INLINE, drawn(turn).single().first)
    }

    /** critic R2 S-B: the `<…>` form of a guest path outside the project is drawn from that path, once, not shortened. */
    @Test fun theAngleBracketFormOfARootPathKeepsItsSrc() {
        val text = "Le chien :\n\n![chien](<$generated>)\n\nAussi : $generated"
        val shown = ProotBridge.shortGuestPaths(text)
        assertTrue(shown, "![chien](<$generated>)" in shown)
        assertTrue("the bare mention is still shortened: $shown", shown.endsWith("Aussi : chien_1793035860458.jpg"))
        assertEquals(TurnMediaRegistry.inlineImages(text), TurnMediaRegistry.inlineImages(shown))
        val turn = oneAnswer(text)
        assertEquals("drawn: ${drawn(turn)}", 1, timesDrawn(turn, dog))
        assertEquals(TurnMediaRegistry.Source.MARKDOWN_INLINE to generated, drawn(turn).single())
    }

    /** critic R2 S-F(b): a plan card's dropped title line never shifts the ordinals MarkdownText skips by. */
    @Test fun aPlanWithATitleSkipsTheRightImage() {
        val plan = ChatMessage(fromUser = false, planMode = true, text = "## Plan\n\n![chien]($generated)\n\n1. Copier\n\n![copie](/workspace/demo/chien.jpg)")
        val turn = listOf(ChatMessage(fromUser = true, text = "Plan ?"), plan)
        assertEquals(setOf(1), TurnMediaRegistry.plan(turn, emptySet(), keys())[plan.id].skipInline)
        assertEquals(listOf(TurnMediaRegistry.Source.MARKDOWN_INLINE to generated), drawn(turn))
    }

    /** critic R2 S-C: the full plan's keys never make an equal plan unequal; a committed message is parsed once per text. */
    @Test fun planEqualityIgnoresKeysAndParsesAreMemoized() {
        val turn = guestTurn(markdownAnswer)
        val full = TurnMediaRegistry.plan(turn, emptySet(), keys())
        val quick = TurnMediaRegistry.plan(turn, emptySet(), TurnMediaRegistry.quickKeys(full.keys))
        assertEquals("same decisions, other keys", TurnMediaRegistry.Plan(emptyMap()), TurnMediaRegistry.Plan(emptyMap(), emptyMap(), mapOf("a.png" to "sha256:1")))
        assertEquals(full, quick)
        assertEquals(full.hashCode(), quick.hashCode())
        assertTrue(full.keys.isNotEmpty())
        val id = "memo-${System.nanoTime()}"
        val first = TurnMediaRegistry.inlineImages(id, markdownAnswer)
        assertTrue("same text: the cached parse", first === TurnMediaRegistry.inlineImages(id, markdownAnswer))
        assertEquals(listOf(generated, "/workspace/demo/x.png"), TurnMediaRegistry.inlineImages(id, markdownAnswer + "\n\n![x](/workspace/demo/x.png)"))
    }

    /** critic R2 S-D: the live answer is read for media up to its last finished line only; a line being typed waits. */
    @Test fun theLiveAnswerIsReadByCompletedLines() {
        val typing = "Voici :\n\n![chien]($generated)\n\nCopie : /workspace/demo/chi"
        val end = TurnMediaRegistry.completedEnd(typing)
        assertEquals(typing.lastIndexOf('\n'), end)
        assertEquals(listOf(generated), TurnMediaRegistry.mediaNamedIn(typing.take(end)))
        assertEquals("one more token on the same line: same end", end, TurnMediaRegistry.completedEnd(typing + "en"))
        val done = typing + "en.jpg\n"
        assertTrue(TurnMediaRegistry.mediaNamedIn(done.take(TurnMediaRegistry.completedEnd(done))).contains("/workspace/demo/chien.jpg"))
        assertEquals(0, TurnMediaRegistry.completedEnd("pas encore de ligne"))
        // critic R3 N2: an answer that ends on its whole image line counts it before any newline; half an image waits.
        val endsOnImage = "Voici ton chien :\n![chien](/workspace/demo/chien.jpg)"
        assertEquals(endsOnImage.length, TurnMediaRegistry.completedEnd(endsOnImage))
        assertTrue(TurnMediaRegistry.mediaNamedIn(endsOnImage.take(TurnMediaRegistry.completedEnd(endsOnImage))).contains("/workspace/demo/chien.jpg"))
        assertEquals(endsOnImage.indexOf('\n'), TurnMediaRegistry.completedEnd(endsOnImage.dropLast(1)))
        assertEquals("text after the image on the same line waits", endsOnImage.indexOf('\n'), TurnMediaRegistry.completedEnd("$endsOnImage et"))
    }

    /** critic R2 S-E: an old card holding only the app's files gets no list item; one with a file of the person's does. */
    @Test fun anAppOnlySavedCardIsNotListed() {
        val appOnly = card(change(".outlaw-harness/HISTORY.md", binary = false, add = 3), change(".outlaw/state/chat.json", binary = false, add = 1))
        val mixed = card(change(".outlaw-harness/HISTORY.md", binary = false, add = 3), change("chien.jpg"))
        assertTrue(appOnly.isAppOnlyCard())
        assertFalse(mixed.isAppOnlyCard())
        assertFalse(ChatMessage(fromUser = false, text = "x").isAppOnlyCard())
        assertFalse(appOnly.hasPersonChanges())
        assertTrue(mixed.hasPersonChanges())
    }

    @Test fun theSameImageWrittenTwiceInOneAnswerIsDrawnOnceTheFirstTime() {
        val turn = oneAnswer("![chien](/workspace/demo/chien.jpg)\n\nEncore :\n\n![chien](/workspace/demo/chien.jpg)")
        assertEquals("drawn: ${drawn(turn)}", 1, timesDrawn(turn, dog))
        assertEquals(setOf(1), TurnMediaRegistry.plan(turn, emptySet(), keys())[turn[1].id].skipInline)
    }

    /** Path 3, workspace-saved file: Guest's case — generated outside the project, saved in it under a new name. */
    @Test fun workspaceSavedCopyOfAGeneratedImage() {
        val turn = guestTurn(bareAnswer).take(4)
        assertEquals("drawn: ${drawn(turn)}", 1, timesDrawn(turn, dog))
    }

    /** Path 4, file-change card: the card's new image is the one the answer showed under another name. */
    @Test fun changesCardDoesNotRedrawWhatTheAnswerShowed() {
        val turn = guestTurn(markdownAnswer)
        val plan = TurnMediaRegistry.plan(turn, emptySet(), keys())
        assertEquals(emptyList<String>(), plan[turn.last().id].cardFiles)
        // and when the answer showed nothing, the card shows it, once.
        val silent = guestTurn("C’est fait.")
        assertEquals(listOf("chien.jpg"), TurnMediaRegistry.plan(silent, emptySet(), keys())[silent.last().id].cardFiles)
        assertEquals(1, timesDrawn(silent, dog))
    }

    /** Path 5, final summary: a closing answer that repeats the picture already shown. */
    @Test fun finalSummaryDoesNotRepeatThePicture() {
        val turn = guestTurn(markdownAnswer).toMutableList()
        turn.add(turn.size - 1, ChatMessage(fromUser = false, text = "Résumé : l’image est dans ![chien](/workspace/demo/chien.jpg) et aussi $generated."))
        assertEquals("drawn: ${drawn(turn)}", 1, timesDrawn(turn, dog))
    }

    /** Path 6, the write step's own preview (work details): never takes the image from the answer, never doubles it. */
    @Test fun stepPreviewOnlyWhenNoAnswerShowedIt() {
        guestFile("/workspace/demo/out/plan.png").writeBytes(cat)
        guestFile("/workspace/demo/out/plan-final.png").writeBytes(cat)
        val write = step("Write", "{\"file_path\":\"/workspace/demo/out/plan.png\"}")
        val shown = listOf(
            ChatMessage(fromUser = true, text = "Dessine le plan"),
            ChatMessage(fromUser = false, text = "", workItems = listOf(write)),
            ChatMessage(fromUser = false, text = "Le plan : ![plan](/workspace/demo/out/plan-final.png)"),
        )
        assertEquals("drawn: ${drawn(shown)}", 1, timesDrawn(shown, cat))
        // « Le plan : ![plan](…) » is mid-sentence: MarkdownText leaves it as text, the strip under the answer draws it
        // (critic R1 M2 — this test used to count it with the registry's own regex as an inline image).
        assertEquals(TurnMediaRegistry.Source.TEXT_REFERENCE, drawn(shown).single().first)
        val notShown = shown.take(2) + ChatMessage(fromUser = false, text = "Le plan est prêt.")
        assertEquals(listOf(TurnMediaRegistry.Source.STEP_PREVIEW to "/workspace/demo/out/plan.png"), drawn(notShown))
    }

    // ---- the guard rails of the key ----

    /** A name match is not a content match: `chat.jpg` in the project and `brain/…/chat.jpg` are two pictures. */
    @Test fun twoDifferentImagesWithTheSameNameAreBothDrawn() {
        guestFile("/workspace/demo/chat.jpg").writeBytes(cat)
        guestFile("$brain/chat.jpg").writeBytes(dog)
        val turn = listOf(
            ChatMessage(fromUser = true, text = "Deux images"),
            ChatMessage(fromUser = false, text = "Une : $brain/chat.jpg\n\nAutre : [chat](chat.jpg)"),
        )
        assertEquals(1, timesDrawn(turn, cat))
        assertEquals(1, timesDrawn(turn, dog))
    }

    @Test fun theNextTurnDrawsItsOwnImageAgain() {
        val turn = guestTurn(markdownAnswer)
        val again = turn + listOf(
            ChatMessage(fromUser = true, text = "Remontre-la"),
            ChatMessage(fromUser = false, text = "La voici : /workspace/demo/chien.jpg"),
        )
        assertEquals(2, timesDrawn(again, dog))
    }

    @Test fun thePersonsOwnPhotoSavedUnderAnotherNameIsNotEchoed() {
        File(project, ".outlaw/attachments/c1/photo.jpg").apply { parentFile?.mkdirs() }.writeBytes(cat)
        guestFile("/workspace/demo/out/photo-recadree.jpg").writeBytes(cat)
        val photo = com.jarves.mh.model.ChatAttachment(displayName = "photo.jpg", relativePath = ".outlaw/attachments/c1/photo.jpg", mimeType = "image/jpeg", sizeBytes = cat.size.toLong())
        val turn = listOf(
            ChatMessage(fromUser = true, text = "Regarde", attachments = listOf(photo)),
            ChatMessage(fromUser = false, text = "Je l’ai copiée : /workspace/demo/out/photo-recadree.jpg"),
        )
        assertEquals(0, timesDrawn(turn, cat))
    }

    @Test fun anUnreadableFileFallsBackToTheNameRule() {
        val turn = listOf(
            ChatMessage(fromUser = true, text = "x"),
            ChatMessage(fromUser = false, text = "Voici /workspace/demo/out/gone.png"),
            card(change("out/gone.png")),
        )
        val d = drawn(turn)
        assertEquals(listOf(TurnMediaRegistry.Source.TEXT_REFERENCE to "/workspace/demo/out/gone.png"), d)
    }

    // ---- every engine that shares the renderer ----

    /** Antigravity: generate_image into brain/, cp into the project, markdown + bare path, diff card. */
    @Test fun engineAntigravity() {
        assertEquals(1, timesDrawn(guestTurn(markdownAnswer), dog))
    }

    /** Claude Code: a Write step (file_path), the answer names the file, the diff card has it. */
    @Test fun engineClaude() {
        guestFile("/workspace/demo/out/chart.png").writeBytes(cat)
        guestFile("/workspace/demo/out/chart-v2.png").writeBytes(cat)
        val turn = listOf(
            ChatMessage(fromUser = true, text = "Fais le graphique"),
            ChatMessage(fromUser = false, text = "Voilà ![chart](out/chart.png). Version finale : out/chart-v2.png",
                workItems = listOf(step("Write", "{\"file_path\":\"/workspace/demo/out/chart.png\"}"))),
            card(change("out/chart.png"), change("out/chart-v2.png"), change(".claude/settings.local.json", binary = false)),
        )
        assertEquals("drawn: ${drawn(turn)}", 1, timesDrawn(turn, cat))
    }

    /** Codex: an apply_patch / shell copy, the answer names the copy by a relative markdown link, the diff card. */
    @Test fun engineCodex() {
        guestFile("/workspace/demo/assets/hero.png").writeBytes(cat)
        guestFile("/workspace/demo/public/hero.png").writeBytes(cat)
        val turn = listOf(
            ChatMessage(fromUser = true, text = "Ajoute l’image d’accueil"),
            ChatMessage(fromUser = false, text = "", workItems = listOf(step("Bash", "cp assets/hero.png public/hero.png", isCommand = true), step("apply_patch", "{\"path\":\"/workspace/demo/index.html\"}"))),
            ChatMessage(fromUser = false, text = "Image ajoutée : [hero](assets/hero.png), servie depuis [public](public/hero.png)."),
            card(change("assets/hero.png"), change("public/hero.png"), change("index.html", FileChangeKind.MODIFIED, binary = false, add = 2)),
        )
        assertEquals("drawn: ${drawn(turn)}", 1, timesDrawn(turn, cat))
    }

    /** The native engine: send_file hands the image over, the closing line names the saved copy, the diff card. */
    @Test fun engineNative() {
        guestFile("/workspace/demo/out/carte.png").writeBytes(cat)
        guestFile("/workspace/demo/carte.png").writeBytes(cat)
        val turn = listOf(
            ChatMessage(fromUser = true, text = "Fais la carte"),
            ChatMessage(fromUser = false, text = "La carte est prête.", workItems = listOf(step("send_file", "{\"path\":\"/workspace/demo/out/carte.png\"}"))),
            ChatMessage(fromUser = false, text = "Copie à la racine : /workspace/demo/carte.png"),
            card(change("out/carte.png"), change("carte.png")),
        )
        assertEquals("drawn: ${drawn(turn)}", 1, timesDrawn(turn, cat))
    }
}
