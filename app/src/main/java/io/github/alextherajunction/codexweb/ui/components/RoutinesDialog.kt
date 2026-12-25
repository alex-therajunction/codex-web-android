package io.github.alextherajunction.codexweb.ui.components

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.alextherajunction.codexweb.RoutinesUiState
import io.github.alextherajunction.codexweb.protocol.ModelOption
import io.github.alextherajunction.codexweb.protocol.RoutineDefinition
import io.github.alextherajunction.codexweb.protocol.RoutineDraft
import io.github.alextherajunction.codexweb.protocol.RoutineRun
import io.github.alextherajunction.codexweb.protocol.RoutineSchedule
import io.github.alextherajunction.codexweb.ui.theme.CodexAmber
import io.github.alextherajunction.codexweb.ui.theme.CodexDanger
import io.github.alextherajunction.codexweb.ui.theme.CodexLime
import io.github.alextherajunction.codexweb.ui.theme.CodexMuted
import io.github.alextherajunction.codexweb.ui.theme.CodexOutline
import io.github.alextherajunction.codexweb.ui.theme.CodexSurface
import io.github.alextherajunction.codexweb.ui.theme.CodexSurfaceHigh
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.launch

private enum class RoutineScheduleKind {
    ONCE,
    INTERVAL,
    WEEKLY,
}

