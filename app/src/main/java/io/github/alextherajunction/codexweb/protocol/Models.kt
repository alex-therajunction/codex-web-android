package io.github.alextherajunction.codexweb.protocol

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive


data class ModelOption(
    val id: String,
    val displayName: String,
    val description: String,
    val isDefault: Boolean,
    val reasoningEfforts: List<String>,
    val defaultReasoningEffort: String?,
    val upstreamModelId: String = "",
    val hidden: Boolean = false,
) {
    companion object {
        fun fromJson(json: JsonObject): ModelOption = ModelOption(
            id = json.string("id") ?: json.string("model").orEmpty(),
            displayName = json.string("displayName") ?: json.string("model").orEmpty(),
            description = json.string("description").orEmpty(),
            isDefault = json.boolean("isDefault") == true,
            reasoningEfforts = json.array("supportedReasoningEfforts")
                ?.mapNotNull { option ->
                    (option as? JsonObject)?.string("reasoningEffort")
                        ?: option.asStringOrNull()
                }
                .orEmpty(),
            defaultReasoningEffort = json.string("defaultReasoningEffort"),
            upstreamModelId = json.string("model").orEmpty(),
            hidden = json.boolean("hidden") == true,
        )
    }
}

data class ServerModelConfig(
    val modelId: String = "",
    val providerId: String = "",
    val reasoningEffort: String = "",
)

data class ServerModelCatalog(
    val models: List<ModelOption> = emptyList(),
    val defaultModelId: String = "",
    val defaultReasoningEffort: String? = null,
)

internal fun parseServerModelConfig(response: JsonElement?): ServerModelConfig {
    val config = response?.asObjectOrNull()?.obj("config") ?: return ServerModelConfig()
    return ServerModelConfig(
        modelId = config.string("model")?.trim().orEmpty(),
        providerId = config.string("model_provider")?.trim().orEmpty(),
        reasoningEffort = config.string("model_reasoning_effort")?.trim().orEmpty(),
    )
}

internal fun resolveServerModelCatalog(
    modelsResponse: JsonElement,
    configResponse: JsonElement?,
    fallbackConfig: ServerModelConfig? = null,
): ServerModelCatalog {
    val catalog = modelsResponse.asObjectOrNull()
        ?.array("data")
        ?.mapNotNull { (it as? JsonObject)?.let(ModelOption::fromJson) }
        ?.filter { it.id.isNotBlank() && !it.hidden }
        .orEmpty()
    val config = parseServerModelConfig(configResponse).withFallback(
        if (configResponse == null) fallbackConfig else null,
    )
    val configuredModel = config.modelId
    val isDeepSeek = config.providerId.equals("deepseek", ignoreCase = true) ||
        configuredModel.startsWith("deepseek", ignoreCase = true)
    val providerIsOpenAi = when {
        configResponse != null -> config.providerId.isBlank() ||
            config.providerId.equals("openai", ignoreCase = true)
        config.providerId.isBlank() -> false
        else -> config.providerId.equals("openai", ignoreCase = true)
    }

    val models = when {
        isDeepSeek -> deepSeekModels(configuredModel)
        providerIsOpenAi -> {
            catalog.toMutableList().apply {
                if (configuredModel.isNotBlank() && none { it.matches(configuredModel) }) {
                    add(0, configuredModelOption(config))
                }
            }
        }
        configuredModel.isBlank() -> emptyList()
        else -> catalog.filter { it.matches(configuredModel) }
            .ifEmpty { listOf(configuredModelOption(config)) }
    }

    val defaultModel = models.firstOrNull { configuredModel.isNotBlank() && it.matches(configuredModel) }
        ?: models.firstOrNull { it.isDefault }
        ?: models.firstOrNull()
    return ServerModelCatalog(
        models = models,
        defaultModelId = defaultModel?.id.orEmpty(),
        defaultReasoningEffort = defaultModel?.effectiveReasoningEffort(config.reasoningEffort),
    )
}

