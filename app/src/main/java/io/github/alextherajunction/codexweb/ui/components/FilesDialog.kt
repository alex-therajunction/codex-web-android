package io.github.alextherajunction.codexweb.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.alextherajunction.codexweb.FileBrowserUiState
import io.github.alextherajunction.codexweb.protocol.FileDownloadTarget
import io.github.alextherajunction.codexweb.protocol.ServerFileEntry
import io.github.alextherajunction.codexweb.protocol.mimeTypeForFileName
import io.github.alextherajunction.codexweb.protocol.serverParentPath
import io.github.alextherajunction.codexweb.ui.theme.CodexAmber
import io.github.alextherajunction.codexweb.ui.theme.CodexDanger
import io.github.alextherajunction.codexweb.ui.theme.CodexLime
import io.github.alextherajunction.codexweb.ui.theme.CodexMuted
import io.github.alextherajunction.codexweb.ui.theme.CodexOutline
import io.github.alextherajunction.codexweb.ui.theme.CodexSurface
import io.github.alextherajunction.codexweb.ui.theme.CodexSurfaceHigh

@Composable
fun FilesDialog(
    browser: FileBrowserUiState,
    downloading: Boolean,
    onBrowse: (String) -> Unit,
    onRefresh: () -> Unit,
    onDownload: (FileDownloadTarget) -> Unit,
    onDismiss: () -> Unit,
) {
    val parent = serverParentPath(browser.path)
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp),
            color = CodexSurface,
            shape = RoundedCornerShape(20.dp),
            border = BorderStroke(1.dp, CodexOutline),
        ) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier.padding(start = 18.dp, end = 6.dp, top = 8.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Server files", style = MaterialTheme.typography.titleLarge)
                        Text(
                            browser.path,
                            style = MaterialTheme.typography.labelMedium,
                            fontFamily = FontFamily.Monospace,
                            color = CodexMuted,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(onClick = onRefresh, enabled = !browser.loading) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh files")
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close files")
                    }
                }
                HorizontalDivider(color = CodexOutline)
                if (parent != null) {
                    TextButton(
                        onClick = { onBrowse(parent) },
                        modifier = Modifier.padding(horizontal = 10.dp),
                    ) {
                        Icon(Icons.Rounded.ArrowUpward, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Parent folder")
                    }
                }
                when {
                    browser.loading && browser.entries.isEmpty() -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = CodexLime)
                        }
                    }
                    browser.error != null && browser.entries.isEmpty() -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(browser.error, color = CodexDanger)
                        }
                    }
                    browser.entries.isEmpty() -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("This folder is empty.", color = CodexMuted)
                        }
                    }
                    else -> {
                        if (browser.loading) {
                            Text(
                                "Refreshing…",
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                                style = MaterialTheme.typography.labelMedium,
                                color = CodexAmber,
                            )
                        }
                        if (browser.error != null) {
                            Text(
                                browser.error,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                                style = MaterialTheme.typography.labelMedium,
                                color = CodexDanger,
                            )
                        }
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            items(browser.entries, key = { it.path }) { entry ->
                                FileEntryRow(
                                    entry = entry,
                                    downloading = downloading,
                                    onBrowse = onBrowse,
                                    onDownload = onDownload,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FileEntryRow(
    entry: ServerFileEntry,
    downloading: Boolean,
    onBrowse: (String) -> Unit,
    onDownload: (FileDownloadTarget) -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = entry.isDirectory || !downloading) {
                if (entry.isDirectory) {
                    onBrowse(entry.path)
                } else {
                    onDownload(
                        FileDownloadTarget(
                            name = entry.name,
                            mimeType = mimeTypeForFileName(entry.name),
                            filePath = entry.path,
                        ),
                    )
                }
            },
        color = CodexSurfaceHigh,
        shape = RoundedCornerShape(10.dp),
    ) {
        Row(
            modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = if (entry.isDirectory) {
                    Icons.Rounded.Folder
                } else {
                    Icons.AutoMirrored.Rounded.InsertDriveFile
                },
                contentDescription = null,
                tint = if (entry.isDirectory) CodexAmber else CodexLime,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(10.dp))
            Text(
                entry.name,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (entry.isFile) {
                IconButton(
                    onClick = {
                        onDownload(
                            FileDownloadTarget(
                                name = entry.name,
                                mimeType = mimeTypeForFileName(entry.name),
                                filePath = entry.path,
                            ),
                        )
                    },
                    enabled = !downloading,
                    modifier = Modifier.size(36.dp),
                ) {
                    if (downloading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = CodexMuted,
                        )
                    } else {
                        Icon(
                            Icons.Rounded.Download,
                            contentDescription = "Download ${entry.name}",
                            tint = CodexLime,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }
}
