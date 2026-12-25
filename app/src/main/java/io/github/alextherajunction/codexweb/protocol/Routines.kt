package io.github.alextherajunction.codexweb.protocol

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeParseException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal const val ROUTINE_LIST_METHOD = "bridge/routine/list"
internal const val ROUTINE_CREATE_METHOD = "bridge/routine/create"
internal const val ROUTINE_UPDATE_METHOD = "bridge/routine/update"
internal const val ROUTINE_DELETE_METHOD = "bridge/routine/delete"
internal const val ROUTINE_RUN_NOW_METHOD = "bridge/routine/runNow"

sealed interface RoutineSchedule {
    data class Once(val runAt: String) : RoutineSchedule

    data class Interval(
        val everyMinutes: Int,
        val anchorAt: String,
    ) : RoutineSchedule

    data class Weekly(
        val days: List<Int>,
        val time: String,
        val timezone: String,
    ) : RoutineSchedule
}

data class RoutineDefinition(
    val id: String,
    val name: String,
    val prompt: String,
    val cwd: String,
    val model: String?,
    val effort: String?,
    val schedule: RoutineSchedule,
    val enabled: Boolean,
    val threadId: String?,
    val nextRunAt: String?,
    val revision: Int,
    val createdAt: String,
    val updatedAt: String,
)

data class RoutineRun(
    val id: String,
    val routineId: String,
    val trigger: String,
    val scheduledFor: String,
    val startedAt: String?,
    val finishedAt: String?,
    val status: String,
    val threadId: String?,
    val turnId: String?,
    val error: String?,
)

data class RoutineList(
    val routines: List<RoutineDefinition> = emptyList(),
    val runs: List<RoutineRun> = emptyList(),
) {
    fun latestRunFor(routineId: String): RoutineRun? =
        runs.firstOrNull { it.routineId == routineId }
}

data class RoutineDraft(
    val name: String,
    val prompt: String,
    val cwd: String,
    val model: String?,
    val schedule: RoutineSchedule,
)

internal fun parseRoutineList(response: JsonElement): RoutineList {
    val obj = response.asObjectOrNull()
        ?: throw RpcException("Routine list response was not an object")
    val routines = obj.array("routines")
        ?: throw RpcException("Routine list response is missing routines")
    val runs = obj.array("runs")
        ?: throw RpcException("Routine list response is missing runs")
    return RoutineList(
        routines = routines.mapNotNull { (it as? JsonObject)?.let(::parseRoutineDefinition) }
            .filter { it.id.isNotBlank() },
        runs = runs.mapNotNull { (it as? JsonObject)?.let(::parseRoutineRun) }
            .filter { it.id.isNotBlank() && it.routineId.isNotBlank() },
    )
}

internal fun parseRoutineDefinition(json: JsonObject): RoutineDefinition? {
    val schedule = json.obj("schedule")?.let(::parseRoutineSchedule) ?: return null
    return RoutineDefinition(
        id = json.string("id").orEmpty(),
        name = json.string("name").orEmpty(),
        prompt = json.string("prompt").orEmpty(),
        cwd = json.string("cwd").orEmpty(),
        model = json.string("model")?.takeIf { it.isNotBlank() },
        effort = json.string("effort")?.takeIf { it.isNotBlank() },
        schedule = schedule,
        enabled = json.boolean("enabled") ?: true,
        threadId = json.string("threadId")?.takeIf { it.isNotBlank() },
        nextRunAt = json.string("nextRunAt")?.takeIf { it.isNotBlank() },
        revision = json.int("revision") ?: 0,
        createdAt = json.string("createdAt").orEmpty(),
        updatedAt = json.string("updatedAt").orEmpty(),
    )
}

internal fun parseRoutineRun(json: JsonObject): RoutineRun = RoutineRun(
    id = json.string("id").orEmpty(),
    routineId = json.string("routineId").orEmpty(),
    trigger = json.string("trigger").orEmpty(),
    scheduledFor = json.string("scheduledFor").orEmpty(),
    startedAt = json.string("startedAt")?.takeIf { it.isNotBlank() },
    finishedAt = json.string("finishedAt")?.takeIf { it.isNotBlank() },
    status = json.string("status").orEmpty(),
    threadId = json.string("threadId")?.takeIf { it.isNotBlank() },
    turnId = json.string("turnId")?.takeIf { it.isNotBlank() },
    error = json.string("error")?.takeIf { it.isNotBlank() },
)