internal fun serverModelConfigFromThreads(threads: List<ThreadInfo>): ServerModelConfig? {
    val thread = threads.firstOrNull { !it.model.isNullOrBlank() || !it.modelProvider.isNullOrBlank() }
        ?: return null
    return ServerModelConfig(
        modelId = thread.model.orEmpty().trim(),
        providerId = thread.modelProvider.orEmpty().trim(),
    )
}

internal fun parseTurnPage(response: JsonElement): TurnPage {
    val obj = response.asObjectOrNull() ?: return TurnPage()
    return TurnPage(
        turns = obj.array("data")
            ?.mapNotNull { (it as? JsonObject)?.let(TurnInfo::fromJson) }
            .orEmpty(),
        nextCursor = obj.string("nextCursor"),
    )
}

private fun ServerModelConfig.withFallback(fallback: ServerModelConfig?): ServerModelConfig {
    if (fallback == null) return this
    return ServerModelConfig(
        modelId = modelId.ifBlank { fallback.modelId },
        providerId = providerId.ifBlank { fallback.providerId },
        reasoningEffort = reasoningEffort.ifBlank { fallback.reasoningEffort },
    )
}

private fun ModelOption.matches(modelId: String): Boolean =
    id == modelId || upstreamModelId == modelId

internal fun configuredModelOption(config: ServerModelConfig): ModelOption {
    val description = config.providerId.takeIf { it.isNotBlank() }
        ?.let { "Configured on the server ($it)" }
        ?: "Configured on the server"
    return ModelOption(
        id = config.modelId,
        displayName = config.modelId,
        description = description,
        isDefault = true,
        reasoningEfforts = CUSTOM_PROVIDER_EFFORTS,
        defaultReasoningEffort = DEFAULT_CUSTOM_PROVIDER_EFFORT,
        upstreamModelId = config.modelId,
    )
}

internal fun ModelOption.effectiveReasoningEffort(preferred: String? = null): String? {
    val normalized = preferred?.trim().orEmpty()
    if (normalized.isNotBlank() && normalized in reasoningEfforts) return normalized
    val modelDefault = defaultReasoningEffort?.trim().orEmpty()
    if (modelDefault.isNotBlank() && modelDefault in reasoningEfforts) return modelDefault
    return reasoningEfforts.firstOrNull()
}

private val CUSTOM_PROVIDER_EFFORTS = listOf("low", "medium", "high")
private const val DEFAULT_CUSTOM_PROVIDER_EFFORT = "medium"

private val DEEPSEEK_MODELS = listOf(
    ModelOption(
        id = "deepseek-flash",
        displayName = "DeepSeek Flash",
        description = "DeepSeek fast reasoning model",
        isDefault = true,
        reasoningEfforts = CUSTOM_PROVIDER_EFFORTS,
        defaultReasoningEffort = DEFAULT_CUSTOM_PROVIDER_EFFORT,
        upstreamModelId = "deepseek-flash",
    ),
    ModelOption(
        id = "deepseek-v4-pro",
        displayName = "DeepSeek V4 Pro",
        description = "DeepSeek frontier model",
        isDefault = false,
        reasoningEfforts = CUSTOM_PROVIDER_EFFORTS,
        defaultReasoningEffort = DEFAULT_CUSTOM_PROVIDER_EFFORT,
        upstreamModelId = "deepseek-v4-pro",
    ),
)

private fun deepSeekModels(configuredModel: String): List<ModelOption> {
    val models = DEEPSEEK_MODELS.toMutableList()
    if (configuredModel.isBlank()) return models
    val index = models.indexOfFirst { it.matches(configuredModel) }
    when {
        index > 0 -> models.add(0, models.removeAt(index))
        index < 0 -> models.add(
            0,
            configuredModelOption(ServerModelConfig(configuredModel, "deepseek")),
        )
    }
    return models
}

data class UsageInfo(
    val totalTokens: Long = 0,
    val inputTokens: Long = 0,
    val outputTokens: Long = 0,
    val contextWindow: Long? = null,
)

