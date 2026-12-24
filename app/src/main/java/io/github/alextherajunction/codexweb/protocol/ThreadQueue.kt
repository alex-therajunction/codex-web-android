package io.github.alextherajunction.codexweb.protocol

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

sealed interface QueuedUserInput {
    data class Text(val text: String) : QueuedUserInput
    data class Image(val url: String) : QueuedUserInput
    data class LocalImage(val path: String) : QueuedUserInput
    data class Skill(val name: String) : QueuedUserInput
    data class Mention(val name: String) : QueuedUserInput
    data class Other(val type: String) : QueuedUserInput
}

data class QueuedSubmission(
    val id: String,
    val clientUserMessageId: String,
    val input: List<QueuedUserInput>,
)

data class ThreadQueuePage(
    val submissions: List<QueuedSubmission>,
    val nextCursor: String?,
)

internal fun parseQueuedSubmission(json: JsonObject): QueuedSubmission? {
    val id = json.string("id")?.takeIf { it.isNotBlank() } ?: return null
    val clientUserMessageId = json.string("clientUserMessageId")
        ?.takeIf { it.isNotBlank() }
        ?: return null
    val input = json.array("input") ?: return null
    return QueuedSubmission(
        id = id,
        clientUserMessageId = clientUserMessageId,
        input = input.mapNotNull { raw ->
            (raw as? JsonObject)?.let(::parseQueuedUserInput)
        },
    )
}

internal fun parseThreadQueuePage(response: JsonElement): ThreadQueuePage {
    val json = response.asObjectOrNull()
        ?: throw RpcException("app-server returned an invalid thread/queue/list response")
    val data = json.array("data")
        ?: throw RpcException("app-server returned an invalid thread/queue/list response")
    return ThreadQueuePage(
        submissions = data.mapNotNull { raw ->
            (raw as? JsonObject)?.let(::parseQueuedSubmission)
        },
        nextCursor = json.string("nextCursor")?.takeIf { it.isNotBlank() },
    )
}

internal suspend fun readAllThreadQueueSubmissions(
    request: suspend (JsonObject) -> JsonElement,
    threadId: String,
    pageSize: Int = 100,
): List<QueuedSubmission> {
    val submissions = mutableListOf<QueuedSubmission>()
    val seenCursors = mutableSetOf<String>()
    var cursor: String? = null

    while (true) {
        val params = buildJsonObject {
            put("threadId", threadId)
            put("cursor", cursor?.let(::JsonPrimitive) ?: JsonNull)
            put("limit", pageSize)
        }
        val page = parseThreadQueuePage(request(params))
        submissions += page.submissions
        val nextCursor = page.nextCursor ?: break
        if (!seenCursors.add(nextCursor)) break
        cursor = nextCursor
    }

    return submissions
}

internal fun parseThreadQueueChangedThreadId(notification: RpcNotification): String? {
    if (notification.method != "thread/queue/changed") return null
    return notification.params?.string("threadId")
        ?.trim()
        ?.takeIf { it.isNotBlank() }
}

internal fun queuedSubmissionDisplayText(submission: QueuedSubmission): String {
    val textParts = mutableListOf<String>()
    var attachmentName: String? = null
    var imageCount = 0
    var skillName: String? = null
    var mentionName: String? = null

    submission.input.forEach { input ->
        when (input) {
            is QueuedUserInput.Text -> {
                val parsed = parseQueuedText(input.text)
                if (parsed.text.isNotBlank()) textParts += parsed.text
                attachmentName = attachmentName ?: parsed.firstFileName
            }
            is QueuedUserInput.LocalImage -> {
                imageCount += 1
                attachmentName = attachmentName ?: input.path
                    .substringAfterLast('/')
                    .substringAfterLast('\\')
                    .takeIf { it.isNotBlank() }
            }
            is QueuedUserInput.Image -> imageCount += 1
            is QueuedUserInput.Skill -> skillName = skillName ?: input.name.takeIf { it.isNotBlank() }
            is QueuedUserInput.Mention -> mentionName = mentionName ?: input.name.takeIf { it.isNotBlank() }
            is QueuedUserInput.Other -> Unit
        }
    }

    val text = textParts.joinToString("\n\n").trim()
    return when {
        text.isNotBlank() -> text
        attachmentName != null -> attachmentName.orEmpty()
        imageCount > 0 -> "Image"
        skillName != null -> "\$${skillName.orEmpty()}"
        mentionName != null -> "@${mentionName.orEmpty()}"
        else -> ""
    }
}

