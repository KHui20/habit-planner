package com.kyle.planner.domain

import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class OccurrenceIdTest {
    @Test
    fun idIsItemIdColonIsoDate() {
        val date = LocalDate(2026, 12, 20)
        assertEquals("abc:2026-12-20", OccurrenceId.of("abc", date))
        assertEquals("abc" to date, OccurrenceId.parse("abc:2026-12-20"))
        assertEquals("abc:2026-12-20", Occurrence("abc", date).id)
    }

    @Test
    fun rejectsBadIds() {
        assertFailsWith<IllegalArgumentException> { OccurrenceId.of("a:b", LocalDate(2026, 1, 1)) }
        assertNull(OccurrenceId.parseOrNull("abc"))
        assertNull(OccurrenceId.parseOrNull(":2026-01-01"))
        assertNull(OccurrenceId.parseOrNull("abc:2026-13-01"))
    }
}
