package io.github.alextherajunction.codexweb

import io.github.alextherajunction.codexweb.protocol.AppServerSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MessageQueueTest {
    private fun message(id: String, threadId: String) = QueuedMessage(
        id = id,
        threadId = threadId,
        text = "message $id",
        cwd = "/work",
        modelId = "gpt-test",
        reasoningEffort = "medium",
        mode = "default",
    )

    private fun state(
        queuedMessages: List<QueuedMessage>,
        activeTurnByThread: Map<String, String> = emptyMap(),
        connection: String = "connected",
        sending: Boolean = false,
    ) = AppUiState(
        queuedMessages = queuedMessages,
        sending = sending,
        snapshot = AppServerSnapshot(
            connection = connection,
            activeTurnByThread = activeTurnByThread,
        ),
    )

    @Test
    fun `next queued message runs when its thread is idle`() {
        val next = state(
            listOf(
                message("one", "thread-a"),
                message("two", "thread-a"),
            ),
        )
            .nextRunnableQueuedMessage()

        assertEquals("one", next?.id)
    }

    @Test
    fun `queued message waits while its thread is running`() {
        val next = state(
            queuedMessages = listOf(message("one", "thread-a")),
            activeTurnByThread = mapOf("thread-a" to "turn-1"),
        ).nextRunnableQueuedMessage()

        assertNull(next)
    }

    @Test
    fun `queue drains messages from idle threads while another thread runs`() {
        val next = state(
            queuedMessages = listOf(
                message("one", "thread-a"),
                message("two", "thread-b"),
            ),
            activeTurnByThread = mapOf("thread-a" to "turn-1"),
        ).nextRunnableQueuedMessage()

        assertEquals("two", next?.id)
    }

    @Test
    fun `queue waits for an active send or disconnected bridge`() {
        val queued = listOf(message("one", "thread-a"))

        assertNull(state(queued, sending = true).nextRunnableQueuedMessage())
        assertNull(state(queued, connection = "disconnected").nextRunnableQueuedMessage())
    }
}
