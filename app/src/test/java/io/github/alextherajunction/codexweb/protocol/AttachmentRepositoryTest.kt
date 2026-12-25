package io.github.alextherajunction.codexweb.protocol

import io.github.alextherajunction.codexweb.data.DeploymentSession
import io.github.alextherajunction.codexweb.data.WebUser
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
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
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AttachmentRepositoryTest {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Test
    fun `uploads attachments through app-server fs RPCs and references them from turn input`() = runBlocking {
        val server = AttachmentServer()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val repository = AppServerRepository(scope)
        val pending = PendingAttachment(
            id = "local-1",
            name = "notes.md",
            mimeType = "text/markdown",
            size = 7,
            dataBase64 = "IyBOb3Rlcw==",
        )
        try {
            server.start()
            repository.connect(
                session = server.session(),
                openMostRecentThread = false,
            )
            server.awaitRequest("thread/list")

            val persisted = repository.persistAttachments(
                attachments = listOf(pending),
                createId = { "attachment-uuid" },
            )
            val fsRequests = server.requests.filter { it.method.startsWith("fs/") }
            assertEquals(
                "/codex-home/attachments/attachment-uuid",
                fsRequests[0].params?.string("path"),
            )
            assertEquals("true", fsRequests[0].params?.string("recursive"))
            assertEquals(
                "/codex-home/attachments/attachment-uuid/notes.md",
                fsRequests[1].params?.string("path"),
            )
            assertEquals("IyBOb3Rlcw==", fsRequests[1].params?.string("dataBase64"))
            assertEquals(
                "/codex-home/attachments/attachment-uuid/notes.md",
                persisted.single().filePath,
            )

            repository.sendMessage(
                text = "Summarize this",
                cwd = "/work",
                model = "",
                effort = null,
                attachments = listOf(pending),
            )
            val turnStart = server.awaitRequest("turn/start")
            val savedPath = server.requests.last { it.method == "fs/writeFile" }
                .params
                ?.string("path")
                ?: error("upload path was not sent")
            val inputText = turnStart.params
                ?.array("input")
                ?.single()
                ?.jsonObject
                ?.string("text")
            assertEquals(
                "\n# Files mentioned by the user:\n\n" +
                    "## notes.md: $savedPath\n\n" +
                    "## My request for Codex:\nSummarize this\n",
                inputText,
            )

            val threadStartIndex = server.requests.indexOfLast { it.method == "thread/start" }
            val lastWriteIndex = server.requests.indexOfLast { it.method == "fs/writeFile" }
            val turnStartIndex = server.requests.indexOfLast { it.method == "turn/start" }
            assertTrue(lastWriteIndex in 0 until threadStartIndex)
            assertTrue(threadStartIndex < turnStartIndex)

            val queued = repository.enqueueThreadMessage(
                threadId = "thread-1",
                text = "Follow up later",
                attachments = listOf(pending),
            )
            val queueAdd = server.awaitRequest("thread/queue/add")
            val queuedText = queueAdd.params
                ?.array("input")
                ?.single()
                ?.jsonObject
                ?.string("text")
            assertTrue(queuedText.orEmpty().contains("## notes.md: /codex-home/attachments/"))
            assertTrue(queuedText.orEmpty().endsWith("## My request for Codex:\nFollow up later\n"))
            assertEquals("queued-1", queued.id)

            val file = repository.readFile("notes.md")
            val readRequest = server.awaitRequest("fs/readFile")
            assertEquals("/work/notes.md", readRequest.params?.string("path"))
            assertArrayEquals(
                byteArrayOf(0x00, 0x01, 0x02, 0x7f, 0x80.toByte(), 0xff.toByte()),
                file.decode(),
            )
        } finally {
            repository.close()
            scope.cancel()
            server.close()
        }
    }

    private inner class AttachmentServer {
        private val server = MockWebServer()
        private val closed = CountDownLatch(1)
        private var socket: WebSocket? = null
        val requests = CopyOnWriteArrayList<RpcNotification>()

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

        suspend fun awaitRequest(method: String): RpcNotification = withTimeout(5_000) {
            while (true) {
                requests.firstOrNull { it.method == method }?.let { return@withTimeout it }
                delay(10)
            }
            error("unreachable")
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

            val result = when (method) {
                "initialize" -> buildJsonObject {
                    put("platformFamily", "unix")
                    put("codexHome", "/codex-home")
                }
                "model/list" -> buildJsonObject { put("data", buildJsonArray { }) }
                "account/read" -> buildJsonObject {
                    put("account", JsonNull)
                    put("requiresOpenaiAuth", false)
                }
                "thread/list" -> buildJsonObject { put("data", buildJsonArray { }) }
                "config/read" -> buildJsonObject { putJsonObject("config") { } }
                "thread/start" -> buildJsonObject { putJsonObject("thread") { threadFields() } }
                "turn/start" -> buildJsonObject {
                    putJsonObject("turn") {
                        put("id", "turn-1")
                        put("status", "inProgress")
                        put("items", JsonArray(emptyList()))
                    }
                }
                "thread/queue/add" -> buildJsonObject {
                    putJsonObject("queuedSubmission") {
                        put("id", "queued-1")
                        put("clientUserMessageId", params.string("clientUserMessageId").orEmpty())
                        put("input", params.array("input") ?: JsonArray(emptyList()))
                    }
                }
                "thread/queue/list" -> buildJsonObject {
                    put("data", JsonArray(emptyList()))
                    put("nextCursor", JsonNull)
                }
                "fs/readFile" -> buildJsonObject { put("dataBase64", "AAECf4D/") }
                else -> buildJsonObject { }
            }
            webSocket.send(
                buildJsonObject {
                    put("id", id)
                    put("result", result)
                }.toString(),
            )
        }

        private fun kotlinx.serialization.json.JsonObjectBuilder.threadFields() {
            put("id", "thread-1")
            put("preview", "Thread")
            put("cwd", "/work")
            put("updatedAt", 1)
            putJsonObject("status") { put("type", "idle") }
        }
    }
}