@Composable
fun RoutinesDialog(
    state: RoutinesUiState,
    models: List<ModelOption>,
    initialProjectPath: String,
    onRefresh: () -> Unit,
    onClose: () -> Unit,
    onSave: suspend (RoutineDefinition?, RoutineDraft) -> Result<Unit>,
    onToggle: suspend (RoutineDefinition) -> Result<Unit>,
    onRunNow: suspend (RoutineDefinition) -> Result<Unit>,
    onDelete: suspend (RoutineDefinition) -> Result<Unit>,
    onOpenThread: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val deviceZone = remember { ZoneId.systemDefault() }
    val initialRun = remember { ZonedDateTime.now(deviceZone).plusHours(1) }
    val initialProject = initialProjectPath.trim().ifBlank { "/" }

    var editing by remember { mutableStateOf<RoutineDefinition?>(null) }
    var pendingDelete by remember { mutableStateOf<RoutineDefinition?>(null) }
    var name by remember { mutableStateOf("") }
    var prompt by remember { mutableStateOf("") }
    var cwd by remember { mutableStateOf(initialProject) }
    var model by remember { mutableStateOf("") }
    var scheduleKind by remember { mutableStateOf(RoutineScheduleKind.INTERVAL) }
    var onceDate by remember { mutableStateOf(initialRun.toLocalDate()) }
    var onceTime by remember {
        mutableStateOf(initialRun.toLocalTime().withSecond(0).withNano(0))
    }
    var intervalMinutes by remember { mutableStateOf("60") }
    var intervalAnchor by remember { mutableStateOf(Instant.now().toString()) }
    var weeklyTime by remember { mutableStateOf(LocalTime.of(9, 0)) }
    var weeklyDays by remember { mutableStateOf(emptySet<Int>()) }
    var weeklyTimezone by remember { mutableStateOf(deviceZone.id) }
    var formError by remember { mutableStateOf<String?>(null) }

    fun resetForm() {
        editing = null
        name = ""
        prompt = ""
        cwd = initialProject
        model = ""
        scheduleKind = RoutineScheduleKind.INTERVAL
        onceDate = initialRun.toLocalDate()
        onceTime = initialRun.toLocalTime().withSecond(0).withNano(0)
        intervalMinutes = "60"
        intervalAnchor = Instant.now().toString()
        weeklyTime = LocalTime.of(9, 0)
        weeklyDays = emptySet()
        weeklyTimezone = deviceZone.id
        formError = null
    }

    fun editRoutine(routine: RoutineDefinition) {
        editing = routine
        name = routine.name
        prompt = routine.prompt
        cwd = routine.cwd
        model = routine.model.orEmpty()
        when (val schedule = routine.schedule) {
            is RoutineSchedule.Once -> {
                scheduleKind = RoutineScheduleKind.ONCE
                runCatching {
                    Instant.parse(schedule.runAt).atZone(deviceZone)
                }.getOrNull()?.let { local ->
                    onceDate = local.toLocalDate()
                    onceTime = local.toLocalTime().withSecond(0).withNano(0)
                }
            }
            is RoutineSchedule.Interval -> {
                scheduleKind = RoutineScheduleKind.INTERVAL
                intervalMinutes = schedule.everyMinutes.toString()
                intervalAnchor = schedule.anchorAt
            }
            is RoutineSchedule.Weekly -> {
                scheduleKind = RoutineScheduleKind.WEEKLY
                weeklyDays = schedule.days.toSet()
                weeklyTime = runCatching { LocalTime.parse(schedule.time) }.getOrDefault(LocalTime.of(9, 0))
                weeklyTimezone = schedule.timezone
            }
        }
        formError = null
        scope.launch { listState.animateScrollToItem(0) }
    }

    fun selectedModelLabel(): String {
        if (model.isBlank()) return "Use the app-server default"
        return models.firstOrNull { it.id == model }?.displayName ?: "$model (unavailable)"
    }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(10.dp),
            color = CodexSurface,
            shape = RoundedCornerShape(20.dp),
            border = BorderStroke(1.dp, CodexOutline),
        ) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier.padding(start = 18.dp, end = 6.dp, top = 8.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Rounded.Schedule,
                        contentDescription = null,
                        tint = CodexLime,
                        modifier = Modifier.size(24.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Routines", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "Scheduled Codex tasks run on the Web bridge",
                            style = MaterialTheme.typography.labelMedium,
                            color = CodexMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(
                        onClick = onRefresh,
                        enabled = !state.loading && !state.busy,
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh routines")
                    }
                    IconButton(onClick = onClose) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close routines")
                    }
                }
                HorizontalDivider(color = CodexOutline)
                if (state.busy) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = CodexLime,
                        trackColor = CodexSurfaceHigh,
                    )
                }

                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            color = CodexSurfaceHigh,
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.dp, CodexOutline),
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        if (editing == null) "New routine" else "Edit routine",
                                        modifier = Modifier.weight(1f),
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                    if (editing != null) {
                                        TextButton(
                                            onClick = ::resetForm,
                                            enabled = !state.busy,
                                        ) {
                                            Text("Cancel edit")
                                        }
                                    }
                                }
                                OutlinedTextField(
                                    value = name,
                                    onValueChange = { name = it },
                                    modifier = Modifier.fillMaxWidth(),
                                    label = { Text("Name") },
                                    singleLine = true,
                                    enabled = !state.busy,
                                )
                                OutlinedTextField(
                                    value = cwd,
                                    onValueChange = { cwd = it },
                                    modifier = Modifier.fillMaxWidth(),
                                    label = { Text("Project directory") },
                                    singleLine = true,
                                    enabled = !state.busy,
                                )
                                OutlinedTextField(
                                    value = prompt,
                                    onValueChange = { prompt = it },
                                    modifier = Modifier.fillMaxWidth(),
                                    label = { Text("Task") },
                                    minLines = 4,
                                    maxLines = 8,
                                    enabled = !state.busy,
                                )

                                Text("Model", style = MaterialTheme.typography.labelLarge)
                                Box {
                                    var modelMenuOpen by remember { mutableStateOf(false) }
                                    OutlinedButton(
                                        onClick = { modelMenuOpen = true },
                                        enabled = !state.busy,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text(
                                            selectedModelLabel(),
                                            modifier = Modifier.weight(1f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    DropdownMenu(
                                        expanded = modelMenuOpen,
                                        onDismissRequest = { modelMenuOpen = false },
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text("Use the app-server default") },
                                            onClick = {
                                                model = ""
                                                modelMenuOpen = false
                                            },
                                        )
                                        models.forEach { option ->
                                            DropdownMenuItem(
                                                text = { Text(option.displayName) },
                                                onClick = {
                                                    model = option.id
                                                    modelMenuOpen = false
                                                },
                                            )
                                        }
                                        if (model.isNotBlank() && models.none { it.id == model }) {
                                            DropdownMenuItem(
                                                text = { Text("$model (unavailable)") },
                                                onClick = { modelMenuOpen = false },
                                            )
                                        }
                                    }
                                }

                                Text("Schedule", style = MaterialTheme.typography.labelLarge)
                                Row(
                                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    FilterChip(
                                        selected = scheduleKind == RoutineScheduleKind.INTERVAL,
                                        onClick = {
                                            scheduleKind = RoutineScheduleKind.INTERVAL
                                            formError = null
                                        },
                                        label = { Text("Repeat") },
                                        enabled = !state.busy,
                                    )
                                    FilterChip(
                                        selected = scheduleKind == RoutineScheduleKind.WEEKLY,
                                        onClick = {
                                            scheduleKind = RoutineScheduleKind.WEEKLY
                                            formError = null
                                        },
                                        label = { Text("Weekly") },
                                        enabled = !state.busy,
                                    )
                                    FilterChip(
                                        selected = scheduleKind == RoutineScheduleKind.ONCE,
                                        onClick = {
                                            scheduleKind = RoutineScheduleKind.ONCE
                                            formError = null
                                        },
                                        label = { Text("Once") },
                                        enabled = !state.busy,
                                    )
                                }

                                when (scheduleKind) {
                                    RoutineScheduleKind.INTERVAL -> {
                                        OutlinedTextField(
                                            value = intervalMinutes,
                                            onValueChange = {
                                                intervalMinutes = it.filter(Char::isDigit).take(6)
                                                formError = null
                                            },
                                            modifier = Modifier.fillMaxWidth(),
                                            label = { Text("Minutes between runs") },
                                            supportingText = {
                                                Text("Minimum 5 minutes. The interval stays anchored to its original start.")
                                            },
                                            singleLine = true,
                                            enabled = !state.busy,
                                        )
                                    }
                                    RoutineScheduleKind.ONCE -> {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            OutlinedButton(
                                                onClick = {
                                                    DatePickerDialog(
                                                        context,
                                                        { _, year, month, day ->
                                                            onceDate = LocalDate.of(year, month + 1, day)
                                                            formError = null
                                                        },
                                                        onceDate.year,
                                                        onceDate.monthValue - 1,
                                                        onceDate.dayOfMonth,
                                                    ).show()
                                                },
                                                enabled = !state.busy,
                                                modifier = Modifier.weight(1f),
                                            ) {
                                                Text(
                                                    onceDate.format(
                                                        DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.getDefault()),
                                                    ),
                                                )
                                            }
                                            OutlinedButton(
                                                onClick = {
                                                    TimePickerDialog(
                                                        context,
                                                        { _, hour, minute ->
                                                            onceTime = LocalTime.of(hour, minute)
                                                            formError = null
                                                        },
                                                        onceTime.hour,
                                                        onceTime.minute,
                                                        false,
                                                    ).show()
                                                },
                                                enabled = !state.busy,
                                                modifier = Modifier.weight(1f),
                                            ) {
                                                Text(displayTime(onceTime))
                                            }
                                        }
                                        Text(
                                            "One-time runs use this device's current time zone (${deviceZone.id}).",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = CodexMuted,
                                        )
                                    }
                                    RoutineScheduleKind.WEEKLY -> {
                                        Row(
                                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            weekdayLabels.forEachIndexed { day, label ->
                                                FilterChip(
                                                    selected = day in weeklyDays,
                                                    onClick = {
                                                        weeklyDays = if (day in weeklyDays) {
                                                            weeklyDays - day
                                                        } else {
                                                            weeklyDays + day
                                                        }
                                                        formError = null
                                                    },
                                                    label = { Text(label) },
                                                    enabled = !state.busy,
                                                )
                                            }
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            OutlinedButton(
                                                onClick = {
                                                    TimePickerDialog(
                                                        context,
                                                        { _, hour, minute ->
                                                            weeklyTime = LocalTime.of(hour, minute)
                                                            formError = null
                                                        },
                                                        weeklyTime.hour,
                                                        weeklyTime.minute,
                                                        false,
                                                    ).show()
                                                },
                                                enabled = !state.busy,
                                            ) {
                                                Text(displayTime(weeklyTime))
                                            }
                                            Spacer(Modifier.width(12.dp))
                                            Text(
                                                "Every selected day at ${weeklyTime.format(hourMinuteFormatter)} · $weeklyTimezone",
                                                modifier = Modifier.weight(1f),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = CodexMuted,
                                            )
                                        }
                                    }
                                }

                                val visibleError = formError ?: state.error
                                if (visibleError != null) {
                                    Text(
                                        visibleError,
                                        color = CodexDanger,
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                }

                                Button(
                                    onClick = {
                                        formError = null
                                        val draftResult = runCatching {
                                            val schedule = when (scheduleKind) {
                                                RoutineScheduleKind.ONCE -> RoutineSchedule.Once(
                                                    ZonedDateTime.of(onceDate, onceTime, deviceZone)
                                                        .toInstant()
                                                        .toString(),
                                                )
                                                RoutineScheduleKind.INTERVAL -> RoutineSchedule.Interval(
                                                    intervalMinutes.toIntOrNull()
                                                        ?: throw IllegalArgumentException("Enter the interval in minutes"),
                                                    intervalAnchor,
                                                )
                                                RoutineScheduleKind.WEEKLY -> RoutineSchedule.Weekly(
                                                    days = weeklyDays.toList(),
                                                    time = weeklyTime.format(hourMinuteFormatter),
                                                    timezone = weeklyTimezone,
                                                )
                                            }
                                            RoutineDraft(
                                                name = name,
                                                prompt = prompt,
                                                cwd = cwd,
                                                model = model,
                                                schedule = schedule,
                                            )
                                        }
                                        draftResult.onFailure { error ->
                                            formError = error.message ?: "Routine form is invalid"
                                        }.onSuccess { draft ->
                                            scope.launch {
                                                val saved = onSave(editing, draft)
                                                if (saved.isSuccess) resetForm()
                                            }
                                        }
                                    },
                                    enabled = !state.busy,
                                ) {
                                    Icon(
                                        if (editing == null) Icons.Rounded.Add else Icons.Rounded.Edit,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(if (editing == null) "Create routine" else "Save changes")
                                }
                            }
                        }
                    }

                    item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "Saved routines",
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            if (state.routines.isNotEmpty()) {
                                Text(
                                    state.routines.size.toString(),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = CodexMuted,
                                )
                            }
                        }
                    }

                    when {
                        state.loading && state.routines.isEmpty() -> item {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(32.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator(color = CodexLime)
                            }
                        }
                        state.routines.isEmpty() -> item {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                color = CodexSurfaceHigh,
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.dp, CodexOutline),
                            ) {
                                Text(
                                    if (state.error == null) {
                                        "No routines yet. Create one above to schedule a Codex task."
                                    } else {
                                        "Routines could not be loaded from this Web bridge."
                                    },
                                    modifier = Modifier.padding(24.dp),
                                    color = if (state.error == null) CodexMuted else CodexDanger,
                                )
                            }
                        }
                        else -> {
                            state.routines.forEach { routine ->
                                item(key = routine.id) {
                                    RoutineCard(
                                        routine = routine,
                                        latestRun = state.runs.firstOrNull { it.routineId == routine.id },
                                        busy = state.busy,
                                        deviceZone = deviceZone,
                                        onEdit = { editRoutine(routine) },
                                        onRunNow = { scope.launch { onRunNow(routine) } },
                                        onToggle = { scope.launch { onToggle(routine) } },
                                        onDelete = { pendingDelete = routine },
                                        onOpenThread = { routine.threadId?.let(onOpenThread) },
                                    )
                                }
                            }
                        }
                    }

                    item { Spacer(Modifier.height(8.dp)) }
                }
            }
        }
    }

    pendingDelete?.let { routine ->
        AlertDialog(
            onDismissRequest = { if (!state.busy) pendingDelete = null },
            title = { Text("Delete ${routine.name}?") },
            text = { Text("The Codex thread and its files will remain.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        scope.launch {
                            if (onDelete(routine).isSuccess) pendingDelete = null
                        }
                    },
                    enabled = !state.busy,
                ) {
                    Text("Delete", color = CodexDanger)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { pendingDelete = null },
                    enabled = !state.busy,
                ) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun RoutineCard(
    routine: RoutineDefinition,
    latestRun: RoutineRun?,
    busy: Boolean,
    deviceZone: ZoneId,
    onEdit: () -> Unit,
    onRunNow: () -> Unit,
    onToggle: () -> Unit,
    onDelete: () -> Unit,
    onOpenThread: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = CodexSurfaceHigh,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, CodexOutline),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(routine.name, style = MaterialTheme.typography.titleMedium)
                    Text(
                        routine.prompt,
                        style = MaterialTheme.typography.bodyMedium,
                        color = CodexMuted,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(10.dp))
                Surface(
                    color = if (routine.enabled) CodexLime.copy(alpha = 0.12f) else CodexSurface,
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.dp, if (routine.enabled) CodexLime else CodexOutline),
                ) {
                    Text(
                        if (routine.enabled) "Active" else "Paused",
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (routine.enabled) CodexLime else CodexMuted,
                    )
                }
            }

            Text(
                scheduleLabel(routine.schedule, deviceZone),
                style = MaterialTheme.typography.bodySmall,
                color = CodexAmber,
            )
            Text(
                routine.cwd,
                style = MaterialTheme.typography.labelMedium,
                fontFamily = FontFamily.Monospace,
                color = CodexMuted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    "Next run: ${formatRoutineTimestamp(routine.nextRunAt, deviceZone)}",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "Last run: ${latestRun?.status?.let(::humanizeStatus) ?: "—"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (latestRun?.status == "failed") CodexDanger else CodexMuted,
                )
                latestRun?.error?.takeIf { it.isNotBlank() }?.let { error ->
                    Text(
                        error,
                        style = MaterialTheme.typography.bodySmall,
                        color = CodexDanger,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = onRunNow,
                    enabled = !busy,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Icon(Icons.Rounded.PlayArrow, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Run now")
                }
                OutlinedButton(
                    onClick = onToggle,
                    enabled = !busy,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Icon(
                        if (routine.enabled) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(if (routine.enabled) "Pause" else "Resume")
                }
                TextButton(onClick = onEdit, enabled = !busy) {
                    Icon(Icons.Rounded.Edit, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Edit")
                }
                if (routine.threadId != null) {
                    TextButton(onClick = onOpenThread) {
                        Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Open thread")
                    }
                }
                TextButton(onClick = onDelete, enabled = !busy) {
                    Icon(Icons.Rounded.Delete, null, modifier = Modifier.size(18.dp), tint = CodexDanger)
                    Spacer(Modifier.width(4.dp))
                    Text("Delete", color = CodexDanger)
                }
            }
        }
    }
}

