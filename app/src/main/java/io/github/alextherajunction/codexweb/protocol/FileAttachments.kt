package io.github.alextherajunction.codexweb.protocol

import java.util.Base64
import kotlinx.serialization.json.JsonElement

data class PendingAttachment(
    val id: String,
    val name: String,
    val mimeType: String,
    val size: Long,
    val dataBase64: String,
)

data class FileAttachment(
    val id: String,
    val name: String,
    val mimeType: String,
    val filePath: String = "",
    val dataBase64: String? = null,
    val size: Long = 0,
) {
    val canDownload: Boolean
        get() = filePath.isNotBlank() || !dataBase64.isNullOrEmpty()
}

data class FileDownloadTarget(
    val name: String,
    val mimeType: String = "application/octet-stream",
    val filePath: String = "",
    val dataBase64: String? = null,
)

data class ParsedFilesMentionedPrompt(
    val content: String,
    val files: List<FileAttachment>,
)

data class ServerFileContent(
    val path: String,
    val dataBase64: String,
) {
    fun decode(): ByteArray = decodeBase64(dataBase64)
}

internal const val FILES_MENTIONED_HEADER = "# Files mentioned by the user:\n\n"
internal const val FILES_REQUEST_PREFIX = "\n\n## My request for Codex:"
internal const val FILES_REQUEST_MARKER = "$FILES_REQUEST_PREFIX\n"
private val FILES_ENTRY_REGEX = Regex("^## ([^:\\n]+): (.+)$")

internal fun buildFilesMentionedPrompt(
    content: String,
    attachments: List<FileAttachment>,
): String {
    val mentionedFiles = attachments.filter { it.filePath.isNotBlank() }
    if (mentionedFiles.isEmpty()) return content
    val entries = mentionedFiles.joinToString("\n\n") { file ->
        "## ${file.name}: ${file.filePath}"
    }
    return "\n$FILES_MENTIONED_HEADER$entries$FILES_REQUEST_MARKER$content\n"
}

internal fun parseFilesMentionedPrompt(
    rawText: String,
    itemId: String,
): ParsedFilesMentionedPrompt {
    val normalized = rawText.trimStart()
    if (!normalized.startsWith(FILES_MENTIONED_HEADER)) {
        return ParsedFilesMentionedPrompt(rawText.trim(), emptyList())
    }
    val markerIndex = normalized.indexOf(FILES_REQUEST_PREFIX, FILES_MENTIONED_HEADER.length)
    if (markerIndex < 0) return ParsedFilesMentionedPrompt(rawText.trim(), emptyList())

    val entries = normalized.substring(FILES_MENTIONED_HEADER.length, markerIndex).split("\n\n")
    val files = mutableListOf<FileAttachment>()
    for ((index, entry) in entries.withIndex()) {
        val match = FILES_ENTRY_REGEX.matchEntire(entry)
            ?: return ParsedFilesMentionedPrompt(rawText.trim(), emptyList())
        val name = match.groupValues[1].trim().ifBlank { "attachment" }
        val filePath = match.groupValues[2].trim()
        if (filePath.isBlank()) return ParsedFilesMentionedPrompt(rawText.trim(), emptyList())
        files += FileAttachment(
            id = "$itemId-file-$index",
            name = name,
            mimeType = mimeTypeForFileName(name),
            filePath = filePath,
        )
    }
    if (files.isEmpty()) return ParsedFilesMentionedPrompt(rawText.trim(), emptyList())
    return ParsedFilesMentionedPrompt(
        content = normalized.substring(markerIndex + FILES_REQUEST_PREFIX.length)
            .removePrefix("\n")
            .trim(),
        files = files,
    )
}

internal fun safeAttachmentFileName(rawName: String): String {
    val baseName = rawName.substringAfterLast('/').substringAfterLast('\\').trim()
    val sanitized = baseName.replace(Regex("[<>:\"/\\\\|?*\\u0000-\\u001F]"), "_")
    return sanitized.takeIf { it.isNotBlank() && it != "." && it != ".." } ?: "attachment"
}

internal fun attachmentFilePath(
    codexHome: String,
    platformFamily: String,
    attachmentId: String,
    displayName: String,
): String {
    val separator = if (platformFamily.equals("windows", ignoreCase = true)) "\\" else "/"
    val root = codexHome.trim().replace(Regex("[\\\\/]+$"), "")
    return listOf(root, "attachments", attachmentId, safeAttachmentFileName(displayName))
        .joinToString(separator)
}

internal fun attachmentDirectoryPath(
    codexHome: String,
    platformFamily: String,
    attachmentId: String,
): String {
    val separator = if (platformFamily.equals("windows", ignoreCase = true)) "\\" else "/"
    val root = codexHome.trim().replace(Regex("[\\\\/]+$"), "")
    return listOf(root, "attachments", attachmentId).joinToString(separator)
}

internal fun encodeBase64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

internal fun decodeBase64(dataBase64: String): ByteArray =
    runCatching { Base64.getDecoder().decode(dataBase64.filterNot(Char::isWhitespace)) }
        .getOrElse { throw IllegalArgumentException("Invalid base64 file data", it) }

internal fun base64DecodedSize(dataBase64: String): Long {
    val normalized = dataBase64.filterNot(Char::isWhitespace)
    if (normalized.isEmpty()) return 0
    val padding = when {
        normalized.endsWith("==") -> 2
        normalized.endsWith("=") -> 1
        else -> 0
    }
    return (normalized.length.toLong() * 3L / 4L - padding).coerceAtLeast(0L)
}

internal fun parseServerFileContent(path: String, response: JsonElement): ServerFileContent {
    val obj = response.asObjectOrNull()
        ?: throw RpcException("app-server returned an invalid fs/readFile response")
    val dataBase64 = obj.string("dataBase64")
        ?: throw RpcException("app-server fs/readFile response did not include dataBase64")
    return ServerFileContent(path, dataBase64)
}

internal fun mimeTypeForFileName(rawName: String): String =
    when (rawName.substringAfterLast('.', "").lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "svg" -> "image/svg+xml"
        "md", "markdown" -> "text/markdown"
        "txt" -> "text/plain"
        "csv" -> "text/csv"
        "json" -> "application/json"
        "xml" -> "application/xml"
        "html", "htm" -> "text/html"
        "css" -> "text/css"
        "js", "mjs", "cjs" -> "text/javascript"
        "ts", "tsx" -> "text/typescript"
        "pdf" -> "application/pdf"
        "zip" -> "application/zip"
        "doc" -> "application/msword"
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "xls" -> "application/vnd.ms-excel"
        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "ppt" -> "application/vnd.ms-powerpoint"
        "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        "mp3" -> "audio/mpeg"
        "wav" -> "audio/wav"
        "mp4" -> "video/mp4"
        "mov" -> "video/quicktime"
        else -> "application/octet-stream"
    }

internal fun extensionForMimeType(mimeType: String): String = when (mimeType.lowercase()) {
    "image/jpeg" -> "jpg"
    "image/gif" -> "gif"
    "image/webp" -> "webp"
    "image/svg+xml" -> "svg"
    else -> "png"
}
