package com.kyle.planner.data

import com.kyle.planner.domain.PushedLine
import com.kyle.planner.domain.Recurrence
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JsonCodecTest {
    @Test
    fun recurrenceRoundTrips() {
        listOf(
            Recurrence.Daily,
            Recurrence.Weekdays(setOf(DayOfWeek.FRIDAY, DayOfWeek.MONDAY)),
            Recurrence.EveryNDays(3, LocalDate(2026, 12, 1)),
            Recurrence.TimesPerWeek(4),
        ).forEach { assertEquals(it, RecurrenceJson.decodeOrNull(RecurrenceJson.encode(it).toString())) }
        assertEquals(
            """{"type":"weekdays","days":[1,5]}""",
            RecurrenceJson.encode(Recurrence.Weekdays(setOf(DayOfWeek.FRIDAY, DayOfWeek.MONDAY))).toString(),
        )
        assertEquals("""{"type":"daily"}""", RecurrenceJson.encode(Recurrence.Daily).toString())
    }

    @Test
    fun invalidRecurrenceDecodesToNull() {
        listOf(
            """{"type":"weekdays","days":[]}""",
            """{"type":"weekdays","days":[0]}""",
            """{"type":"timesPerWeek","n":8}""",
            """{"type":"everyNDays","n":0,"anchor":"2026-01-01"}""",
            """{"type":"hourly"}""",
            "not json",
        ).forEach { assertNull(RecurrenceJson.decodeOrNull(it), it) }
    }

    @Test
    fun pushedRoundTrips() {
        val lines =
            listOf(PushedLine("a", LocalTime(9, 0), 0, LocalTime(9, 30), 0, 30), PushedLine("b", LocalTime(23, 0), 0, LocalTime(0, 15), 1))
        assertEquals(lines, PushedJson.decodeOrNull(PushedJson.encode(lines).toString()))
        assertEquals(emptyList(), PushedJson.decodeOrNull("[]"))
        assertNull(PushedJson.decodeOrNull("""[{"item":"a","from":"09:00","fromDay":-1,"to":"09:30","toDay":0}]"""))
        assertNull(PushedJson.decodeOrNull("{}"))
    }

    @Test
    fun columnsEncodeOnlyValuesTheyCanHold() {
        assertEquals(1L, ItemSpec.archived.encode(JsonPrimitive(true)).getOrThrow())
        assertEquals(42L, ItemSpec.priority.encode(JsonPrimitive(42)).getOrThrow())
        assertEquals("HABIT", ItemSpec.kind.encode(JsonPrimitive("HABIT")).getOrThrow())
        assertNull(ItemSpec.projectId.encode(JsonNull).getOrThrow())
        assertTrue(ItemSpec.kind.encode(JsonPrimitive("CHORE")).isFailure)
        assertTrue(ItemSpec.title.encode(JsonNull).isFailure)
        assertTrue(ItemSpec.priority.encode(JsonPrimitive("1")).isFailure)
        assertTrue(ItemSpec.dueDate.encode(JsonPrimitive("2026-02-30")).isFailure)
        assertEquals("due_date", ItemSpec.dueDate.name)
        assertEquals("[]", OccurrenceSpec.pushed.encode(PushedJson.encode(emptyList())).getOrThrow())
    }
}