data class GoalInfo(
    val objective: String,
    val status: String,
    val tokensUsed: Long,
    val tokenBudget: Long?,
    val timeUsedSeconds: Long,
)

data class McpServerSummary(
    val name: String,
    val toolCount: Int,
    val authStatus: String,
    val runtimeStatus: String?,
)

data class RateLimitSummary(
    val primaryUsedPercent: Int?,
    val secondaryUsedPercent: Int?,
    val primaryResetsAt: Long?,
    val secondaryResetsAt: Long?,
)

data class MemorySettings(
    val useMemories: Boolean = true,
    val generateMemories: Boolean = true,
)

data class PlanInfo(
    val explanation: String?,
    val steps: List<PlanStep>,
)

data class PlanStep(
    val text: String,
    val status: String,
)

data class ChatItem(
    val id: String,
    val kind: String,
    val text: String = "",
    val title: String = "",
    val detail: String = "",
    val status: String = "",
    val isStreaming: Boolean = false,
    val terminalInput: String = "",
    val clientId: String? = null,
    val attachments: List<FileAttachment> = emptyList(),
)

data class TurnPage(
    val turns: List<TurnInfo> = emptyList(),
    val nextCursor: String? = null,
)

data class TurnInfo(
    val id: String,
    val status: String,
    val error: String? = null,
    val startedAt: Long? = null,
    val completedAt: Long? = null,
    val items: List<ChatItem> = emptyList(),
    val diff: String = "",
) {
    companion object {
        fun fromJson(json: JsonObject): TurnInfo {
            val error = json.obj("error")?.string("message")
                ?: json.obj("error")?.string("additionalDetails")
            return TurnInfo(
                id = json.string("id").orEmpty(),
                status = json.string("status") ?: "inProgress",
                error = error,
                startedAt = json.long("startedAt"),
                completedAt = json.long("completedAt"),
                items = (json.array("items") ?: JsonArray(emptyList()))
                    .mapNotNull { (it as? JsonObject)?.let(::parseChatItem) },
            )
        }
    }
}

data class ThreadInfo(
    val id: String,
    val preview: String,
    val name: String?,
    val cwd: String,
    val updatedAt: Long,
    val status: String,
    val activeFlags: List<String> = emptyList(),
    val turns: List<TurnInfo> = emptyList(),
    val model: String? = null,
    val modelProvider: String? = null,
) {
    val title: String
        get() = name?.takeIf { it.isNotBlank() }
            ?: preview.lineSequence().firstOrNull()?.takeIf { it.isNotBlank() }
            ?: "Untitled thread"

    val isActive: Boolean
        get() = status == "active"

    companion object {
        fun fromJson(json: JsonObject, includeTurns: Boolean = false): ThreadInfo {
            val statusObject = json.obj("status")
            val turns = if (includeTurns) {
                json.array("turns")?.mapNotNull { (it as? JsonObject)?.let(TurnInfo::fromJson) }.orEmpty()
            } else {
                emptyList()
            }
            return ThreadInfo(
                id = json.string("id").orEmpty(),
                preview = json.string("preview").orEmpty(),
                name = json.string("name"),
                cwd = json.string("cwd").orEmpty(),
                updatedAt = json.long("updatedAt") ?: json.long("recencyAt") ?: 0,
                status = statusObject?.string("type") ?: "idle",
                activeFlags = statusObject?.stringList("activeFlags").orEmpty(),
                turns = turns,
                model = json.string("model"),
                modelProvider = json.string("modelProvider"),
            )
        }
    }
}

data class PendingRequest(
    val id: JsonElement,
    val method: String,
    val threadId: String?,
    val turnId: String?,
    val itemId: String?,
    val title: String,
    val body: String,
    val params: JsonObject,
    val kind: PendingRequestKind,
)

enum class PendingRequestKind {
    COMMAND_APPROVAL,
    FILE_APPROVAL,
    PERMISSIONS_APPROVAL,
    USER_INPUT,
    MCP_ELICITATION,
    UNKNOWN,
}

