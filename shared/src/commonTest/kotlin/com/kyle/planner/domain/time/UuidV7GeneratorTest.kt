package com.kyle.planner.domain.time

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant

class UuidV7GeneratorTest {
    private val clock =
        object : Clock {
            override fun now() = Instant.fromEpochMilliseconds(0x0190_1234_5678L)
        }

    @Test
    fun hasUuidV7Layout() {
        val id = UuidV7Generator(clock, Random(7)).newId()
        assertTrue(Regex("[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}").matches(id), id)
        assertTrue(id.startsWith("01901234-5678-7"), id)
    }

    @Test
    fun idsAreUnique() {
        val gen = UuidV7Generator(clock)
        assertEquals(1_000, List(1_000) { gen.newId() }.toSet().size)
    }

    @Test
    fun formatInsertsDashes() {
        assertEquals("00000000-0000-0001-0000-000000000002", UuidV7Generator.format(1L, 2L))
    }
}
