package io.github.alextherajunction.codexweb.protocol

import io.github.alextherajunction.codexweb.data.DeploymentSession
import io.github.alextherajunction.codexweb.data.WebUser
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThreadQueueRepositoryTest {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Test
    fun `resume hydrates queue and add and delete use queue RPCs`() = runBlocking {
        val server = QueueServer(
            listOf(
                queuedSubmission("queued-1", "client-initial", "initial queued message"),
            ),
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val repository = AppServerRepository(scope)
        try {
            server.start()
            repository.connect(
                session = server.session(),
                preferredThreadId = "thread-1",
                openMostRecentThread = false,
            )

            server.awaitRequest("thread/resume")
            val initialList = server.awaitRequest("thread/queue/list")
            val resumeIndex = server.requests.indexOfFirst { it.method == "thread/resume" }
            val listIndex = server.requests.indexOfFirst { it.method == "thread/queue/list" }
            assertTrue(resumeIndex in 0 until listIndex)
            assertEquals(JsonNull, initialList.params?.get("cursor"))
            server.awaitState(repository) { snapshot ->
                snapshot.selectedQueuedSubmissions.map { it.id } == listOf("queued-1")
            }

            val added = repository.enqueueThreadMessage("thread-1", "  queued from Android  ")
            val addRequest = server.awaitRequest("thread/queue/add")
            assertTrue(added.clientUserMessageId.isNotBlank())
            assertEquals(
                added.clientUserMessageId,
                addRequest.params?.string("clientUserMessageId"),
            )
            assertEquals(
                "queued from Android",
                addRequest.params?.array("input")
                    ?.single()
                    ?.jsonObject
                    ?.string("text"),
            )
            assertEquals(
                0,
                addRequest.params?.array("input")
                    ?.single()
                    ?.jsonObject
                    ?.array("text_elements")
                    ?.size,
            )
            assertEquals(
                listOf("queued-1", added.id),
                repository.state.value.selectedQueuedSubmissions.map { it.id },
            )

            assertTrue(repository.deleteThreadQueueItem("thread-1", added.id))
            val deleteRequest = server.awaitRequest("thread/queue/delete") { request ->
                request.params?.string("queuedSubmissionId") == added.id
            }
            assertEquals("thread-1", deleteRequest.params?.string("threadId"))
            assertEquals(
                listOf("queued-1"),
                repository.state.value.selectedQueuedSubmissions.map { it.id },
            )

            assertFalse(repository.deleteThreadQueueItem("thread-1", "already-delivered"))
            val failedDelete = runCatching {
                repository.deleteThreadQueueItem("thread-1", "fail-delete")
            }
            assertTrue(failedDelete.exceptionOrNull() is RpcException)
            assertEquals(
                listOf("queued-1"),
                repository.state.value.selectedQueuedSubmissions.map { it.id },
            )
            assertTrue(server.requests.none { it.method == "turn/start" })
        } finally {
            repository.close()
            scope.cancel()
            server.close()
        }
    }

    @Test
    fun `queue changed notifications ignore stale list responses`() = runBlocking {
        val server = QueueServer(emptyList())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val repository = AppServerRepository(scope)
        try {
            server.start()
            repository.connect(
                session = server.session(),
                preferredThreadId = "thread-1",
                openMostRecentThread = false,
            )
            server.awaitRequest("thread/queue/list")
            server.manualQueueLists.set(true)

            server.notifyQueueChanged("thread-1")
            val staleRequest = server.pendingQueueLists.poll(5, TimeUnit.SECONDS)
                ?: error("first queue list request did not arrive")
            server.notifyQueueChanged("thread-1")
            val currentRequest = server.pendingQueueLists.poll(5, TimeUnit.SECONDS)
                ?: error("second queue list request did not arrive")

            val current = queuedSubmission("current", "client-current", "current item")
            server.respondQueueList(currentRequest, listOf(current))
            server.awaitState(repository) { snapshot ->
                snapshot.selectedQueuedSubmissions.map { it.id } == listOf("current")
            }

            val stale = queuedSubmission("stale", "client-stale", "stale item")
            server.respondQueueList(staleRequest, listOf(stale))
            delay(150)
            assertEquals(
                listOf("current"),
                repository.state.value.selectedQueuedSubmissions.map { it.id },
            )
        } finally {
            repository.close()
            scope.cancel()
            server.close()
        }
    }

    private fun queuedSubmission(id: String, clientId: String, text: String): JsonObject =
        buildJsonObject {
            put("id", id)
            put("clientUserMessageId", clientId)
            put("input", buildJsonArray {
                add(buildJsonObject {
                    put("type", "text")
                    put("text", text)
                    put("text_elements", buildJsonArray { })
                })
            })
        }

    private inner class QueueServer(initialQueue: List<JsonObject>) {
        private val server = MockWebServer()
        private val queue = CopyOnWriteArrayList(initialQueue)
        private val submissionSequence = AtomicInteger(initialQueue.size + 1)
        private val closed = CountDownLatch(1)
        private var socket: WebSocket? = null
        val requests = CopyOnWriteArrayList<RpcNotification>()
        val manualQueueLists = AtomicBoolean(false)
        val pendingQueueLists = LinkedBlockingQueue<QueuedResponse>()

        fun start() {
            server.enqueue(
                MockResponse().withWebSocketUpgrade(
                    object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            socket = webSocket
                        }

                        override fun onMessage(webSocket: WebSocket, text: String) {
                            handleMessage(webSocket, text)
                        }

                        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                            webSocket.close(code, reason)
                        }

                        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                            closed.countDown()
                        }

                        override fun onFailure(
                            webSocket: WebSocket,
                            t: Throwable,
                            response: Response?,
                        ) {
                            closed.countDown()
                        }
                    },
                ),
            )
            server.start()
        }

        fun session() = DeploymentSession(
            deploymentUrl = "https://codex.example",
            bridgeUrl = server.url("/bridge").toString().replaceFirst("http", "ws"),
            origin = "https://codex.example",
            cookieHeader = "codex_web_session=test",
            user = WebUser("test@example.com", "/home/test", "/home/test"),
            homeDirectory = "/home/test",
        )

        suspend fun awaitRequest(
            method: String,
            predicate: (RpcNotification) -> Boolean = { true },
        ): RpcNotification = withTimeout(5_000) {
            while (true) {
                val matching = requests.firstOrNull { it.method == method && predicate(it) }
                if (matching != null) return@withTimeout matching
                delay(10)
            }
            error("unreachable")
        }

        suspend fun awaitState(
            repository: AppServerRepository,
            predicate: (AppServerSnapshot) -> Boolean,
        ) = withTimeout(5_000) {
            while (!predicate(repository.state.value)) delay(10)
        }

        fun notifyQueueChanged(threadId: String) {
            socket?.send(
                buildJsonObject {
                    put("method", "thread/queue/changed")
                    putJsonObject("params") { put("threadId", threadId) }
                }.toString(),
            ) ?: error("server socket is not connected")
        }

        fun respondQueueList(request: QueuedResponse, submissions: List<JsonObject>) {
            sendResult(
                request.webSocket,
                request.id,
                buildJsonObject {
                    put("data", JsonArray(submissions))
                    put("nextCursor", JsonNull)
                },
            )
        }

        fun close() {
            socket?.close(1000, "done")
            closed.await(5, TimeUnit.SECONDS)
            server.shutdown()
        }

        private fun handleMessage(webSocket: WebSocket, text: String) {
            val message = json.parseToJsonElement(text).jsonObject
            val method = message.string("method") ?: return
            val id = message["id"] ?: return
            val params = (message["params"] as? JsonObject) ?: JsonObject(emptyMap())
            requests += RpcNotification(method, params)

            if (method == "thread/queue/list" && manualQueueLists.get()) {
                pendingQueueLists += QueuedResponse(webSocket, id)
                return
            }
            if (method == "thread/queue/delete" && params.string("queuedSubmissionId") == "fail-delete") {
                webSocket.send(
                    buildJsonObject {
                        put("id", id)
                        putJsonObject("error") {
                            put("code", -32603)
                            put("message", "delete failed")
                        }
                    }.toString(),
                )
                return
            }

            val result = when (method) {
                "initialize" -> buildJsonObject { put("platformFamily", "unix") }
                "model/list" -> buildJsonObject { put("data", buildJsonArray { }) }
                "account/read" -> buildJsonObject {
                    put("account", JsonNull)
                    put("requiresOpenaiAuth", false)
                }
                "thread/list" -> buildJsonObject {
                    put("data", buildJsonArray {
                        add(threadJson())
                    })
                }
                "config/read" -> buildJsonObject { putJsonObject("config") { } }
                "thread/resume" -> buildJsonObject { }
                "thread/read" -> buildJsonObject { put("thread", threadJson()) }
                "thread/turns/list" -> buildJsonObject {
                    put("data", buildJsonArray { })
                    put("nextCursor", JsonNull)
                }
                "thread/goal/get" -> buildJsonObject { put("goal", JsonNull) }
                "thread/queue/list" -> buildJsonObject {
                    put("data", JsonArray(queue.toList()))
                    put("nextCursor", JsonNull)
                }
                "thread/queue/add" -> {
                    val submission = buildJsonObject {
                        put("id", "queued-${submissionSequence.getAndIncrement()}")
                        put("clientUserMessageId", params.string("clientUserMessageId"))
                        put("input", params.array("input") ?: buildJsonArray { })
                    }
                    queue += submission
                    buildJsonObject { put("queuedSubmission", submission) }
                }
                "thread/queue/delete" -> {
                    val id = params.string("queuedSubmissionId")
                    val deleted = queue.removeIf { it.string("id") == id }
                    buildJsonObject { put("deleted", deleted) }
                }
                else -> buildJsonObject { }
            }
            sendResult(webSocket, id, result)
        }

        private fun sendResult(webSocket: WebSocket, id: JsonElement, result: JsonElement) {
            webSocket.send(
                buildJsonObject {
                    put("id", id)
                    put("result", result)
                }.toString(),
            )
        }

        private fun threadJson() = buildJsonObject {
            put("id", "thread-1")
            put("preview", "Thread")
            put("cwd", "/work")
            put("updatedAt", 1)
            putJsonObject("status") { put("type", "idle") }
        }
    }

    private data class QueuedResponse(
        val webSocket: WebSocket,
        val id: JsonElement,
    )
}
