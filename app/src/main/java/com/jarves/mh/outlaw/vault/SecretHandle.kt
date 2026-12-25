package com.jarves.mh.outlaw.vault

/**
 * MCPX-A (plan §3.1): the only form of a secret the model, the transcript, a tool result or an [McpServer] ever holds:
 * `vault:<namespace>/<slot>`. [toString] is the ref itself, never a value. Resolved at the transport edge only
 * ([VaultHeaders]).
 */
@JvmInline
value class SecretHandle(val ref: String) {
    val namespace: String get() = ref.removePrefix(PREFIX).substringBefore('/')
    val slot: String get() = ref.removePrefix(PREFIX).substringAfter('/')
    override fun toString(): String = ref

    companion object {
        const val PREFIX = "vault:"
        private val PART_NS = Regex("[a-z0-9](?:[a-z0-9._-]{0,62}[a-z0-9])?")
        private val PART_SLOT = Regex("[A-Za-z0-9](?:[A-Za-z0-9._:-]{0,126}[A-Za-z0-9_])?")
        /** A handle anywhere in a text (header values, tool arguments); never ends on prose punctuation (`.`, `:`, `-`). */
        val IN_TEXT = Regex("vault:[a-z0-9](?:[a-z0-9._-]{0,62}[a-z0-9])?/[A-Za-z0-9](?:[A-Za-z0-9._:-]{0,126}[A-Za-z0-9_])?")

        fun of(namespace: String, slot: String): SecretHandle {
            require(PART_NS.matches(namespace)) { "invalid vault namespace" }
            require(PART_SLOT.matches(slot)) { "invalid vault slot" }
            return SecretHandle("$PREFIX$namespace/$slot")
        }

        fun parse(text: String): SecretHandle? {
            val t = text.trim()
            if (!t.startsWith(PREFIX)) return null
            val body = t.removePrefix(PREFIX)
            val ns = body.substringBefore('/', "")
            val slot = body.substringAfter('/', "")
            return if (PART_NS.matches(ns) && PART_SLOT.matches(slot)) SecretHandle(t) else null
        }

        fun findIn(text: String): List<SecretHandle> = IN_TEXT.findAll(text).map { SecretHandle(it.value) }.toList()
    }
}
