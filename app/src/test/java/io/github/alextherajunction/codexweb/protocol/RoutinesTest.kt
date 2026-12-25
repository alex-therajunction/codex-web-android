package io.github.alextherajunction.codexweb.protocol

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutinesTest {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Test
    fun `parses definitions and selects the latest server ordered run`() {
        val list = parseRoutineList(
            json.parseToJsonElement(
                """
                {
                  "routines": [{
                    "id": "routine-1",
                    "name": "Nightly review",
                    "prompt": "Review the repository",
                    "cwd": "/repo",
                    "model": null,
                    "effort": null,
                    "schedule": {"type":"weekly","days":[5,1,5],"time":"09:30","timezone":"Europe/Berlin"},
                    "enabled": true,
                    "threadId": "thread-1",
                    "nextRunAt": "2026-12-28T08:30:00.000Z",
                    "revision": 3,
                    "createdAt": "2026-12-01T00:00:00.000Z",
                    "updatedAt": "2026-12-20T00:00:00.000Z"
                  }],
                  "runs": [
                    {"id":"run-2","routineId":"routine-1","trigger":"manual","scheduledFor":"2026-12-24T00:00:00.000Z","startedAt":null,"finishedAt":null,"status":"running","threadId":"thread-1","turnId":"turn-2","error":null},
                    {"id":"run-1","routineId":"routine-1","trigger":"schedule","scheduledFor":"2026-12-23T00:00:00.000Z","startedAt":null,"finishedAt":null,"status":"completed","threadId":"thread-1","turnId":"turn-1","error":null}
                  ]
                }
                """.trimIndent(),
            ),
        )

        val routine = list.routines.single()
        assertEquals("routine-1", routine.id)
        assertEquals(RoutineSchedule.Weekly(listOf(1, 5), "09:30", "Europe/Berlin"), routine.schedule)
        assertEquals("thread-1", routine.threadId)
        assertNull(routine.model)
        assertEquals("run-2", list.latestRunFor("routine-1")?.id)
    }

    @Test
    fun `create params match the bridge contract and preserve null model`() {
        val params = buildCreateRoutineParams(
            RoutineDraft(
                name = "  Nightly review  ",
                prompt = "  Review the repository  ",
                cwd = " /repo ",
                model = null,
                schedule = RoutineSchedule.Interval(60, "2026-12-25T10:00:00Z"),
            ),
        )

        assertEquals("Nightly review", params["name"]?.jsonPrimitive?.content)
        assertEquals("Review the repository", params["prompt"]?.jsonPrimitive?.content)
        assertEquals("/repo", params["cwd"]?.jsonPrimitive?.content)
        assertEquals(JsonNull, params["model"])
        assertEquals(JsonNull, params["effort"])
        val schedule = params["schedule"]!!.jsonObject
        assertEquals("interval", schedule["type"]?.jsonPrimitive?.content)
        assertEquals(60, schedule["everyMinutes"]?.jsonPrimitive?.intOrNull)
        assertEquals("2026-12-25T10:00:00Z", schedule["anchorAt"]?.jsonPrimitive?.content)
    }

    @Test
    fun `update and action params carry the optimistic revision`() {
        val routine = routine()
        val draft = RoutineDraft(
            name = "Weekly audit",
            prompt = "Audit dependencies",
            cwd = "/workspace",
            model = "deepseek-flash",
            schedule = RoutineSchedule.Weekly(listOf(0, 3), "08:15", "UTC"),
        )

        val update = buildUpdateRoutineParams(routine, draft)
        assertEquals("routine-1", update["id"]?.jsonPrimitive?.content)
        assertEquals(7, update["revision"]?.jsonPrimitive?.intOrNull)
        assertEquals("deepseek-flash", update["model"]?.jsonPrimitive?.content)
        val schedule = update["schedule"]!!.jsonObject
        assertEquals("weekly", schedule["type"]?.jsonPrimitive?.content)
        assertEquals("08:15", schedule["time"]?.jsonPrimitive?.content)
        assertEquals(listOf("0", "3"), schedule["days"]!!.let { days ->
            (days as kotlinx.serialization.json.JsonArray).map { it.jsonPrimitive.content }
        })

        assertEquals(true, buildSetRoutineEnabledParams(routine, enabled = true)["enabled"]?.jsonPrimitive?.booleanOrNull)
        assertEquals(7, buildDeleteRoutineParams(routine)["revision"]?.jsonPrimitive?.intOrNull)
        assertEquals("routine-1", buildRunRoutineNowParams(routine)["id"]?.jsonPrimitive?.content)
    }

    @Test
    fun `rejects schedules the bridge would reject`() {
        assertThrows(IllegalArgumentException::class.java) {
            buildCreateRoutineParams(
                RoutineDraft(
                    "Review",
                    "Review the repository",
                    "/repo",
                    null,
                    RoutineSchedule.Interval(4, "2026-12-25T10:00:00Z"),
                ),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            validateRoutineDraft(
                RoutineDraft(
                    "Review",
                    "Review the repository",
                    "/repo",
                    null,
                    RoutineSchedule.Weekly(emptyList(), "09:00", "UTC"),
                ),
            )
        }
        assertTrue(isTimestamp("2026-12-25T10:00:00Z"))
    }

    private fun routine() = RoutineDefinition(
        id = "routine-1",
        name = "Weekly audit",
        prompt = "Audit dependencies",
        cwd = "/workspace",
        model = null,
        effort = null,
        schedule = RoutineSchedule.Weekly(listOf(0, 3), "08:15", "UTC"),
        enabled = false,
        threadId = null,
        nextRunAt = null,
        revision = 7,
        createdAt = "2026-12-01T00:00:00Z",
        updatedAt = "2026-12-20T00:00:00Z",
    )
}
