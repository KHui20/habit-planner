package com.kyle.planner.planning

import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.Settings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class TimelineTest {
    private val items = listOf(task("a"), task("b"), task("c"), task("d"))
    private val timed =
        listOf(
            line("a", start = at(9), minutes = 30),
            line("b", start = at(9, 45), minutes = 30),
            line("c", start = at(10, 15), minutes = 15),
        )

    @Test
    fun resizeWithCascadeOnRepacksDownstreamLines() {
        val data = planningData(items, timed)
        val changed = Timeline.resize(data, MON, "a", 60)
        assertEquals(mapOf("a" to at(9), "b" to at(10, 15), "c" to at(10, 45)), changed.starts())
        assertEquals(60, changed.first { it.itemId == "a" }.plannedMinutes)
    }

    @Test
    fun resizeWithCascadeOffChangesOnlyTheEditedLine() {
        val data = planningData(items, timed, cascadeOff = listOf(MON))
        val changed = Timeline.resize(data, MON, "a", 60)
        assertEquals(listOf("a"), changed.map { it.itemId })
    }

    @Test
    fun dragReorderKeepsTheFirstStartAndLeavesNoOverlap() {
        val data = planningData(items, timed)
        val changed = Timeline.moveTo(data, MON, "a", 2)
        assertEquals(mapOf("a" to at(9, 45), "b" to at(9), "c" to at(9, 30)), changed.starts())
    }

    @Test
    fun cascadeDefaultSettingAppliesWhenThereIsNoDayToggle() {
        val data = planningData(items, timed, settings = Settings(cascadeDefault = false))
        assertEquals(false, data.cascadeOn(MON))
        assertEquals(listOf("a"), Timeline.resize(data, MON, "a", 60).map { it.itemId })
    }

    @Test
    fun placeAddsATimedLineWithoutOverlap() {
        val data = planningData(items, timed)
        val placed = Timeline.place(data, MON, listOf(line("d", start = at(9, 10), minutes = 20)))
        assertEquals(at(9, 30), placed.created.single().plannedStart)
        assertEquals(mapOf("b" to at(9, 50), "c" to at(10, 20)), placed.shifted.starts())
    }

    @Test
    fun placeWithCascadeOffNeverShiftsAnotherLine() {
        val data = planningData(items, timed, cascadeOff = listOf(MON))
        val placed = Timeline.place(data, MON, listOf(line("d", start = at(9, 10), minutes = 20)))
        assertEquals(at(9, 10), placed.created.single().plannedStart)
        assertTrue(placed.shifted.isEmpty())
    }

    @Test
    fun placeSkipsItemsMovedAwayFromTheDay() {
        val moved = line("d", status = OccurrenceStatus.MOVED, movedTo = TUE, start = at(9), minutes = 30)
        val data = planningData(items, timed + moved)
        val placed = Timeline.place(data, MON, listOf(line("d", start = at(12), minutes = 30)))
        assertTrue(placed.created.isEmpty())
    }

    @Test
    fun aMovedLineRefusesTimeEdits() {
        val moved = line("d", status = OccurrenceStatus.MOVED, movedTo = TUE, start = at(9), minutes = 30)
        val data = planningData(items, timed + moved)
        assertFailsWith<IllegalStateException> { Timeline.resize(data, MON, "d", 10) }
    }

    @Test
    fun linesPushedPastTheEndOfTheDayKeepOrderAndShowPlusOneDay() {
        val data = planningData(items, listOf(line("a", start = at(23, 30), minutes = 60)))
        val placed = Timeline.place(data, MON, listOf(line("b", start = at(23, 30), minutes = 30)))
        val b = placed.created.single()
        assertEquals(at(0, 30), b.plannedStart)
        assertEquals(1, b.startDayOffset)
    }

    @Test
    fun aTimedLineWithNoDurationOccupiesOneMinute() {
        assertEquals(1, Timeline.occupancy(null))
        assertEquals(1, Timeline.occupancy(0))
        val data = planningData(items, listOf(line("a", start = at(9))))
        val placed = Timeline.place(data, MON, listOf(line("b", start = at(9), minutes = 10)))
        assertEquals(at(9, 1), placed.created.single().plannedStart)
    }

    @Test
    fun clearingTheStartRemovesTheLineFromTheTimelineAndClosesTheGap() {
        val data = planningData(items, timed)
        val changed = Timeline.setTimeFrame(data, MON, "a", null, null)
        assertEquals(null, changed.first { it.itemId == "a" }.plannedStart)
        assertEquals(at(9), changed.first { it.itemId == "b" }.plannedStart)
    }

    @Test
    fun dayStartAt0200MakesEarlyMorningLinesTheEndOfTheDay() {
        val settings = Settings(dayStart = at(2))
        val data =
            planningData(
                items,
                listOf(line("a", start = at(23), minutes = 30), line("b", start = at(1, 30), minutes = 15)),
                settings = settings,
            )
        // 01:30 belongs to the previous logical day, so it sorts after 23:00; a is untouched when b is resized.
        assertEquals(1410, TimeMath.logicalMinute(at(1, 30), at(2)))
        assertEquals(0, TimeMath.logicalMinute(at(2), at(2)))
        val changed = Timeline.resize(data, MON, "b", 45)
        assertEquals(listOf("b"), changed.map { it.itemId })
    }

    @Test
    fun untimedLinesReorderThroughSortKeys() {
        val data =
            planningData(
                items,
                listOf(line("a", sortKey = "a"), line("b", sortKey = "b"), line("c", sortKey = "c")),
            )
        val changed = Timeline.moveTo(data, MON, "c", 0)
        assertEquals(listOf("c"), changed.map { it.itemId })
        assertTrue(changed.single().sortKey < "a")
    }
}
