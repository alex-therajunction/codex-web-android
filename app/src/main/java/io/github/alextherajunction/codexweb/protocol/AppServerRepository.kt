package io.github.alextherajunction.codexweb.protocol

import io.github.alextherajunction.codexweb.BuildConfig
import io.github.alextherajunction.codexweb.data.DeploymentSession
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

enum class ApprovalDecision {
    ALLOW,
    ALLOW_SESSION,
    DENY,
}

class AppServerRepository(
    private val scope: CoroutineScope,
    private val rpc: CodexRpcClient = CodexRpcClient(),
) {
    private val _state = MutableStateFlow(AppServerSnapshot())
    val state: StateFlow<AppServerSnapshot> = _state.asStateFlow()
    private val sendMutex = Mutex()
    private val resumedThreads = mutableSetOf<String>()
    private val queueListSequences = ConcurrentHashMap<String, Long>()
    private val terminalListeners = ConcurrentHashMap<String, (TerminalProcessEvent) -> Unit>()
    private val pendingRequestReplies = PendingRequestReplyLedger()
    private val pendingRequestLock = Any()
    private var session: DeploymentSession? = null
    private var effectivePermissionConfig = EffectivePermissionConfig()

    init {
        scope.launch {
            rpc.notificationFlow.collect { notification ->
                parseTerminalProcessEvent(notification)?.let { event ->
                    terminalListeners[event.processHandle]?.invoke(event)
                }
                val queueChangedThreadId = parseThreadQueueChangedThreadId(notification)
                _state.update {
                    it.applyNotification(notification).withLiveBridgeConnection()
                }
                if (queueChangedThreadId != null) {
                    scope.launch {
                        refreshThreadQueueOrDiagnose(
                            threadId = queueChangedThreadId,
                            source = "app-server.thread/queue/changed",
                        )
                    }
                }
            }
        }
        scope.launch {
            rpc.serverRequestFlow.collect { request ->
                val pending = parsePendingRequest(request.id, request.method, request.params)
                synchronized(pendingRequestLock) {
                    val replayedReply = pendingRequestReplies.lookup(pending)
                    if (replayedReply == null) {
                        _state.update {
                            it.addPendingRequest(pending).withLiveBridgeConnection()
                        }
                        return@collect
                    }
                    val replayed = runCatching { replayedReply.send(rpc, pending.id) }.isSuccess
                    _state.update { current ->
                        if (replayed) {
                            current.removePendingRequest(pending)
                                .withLiveBridgeConnection()
                                .copy(
                                    diagnostics = current.appendDiagnostic(
                                        "app-server.serverRequest",
                                        "Re-answered replayed ${pending.method}",
                                    ),
                                )
                        } else {
                            current.addPendingRequest(pending).withLiveBridgeConnection()
                        }
                    }
                }
            }
        }
        scope.launch {
            rpc.malformedMessageFlow.collect { message ->
                _state.update {
                    it.copy(diagnostics = it.appendDiagnostic("web-bridge", message))
                }
            }
        }
        scope.launch {
            rpc.closeEventFlow.collect { reason ->
                resumedThreads.clear()
                _state.update {
                    it.copy(
                        connection = "disconnected",
                        lastError = reason,
                        pendingRequests = emptyList(),
                        diagnostics = it.appendDiagnostic("web-bridge.close", reason),
                    )
                }
            }
        }
    }

    suspend fun connect(
        session: DeploymentSession,
        preferredThreadId: String? = null,
        openMostRecentThread: Boolean = true,
    ) {
        this.session = session
        if (rpc.isConnected) {
            _state.update {
                it.copy(
                    connection = "connected",
                    platformFamily = rpc.platformFamily,
                    codexHome = rpc.codexHome,
                    deploymentUrl = session.deploymentUrl,
                    bridgeUrl = redactUrl(session.bridgeUrl),
                    userEmail = session.user.email,
                    lastError = null,
                )
            }
            return
        }
        _state.update { current ->
            current.copy(
                connection = "connecting",
                pendingRequests = emptyList(),
                deploymentUrl = session.deploymentUrl,
                bridgeUrl = redactUrl(session.bridgeUrl),
                userEmail = session.user.email,
                homeDirectory = session.homeDirectory,
                workspaceCwd = current.workspaceCwd.ifBlank {
                    session.user.cwd.ifBlank { session.homeDirectory }
                },
                lastError = null,
            )
        }
        rpc.connect(
            endpoint = session.bridgeUrl,
            cookieHeader = session.cookieHeader,
            origin = session.origin,
        )

        val modelsResponse = rpc.request("model/list", buildJsonObject {
            put("includeHidden", false)
        })
        val account = readAccount(rpc.request("account/read", buildJsonObject {
            put("refreshToken", false)
        }))

        val threadsResponse = rpc.request("thread/list", threadListParams())
        val threads = parseThreads(threadsResponse)
        val configRead = readEffectiveConfig()
        effectivePermissionConfig = parseEffectivePermissionConfig(configRead.response)
        val modelCatalog = resolveServerModelCatalog(
            modelsResponse = modelsResponse,
            configResponse = configRead.response,
            fallbackConfig = serverModelConfigFromThreads(threads),
        )

        _state.update { current ->
            val diagnostics = if (configRead.error == null) {
                current.diagnostics
            } else {
                current.appendDiagnostic(
                    "app-server.config/read",
                    "Effective config unavailable (${configRead.error}); using thread metadata when available.",
                )
            }
            val selectedModelId = current.selectedModelId.takeIf { selected ->
                modelCatalog.models.any { it.id == selected }
            } ?: modelCatalog.defaultModelId
            val selectedReasoningEffort = modelCatalog.models
                .firstOrNull { it.id == selectedModelId }
                ?.effectiveReasoningEffort(current.selectedReasoningEffort)
                ?: modelCatalog.defaultReasoningEffort
            current.copy(
                connection = "connected",
                models = modelCatalog.models,
                selectedModelId = selectedModelId,
                selectedReasoningEffort = selectedReasoningEffort,
                selectedPermissionProfile = if (current.selectedThreadId == null) {
                    effectivePermissionConfig.defaultProfile
                } else {
                    current.selectedPermissionProfile
                },
                defaultPermissionProfile = effectivePermissionConfig.defaultProfile,
                platformFamily = rpc.platformFamily,
                codexHome = rpc.codexHome,
                codexAccount = account.first,
                requiresOpenaiAuth = account.second,
                threads = threads,
                lastError = null,
                diagnostics = diagnostics.appendDiagnostic(
                    "app-server.initialize",
                    "Connected to ${session.deploymentUrl} · Codex Web Android ${BuildConfig.VERSION_NAME}",
                ),
            )
        }

        val targetThreadId = preferredThreadId
            ?: if (openMostRecentThread) threads.firstOrNull()?.id else null
        if (targetThreadId != null) {
            runCatching { openThread(targetThreadId) }
                .onFailure { error ->
                    _state.update {
                        it.withError("Could not open thread: ${error.message}")
                    }
                }
        }
    }

    fun markDisconnected(reason: String) {
        if (rpc.isConnected) {
            _state.update { it.copy(connection = "connected", lastError = null) }
            return
        }
        resumedThreads.clear()
        _state.update {
            it.copy(
                connection = "disconnected",
                lastError = reason,
                diagnostics = it.appendDiagnostic("web-bridge.reconnect", reason),
            )
        }
    }

    fun close() {
        resumedThreads.clear()
        terminalListeners.clear()
        pendingRequestReplies.clear()
        rpc.close()
        _state.update { it.copy(connection = "disconnected") }
    }

    fun clearError() {
        _state.update { it.copy(lastError = null) }
    }

    private fun AppServerSnapshot.withLiveBridgeConnection(): AppServerSnapshot =
        if (connection == "disconnected" && rpc.isConnected) {
            copy(connection = "connected", lastError = null)
        } else {
            this
        }

    fun selectModel(modelId: String) {
        val current = _state.value
        val model = current.models.firstOrNull { it.id == modelId } ?: return
        _state.update {
            it.copy(
                selectedModelId = modelId,
                selectedReasoningEffort = model.effectiveReasoningEffort(current.selectedReasoningEffort),
            )
        }
    }

    fun selectReasoningEffort(effort: String) {
        val current = _state.value
        val model = current.models.firstOrNull { it.id == current.selectedModelId } ?: return
        if (effort !in model.reasoningEfforts) return
        _state.update { it.copy(selectedReasoningEffort = effort) }
    }

    fun selectPermissionProfile(profile: PermissionProfile) {
        _state.update { it.copy(selectedPermissionProfile = profile) }
    }

    fun updateWorkspaceCwd(path: String) {
        _state.update { it.copy(workspaceCwd = path.trim()) }
    }

    fun subscribeTerminal(
        processHandle: String,
        listener: (TerminalProcessEvent) -> Unit,
    ): () -> Unit {
        terminalListeners[processHandle] = listener
        return { terminalListeners.remove(processHandle, listener) }
    }

    suspend fun spawnTerminal(
        processHandle: String,
        cwd: String,
        size: TerminalSize,
    ) {
        val platformFamily = _state.value.platformFamily
        rpc.request(
            "process/spawn",
            terminalSpawnParams(processHandle, cwd, platformFamily, size),
        )
    }

    suspend fun writeTerminalInput(processHandle: String, input: ByteArray) {
        if (input.isEmpty()) return
        rpc.request("process/writeStdin", terminalWriteParams(processHandle, input))
    }

    suspend fun resizeTerminal(processHandle: String, size: TerminalSize) {
        rpc.request("process/resizePty", terminalResizeParams(processHandle, size))
    }

    suspend fun killTerminal(processHandle: String) {
        rpc.request("process/kill", terminalKillParams(processHandle))
    }

    fun startNewChat() {
        resumedThreads.clear()
        _state.update {
            it.copy(
                selectedThreadId = null,
                selectedPermissionProfile = it.defaultPermissionProfile,
                lastError = null,
            )
        }
    }

    suspend fun listRoutines(): RoutineList =
        parseRoutineList(rpc.request(ROUTINE_LIST_METHOD))

    suspend fun createRoutine(draft: RoutineDraft): RoutineDefinition {
        val response = rpc.request(ROUTINE_CREATE_METHOD, buildCreateRoutineParams(draft))
        return parseRequiredRoutine(response, "create")
    }

    suspend fun updateRoutine(
        routine: RoutineDefinition,
        draft: RoutineDraft,
    ): RoutineDefinition {
        val response = rpc.request(ROUTINE_UPDATE_METHOD, buildUpdateRoutineParams(routine, draft))
        return parseRequiredRoutine(response, "update")
    }

    suspend fun setRoutineEnabled(
        routine: RoutineDefinition,
        enabled: Boolean,
    ): RoutineDefinition {
        val response = rpc.request(
            ROUTINE_UPDATE_METHOD,
            buildSetRoutineEnabledParams(routine, enabled),
        )
        return parseRequiredRoutine(response, "update")
    }

    suspend fun deleteRoutine(routine: RoutineDefinition) {
        rpc.request(ROUTINE_DELETE_METHOD, buildDeleteRoutineParams(routine))
    }

    suspend fun runRoutineNow(routine: RoutineDefinition): RoutineRun {
        val response = rpc.request(ROUTINE_RUN_NOW_METHOD, buildRunRoutineNowParams(routine))
        val json = response.asObjectOrNull()
            ?: throw RpcException("Routine run response was not an object")
        return parseRoutineRun(json).takeIf { it.id.isNotBlank() && it.routineId.isNotBlank() }
            ?: throw RpcException("Routine run response was incomplete")
    }

    private fun parseRequiredRoutine(response: JsonElement, operation: String): RoutineDefinition {
        val json = response.asObjectOrNull()
            ?: throw RpcException("Routine $operation response was not an object")
        return parseRoutineDefinition(json)?.takeIf { it.id.isNotBlank() }
            ?: throw RpcException("Routine $operation response was incomplete")
    }

    suspend fun refreshThreads() {
        val response = rpc.request("thread/list", threadListParams())
        val threads = parseThreads(response)
        _state.update { current ->
            current.copy(threads = threads)
        }
    }

    suspend fun readDirectory(path: String): ServerDirectoryListing {
        val normalizedPath = normalizeProjectPath(path).ifBlank { "/" }
        val response = rpc.request("fs/readDirectory", buildJsonObject {
            put("path", normalizedPath)
        })
        return parseServerDirectoryListing(normalizedPath, response)
    }

    suspend fun readDirectories(path: String): List<ServerDirectory> =
        readDirectory(path).directories

    suspend fun readFile(path: String): ServerFileContent {
        val normalizedInput = normalizeProjectPath(path)
        require(normalizedInput.isNotBlank()) { "File path cannot be blank" }
        val basePath = _state.value.selectedThread?.cwd
            ?.takeIf { it.isNotBlank() }
            ?: _state.value.workspaceCwd
        val serverPath = if (isAbsoluteServerPath(normalizedInput)) {
            normalizedInput
        } else if (basePath.isNotBlank()) {
            joinServerPath(basePath, normalizedInput)
        } else {
            throw IllegalArgumentException("Relative file path requires a working directory")
        }
        val response = rpc.request("fs/readFile", buildJsonObject {
            put("path", serverPath)
        })
        return parseServerFileContent(serverPath, response)
    }

    suspend fun writeFile(path: String, dataBase64: String) {
        val normalizedPath = normalizeProjectPath(path)
        require(normalizedPath.isNotBlank() && isAbsoluteServerPath(normalizedPath)) {
            "Server file path must be absolute"
        }
        rpc.request("fs/writeFile", buildJsonObject {
            put("path", normalizedPath)
            put("dataBase64", dataBase64)
        })
    }

    suspend fun persistAttachments(
        attachments: List<PendingAttachment>,
        createId: () -> String = { UUID.randomUUID().toString() },
    ): List<FileAttachment> {
        if (attachments.isEmpty()) return emptyList()
        val codexHome = _state.value.codexHome.ifBlank { rpc.codexHome }.trim()
        if (codexHome.isBlank()) {
            throw RpcException("app-server did not report CODEX_HOME; uploads are unavailable")
        }
        val platformFamily = _state.value.platformFamily
        return attachments.map { attachment ->
            val attachmentId = createId()
            val directory = attachmentDirectoryPath(codexHome, platformFamily, attachmentId)
            val displayName = safeAttachmentFileName(attachment.name)
            val filePath = attachmentFilePath(codexHome, platformFamily, attachmentId, displayName)
            try {
                rpc.request("fs/createDirectory", buildJsonObject {
                    put("path", directory)
                    put("recursive", true)
                })
                rpc.request("fs/writeFile", buildJsonObject {
                    put("path", filePath)
                    put("dataBase64", attachment.dataBase64)
                })
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                throw RpcException(
                    "Could not save attachment ${attachment.name}: " +
                        (error.message ?: "upload failed"),
                )
            }
            FileAttachment(
                id = attachment.id,
                name = displayName,
                mimeType = attachment.mimeType,
                filePath = filePath,
                dataBase64 = attachment.dataBase64,
                size = attachment.size,
            )
        }
    }

    suspend fun createDirectory(path: String, recursive: Boolean = true) {
        val normalizedPath = normalizeProjectPath(path)
        require(normalizedPath.isNotBlank() && isAbsoluteServerPath(normalizedPath)) {
            "Server directory path must be absolute"
        }
        rpc.request("fs/createDirectory", buildCreateDirectoryParams(normalizedPath, recursive))
    }

    suspend fun openThread(threadId: String) {
        _state.update { it.copy(selectedThreadId = threadId, lastError = null) }
        try {
            val resumeResponse = rpc.request("thread/resume", buildJsonObject {
                put("threadId", threadId)
                put("excludeTurns", true)
            })
            resumedThreads += threadId
            val runtimeSettings = resumeResponse.asObjectOrNull()
            reconcileModelWithThread(runtimeSettings)
            reconcilePermissionWithThread(runtimeSettings)
        } catch (error: Exception) {
            _state.update {
                it.copy(
                    diagnostics = it.appendDiagnostic(
                        "app-server.thread/resume",
                        error.message ?: "thread/resume failed",
                    ),
                )
            }
        }
        refreshThreadQueueOrDiagnose(
            threadId = threadId,
            source = "app-server.thread/queue/list",
        )

        val response = rpc.request("thread/read", buildJsonObject { put("threadId", threadId) })
        val threadJson = response.asObjectOrNull()?.obj("thread")
            ?: throw RpcException("thread/read response did not include a thread")
        val thread = ThreadInfo.fromJson(threadJson)
        reconcileModelWithThread(buildJsonObject {
            put("model", thread.model.orEmpty())
            put("modelProvider", thread.modelProvider.orEmpty())
        })
        val page = readTurnsPage(threadId, cursor = null)
        val turns = page.turns.asReversed()
        _state.update {
            it.hydrateThread(thread.copy(turns = turns)).copy(
                earlierTurnsCursorByThread = if (page.nextCursor == null) {
                    it.earlierTurnsCursorByThread - threadId
                } else {
                    it.earlierTurnsCursorByThread + (threadId to page.nextCursor)
                },
            )
        }
        runCatching { getGoal(threadId) }
            .onFailure { error ->
                _state.update {
                    it.copy(
                        diagnostics = it.appendDiagnostic(
                            "app-server.thread/goal/get",
                            error.message ?: "Goal state unavailable",
                        ),
                    )
                }
            }
    }

    suspend fun loadEarlierTurns(threadId: String) {
        val cursor = _state.value.earlierTurnsCursorByThread[threadId] ?: return
        val page = readTurnsPage(threadId, cursor = cursor)
        val earlier = page.turns.asReversed()
        _state.update { current ->
            val existing = current.turnsByThread[threadId].orEmpty()
            val seen = existing.mapTo(mutableSetOf()) { it.id }
            val merged = earlier.filter { seen.add(it.id) } + existing
            current.copy(
                turnsByThread = current.turnsByThread + (threadId to merged),
                earlierTurnsCursorByThread = if (page.nextCursor == null) {
                    current.earlierTurnsCursorByThread - threadId
                } else {
                    current.earlierTurnsCursorByThread + (threadId to page.nextCursor)
                },
            )
        }
    }

    suspend fun getGoal(threadId: String): GoalInfo? {
        val response = rpc.request("thread/goal/get", buildJsonObject {
            put("threadId", threadId)
        })
        val goal = response.asObjectOrNull()
            ?.obj("goal")
            ?.let(::parseGoal)
        _state.update { current ->
            if (goal == null) {
                current.copy(goalByThread = current.goalByThread - threadId)
            } else {
                current.copy(goalByThread = current.goalByThread + (threadId to goal))
            }
        }
        return goal
    }

    suspend fun setGoal(
        objective: String? = null,
        status: String? = null,
        cwd: String = "",
        model: String = "",
        effort: String? = null,
        mode: String = "default",
        createThread: Boolean = false,
    ): String = sendMutex.withLock {
        val threadId = _state.value.selectedThreadId ?: when {
            createThread -> startThread(cwd, model, effort, _state.value.selectedPermissionProfile, mode)
            else -> throw RpcException("Open a thread before managing its goal")
        }
        val response = rpc.request("thread/goal/set", buildJsonObject {
            put("threadId", threadId)
            put("origin", "user")
            objective?.takeIf { it.isNotBlank() }?.let { put("objective", it) }
            status?.takeIf { it.isNotBlank() }?.let { put("status", it) }
        })
        val goal = response.asObjectOrNull()
            ?.obj("goal")
            ?.let(::parseGoal)
            ?: throw RpcException("thread/goal/set response did not include a goal")
        _state.update { current ->
            current.copy(goalByThread = current.goalByThread + (threadId to goal))
        }
        threadId
    }

    suspend fun clearGoal(threadId: String): Boolean {
        val response = rpc.request("thread/goal/clear", buildJsonObject {
            put("threadId", threadId)
            put("origin", "user")
        })
        val cleared = response.asObjectOrNull()?.boolean("cleared") == true
        if (cleared) {
            _state.update { it.copy(goalByThread = it.goalByThread - threadId) }
        }
        return cleared
    }

    suspend fun compactThread(threadId: String) {
        rpc.request("thread/compact/start", buildJsonObject { put("threadId", threadId) })
    }

    suspend fun listMcpServers(threadId: String?): List<McpServerSummary> {
        val servers = mutableListOf<McpServerSummary>()
        var cursor: String? = null
        do {
            val params = buildJsonObject {
                put("limit", 100)
                if (cursor != null) put("cursor", cursor)
                if (threadId != null) put("threadId", threadId)
            }
            val response = rpc.request("mcpServerStatus/list", params)
            servers += parseMcpServerSummaries(response)
            cursor = response.asObjectOrNull()?.string("nextCursor")
        } while (!cursor.isNullOrBlank())
        return servers
    }

    suspend fun startReviewUncommitted(threadId: String) {
        startReview(threadId, buildJsonObject { put("type", "uncommittedChanges") })
    }

    suspend fun startReviewBaseBranch(threadId: String, branch: String) {
        startReview(threadId, buildJsonObject {
            put("type", "baseBranch")
            put("branch", branch.trim())
        })
    }

    private suspend fun startReview(threadId: String, target: JsonObject) {
        val response = rpc.request("review/start", buildJsonObject {
            put("threadId", threadId)
            put("target", target)
        })
        val turn = response.asObjectOrNull()?.obj("turn")
        val reviewThreadId = response.asObjectOrNull()?.string("reviewThreadId") ?: threadId
        if (turn != null) {
            _state.update {
                it.applyNotification(
                    RpcNotification(
                        "turn/started",
                        buildJsonObject {
                            put("threadId", reviewThreadId)
                            put("turn", turn)
                        },
                    ),
                )
            }
        }
    }

    suspend fun readRateLimits(): RateLimitSummary {
        return parseRateLimitSummary(rpc.request("account/rateLimits/read"))
    }

    suspend fun readMemorySettings(): MemorySettings {
        val response = rpc.request("config/read", buildJsonObject {
            put("includeLayers", false)
            put("cwd", JsonNull)
        })
        return parseMemorySettings(response)
    }

    suspend fun updateMemorySettings(
        threadId: String?,
        useMemories: Boolean,
        generateMemories: Boolean,
    ) {
        rpc.request("config/batchWrite", buildJsonObject {
            putJsonArray("edits") {
                add(buildJsonObject {
                    put("keyPath", "memories.use_memories")
                    put("value", useMemories)
                    put("mergeStrategy", "replace")
                })
                add(buildJsonObject {
                    put("keyPath", "memories.generate_memories")
                    put("value", generateMemories)
                    put("mergeStrategy", "replace")
                })
            }
        })
        if (threadId != null) {
            rpc.request("thread/memoryMode/set", buildJsonObject {
                put("threadId", threadId)
                put("mode", if (generateMemories) "enabled" else "disabled")
            })
        }
    }

    suspend fun sendMessage(
        text: String,
        cwd: String,
        model: String,
        effort: String?,
        mode: String = "default",
        targetThreadId: String? = null,
        attachments: List<PendingAttachment> = emptyList(),
    ) {
        val message = text.trim()
        if (message.isEmpty() && attachments.isEmpty()) return
        sendMutex.withLock {
            val persistedAttachments = persistAttachments(attachments)
            val current = _state.value
            val permissionProfile = current.selectedPermissionProfile
            val threadId = targetThreadId ?: current.selectedThreadId
                ?: startThread(cwd, model, effort, permissionProfile, mode)
            val normalizedCwd = cwd.trim().ifBlank { _state.value.homeDirectory }

            if (threadId !in resumedThreads) {
                runCatching {
                    ensureThreadResumed(threadId)
                }
            }

            val inputText = buildFilesMentionedPrompt(message, persistedAttachments)

            val params = buildJsonObject {
                put("threadId", threadId)
                put("clientUserMessageId", UUID.randomUUID().toString())
                putJsonArray("input") {
                    add(buildJsonObject {
                        put("type", "text")
                        put("text", inputText)
                        put("text_elements", buildJsonArray { })
                    })
                }
                put("cwd", normalizedCwd)
                if (model.isNotBlank()) put("model", model)
                if (!effort.isNullOrBlank()) put("effort", effort)
                putCollaborationMode(mode, model)
                putTurnPermissionOptions(permissionProfile, normalizedCwd, effectivePermissionConfig)
            }
            val response = rpc.request("turn/start", params)
            val turn = response.asObjectOrNull()?.obj("turn")
            if (turn != null) {
                _state.update {
                    it.applyNotification(
                        RpcNotification(
                            "turn/started",
                            buildJsonObject {
                                put("threadId", threadId)
                                put("turn", turn)
                            },
                        ),
                    )
                }
            }
        }
    }

    suspend fun listThreadQueue(threadId: String): List<QueuedSubmission> =
        refreshThreadQueue(threadId)

    suspend fun enqueueThreadMessage(
        threadId: String,
        text: String,
        attachments: List<PendingAttachment> = emptyList(),
    ): QueuedSubmission {
        val message = text.trim()
        if (message.isEmpty() && attachments.isEmpty()) throw RpcException("Message cannot be empty")
        val persistedAttachments = persistAttachments(attachments)
        ensureThreadResumed(threadId)

        val inputText = buildFilesMentionedPrompt(message, persistedAttachments)

        val clientUserMessageId = UUID.randomUUID().toString()
        val response = rpc.request(
            "thread/queue/add",
            buildJsonObject {
                put("threadId", threadId)
                put("clientUserMessageId", clientUserMessageId)
                putJsonArray("input") {
                    add(buildJsonObject {
                        put("type", "text")
                        put("text", inputText)
                        put("text_elements", buildJsonArray { })
                    })
                }
            },
        )
        val submission = response.asObjectOrNull()
            ?.obj("queuedSubmission")
            ?.let(::parseQueuedSubmission)
            ?: throw RpcException("app-server returned an invalid queued submission")
        _state.update {
            it.upsertQueuedSubmission(threadId, submission)
        }
        refreshThreadQueueOrDiagnose(
            threadId = threadId,
            source = "app-server.thread/queue/add",
        )
        return submission
    }

    suspend fun deleteThreadQueueItem(
        threadId: String,
        queuedSubmissionId: String,
    ): Boolean {
        val response = rpc.request(
            "thread/queue/delete",
            buildJsonObject {
                put("threadId", threadId)
                put("queuedSubmissionId", queuedSubmissionId)
            },
        )
        val deleted = response.asObjectOrNull()?.boolean("deleted")
            ?: throw RpcException("app-server returned an invalid thread/queue/delete response")
        if (deleted) {
            _state.update {
                it.removeQueuedSubmission(threadId, queuedSubmissionId)
            }
        }
        refreshThreadQueueOrDiagnose(
            threadId = threadId,
            source = "app-server.thread/queue/delete",
        )
        return deleted
    }

    private suspend fun ensureThreadResumed(threadId: String) {
        if (threadId in resumedThreads) return
        rpc.request("thread/resume", buildJsonObject { put("threadId", threadId) })
        resumedThreads += threadId
    }

    private suspend fun refreshThreadQueue(threadId: String): List<QueuedSubmission> {
        val sequence = queueListSequences.compute(threadId) { _, previous ->
            (previous ?: 0L) + 1L
        } ?: 0L
        val submissions = readAllThreadQueueSubmissions(
            request = { params -> rpc.request("thread/queue/list", params) },
            threadId = threadId,
        )
        _state.update { current ->
            if (queueListSequences[threadId] != sequence) {
                current
            } else {
                current.withThreadQueue(threadId, submissions)
            }
        }
        return submissions
    }

    private suspend fun refreshThreadQueueOrDiagnose(
        threadId: String,
        source: String,
    ) {
        try {
            refreshThreadQueue(threadId)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            _state.update {
                it.copy(
                    diagnostics = it.appendDiagnostic(
                        source,
                        error.message ?: "Thread queue refresh failed",
                    ),
                )
            }
        }
    }

    suspend fun updateThreadPermissions(
        threadId: String,
        profile: PermissionProfile,
    ) {
        rpc.request("thread/settings/update", buildJsonObject {
            put("threadId", threadId)
            putThreadPermissionUpdateOptions(profile, effectivePermissionConfig)
        })
    }

    suspend fun persistDefaultPermissionProfile(profile: PermissionProfile) {
        val edits = defaultPermissionModeConfigEdits(profile)
        if (edits.isEmpty()) return
        rpc.request("config/batchWrite", buildJsonObject {
            putJsonArray("edits") { edits.forEach(::add) }
            put("reloadUserConfig", true)
        })
        val configRead = readEffectiveConfig()
        effectivePermissionConfig = if (configRead.response == null) {
            effectivePermissionConfig.copy(defaultProfile = profile)
        } else {
            parseEffectivePermissionConfig(configRead.response)
        }
        _state.update {
            it.copy(defaultPermissionProfile = effectivePermissionConfig.defaultProfile)
        }
    }

    suspend fun interrupt(threadId: String, turnId: String) {
        rpc.request("turn/interrupt", buildJsonObject {
            put("threadId", threadId)
            put("turnId", turnId)
        })
    }

    suspend fun respondToApproval(request: PendingRequest, decision: ApprovalDecision) {
        val reply = buildApprovalResponse(request, decision)
            ?.let(PendingRequestReply::Result)
            ?: PendingRequestReply.Failure("Unsupported approval request: ${request.method}")
        rememberAndRespond(request, reply)
    }

    suspend fun answerUserInput(request: PendingRequest, answers: Map<String, List<String>>) {
        val reply = PendingRequestReply.Result(buildUserInputResponse(answers))
        rememberAndRespond(request, reply)
    }

    suspend fun cancelMcpRequest(request: PendingRequest) {
        val reply = PendingRequestReply.Result(buildMcpCancelResponse())
        rememberAndRespond(request, reply)
    }

    suspend fun rejectUnsupportedRequest(request: PendingRequest) {
        val reply = PendingRequestReply.Failure("Unsupported by Codex Web Android: ${request.method}")
        rememberAndRespond(request, reply)
        _state.update {
            it.copy(diagnostics = it.appendDiagnostic("app-server.serverRequest", "Rejected ${request.method}"))
        }
    }

    private fun rememberAndRespond(request: PendingRequest, reply: PendingRequestReply) =
        synchronized(pendingRequestLock) {
            pendingRequestReplies.record(request, reply)
            _state.respondAndResolve(request) { reply.send(rpc, request.id) }
        }

    private suspend fun readEffectiveConfig(): EffectiveConfigRead {
        val parameterVariants = listOf(
            buildJsonObject {
                put("includeLayers", false)
                put("cwd", JsonNull)
            },
            buildJsonObject { put("includeLayers", false) },
        )
        var lastError: Exception? = null
        for (params in parameterVariants) {
            try {
                return EffectiveConfigRead(rpc.request("config/read", params), null)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                lastError = error
            }
        }
        return EffectiveConfigRead(
            response = null,
            error = lastError?.message ?: "config/read failed",
        )
    }

    private suspend fun readTurnsPage(threadId: String, cursor: String?): TurnPage {
        val params = buildJsonObject {
            put("threadId", threadId)
            put("limit", 50)
            put("sortDirection", "desc")
            put("itemsView", "full")
            if (cursor != null) put("cursor", cursor)
        }
        return parseTurnPage(rpc.request("thread/turns/list", params))
    }

    private fun reconcileModelWithThread(response: JsonObject?) {
        val model = response?.string("model")?.trim().orEmpty()
        val provider = response?.string("modelProvider")?.trim().orEmpty()
        val threadEffort = response?.string("reasoningEffort")?.trim().orEmpty()
        if (model.isBlank() && threadEffort.isBlank()) return
        _state.update { current ->
            val matching = current.models.firstOrNull {
                it.id == model || it.upstreamModelId == model
            }
            val nextModels = if (
                matching == null && model.isNotBlank() && provider.isNotBlank() &&
                !provider.equals("openai", ignoreCase = true)
            ) {
                listOf(configuredModelOption(ServerModelConfig(model, provider)))
            } else {
                current.models
            }
            val nextModelId = when {
                matching != null -> matching.id
                nextModels.size == 1 && model.isNotBlank() -> model
                else -> current.selectedModelId
            }
            val selectedModel = nextModels.firstOrNull { it.id == nextModelId }
            val nextEffort = selectedModel?.effectiveReasoningEffort(
                threadEffort.ifBlank { current.selectedReasoningEffort },
            )
            current.copy(
                models = nextModels,
                selectedModelId = nextModelId,
                selectedReasoningEffort = nextEffort ?: threadEffort.takeIf { it.isNotBlank() },
            )
        }
    }

    private fun reconcilePermissionWithThread(response: JsonObject?) {
        if (response == null) return
        val profile = permissionProfileFromRuntimeSettings(response)
        _state.update { it.copy(selectedPermissionProfile = profile) }
    }

    private suspend fun startThread(
        cwd: String,
        model: String,
        effort: String?,
        permissionProfile: PermissionProfile,
        mode: String = "default",
    ): String {
        val params = buildJsonObject {
            val normalizedCwd = cwd.trim().ifBlank { _state.value.homeDirectory }
            if (normalizedCwd.isNotBlank()) put("cwd", normalizedCwd)
            if (model.isNotBlank()) put("model", model)
            if (!effort.isNullOrBlank()) {
                putJsonObject("config") { put("model_reasoning_effort", effort) }
            }
            if (mode == "plan") putCollaborationMode(mode, model)
            putThreadPermissionOptions(permissionProfile)
            put("serviceName", "codex_web_android")
            put("threadSource", "codex_web_android")
        }
        val response = rpc.request("thread/start", params)
        reconcilePermissionWithThread(response.asObjectOrNull())
        val threadJson = response.asObjectOrNull()?.obj("thread")
            ?: throw RpcException("thread/start response did not include a thread")
        val thread = ThreadInfo.fromJson(threadJson)
        _state.update {
            it.withThread(thread).copy(selectedThreadId = thread.id, workspaceCwd = thread.cwd)
        }
        resumedThreads += thread.id
        return thread.id
    }

    private fun parseThreads(response: JsonElement): List<ThreadInfo> =
        response.asObjectOrNull()?.array("data")
            ?.mapNotNull { (it as? JsonObject)?.let { json -> ThreadInfo.fromJson(json) } }
            .orEmpty()
            .sortedByDescending { it.updatedAt }

    private fun readAccount(response: JsonElement): Pair<String, Boolean> {
        val obj = response.asObjectOrNull() ?: return "" to false
        val account = obj.obj("account")
        val summary = when (account?.string("type")) {
            "chatgpt" -> {
                val email = account.string("email").orEmpty()
                val plan = account.string("planType").orEmpty()
                listOf(email, plan).filter { it.isNotBlank() }.joinToString(" · ")
            }
            "apiKey" -> "OpenAI API key"
            "amazonBedrock" -> "Amazon Bedrock"
            null -> "Not signed in to Codex"
            else -> account.string("type").orEmpty()
        }
        return summary to (obj.boolean("requiresOpenaiAuth") == true)
    }

    private fun threadListParams(): JsonObject = buildJsonObject {
        put("limit", 50)
        put("sortKey", "recency_at")
        put("sortDirection", "desc")
        put("archived", false)
    }
}

internal fun <T> MutableStateFlow<AppServerSnapshot>.respondAndResolve(
    request: PendingRequest,
    respond: () -> T,
): T = try {
    respond()
} finally {
    update { it.removePendingRequest(request) }
}

internal fun JsonObjectBuilder.putCollaborationMode(mode: String, model: String) {
    putJsonObject("collaborationMode") {
        put("mode", if (mode == "plan") "plan" else "default")
        putJsonObject("settings") {
            put("model", model)
            put("reasoning_effort", JsonNull)
            put("developer_instructions", JsonNull)
        }
    }
}

private data class EffectiveConfigRead(
    val response: JsonElement?,
    val error: String?,
)

internal fun redactUrl(value: String): String {
    val index = value.indexOf('?')
    if (index < 0) return value
    val query = value.substring(index + 1)
    val safe = query.split('&').filterNot { part ->
        part.substringBefore('=').lowercase() in setOf("token", "access_token", "key", "password")
    }.joinToString("&")
    return if (safe.isBlank()) value.substring(0, index) else "${value.substring(0, index)}?$safe"
}
