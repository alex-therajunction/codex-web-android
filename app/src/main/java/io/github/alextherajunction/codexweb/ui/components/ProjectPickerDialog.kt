package io.github.alextherajunction.codexweb.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.alextherajunction.codexweb.protocol.ProjectGroup
import io.github.alextherajunction.codexweb.protocol.ServerDirectory
import io.github.alextherajunction.codexweb.protocol.ServerDirectoryNameError
import io.github.alextherajunction.codexweb.protocol.isAbsoluteServerPath
import io.github.alextherajunction.codexweb.protocol.joinServerPath
import io.github.alextherajunction.codexweb.protocol.normalizeProjectPath
import io.github.alextherajunction.codexweb.protocol.resolveServerPathInput
import io.github.alextherajunction.codexweb.protocol.serverParentPath
import io.github.alextherajunction.codexweb.protocol.validateNewServerDirectoryName
import io.github.alextherajunction.codexweb.ui.theme.CodexDanger
import io.github.alextherajunction.codexweb.ui.theme.CodexInk
import io.github.alextherajunction.codexweb.ui.theme.CodexLime
import io.github.alextherajunction.codexweb.ui.theme.CodexLimeSoft
import io.github.alextherajunction.codexweb.ui.theme.CodexMuted
import io.github.alextherajunction.codexweb.ui.theme.CodexOutline
import io.github.alextherajunction.codexweb.ui.theme.CodexSurface
import io.github.alextherajunction.codexweb.ui.theme.CodexSurfaceHigh
import kotlinx.coroutines.launch

