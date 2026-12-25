package io.github.alextherajunction.codexweb.ui

import android.app.Activity
import android.content.Intent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import io.github.alextherajunction.codexweb.AppPhase
import io.github.alextherajunction.codexweb.AppUiState
import io.github.alextherajunction.codexweb.CodexWebViewModel
import io.github.alextherajunction.codexweb.protocol.ApprovalDecision
import io.github.alextherajunction.codexweb.protocol.PendingRequest
import io.github.alextherajunction.codexweb.protocol.safeAttachmentFileName
import io.github.alextherajunction.codexweb.ui.screens.AuthWebViewScreen
import io.github.alextherajunction.codexweb.ui.screens.MainScreen
import io.github.alextherajunction.codexweb.ui.screens.ScreenShareScreen
import io.github.alextherajunction.codexweb.ui.screens.SetupScreen
import io.github.alextherajunction.codexweb.ui.screens.TerminalScreen
import io.github.alextherajunction.codexweb.ui.theme.CodexInk

@Composable
fun CodexWebApp(viewModel: CodexWebViewModel) {
    val state by viewModel.state.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    val attachmentPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        viewModel.addAttachments(uris)
    }
    val saveDocument = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val uri = result.data?.data
        if (result.resultCode == Activity.RESULT_OK && uri != null) {
            viewModel.savePendingDownload(uri)
        } else {
            viewModel.cancelPendingDownload()
        }
    }

    LaunchedEffect(state.error) {
        state.error?.let {
            snackbar.showSnackbar(it)
            viewModel.dismissError()
        }
    }
    LaunchedEffect(state.statusMessage) {
        state.statusMessage?.let {
            snackbar.showSnackbar(it)
            viewModel.dismissStatusMessage()
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = CodexInk,
    ) {
        when (state.phase) {
            AppPhase.STARTUP -> StartupScreen()
            AppPhase.SIGNED_OUT -> SetupScreen(
                state = state,
                onUrlChange = viewModel::updateUrl,
                onContinue = viewModel::beginLogin,
                onRetry = viewModel::retryConnection,
            )
            AppPhase.AUTHENTICATING -> AuthWebViewScreen(
                url = state.authUrl,
                onCookieAvailable = viewModel::checkLoginCookie,
                onCancel = viewModel::cancelLogin,
                onClearCookies = viewModel::discardWebViewCookies,
            )
            AppPhase.CONNECTING -> ConnectingScreen(state)
            AppPhase.READY -> state.screenShare?.let { screenShare ->
                ScreenShareScreen(
                    state = screenShare,
                    onClose = viewModel::closeScreenShare,
                    onRetry = viewModel::retryScreenShare,
                    onReconnect = viewModel::reconnectScreenShare,
                    onTakeOver = viewModel::takeOverScreenShare,
                    onFrameMessage = viewModel::onScreenShareFrameMessage,
                    onViewDetached = viewModel::onScreenShareViewDetached,
                )
            } ?: state.terminal?.let { terminal ->
                TerminalScreen(
                    terminal = terminal,
                    onClose = viewModel::closeTerminal,
                    onRestart = viewModel::restartTerminal,
                    onSendInput = viewModel::sendTerminalInput,
                )
            } ?: MainScreen(
                state = state,
                onThreadSelected = viewModel::selectThread,
                onNewChat = viewModel::newChat,
                onNewChatInProject = viewModel::newChatInProject,
                onProjectSelected = viewModel::selectProject,
                onBrowseProject = viewModel::browseProjectDirectory,
                onCreateProjectFolder = viewModel::createProjectFolder,
                onRefreshThreads = viewModel::refreshThreads,
                onLoadEarlierTurns = viewModel::loadEarlierTurns,
                onModelSelected = viewModel::updateModel,
                onReasoningEffortSelected = viewModel::updateReasoningEffort,
                onPermissionSelected = { profile, rememberForFutureSessions ->
                    viewModel.updatePermissionProfile(profile, rememberForFutureSessions)
                },
                onComposerChange = viewModel::updateComposer,
                attachments = state.composerAttachments,
                addingAttachments = state.addingAttachments,
                fileBrowser = state.fileBrowser,
                downloadingFile = state.downloadingFile,
                routines = state.routines,
                onPickAttachments = { attachmentPicker.launch(arrayOf("*/*")) },
                onRemoveAttachment = viewModel::removeComposerAttachment,
                onOpenFiles = viewModel::openFiles,
                onBrowseFiles = viewModel::browseFiles,
                onRefreshFiles = viewModel::refreshFiles,
                onCloseFiles = viewModel::closeFiles,
                onDownloadFile = { target ->
                    viewModel.prepareDownload(target)
                    val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = target.mimeType.takeIf { it.isNotBlank() && !it.endsWith("/*") }
                            ?: "application/octet-stream"
                        putExtra(Intent.EXTRA_TITLE, safeAttachmentFileName(target.name))
                        addFlags(
                            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                        )
                    }
                    saveDocument.launch(intent)
                },
                onOpenRoutines = viewModel::openRoutines,
                onRefreshRoutines = viewModel::refreshRoutines,
                onCloseRoutines = viewModel::closeRoutines,
                onSaveRoutine = viewModel::saveRoutine,
                onToggleRoutine = viewModel::toggleRoutine,
                onRunRoutineNow = viewModel::runRoutineNow,
                onDeleteRoutine = viewModel::deleteRoutine,
                onOpenRoutineThread = viewModel::openRoutineThread,
                onSend = viewModel::sendMessage,
                onCancelQueuedMessage = viewModel::cancelQueuedMessage,
                onOpenTerminal = viewModel::openTerminal,
                onOpenScreenShare = viewModel::openScreenShare,
                onInterrupt = viewModel::interrupt,
                onCwdChange = viewModel::updateCwd,
                onApprove = viewModel::approve,
                onAnswerUserInput = viewModel::answerUserInput,
                onCancelMcp = viewModel::cancelMcpRequest,
                onRejectUnsupported = viewModel::rejectUnsupportedRequest,
                onRefreshPushDistributors = viewModel::refreshPushDistributors,
                onSelectPushDistributor = viewModel::selectPushDistributor,
                onPushNotificationsEnabled = viewModel::setPushNotificationsEnabled,
                onRetryPushRegistration = viewModel::retryPushRegistration,
                onDismissGoalEditor = viewModel::dismissGoalEditor,
                onSaveGoal = viewModel::updateGoalObjective,
                onDismissGoalPrompt = viewModel::dismissGoalPrompt,
                onDismissComposerPanel = viewModel::dismissComposerPanel,
                onPlanModeChange = viewModel::setPlanMode,
                onStartReviewUncommitted = viewModel::startReviewUncommitted,
                onStartReviewBaseBranch = viewModel::startReviewBaseBranch,
                onSaveMemorySettings = viewModel::saveMemorySettings,
                onSignOut = viewModel::signOut,
                onReconnect = viewModel::retryConnection,
            )
        }
        Box(Modifier.fillMaxSize()) {
            SnackbarHost(
                hostState = snackbar,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .safeDrawingPadding(),
            )
        }
    }
}

@Composable
fun StartupScreen() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun ConnectingScreen(state: AppUiState) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        SetupLikeLoading(state.urlInput)
    }
}

@Composable
private fun SetupLikeLoading(url: String) {
    androidx.compose.foundation.layout.Column(
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
        androidx.compose.foundation.layout.Spacer(Modifier)
        androidx.compose.material3.Text(
            text = "Connecting to app-server",
            style = MaterialTheme.typography.titleMedium,
        )
        androidx.compose.material3.Text(
            text = url,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