internal fun AppServerSnapshot.withThreadQueue(
    threadId: String,
    submissions: List<QueuedSubmission>,
): AppServerSnapshot = copy(
    queuedSubmissionsByThreadId = queuedSubmissionsByThreadId + (threadId to submissions),
)

internal fun AppServerSnapshot.upsertQueuedSubmission(
    threadId: String,
    submission: QueuedSubmission,
): AppServerSnapshot {
    val existing = queuedSubmissionsByThreadId[threadId].orEmpty()
    val index = existing.indexOfFirst { it.id == submission.id }
    val updated = if (index < 0) {
        existing + submission
    } else {
        existing.mapIndexed { itemIndex, item ->
            if (itemIndex == index) submission else item
        }
    }
    return withThreadQueue(threadId, updated)
}

internal fun AppServerSnapshot.removeQueuedSubmission(
    threadId: String,
    queuedSubmissionId: String,
): AppServerSnapshot {
    val existing = queuedSubmissionsByThreadId[threadId] ?: return this
    val updated = existing.filterNot { it.id == queuedSubmissionId }
    if (updated.size == existing.size) return this
    return withThreadQueue(threadId, updated)
}

internal fun AppServerSnapshot.removeDeliveredQueuedSubmissions(
    threadId: String,
    clientIds: Set<String>,
): AppServerSnapshot {
    if (clientIds.isEmpty()) return this
    val existing = queuedSubmissionsByThreadId[threadId] ?: return this
    val updated = existing.filterNot { it.clientUserMessageId in clientIds }
    if (updated.size == existing.size) return this
    return withThreadQueue(threadId, updated)
}

private fun parseQueuedUserInput(json: JsonObject): QueuedUserInput {
    val type = json.string("type").orEmpty()
    return when (type) {
        "text" -> QueuedUserInput.Text(json.string("text").orEmpty())
        "image" -> QueuedUserInput.Image(json.string("url").orEmpty())
        "localImage" -> QueuedUserInput.LocalImage(json.string("path").orEmpty())
        "skill" -> QueuedUserInput.Skill(json.string("name").orEmpty())
        "mention" -> QueuedUserInput.Mention(json.string("name").orEmpty())
        else -> QueuedUserInput.Other(type)
    }
}

private fun parseQueuedText(text: String): ParsedQueuedText {
    val normalized = text.trimStart()
    if (!normalized.startsWith(FILES_MENTIONED_HEADER)) {
        return ParsedQueuedText(text.trim(), firstFileName = null)
    }
    val markerIndex = normalized.indexOf(REQUEST_MARKER, FILES_MENTIONED_HEADER.length)
    if (markerIndex < 0) return ParsedQueuedText(text.trim(), firstFileName = null)

    val entries = normalized.substring(FILES_MENTIONED_HEADER.length, markerIndex).split("\n\n")
    var firstFileName: String? = null
    for (entry in entries) {
        val match = FILE_HEADER_REGEX.matchEntire(entry)
            ?: return ParsedQueuedText(text.trim(), firstFileName = null)
        firstFileName = firstFileName ?: match.groupValues[1]
    }
    return ParsedQueuedText(
        text = normalized.substring(markerIndex + REQUEST_MARKER.length).trim(),
        firstFileName = firstFileName,
    )
}

private data class ParsedQueuedText(
    val text: String,
    val firstFileName: String?,
)

private const val FILES_MENTIONED_HEADER = "# Files mentioned by the user:\n\n"
private const val REQUEST_MARKER = "\n\n## My request for Codex:\n"
private val FILE_HEADER_REGEX = Regex("^## ([^:\\n]+): (.+)$")