data class Diagnostic(
    val method: String,
    val summary: String,
    val timestamp: Long = System.currentTimeMillis(),
)

data class AppServerSnapshot(
    val connection: String = "disconnected",
    val deploymentUrl: String = "",
    val bridgeUrl: String = "",
    val userEmail: String = "",
    val codexAccount: String = "",
    val requiresOpenaiAuth: Boolean = false,
    val homeDirectory: String = "",
    val codexHome: String = "",
    val workspaceCwd: String = "",
    val platformFamily: String = "unix",
    val models: List<ModelOption> = emptyList(),
    val selectedModelId: String = "",
    val selectedReasoningEffort: String? = null,
    val selectedPermissionProfile: PermissionProfile = PermissionProfile.REQUEST_APPROVAL,
    val defaultPermissionProfile: PermissionProfile = PermissionProfile.REQUEST_APPROVAL,
    val threads: List<ThreadInfo> = emptyList(),
    val selectedThreadId: String? = null,
    val turnsByThread: Map<String, List<TurnInfo>> = emptyMap(),
    val activeTurnByThread: Map<String, String> = emptyMap(),
    val queuedSubmissionsByThreadId: Map<String, List<QueuedSubmission>> = emptyMap(),
    val threadStatusByThread: Map<String, String> = emptyMap(),
    val planByThread: Map<String, PlanInfo> = emptyMap(),
    val usageByThread: Map<String, UsageInfo> = emptyMap(),
    val goalByThread: Map<String, GoalInfo> = emptyMap(),
    val earlierTurnsCursorByThread: Map<String, String> = emptyMap(),
    val pendingRequests: List<PendingRequest> = emptyList(),
    val diagnostics: List<Diagnostic> = emptyList(),
    val lastError: String? = null,
) {
    val selectedThread: ThreadInfo?
        get() = threads.firstOrNull { it.id == selectedThreadId }

    val selectedPendingRequests: List<PendingRequest>
        get() = pendingRequests.filter {
            it.threadId == null || (selectedThreadId != null && it.threadId == selectedThreadId)
        }

    val selectedTurns: List<TurnInfo>
        get() = selectedThreadId?.let { turnsByThread[it] }.orEmpty()

    val selectedActiveTurnId: String?
        get() = selectedThreadId?.let { activeTurnByThread[it] }

    val selectedQueuedSubmissions: List<QueuedSubmission>
        get() = selectedThreadId?.let { queuedSubmissionsByThreadId[it] }.orEmpty()

    val selectedUsage: UsageInfo?
        get() = selectedThreadId?.let { usageByThread[it] }

    val selectedGoal: GoalInfo?
        get() = selectedThreadId?.let { goalByThread[it] }

    val selectedPlan: PlanInfo?
        get() = selectedThreadId?.let { planByThread[it] }
}

