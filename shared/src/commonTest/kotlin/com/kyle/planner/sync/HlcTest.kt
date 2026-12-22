package com.kyle.planner.sync

import io.kotest.property.Arb
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.map
import io.kotest.property.checkAll
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class HlcTest {
    private val deviceIds =
        Arb.list(Arb.element("abcdef0123456789-".toList()), 1..12).map { it.joinToString("") }

    private val hlcs =
        arbitrary {
            Hlc(Arb.long(0L..Hlc.MAX_WALL_MS).bind(), Arb.int(0..Hlc.MAX_COUNTER).bind(), deviceIds.bind())
        }

    @Test
    fun toStringIsTheEncodedFormAsIn010() {
        val hlc = Hlc(1_700_000_000L, 42, "dev-1")
        assertEquals("000001700000000-00042-dev-1", hlc.toString())
        assertEquals(hlc.encode(), "$hlc")
    }

    @Test
    fun encodeHasFixedWidthParts() {
        assertEquals("000001700000000-00042-dev-1", Hlc(1_700_000_000L, 42, "dev-1").encode())
    }

    @Test
    fun decodeReversesEncode() =
        runTest {
            checkAll(hlcs) { hlc -> assertEquals(hlc, Hlc.decode(hlc.encode())) }
        }

    @Test
    fun textOrderEqualsClockOrder() =
        runTest {
            checkAll(hlcs, hlcs) { a, b ->
                assertEquals(a.compareTo(b).sign(), a.encode().compareTo(b.encode()).sign(), "$a vs $b")
            }
        }

    @Test
    fun ordersByWallThenCounterThenDevice() {
        val sorted = listOf(Hlc(2, 0, "a"), Hlc(1, 5, "b"), Hlc(1, 5, "a"), Hlc(1, 0, "z")).sorted()
        assertEquals(listOf(Hlc(1, 0, "z"), Hlc(1, 5, "a"), Hlc(1, 5, "b"), Hlc(2, 0, "a")), sorted)
    }

    @Test
    fun rejectsOutOfRangeValuesAndBadText() {
        assertFailsWith<IllegalArgumentException> { Hlc(-1, 0, "a") }
        assertFailsWith<IllegalArgumentException> { Hlc(0, Hlc.MAX_COUNTER + 1, "a") }
        assertFailsWith<IllegalArgumentException> { Hlc(0, 0, "") }
        assertFailsWith<IllegalArgumentException> { Hlc.decode("12-3-a") }
        assertTrue(Hlc(0, 0, "a") < Hlc(0, 1, "a"))
    }

    private fun Int.sign() = compareTo(0)
}
