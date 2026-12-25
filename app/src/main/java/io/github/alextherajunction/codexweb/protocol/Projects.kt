package io.github.alextherajunction.codexweb.protocol

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class ProjectGroup(
    val workingDirectory: String,
    val displayName: String,
    val threads: List<ThreadInfo>,
    val latestUpdatedAt: Long,
)

data class ServerDirectory(
    val name: String,
    val path: String,
)

data class ServerFileEntry(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val isFile: Boolean,
)

data class ServerDirectoryListing(
    val path: String,
    val directories: List<ServerDirectory>,
    val entryNames: List<String>,
    val entries: List<ServerFileEntry> = emptyList(),
)

enum class ServerDirectoryNameError {
    EMPTY,
    RESERVED,
    SEPARATOR,
}

internal fun groupThreadsByProjects(
    threads: List<ThreadInfo>,
    activeWorkingDirectory: String = "",
): List<ProjectGroup> {
    val active = normalizeProjectPath(activeWorkingDirectory)
    val grouped = linkedMapOf<String, MutableList<ThreadInfo>>()
    threads.forEach { thread ->
        val projectPath = normalizeProjectPath(thread.cwd)
        grouped.getOrPut(projectPath) { mutableListOf() }.add(thread)
    }
    if (active.isNotBlank() && active !in grouped) grouped[active] = mutableListOf()

    return grouped.map { (path, projectThreads) ->
        val sortedThreads = projectThreads.sortedByDescending { it.updatedAt }
        ProjectGroup(
            workingDirectory = path,
            displayName = projectDisplayName(path),
            threads = sortedThreads,
            latestUpdatedAt = sortedThreads.maxOfOrNull { it.updatedAt } ?: 0L,
        )
    }.sortedWith(
        compareByDescending<ProjectGroup> { active.isNotBlank() && it.workingDirectory == active }
            .thenByDescending { it.latestUpdatedAt }
            .thenBy { it.displayName.lowercase() },
    )
}

internal fun projectDisplayName(path: String): String {
    val normalized = normalizeProjectPath(path)
    if (normalized.isBlank()) return "No project"
    if (normalized == "/") return "/"
    return normalized.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\')
        .ifBlank { normalized }
}

internal fun normalizeProjectPath(value: String): String {
    var path = value.trim()
    if (path.isBlank()) return ""
    if (path == "/") return path
    if (Regex("^[A-Za-z]:[\\\\/]$").matches(path)) return path
    while (path.length > 1 && (path.endsWith('/') || path.endsWith('\\'))) {
        path = path.dropLast(1)
    }
    return path
}

internal fun joinServerPath(parent: String, child: String): String {
    val base = normalizeProjectPath(parent)
    val name = child.trim()
    if (base.isBlank()) return name
    if (name.isBlank()) return base
    val separator = if (base.contains('\\') && !base.contains('/')) '\\' else '/'
    return if (base.endsWith('/') || base.endsWith('\\')) "$base$name" else "$base$separator$name"
}

internal fun isAbsoluteServerPath(value: String): Boolean {
    val path = value.trim()
    return path.startsWith("/") ||
        path.startsWith("\\\\") ||
        Regex("^[A-Za-z]:[\\\\/]").containsMatchIn(path)
}

internal fun resolveServerPathInput(inputPath: String, baseDirectory: String): String? {
    val input = inputPath.trim()
    if (input.isBlank()) return null
    if (isAbsoluteServerPath(input)) return normalizeProjectPath(input)

    val base = normalizeProjectPath(baseDirectory)
    if (base.isBlank()) return null
    val relative = input.trimStart('/', '\\').trimEnd('/', '\\')
    return when {
        relative.isBlank() || relative == "." -> base
        relative == ".." -> serverParentPath(base) ?: base
        else -> joinServerPath(base, relative)
    }
}

internal fun validateNewServerDirectoryName(name: String): ServerDirectoryNameError? {
    val trimmed = name.trim()
    return when {
        trimmed.isEmpty() -> ServerDirectoryNameError.EMPTY
        trimmed == "." || trimmed == ".." -> ServerDirectoryNameError.RESERVED
        trimmed.contains('/') || trimmed.contains('\\') -> ServerDirectoryNameError.SEPARATOR
        else -> null
    }
}

internal fun serverParentPath(path: String): String? {
    val normalized = normalizeProjectPath(path)
    if (normalized.isBlank() || normalized == "/") return null
    if (Regex("^[A-Za-z]:[\\\\/]$").matches(normalized)) return null
    val separatorIndex = maxOf(normalized.lastIndexOf('/'), normalized.lastIndexOf('\\'))
    if (separatorIndex < 0) return null
    if (separatorIndex == 0) return "/"
    if (separatorIndex == 2 && normalized[1] == ':') return normalized.substring(0, 3)
    return normalized.substring(0, separatorIndex)
}

internal fun directoryContainsName(
    parentPath: String,
    entryNames: List<String>,
    name: String,
): Boolean {
    val normalizedParent = normalizeProjectPath(parentPath)
    val caseInsensitive = normalizedParent.contains('\\') && !normalizedParent.contains('/')
    val expected = name.trim()
    return entryNames.any { entry ->
        if (caseInsensitive) entry.equals(expected, ignoreCase = true) else entry == expected
    }
}

internal fun buildCreateDirectoryParams(path: String, recursive: Boolean): JsonObject =
    buildJsonObject {
        put("path", path)
        put("recursive", recursive)
    }

internal fun parseServerDirectoryListing(parentPath: String, response: JsonElement): ServerDirectoryListing {
    val parent = normalizeProjectPath(parentPath).ifBlank { "/" }
    val entries = response.asObjectOrNull()?.array("entries")
        ?.mapNotNull { it.asObjectOrNull() }
        .orEmpty()
    val parsedEntries = entries
        .mapNotNull { entry ->
            val name = entry.string("fileName")?.trim().orEmpty()
            if (name.isBlank()) return@mapNotNull null
            ServerFileEntry(
                name = name,
                path = joinServerPath(parent, name),
                isDirectory = entry.boolean("isDirectory") == true,
                isFile = entry.boolean("isFile") == true,
            )
        }
        .filter { it.isDirectory || it.isFile }
        .distinctBy { it.path }
        .sortedWith(
            compareByDescending<ServerFileEntry> { it.isDirectory }
                .thenBy { it.name.lowercase() },
        )
    val directories = parsedEntries
        .filter { it.isDirectory }
        .map { ServerDirectory(it.name, it.path) }
    val entryNames = entries
        .mapNotNull { entry -> entry.string("fileName")?.takeIf { it.isNotBlank() } }
        .distinct()
    return ServerDirectoryListing(parent, directories, entryNames, parsedEntries)
}

internal fun parseServerDirectories(parentPath: String, response: JsonElement): List<ServerDirectory> {
    return parseServerDirectoryListing(parentPath, response).directories
}