internal fun parseChatItem(json: JsonObject): ChatItem {
    val id = json.string("id").orEmpty()
    val type = json.string("type") ?: "unknown"

    fun item(
        text: String = "",
        title: String = "",
        detail: String = "",
        status: String = "",
        kind: String = type,
        streaming: Boolean = status == "inProgress",
    ) = ChatItem(id, kind, text, title, detail, status, streaming)

    return when (type) {
        "userMessage" -> {
            val rawContent = json.array("content").orEmpty()
            val textBlocks = rawContent.mapNotNull { raw ->
                val obj = raw as? JsonObject ?: return@mapNotNull null
                when (obj.string("type")) {
                    "text" -> obj.string("text")
                    "skill" -> "[skill: ${obj.string("name").orEmpty()}]"
                    "mention" -> "[file: ${obj.string("name").orEmpty()}]"
                    else -> null
                }
            }
            val parsedPrompt = parseFilesMentionedPrompt(textBlocks.joinToString("\n"), id)
            val attachments = parsedPrompt.files.toMutableList()
            var imageSequence = 0
            rawContent.forEach { raw ->
                val obj = raw as? JsonObject ?: return@forEach
                when (obj.string("type")) {
                    "image" -> {
                        val dataUrl = obj.string("url").orEmpty()
                        val match = Regex(
                            "^data:([^;,]+);base64,([\\s\\S]*)$",
                            RegexOption.IGNORE_CASE,
                        ).matchEntire(dataUrl)
                        val mimeType = match?.groupValues?.get(1)?.takeIf { it.isNotBlank() }
                            ?: "image/*"
                        val dataBase64 = match?.groupValues?.get(2).orEmpty()
                        val existing = attachments.firstOrNull {
                            it.mimeType.startsWith("image/") &&
                                it.dataBase64 == null
                        }
                        if (existing != null) {
                            val index = attachments.indexOf(existing)
                            attachments[index] = existing.copy(
                                mimeType = mimeType,
                                dataBase64 = dataBase64,
                                size = base64DecodedSize(dataBase64),
                            )
                        } else {
                            attachments += FileAttachment(
                                id = "$id-image-$imageSequence",
                                name = "image-${imageSequence + 1}.${extensionForMimeType(mimeType)}",
                                mimeType = mimeType,
                                dataBase64 = dataBase64,
                                size = base64DecodedSize(dataBase64),
                            )
                        }
                        imageSequence += 1
                    }
                    "localImage" -> {
                        val path = obj.string("path").orEmpty()
                        val name = path.substringAfterLast('/').substringAfterLast('\\')
                            .ifBlank { "image-${imageSequence + 1}" }
                        if (attachments.none { it.filePath == path }) {
                            attachments += FileAttachment(
                                id = "$id-image-$imageSequence",
                                name = name,
                                mimeType = mimeTypeForFileName(name),
                                filePath = path,
                            )
                        }
                        imageSequence += 1
                    }
                }
            }
            item(text = parsedPrompt.content).copy(
                clientId = json.string("clientId")?.takeIf { it.isNotBlank() },
                attachments = attachments,
            )
        }
        "agentMessage" -> item(text = json.string("text").orEmpty())
        "reasoning" -> {
            val summary = json.stringList("summary").joinToString("\n")
            val content = json.stringList("content").joinToString("\n")
            item(text = listOf(summary, content).filter { it.isNotBlank() }.joinToString("\n\n"))
        }
        "plan" -> item(text = json.string("text").orEmpty())
        "commandExecution" -> {
            val status = json.string("status").orEmpty()
            val output = json.string("aggregatedOutput").orEmpty()
            val exit = json.long("exitCode")?.let { "\nexit code: $it" }.orEmpty()
            item(
                title = json.string("command").orEmpty(),
                detail = output + exit,
                status = status,
            )
        }
        "fileChange" -> {
            val status = json.string("status").orEmpty()
            item(
                title = "File changes",
                detail = formatFileChanges(json.array("changes")),
                status = status,
            )
        }
        "mcpToolCall" -> {
            val status = json.string("status").orEmpty()
            val server = json.string("server").orEmpty()
            val tool = json.string("tool").orEmpty()
            val arguments = json["arguments"]?.toString().orEmpty()
            val result = json["result"]?.toString().orEmpty()
            val error = json.obj("error")?.string("message").orEmpty()
            item(
                title = "$server / $tool",
                detail = listOf(arguments, result, error).filter { it.isNotBlank() }.joinToString("\n"),
                status = status,
            )
        }
        "dynamicToolCall" -> {
            val namespace = json.string("namespace").orEmpty()
            val tool = json.string("tool").orEmpty()
            val status = json.string("status").orEmpty()
            item(
                title = listOf(namespace, tool).filter { it.isNotBlank() }.joinToString(" / "),
                detail = json["arguments"]?.toString().orEmpty(),
                status = status,
            )
        }
        "collabAgentToolCall" -> {
            val status = json.string("status").orEmpty()
            val tool = json.string("tool").orEmpty()
            val prompt = json.string("prompt").orEmpty()
            item(title = "Agent: $tool", detail = prompt, status = status)
        }
        "subAgentActivity" -> {
            val kind = json.string("kind").orEmpty()
            item(title = "Sub-agent", detail = kind)
        }
        "webSearch" -> item(title = "Web search", text = json.string("query").orEmpty())
        "imageView" -> item(title = "Image", text = json.string("path").orEmpty())
        "sleep" -> item(
            title = "Waiting",
            text = json.long("durationMs")?.let { "${it / 1000}s" }.orEmpty(),
        )
        "imageGeneration" -> item(
            title = "Image generation",
            text = json.string("revisedPrompt").orEmpty(),
            status = json.string("status").orEmpty(),
        )
        "enteredReviewMode" -> item(title = "Review", text = json.string("review").orEmpty())
        "exitedReviewMode" -> item(title = "Review complete", text = json.string("review").orEmpty())
        "contextCompaction" -> item(title = "Context compacted")
        "hookPrompt" -> item(title = "Hook", text = json.array("fragments")?.toString().orEmpty())
        else -> item(
            title = type,
            detail = json.toString(),
            kind = "unknown",
        )
    }
}