private fun parseRoutineSchedule(json: JsonObject): RoutineSchedule? = when (json.string("type")) {
    "once" -> json.string("runAt")?.takeIf(::isTimestamp)
        ?.let(RoutineSchedule::Once)
    "interval" -> {
        val everyMinutes = json.int("everyMinutes")
        val anchorAt = json.string("anchorAt")
        if (everyMinutes != null && everyMinutes in 5..525_600 &&
            anchorAt != null && isTimestamp(anchorAt)
        ) {
            RoutineSchedule.Interval(everyMinutes, anchorAt)
        } else {
            null
        }
    }
    "weekly" -> {
        val days = (json["days"] as? JsonArray)
            ?.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.let { day ->
                runCatching { day.content.toInt() }.getOrNull()
            } }
            .orEmpty()
            .filter { it in 0..6 }
            .distinct()
            .sorted()
        val time = json.string("time")
        val timezone = json.string("timezone")
        if (days.isNotEmpty() && time != null && WEEKLY_TIME_PATTERN.matches(time) &&
            timezone != null && isValidTimezone(timezone)
        ) {
            RoutineSchedule.Weekly(days, time, timezone)
        } else {
            null
        }
    }
    else -> null
}

internal fun buildCreateRoutineParams(draft: RoutineDraft): JsonObject {
    validateRoutineDraft(draft)
    return buildJsonObject {
        putTextFields(draft)
        put("schedule", draft.schedule.toJson())
        put("effort", JsonNull)
    }
}

internal fun buildUpdateRoutineParams(
    routine: RoutineDefinition,
    draft: RoutineDraft,
): JsonObject {
    validateRoutineDraft(draft)
    return buildJsonObject {
        put("id", routine.id)
        put("revision", routine.revision)
        putTextFields(draft)
        put("schedule", draft.schedule.toJson())
    }
}

internal fun buildSetRoutineEnabledParams(
    routine: RoutineDefinition,
    enabled: Boolean,
): JsonObject = buildJsonObject {
    put("id", routine.id)
    put("revision", routine.revision)
    put("enabled", enabled)
}

internal fun buildDeleteRoutineParams(routine: RoutineDefinition): JsonObject = buildJsonObject {
    put("id", routine.id)
    put("revision", routine.revision)
}

internal fun buildRunRoutineNowParams(routine: RoutineDefinition): JsonObject = buildJsonObject {
    put("id", routine.id)
}

internal fun validateRoutineDraft(draft: RoutineDraft) {
    require(draft.name.trim().isNotEmpty()) { "Enter a routine name" }
    require(draft.name.trim().length <= 200) { "Routine name is too long" }
    require(draft.prompt.trim().isNotEmpty()) { "Enter a task for the routine" }
    require(draft.prompt.trim().length <= 50_000) { "Routine task is too long" }
    require(draft.cwd.trim().isNotEmpty()) { "Enter a project directory" }
    require(draft.cwd.trim().length <= 4_096) { "Project directory is too long" }
    require(draft.model.isNullOrBlank() || draft.model.trim().length <= 200) {
        "Model name is too long"
    }
    when (val schedule = draft.schedule) {
        is RoutineSchedule.Once -> require(isTimestamp(schedule.runAt)) {
            "Choose a valid one-time run"
        }
        is RoutineSchedule.Interval -> {
            require(schedule.everyMinutes in 5..525_600) {
                "Repeat interval must be between 5 and 525600 minutes"
            }
            require(isTimestamp(schedule.anchorAt)) { "Choose a valid interval start time" }
        }
        is RoutineSchedule.Weekly -> {
            require(schedule.days.isNotEmpty() && schedule.days.all { it in 0..6 }) {
                "Choose at least one weekday"
            }
            require(WEEKLY_TIME_PATTERN.matches(schedule.time)) {
                "Weekly time must be HH:mm"
            }
            require(isValidTimezone(schedule.timezone)) { "Timezone is invalid" }
        }
    }
}

private fun JsonObjectBuilder.putTextFields(draft: RoutineDraft) {
    put("name", draft.name.trim())
    put("prompt", draft.prompt.trim())
    put("cwd", draft.cwd.trim())
    val model = draft.model?.trim()?.takeIf { it.isNotEmpty() }
    if (model == null) {
        put("model", JsonNull)
    } else {
        put("model", model)
    }
}

private fun RoutineSchedule.toJson(): JsonObject = buildJsonObject {
    when (val schedule = this@toJson) {
        is RoutineSchedule.Once -> {
            put("type", "once")
            put("runAt", schedule.runAt)
        }
        is RoutineSchedule.Interval -> {
            put("type", "interval")
            put("everyMinutes", schedule.everyMinutes)
            put("anchorAt", schedule.anchorAt)
        }
        is RoutineSchedule.Weekly -> {
            put("type", "weekly")
            put("days", JsonArray(schedule.days.distinct().sorted().map(::JsonPrimitive)))
            put("time", schedule.time)
            put("timezone", schedule.timezone)
        }
    }
}

internal fun isTimestamp(value: String): Boolean = try {
    Instant.parse(value)
    true
} catch (_: DateTimeParseException) {
    false
}

private fun isValidTimezone(value: String): Boolean =
    value.isNotBlank() && value.length <= 100 && runCatching { ZoneId.of(value) }.isSuccess

private val WEEKLY_TIME_PATTERN = Regex("^([01]\\d|2[0-3]):[0-5]\\d$")