private val PickerBarColor = Color(0xFF12150F)
private const val EXPANDED_WIDTH_DP = 720

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProjectPickerDialog(
    currentProject: String,
    projects: List<ProjectGroup>,
    browserPath: String,
    browserDirectories: List<ServerDirectory>,
    browserLoading: Boolean,
    browserError: String?,
    onBrowse: (String) -> Unit,
    onCreateFolder: suspend (String, Boolean) -> Result<Unit>,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val expanded = LocalConfiguration.current.screenWidthDp >= EXPANDED_WIDTH_DP
    var browsing by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val normalizedCurrent = normalizeProjectPath(currentProject)

    fun openBrowser() {
        browsing = true
        onBrowse(browserPath.ifBlank { normalizedCurrent.ifBlank { "/" } })
    }

    LaunchedEffect(expanded) {
        if (expanded) {
            browsing = true
            onBrowse(browserPath.ifBlank { normalizedCurrent.ifBlank { "/" } })
        }
    }

    Dialog(
        onDismissRequest = {
            if (!expanded && browsing) browsing = false else onDismiss()
        },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = CodexInk,
        ) {
            Scaffold(
                modifier = Modifier.fillMaxSize().imePadding(),
                containerColor = CodexInk,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                topBar = {
                    ProjectPickerTopBar(
                        expanded = expanded,
                        browsing = browsing,
                        refreshEnabled = !browserLoading && browserPath.isNotBlank(),
                        onNavigate = {
                            if (!expanded && browsing) browsing = false else onDismiss()
                        },
                        onRefresh = {
                            if (browserPath.isNotBlank()) onBrowse(browserPath)
                        },
                    )
                },
            ) { padding ->
                when {
                    expanded -> Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(padding)
                            .navigationBarsPadding(),
                    ) {
                        ProjectsPane(
                            modifier = Modifier.weight(0.38f).fillMaxHeight(),
                            projects = projects,
                            query = query,
                            onQueryChange = { query = it },
                            currentProject = normalizedCurrent,
                            onSelect = onSelect,
                        )
                        Box(
                            Modifier
                                .width(1.dp)
                                .fillMaxHeight()
                                .background(CodexOutline.copy(alpha = 0.7f)),
                        )
                        ProjectBrowserPane(
                            modifier = Modifier.weight(0.62f).fillMaxHeight(),
                            browserPath = browserPath,
                            directories = browserDirectories,
                            loading = browserLoading,
                            browserError = browserError,
                            applyNavigationBarInset = false,
                            onBrowse = onBrowse,
                            onCreateFolder = onCreateFolder,
                            onSelect = onSelect,
                        )
                    }

                    browsing -> ProjectBrowserPane(
                        modifier = Modifier.fillMaxSize().padding(padding),
                        browserPath = browserPath,
                        directories = browserDirectories,
                        loading = browserLoading,
                        browserError = browserError,
                        applyNavigationBarInset = true,
                        onBrowse = onBrowse,
                        onCreateFolder = onCreateFolder,
                        onSelect = onSelect,
                    )

                    else -> ProjectsPane(
                        modifier = Modifier.fillMaxSize().padding(padding),
                        projects = projects,
                        query = query,
                        onQueryChange = { query = it },
                        currentProject = normalizedCurrent,
                        onSelect = onSelect,
                        onBrowse = ::openBrowser,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProjectPickerTopBar(
    expanded: Boolean,
    browsing: Boolean,
    refreshEnabled: Boolean,
    onNavigate: () -> Unit,
    onRefresh: () -> Unit,
) {
    val showBack = !expanded && browsing
    val title = if (!expanded && browsing) "Server folders" else "New project"
    val subtitle = when {
        !expanded && browsing -> "Browse folders on the Codex Web host"
        expanded -> "Choose a project or browse server folders"
        else -> "Choose a project for your new chat"
    }

    Column {
        TopAppBar(
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = PickerBarColor,
                titleContentColor = MaterialTheme.colorScheme.onSurface,
            ),
            navigationIcon = {
                IconButton(onClick = onNavigate) {
                    Icon(
                        if (showBack) Icons.AutoMirrored.Rounded.ArrowBack else Icons.Rounded.Close,
                        contentDescription = if (showBack) "Back to projects" else "Close project picker",
                    )
                }
            },
            title = {
                Column {
                    Text(
                        title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        subtitle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelMedium,
                        color = CodexMuted,
                    )
                }
            },
            actions = {
                if (expanded || browsing) {
                    IconButton(onClick = onRefresh, enabled = refreshEnabled) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh folders")
                    }
                }
            },
        )
        HorizontalDivider(color = CodexOutline.copy(alpha = 0.65f))
    }
}

@Composable
private fun ProjectsPane(
    modifier: Modifier,
    projects: List<ProjectGroup>,
    query: String,
    onQueryChange: (String) -> Unit,
    currentProject: String,
    onSelect: (String) -> Unit,
    onBrowse: (() -> Unit)? = null,
) {
    val filteredProjects = remember(projects, query) {
        val needle = query.trim().lowercase()
        if (needle.isBlank()) projects else projects.filter {
            "${it.displayName} ${it.workingDirectory}".lowercase().contains(needle)
        }
    }

    Column(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                trailingIcon = if (query.isNotBlank()) {
                    {
                        IconButton(onClick = { onQueryChange("") }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Clear search")
                        }
                    }
                } else {
                    null
                },
                placeholder = { Text("Search projects") },
                shape = RoundedCornerShape(16.dp),
                colors = pickerTextFieldColors(),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "RECENT PROJECTS",
                    style = MaterialTheme.typography.labelMedium,
                    color = CodexMuted,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    filteredProjects.size.toString(),
                    style = MaterialTheme.typography.labelMedium,
                    color = CodexMuted,
                )
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (filteredProjects.isEmpty()) {
                EmptyProjectsState(searching = query.isNotBlank())
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(filteredProjects, key = { it.workingDirectory }) { project ->
                        ProjectRow(
                            project = project,
                            selected = project.workingDirectory == currentProject,
                            onClick = { onSelect(project.workingDirectory) },
                        )
                    }
                }
            }
        }
        if (onBrowse != null) {
            Surface(color = PickerBarColor) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(16.dp),
                ) {
                    Button(
                        onClick = onBrowse,
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CodexLime,
                            contentColor = Color(0xFF12150F),
                        ),
                    ) {
                        Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Browse server folders")
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyProjectsState(searching: Boolean) {
    Box(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Surface(color = CodexSurfaceHigh, shape = RoundedCornerShape(20.dp)) {
                Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Rounded.FolderOpen,
                        contentDescription = null,
                        tint = CodexMuted,
                        modifier = Modifier.size(30.dp),
                    )
                }
            }
            Text(
                if (searching) "No matching projects" else "No recent projects",
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                if (searching) {
                    "Try a different project name or path."
                } else {
                    "Browse server folders to choose or create a workspace."
                },
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodyMedium,
                color = CodexMuted,
            )
        }
    }
}