private const val HOUR_MINUTE_PATTERN = "HH:mm"
private val hourMinuteFormatter = DateTimeFormatter.ofPattern(HOUR_MINUTE_PATTERN, Locale.US)
private val weekdayLabels = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")

private fun displayTime(time: LocalTime): String =
    time.format(DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault()))

private fun scheduleLabel(schedule: RoutineSchedule, zone: ZoneId): String = when (schedule) {
    is RoutineSchedule.Once -> "Once · ${formatRoutineTimestamp(schedule.runAt, zone)}"
    is RoutineSchedule.Interval -> "Every ${schedule.everyMinutes} minutes · anchored ${formatRoutineTimestamp(schedule.anchorAt, zone)}"
    is RoutineSchedule.Weekly -> {
        val days = schedule.days.sorted().joinToString(", ") { day -> weekdayLabels.getOrElse(day) { "?" } }
        "Weekly · $days · ${schedule.time} · ${schedule.timezone}"
    }
}

private fun formatRoutineTimestamp(value: String?, zone: ZoneId): String {
    if (value.isNullOrBlank()) return "—"
    return runCatching {
        Instant.parse(value)
            .atZone(zone)
            .format(DateTimeFormatter.ofPattern("MMM d, h:mm a", Locale.getDefault()))
    }.getOrDefault(value)
}

private fun humanizeStatus(value: String): String =
    value.replaceFirstChar { character -> character.titlecase(Locale.getDefault()) }
