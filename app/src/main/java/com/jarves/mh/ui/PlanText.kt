package com.jarves.mh.ui

/**
 * The plan card carries its own title ("Plan proposé"). A short title line the agent opens its plan with
 * ("**Plan**", "## Plan :", "# Le plan") would repeat it, so it is dropped; a longer, informative title
 * (four words or more) stays. Only the first non-blank line is ever considered.
 */
internal fun planBodyWithoutTitle(markdown: String): String {
    val trimmed = markdown.trimStart()
    val firstLine = trimmed.substringBefore('\n').trim()
    val title = when {
        firstLine.startsWith("#") -> firstLine.trimStart('#').trim()
        firstLine.length > 4 && firstLine.startsWith("**") && firstLine.endsWith("**") -> firstLine.removeSurrounding("**").trim()
        else -> return markdown
    }.trimEnd(':', ' ', '\u00A0')
    if (title.isEmpty() || title.contains("**") || title.split(Regex("\\s+")).size > 3) return markdown
    val rest = trimmed.substringAfter('\n', "").trimStart('\n')
    return rest.ifBlank { markdown }
}