@Composable
private fun ProjectRow(
    project: ProjectGroup,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        color = if (selected) CodexSurfaceHigh else CodexSurface,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(
            1.dp,
            if (selected) CodexLime.copy(alpha = 0.55f) else CodexOutline.copy(alpha = 0.7f),
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .background(
                        if (selected) CodexLime.copy(alpha = 0.18f) else CodexLimeSoft,
                        RoundedCornerShape(10.dp),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Rounded.Folder,
                    contentDescription = null,
                    tint = CodexLime,
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    project.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    project.workingDirectory.ifBlank { "No project folder" },
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace,
                    color = CodexMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                Icon(
                    if (selected) Icons.Rounded.Check else Icons.Rounded.ChevronRight,
                    contentDescription = if (selected) "Current project" else null,
                    tint = if (selected) CodexLime else CodexMuted,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    if (project.threads.size == 1) "1 chat" else "${project.threads.size} chats",
                    style = MaterialTheme.typography.labelMedium,
                    color = CodexMuted,
                )
            }
        }
    }
}

@Composable
private fun ProjectBrowserPane(
    modifier: Modifier,
    browserPath: String,
    directories: List<ServerDirectory>,
    loading: Boolean,
    browserError: String?,
    applyNavigationBarInset: Boolean,
    onBrowse: (String) -> Unit,
    onCreateFolder: suspend (String, Boolean) -> Result<Unit>,
    onSelect: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val newFolderFocus = remember { FocusRequester() }
    var pathInput by remember(browserPath) { mutableStateOf(browserPath) }
    var failedPath by remember { mutableStateOf<String?>(null) }
    var localError by remember { mutableStateOf<String?>(null) }
    var newFolderOpen by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }
    var newFolderError by remember { mutableStateOf<String?>(null) }
    var creatingFolder by remember { mutableStateOf(false) }
    var creatingFailedPath by remember { mutableStateOf(false) }

    LaunchedEffect(browserPath) {
        pathInput = browserPath
        newFolderOpen = false
        newFolderName = ""
        newFolderError = null
    }

    LaunchedEffect(loading, browserError, browserPath) {
        if (!loading) {
            if (browserError != null) {
                failedPath = browserPath.takeIf(::isAbsoluteServerPath)
            } else {
                failedPath = null
                localError = null
            }
        }
    }

    LaunchedEffect(newFolderOpen) {
        if (newFolderOpen) newFolderFocus.requestFocus()
    }

    val pathEdited = normalizeProjectPath(pathInput) != normalizeProjectPath(browserPath)
    val displayError = localError ?: browserError?.takeIf { !pathEdited }
    val parentPath = serverParentPath(browserPath)
    val canUseFolder = browserPath.isNotBlank() &&
        !loading &&
        browserError == null &&
        displayError == null &&
        !pathEdited &&
        !creatingFolder &&
        !creatingFailedPath

    fun browseTo(target: String) {
        if (target.isBlank()) return
        focusManager.clearFocus()
        pathInput = target
        failedPath = null
        localError = null
        newFolderOpen = false
        newFolderName = ""
        newFolderError = null
        onBrowse(target)
    }

    fun submitPath() {
        val target = resolveServerPathInput(pathInput, browserPath)
        if (target == null) {
            localError = "Enter a folder path"
            failedPath = null
        } else {
            browseTo(target)
        }
    }

    fun closeNewFolderForm() {
        newFolderOpen = false
        newFolderName = ""
        newFolderError = null
    }

    fun toggleNewFolder() {
        if (newFolderOpen) {
            focusManager.clearFocus()
            closeNewFolderForm()
        } else {
            newFolderError = null
            newFolderOpen = true
        }
    }

    fun createNewFolder() {
        if (creatingFolder || browserPath.isBlank()) return
        val validation = validateNewServerDirectoryName(newFolderName)
        if (validation != null) {
            newFolderError = folderNameErrorMessage(validation)
            return
        }
        val target = joinServerPath(browserPath, newFolderName.trim())
        focusManager.clearFocus()
        creatingFolder = true
        newFolderError = null
        scope.launch {
            val result = onCreateFolder(target, false)
            creatingFolder = false
            result.onSuccess { browseTo(target) }
                .onFailure { newFolderError = it.message ?: "Could not create folder" }
        }
    }

    fun createFailedFolderAndSelect() {
        val target = failedPath ?: return
        if (creatingFailedPath) return
        creatingFailedPath = true
        localError = null
        scope.launch {
            val result = onCreateFolder(target, true)
            creatingFailedPath = false
            result.onSuccess { onSelect(target) }
                .onFailure {
                    localError = "Could not create folder: ${it.message ?: "Unknown error"}"
                }
        }
    }

    Column(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                IconButton(
                    onClick = { parentPath?.let(::browseTo) },
                    enabled = parentPath != null && !loading,
                ) {
                    Icon(Icons.Rounded.ArrowUpward, contentDescription = "Parent folder")
                }
                OutlinedTextField(
                    value = pathInput,
                    onValueChange = {
                        pathInput = it
                        localError = null
                        failedPath = null
                    },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    label = { Text("Server path") },
                    trailingIcon = {
                        TextButton(
                            onClick = ::submitPath,
                            enabled = pathInput.isNotBlank() && !loading,
                        ) {
                            Text("Open")
                        }
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { submitPath() }),
                    shape = RoundedCornerShape(16.dp),
                    colors = pickerTextFieldColors(),
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "SERVER FOLDER",
                        style = MaterialTheme.typography.labelMedium,
                        color = CodexMuted,
                    )
                    Text(
                        browserPath.ifBlank { "No folder selected" },
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                TextButton(
                    onClick = ::toggleNewFolder,
                    enabled = browserPath.isNotBlank() &&
                        !loading &&
                        browserError == null &&
                        !pathEdited &&
                        !creatingFolder &&
                        !creatingFailedPath,
                ) {
                    Icon(Icons.Rounded.CreateNewFolder, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (newFolderOpen) "Cancel" else "New folder")
                }
            }
        }
        if (newFolderOpen) {
            NewFolderForm(
                name = newFolderName,
                onNameChange = {
                    newFolderName = it
                    newFolderError = null
                },
                creating = creatingFolder,
                error = newFolderError,
                focusRequester = newFolderFocus,
                onCreate = ::createNewFolder,
                onCancel = {
                    focusManager.clearFocus()
                    closeNewFolderForm()
                },
            )
        }
        if (displayError != null) {
            BrowserErrorCard(
                error = displayError,
                failedPath = failedPath,
                creating = creatingFailedPath,
                onCreateAndSelect = ::createFailedFolderAndSelect,
            )
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                loading -> LoadingState("Loading server folders…")
                browserError != null -> BrowserMessageState(
                    icon = Icons.Rounded.FolderOpen,
                    title = "Folder unavailable",
                    detail = "Choose another path or create this folder on the server.",
                )
                directories.isEmpty() -> BrowserMessageState(
                    icon = Icons.Rounded.Folder,
                    title = "No subfolders",
                    detail = "You can select this folder or create a new one inside it.",
                )
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(directories, key = { it.path }) { directory ->
                        FolderRow(
                            name = directory.name,
                            onClick = { browseTo(directory.path) },
                        )
                    }
                }
            }
        }
        Surface(color = PickerBarColor) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (applyNavigationBarInset) Modifier.navigationBarsPadding() else Modifier)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Button(
                    onClick = { onSelect(browserPath) },
                    enabled = canUseFolder,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CodexLime,
                        contentColor = Color(0xFF12150F),
                    ),
                ) {
                    Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Use this folder")
                }
            }
        }
    }
}

