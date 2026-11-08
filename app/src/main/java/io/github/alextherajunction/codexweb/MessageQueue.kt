package io.github.alextherajunction.codexweb

data class QueuedMessage(
    val id: String,
    val threadId: String,
    val text: String,
    val cwd: String,
    val modelId: String,
    val reasoningEffort: String?,
    val mode: String,
)

internal fun AppUiState.nextRunnableQueuedMessage(): QueuedMessage? {
    if (sending || snapshot.connection != "connected") return null
    return queuedMessages.firstOrNull { message ->
        snapshot.activeTurnByThread[message.threadId] == null
    }
}