internal fun formatFileChanges(changes: JsonArray?): String = changes
    ?.mapNotNull { it as? JsonObject }
    ?.mapNotNull { change ->
        val path = change.string("path") ?: return@mapNotNull null
        val kind = change.obj("kind")?.string("type").orEmpty()
        val diff = change.string("diff").orEmpty()
        buildString {
            append("diff --git a/").append(path).append(" b/").append(path)
            if (kind.isNotBlank()) append(" (").append(kind).append(")")
            if (diff.isNotBlank()) {
                append('\n')
                append(normalizeFileDiff(diff, kind))
            }
        }
    }
    ?.joinToString("\n")
    .orEmpty()

private fun normalizeFileDiff(diff: String, kind: String): String {
    val hasDiffMarkers = diff.lineSequence().any { line ->
        line.startsWith("@@") || line.startsWith("--- ") || line.startsWith("+++ ")
    }
    val prefix = when {
        hasDiffMarkers -> ""
        kind == "add" -> "+"
        kind == "delete" -> "-"
        else -> ""
    }
    return diff.trimEnd().lineSequence().joinToString("\n") { prefix + it }
}

internal fun parseUsage(json: JsonObject): UsageInfo {
    fun tokens(name: String): Long = json.obj(name)?.long("totalTokens") ?: 0
    fun input(name: String): Long = json.obj(name)?.long("inputTokens") ?: 0
    fun output(name: String): Long = json.obj(name)?.long("outputTokens") ?: 0
    return UsageInfo(
        totalTokens = tokens("total"),
        inputTokens = input("total"),
        outputTokens = output("total"),
        contextWindow = json.long("modelContextWindow"),
    )
}

internal fun parseGoal(json: JsonObject): GoalInfo = GoalInfo(
    objective = json.string("objective").orEmpty(),
    status = json.string("status").orEmpty(),
    tokensUsed = json.long("tokensUsed") ?: 0,
    tokenBudget = json.long("tokenBudget"),
    timeUsedSeconds = json.long("timeUsedSeconds") ?: 0,
)

internal fun parseMcpServerSummaries(response: JsonElement): List<McpServerSummary> =
    response.asObjectOrNull()?.array("data")
        ?.mapNotNull { it as? JsonObject }
        ?.map { server ->
            McpServerSummary(
                name = server.string("name").orEmpty(),
                toolCount = server.obj("tools")?.size ?: 0,
                authStatus = server.string("authStatus").orEmpty(),
                runtimeStatus = server.string("runtimeStatus"),
            )
        }
        .orEmpty()

internal fun parseRateLimitSummary(response: JsonElement): RateLimitSummary {
    val limits = response.asObjectOrNull()?.obj("rateLimits")
    val primary = limits?.obj("primary")
    val secondary = limits?.obj("secondary")
    return RateLimitSummary(
        primaryUsedPercent = primary?.int("usedPercent"),
        secondaryUsedPercent = secondary?.int("usedPercent"),
        primaryResetsAt = primary?.long("resetsAt"),
        secondaryResetsAt = secondary?.long("resetsAt"),
    )
}