@Composable
private fun NewFolderForm(
    name: String,
    onNameChange: (String) -> Unit,
    creating: Boolean,
    error: String?,
    focusRequester: FocusRequester,
    onCreate: () -> Unit,
    onCancel: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        color = CodexSurface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, CodexOutline),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = onNameChange,
                    modifier = Modifier.weight(1f).focusRequester(focusRequester),
                    singleLine = true,
                    enabled = !creating,
                    label = { Text("Folder name") },
                    placeholder = { Text("my-project") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { onCreate() }),
                    shape = RoundedCornerShape(12.dp),
                    colors = pickerTextFieldColors(),
                )
                Button(
                    onClick = onCreate,
                    enabled = !creating && name.isNotBlank(),
                    modifier = Modifier.height(52.dp),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp),
                ) {
                    if (creating) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = Color(0xFF12150F),
                        )
                    } else {
                        Text("Create")
                    }
                }
                IconButton(onClick = onCancel, enabled = !creating) {
                    Icon(Icons.Rounded.Close, contentDescription = "Cancel new folder")
                }
            }
            if (error != null) {
                Text(
                    error,
                    style = MaterialTheme.typography.bodyMedium,
                    color = CodexDanger,
                )
            }
        }
    }
}

@Composable
private fun BrowserErrorCard(
    error: String,
    failedPath: String?,
    creating: Boolean,
    onCreateAndSelect: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        color = CodexDanger.copy(alpha = 0.1f),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, CodexDanger.copy(alpha = 0.4f)),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    Icons.Rounded.Warning,
                    contentDescription = null,
                    tint = CodexDanger,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    error,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    color = CodexDanger,
                )
            }
            if (failedPath != null) {
                Button(
                    onClick = onCreateAndSelect,
                    enabled = !creating,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    if (creating) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = Color(0xFF12150F),
                        )
                    } else {
                        Icon(Icons.Rounded.CreateNewFolder, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(if (creating) "Creating…" else "Create folder & select")
                }
            }
        }
    }
}

