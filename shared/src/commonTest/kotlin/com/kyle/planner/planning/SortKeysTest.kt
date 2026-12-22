package com.kyle.planner.planning

import io.kotest.property.Arb
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.checkAll
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SortKeysTest {
    private val digits = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
    private val keys = Arb.list(Arb.element(digits.toList()), 1..6).map { it.joinToString("") }

    @Test
    fun betweenIsStrictlyBetweenWheneverItReturnsAKey() =
        runTest {
            checkAll(keys, keys) { x, y ->
                val (lo, hi) = if (x < y) x to y else y to x
                if (lo != hi) {
                    SortKeys.between(lo, hi)?.let { mid -> assertTrue(lo < mid && mid < hi, "$lo < $mid < $hi") }
                }
            }
        }

    @Test
    fun aboveAlwaysSucceedsAndSortsAfter() =
        runTest {
            checkAll(keys) { k -> assertTrue(SortKeys.between(k, null)!! > k) }
        }

    @Test
    fun openEndsAndInvalidInput() {
        assertNotNull(SortKeys.between(null, null))
        assertNull(SortKeys.between("b", "a"))
        assertNull(SortKeys.between("a", "a"))
        assertNull(SortKeys.between("a-", "b"))
    }

    @Test
    fun spreadMakesIncreasingKeysOfEqualWidth() {
        for (n in listOf(1, 5, 61, 62, 100, 5000)) {
            val keys = SortKeys.spread(n)
            assertEquals(n, keys.size)
            assertEquals(1, keys.map { it.length }.toSet().size)
            assertEquals(keys, keys.sorted())
            assertEquals(n, keys.toSet().size)
        }
    }
}
