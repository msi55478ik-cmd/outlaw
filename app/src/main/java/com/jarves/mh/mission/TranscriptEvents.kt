package com.jarves.mh.mission

/**
 * The chat store's one-line hook (lane N): every transcript or chat-list save is announced here, so the mission
 * index re-reads that chat in its next throttled pass. One listener (the app's index); a background runner can
 * set its own. Never throws into the store.
 */
object TranscriptEvents {
    @Volatile var listener: ((projectId: String, chatId: String?) -> Unit)? = null

    fun saved(projectId: String, chatId: String?) {
        runCatching { listener?.invoke(projectId, chatId) }
    }
}