@Composable
private fun LoadingState(message: String) {
    Box(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            Text(message, style = MaterialTheme.typography.bodyMedium, color = CodexMuted)
        }
    }
}

@Composable
private fun BrowserMessageState(
    icon: ImageVector,
    title: String,
    detail: String,
) {
    Box(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Surface(color = CodexSurfaceHigh, shape = RoundedCornerShape(20.dp)) {
                Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) {
                    Icon(icon, contentDescription = null, tint = CodexMuted, modifier = Modifier.size(30.dp))
                }
            }
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(
                detail,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodyMedium,
                color = CodexMuted,
            )
        }
    }
}

@Composable
private fun FolderRow(
    name: String,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        color = CodexSurface,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, CodexOutline.copy(alpha = 0.75f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .background(CodexLimeSoft, RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Rounded.Folder,
                    contentDescription = null,
                    tint = CodexLime,
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(Modifier.width(10.dp))
            Text(
                name,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = CodexMuted)
        }
    }
}

@Composable
private fun pickerTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = CodexLime,
    unfocusedBorderColor = CodexOutline,
    focusedContainerColor = CodexSurface.copy(alpha = 0.72f),
    unfocusedContainerColor = CodexSurface.copy(alpha = 0.72f),
    cursorColor = CodexLime,
)

private fun folderNameErrorMessage(error: ServerDirectoryNameError): String = when (error) {
    ServerDirectoryNameError.EMPTY -> "Enter a folder name"
    ServerDirectoryNameError.RESERVED -> "Folder name cannot be . or .."
    ServerDirectoryNameError.SEPARATOR -> "Folder name cannot contain / or \\"
}