internal fun parseMemorySettings(response: JsonElement): MemorySettings {
    val memories = response.asObjectOrNull()?.obj("config")?.obj("memories")
    return MemorySettings(
        useMemories = memories?.boolean("use_memories") != false,
        generateMemories = memories?.boolean("generate_memories") != false,
    )
}

internal fun parsePlan(params: JsonObject): PlanInfo = PlanInfo(
    explanation = params.string("explanation"),
    steps = params.array("plan")?.mapNotNull { step ->
        (step as? JsonObject)?.let {
            PlanStep(
                text = it.string("step").orEmpty(),
                status = it.string("status").orEmpty(),
            )
        }
    }.orEmpty(),
)

internal fun parsePendingRequest(
    id: JsonElement,
    method: String,
    params: JsonObject,
): PendingRequest {
    val threadId = params.string("threadId")
    val turnId = params.string("turnId")
    val itemId = params.string("itemId")
    return when (method) {
        "item/commandExecution/requestApproval" -> PendingRequest(
            id = id,
            method = method,
            threadId = threadId,
            turnId = turnId,
            itemId = itemId,
            title = "Command approval",
            body = buildString {
                params.string("reason")?.takeIf { it.isNotBlank() }?.let { appendLine(it) }
                params.string("command")?.takeIf { it.isNotBlank() }?.let { appendLine(it) }
                params.string("cwd")?.takeIf { it.isNotBlank() }?.let { appendLine("in $it") }
            }.trim(),
            params = params,
            kind = PendingRequestKind.COMMAND_APPROVAL,
        )
        "item/fileChange/requestApproval" -> PendingRequest(
            id = id,
            method = method,
            threadId = threadId,
            turnId = turnId,
            itemId = itemId,
            title = "File change approval",
            body = params.string("reason")
                ?: params.string("grantRoot")?.let { "Allow writes under $it" }
                ?: "Codex wants to modify workspace files.",
            params = params,
            kind = PendingRequestKind.FILE_APPROVAL,
        )
        "item/permissions/requestApproval" -> PendingRequest(
            id = id,
            method = method,
            threadId = threadId,
            turnId = turnId,
            itemId = itemId,
            title = "Permission approval",
            body = buildString {
                params.string("reason")?.takeIf { it.isNotBlank() }?.let { appendLine(it) }
                params.string("cwd")?.takeIf { it.isNotBlank() }?.let { appendLine("cwd: $it") }
                params.obj("permissions")?.let { appendLine(it.toString()) }
            }.trim(),
            params = params,
            kind = PendingRequestKind.PERMISSIONS_APPROVAL,
        )
        "item/tool/requestUserInput" -> PendingRequest(
            id = id,
            method = method,
            threadId = threadId,
            turnId = turnId,
            itemId = itemId,
            title = "Codex needs input",
            body = params.array("questions")?.joinToString("\n\n") { question ->
                val q = question as? JsonObject ?: return@joinToString ""
                val options = q.array("options")?.mapNotNull { option ->
                    (option as? JsonObject)?.string("label")
                }.orEmpty()
                buildString {
                    append(q.string("header").orEmpty())
                    append(": ")
                    append(q.string("question").orEmpty())
                    if (options.isNotEmpty()) append("\nOptions: ${options.joinToString()}")
                }
            }.orEmpty(),
            params = params,
            kind = PendingRequestKind.USER_INPUT,
        )
        "mcpServer/elicitation/request" -> PendingRequest(
            id = id,
            method = method,
            threadId = threadId,
            turnId = turnId,
            itemId = itemId,
            title = "MCP request",
            body = params.string("message") ?: "An MCP server is requesting input.",
            params = params,
            kind = PendingRequestKind.MCP_ELICITATION,
        )
        else -> PendingRequest(
            id = id,
            method = method,
            threadId = threadId,
            turnId = turnId,
            itemId = itemId,
            title = "Unsupported app-server request",
            body = method,
            params = params,
            kind = PendingRequestKind.UNKNOWN,
        )
    }
}

