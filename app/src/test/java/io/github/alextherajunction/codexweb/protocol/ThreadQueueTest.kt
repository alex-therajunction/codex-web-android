package io.github.alextherajunction.codexweb.protocol

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ThreadQueueTest {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Test
    fun `parses queued submission and displays plain text`() {
        val submission = parseQueuedSubmission(
            objectOf(
                """{"id":"q1","clientUserMessageId":"client-1","input":[{"type":"text","text":"follow up","text_elements":[]}]}""",
            ),
        )

        assertEquals(
            QueuedSubmission(
                id = "q1",
                clientUserMessageId = "client-1",
                input = listOf(QueuedUserInput.Text("follow up")),
            ),
            submission,
        )
        assertEquals("follow up", queuedSubmissionDisplayText(submission!!))
    }

    @Test
    fun `filters malformed submissions from queue pages`() {
        val page = parseThreadQueuePage(
            json.parseToJsonElement(
                """{"data":[{"id":"q1","clientUserMessageId":"client-1","input":[]},{"id":"broken"}],"nextCursor":null}""",
            ),
        )

        assertEquals(listOf("q1"), page.submissions.map { it.id })
        assertNull(page.nextCursor)
        assertThrows(RpcException::class.java) {
            parseThreadQueuePage(json.parseToJsonElement("""{"data":"invalid"}"""))
        }
    }

    @Test
    fun `follows cursors and stops malformed cursor loops`() = runBlocking {
        val requests = mutableListOf<JsonObject>()
        val responses = ArrayDeque(
            listOf(
                """{"data":[{"id":"q1","clientUserMessageId":"client-1","input":[]}],"nextCursor":"cursor-2"}""",
                """{"data":[{"id":"q2","clientUserMessageId":"client-2","input":[]}],"nextCursor":null}""",
            ).map(json::parseToJsonElement),
        )

        val first = readAllThreadQueueSubmissions(
            request = { params ->
                requests += params
                responses.removeFirst()
            },
            threadId = "thread-1",
            pageSize = 2,
        )

        assertEquals(listOf("q1", "q2"), first.map { it.id })
        assertEquals(2, requests.size)
        assertEquals(JsonNull, requests[0]["cursor"])
        assertEquals("cursor-2", requests[1].string("cursor"))

        val loopedRequests = mutableListOf<JsonObject>()
        val loopedResponses = ArrayDeque(
            listOf(
                """{"data":[{"id":"q1","clientUserMessageId":"client-1","input":[]}],"nextCursor":"loop"}""",
                """{"data":[],"nextCursor":"loop"}""",
            ).map(json::parseToJsonElement),
        )
        val looped = readAllThreadQueueSubmissions(
            request = { params ->
                loopedRequests += params
                loopedResponses.removeFirst()
            },
            threadId = "thread-1",
        )

        assertEquals(1, looped.size)
        assertEquals(2, loopedRequests.size)
    }

    @Test
    fun `deduplicates stale cursor and parses queue changed notification`() {
        assertEquals(
            "thread-1",
            parseThreadQueueChangedThreadId(
                RpcNotification(
                    "thread/queue/changed",
                    objectOf("""{"threadId":"thread-1"}"""),
                ),
            ),
        )
        assertNull(
            parseThreadQueueChangedThreadId(
                RpcNotification(
                    "thread/queue/changed",
                    objectOf("""{"threadId":"   "}"""),
                ),
            ),
        )
    }

    @Test
    fun `upserts lists and removes server queue items`() {
        val first = submission("q1", "first")
        val second = submission("q2", "second")
        val edited = submission("q1", "edited")

        var state = AppServerSnapshot(selectedThreadId = "thread-1")
            .withThreadQueue("thread-1", listOf(first))
        state = state.upsertQueuedSubmission("thread-1", second)
        state = state.upsertQueuedSubmission("thread-1", edited)
        assertEquals(
            listOf("edited", "second"),
            state.selectedQueuedSubmissions.map { submission ->
                (submission.input.single() as QueuedUserInput.Text).text
            },
        )

        state = state.removeQueuedSubmission("thread-1", "q2")
        assertEquals(
            listOf("edited"),
            state.selectedQueuedSubmissions.map { submission ->
                (submission.input.single() as QueuedUserInput.Text).text
            },
        )

        state = state.removeDeliveredQueuedSubmissions(
            threadId = "thread-1",
            clientIds = setOf("client-q1"),
        )
        assertTrue(state.selectedQueuedSubmissions.isEmpty())
    }

    @Test
    fun `unwraps attachment envelopes and falls back for structured input`() {
        val envelope = "\n# Files mentioned by the user:\n\n" +
            "## report.pdf: /tmp/report.pdf\n\n" +
            "## My request for Codex:\nReview these files\n"

        assertEquals(
            "Review these files",
            queuedSubmissionDisplayText(
                QueuedSubmission(
                    id = "q1",
                    clientUserMessageId = "client-1",
                    input = listOf(QueuedUserInput.Text(envelope)),
                ),
            ),
        )
        assertEquals(
            "report.pdf",
            queuedSubmissionDisplayText(
                submission(
                    "q2",
                    "\n# Files mentioned by the user:\n\n" +
                        "## report.pdf: /tmp/report.pdf\n\n" +
                        "## My request for Codex:\n",
                    "client-2",
                ),
            ),
        )
        assertEquals(
            "screen.png",
            queuedSubmissionDisplayText(
                QueuedSubmission(
                    id = "q3",
                    clientUserMessageId = "client-3",
                    input = listOf(QueuedUserInput.LocalImage("/tmp/screen.png")),
                ),
            ),
        )
        assertEquals(
            "\$imagegen",
            queuedSubmissionDisplayText(
                QueuedSubmission(
                    id = "q4",
                    clientUserMessageId = "client-4",
                    input = listOf(QueuedUserInput.Skill("imagegen")),
                ),
            ),
        )
        assertEquals(
            "@README.md",
            queuedSubmissionDisplayText(
                QueuedSubmission(
                    id = "q5",
                    clientUserMessageId = "client-5",
                    input = listOf(QueuedUserInput.Mention("README.md")),
                ),
            ),
        )
        assertFalse(queuedSubmissionDisplayText(submission("q6", "", "client-6")).isNotBlank())
    }

    private fun submission(id: String, text: String, clientId: String = "client-$id") =
        QueuedSubmission(
            id = id,
            clientUserMessageId = clientId,
            input = if (text.isBlank()) emptyList() else listOf(QueuedUserInput.Text(text)),
        )

    private fun objectOf(raw: String): JsonObject = json.parseToJsonElement(raw).jsonObject
}
