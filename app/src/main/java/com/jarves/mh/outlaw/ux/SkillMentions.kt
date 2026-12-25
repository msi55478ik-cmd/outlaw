/*
 * Behaviour adapted from OpenAI Codex (https://github.com/openai/codex, codex-rs/skills/src/mentions.rs and the
 * `<skill>` fragment of codex-rs/ext/skills/src/fragments.rs, main of 2026-10-31), Copyright 2025 OpenAI, licensed under
 * the Apache License, Version 2.0 (http://www.apache.org/licenses/LICENSE-2.0). Rewritten in Kotlin for Outlaw.
 * See THIRD_PARTY_NOTICES.
 */
package com.jarves.mh.outlaw.ux

/**
 * `$name` in the person's message names a skill (Codex's tool-mention sigil): each named skill's SKILL.md is attached to
 * the prompt in Codex's `<skill>` block, so the model follows it from the first step — explicit-only skills included.
 * Names are matched against the skills that exist; common environment variables (`$PATH`, `$HOME`…) never count.
 */
object SkillMentions {
    private val MENTION = Regex("""(?<![A-Za-z0-9_$])\$([A-Za-z0-9_][A-Za-z0-9_:\-]*)""")
    private val ENV = setOf("PATH", "HOME", "USER", "SHELL", "PWD", "TMPDIR", "TEMP", "TMP", "LANG", "TERM", "XDG_CONFIG_HOME")
    private const val MAX_SKILL_CHARS = 32_000
    private const val MAX_SKILLS = 4

    /** The skills [text] names with `$`, in order of first mention, at most [MAX_SKILLS]. */
    fun named(text: String, skills: List<RepoExtensions.Skill>): List<RepoExtensions.Skill> {
        val byName = skills.associateBy { it.name }
        return MENTION.findAll(text).map { it.groupValues[1].trimEnd(':', '-') }
            .filter { it.uppercase() !in ENV }
            .mapNotNull { byName[Commands.slug(it)] }
            .distinctBy { it.name }.take(MAX_SKILLS).toList()
    }

    /** [prompt] followed by one `<skill>` block per named skill; [prompt] unchanged when none is named. */
    fun expand(prompt: String, skills: List<RepoExtensions.Skill>, pathOf: (RepoExtensions.Skill) -> String?): String {
        val named = named(prompt, skills)
        if (named.isEmpty()) return prompt
        return buildString {
            append(prompt)
            named.forEach { s ->
                val text = RepoExtensions.readSkill(s.file).take(MAX_SKILL_CHARS).trim()
                if (text.isEmpty()) return@forEach
                append("\n\n<skill>\n<name>").append(s.name).append("</name>\n<path>")
                append(pathOf(s) ?: "(bundled; read its files with the skill tool)").append("</path>\n")
                append(text).append("\n</skill>")
            }
        }
    }
}
