package io.github.alextherajunction.codexweb.data

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import io.github.alextherajunction.codexweb.protocol.mimeTypeForFileName
import java.io.ByteArrayOutputStream

data class LocalDocument(
    val name: String,
    val mimeType: String,
    val bytes: ByteArray,
)

internal fun ContentResolver.readLocalDocument(
    uri: Uri,
    maxBytes: Long,
): LocalDocument {
    val name = queryDisplayName(uri)
        ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
        ?: "attachment"
    val mimeType = getType(uri)
        ?.takeIf { it.isNotBlank() && it != "application/octet-stream" }
        ?: mimeTypeForFileName(name)
    val output = ByteArrayOutputStream()
    val input = openInputStream(uri) ?: throw IllegalArgumentException("Could not open $name")
    input.use { stream ->
        val buffer = ByteArray(8 * 1024)
        var total = 0L
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            total += read
            if (total > maxBytes) {
                throw IllegalArgumentException(
                    "$name is larger than ${maxBytes / (1024 * 1024)} MB",
                )
            }
            output.write(buffer, 0, read)
        }
    }
    return LocalDocument(name = name, mimeType = mimeType, bytes = output.toByteArray())
}

internal fun ContentResolver.writeLocalDocument(uri: Uri, bytes: ByteArray) {
    val output = openOutputStream(uri, "w")
        ?: throw IllegalArgumentException("Could not open the selected destination")
    output.use { it.write(bytes) }
}

private fun ContentResolver.queryDisplayName(uri: Uri): String? =
    query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (!cursor.moveToFirst()) return@use null
        val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (column < 0) null else cursor.getString(column)?.trim()?.takeIf { it.isNotBlank() }
    }
