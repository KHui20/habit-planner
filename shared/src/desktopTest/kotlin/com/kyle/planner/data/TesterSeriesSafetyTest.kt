@file:Suppress("FunctionNaming", "MaxLineLength")

package com.kyle.planner.data

import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.SeriesValues
import com.kyle.planner.importing.ImportFile
import com.kyle.planner.importing.ImportProject
import com.kyle.planner.importing.ImportTask
import com.kyle.planner.planning.Planning
import com.kyle.planner.planning.SeriesScope
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days

private val THU = LocalDate(2026, 12, 24)

private fun day(offset: Int) = THU.plus(offset, DateTimeUnit.DAY)

/** Tester (T-035, T-036): scoped series values under the trash purge and a later import. */
class TesterSeriesSafetyTest {
    private val t = TestPlanner("d")
    private val planning = Planning(t.planner)

    private val tables =
        listOf("project", "item", "schedule", "occurrence", "time_entry", "change_log", "field_clock", "day_setting")

    private fun holding(text: String) = tables.filter { table -> t.rows(table).any { row -> row.any { it?.contains(text) == true } } }

    private fun file(
        title: String,
        notes: String?,
    ) = ImportFile(listOf(ImportProject("P", "Project", tasks = listOf(ImportTask("T", title, notes = notes)))))

    private suspend fun repeating(): String {
        planning.importer.apply(file("Series", "base notes"))
        val id =
            t.planner.db.itemQueries
                .selectLive()
                .executeAsList()
                .single()
                .id
        t.planner.schedules.create(
            com.kyle.planner.domain
                .Schedule("sch", id, com.kyle.planner.domain.Recurrence.Daily, day(-10)),
        )
        return id
    }

    private suspend fun change(
        id: String,
        offset: Int,
        scope: SeriesScope,
        change: SeriesValues,
    ) {
        t.clock.nowMs += 1_000
        assertTrue(planning.seriesEdits.change(id, day(offset), scope, change))
    }

    private suspend fun shown(
        id: String,
        offset: Int,
    ) = planning.days
        .day(day(offset))
        .lines
        .singleOrNull { it.item.id == id }

    @Test
    fun thePurgeErasesTheNotesOfPeriodsAndOfSingleAndDeletedDays() =
        runBlocking {
            val id = repeating()
            change(id, -2, SeriesScope.THIS_ONE, SeriesValues(notes = "SECRET one day"))
            change(id, 3, SeriesScope.THIS_AND_FOLLOWING, SeriesValues(notes = "SECRET following"))
            change(id, 6, SeriesScope.THIS_AND_FOLLOWING, SeriesValues(notes = "plain"))
            change(id, 1, SeriesScope.THIS_ONE, SeriesValues(notes = "SECRET deleted day"))
            planning.days.setStatus(id, day(-1), OccurrenceStatus.DONE)
            // logged time: the item stays as a stub
            val timer = planning.days.startTimer(id, day(0))
            t.clock.nowMs += 60_000
            planning.days.stopTimer(timer.id)
            planning.series.removeOne(id, day(1))
            assertTrue("schedule" in holding("SECRET") && "occurrence" in holding("SECRET"))

            t.planner.items.delete(id)
            t.clock.nowMs += 31.days.inWholeMilliseconds
            t.planner.trash.purge()

            assertEquals(emptyList(), holding("SECRET"), "text of the erased item is left in these tables")
            assertEquals(1, t.rows("time_entry").size)
        }

    @Test
    fun anImportedNameAndNotesHoldForEveryDayAndUndoGivesEachDayItsOwnAgain() =
        runBlocking {
            val id = repeating()
            change(id, -2, SeriesScope.THIS_ONE, SeriesValues(title = "One day", notes = "one"))
            change(id, 3, SeriesScope.THIS_AND_FOLLOWING, SeriesValues(title = "Later", notes = "later"))
            planning.series.removeOne(id, day(-1))

            suspend fun names() = (-3..5).map { shown(id, it)?.let { line -> line.item.title + "/" + line.item.notes } }
            val before = names()

            t.clock.nowMs += 1_000
            planning.importer.apply(file("Imported", "from file"))
            assertEquals((-3..5).map { if (it == -1) null else "Imported/from file" }, names())
            assertNull(shown(id, -1), "the deleted day stays deleted")

            planning.series.restore(id, day(-1))
            assertEquals("Imported/from file", shown(id, -1)?.let { it.item.title + "/" + it.item.notes })
            t.planner.writer.undo()
            t.planner.writer.undo()
            assertEquals(before, names())
        }

    private suspend fun offered(id: String) = (-3..12).filter { planning.trash(day(it), id) }

    private suspend fun Planning.trash(
        date: LocalDate,
        id: String,
    ) = com.kyle.planner.planning
        .PlanningStore(t.planner)
        .loadDeleted(date, date)
        .removed
        .any { it.item.id == id }

    @Test
    fun undoRedoAndRestoreDoNotRestartTheThirtyDaysOfADelete() =
        runBlocking {
            val id = repeating()

            t.clock.nowMs += 1_000
            planning.series.removeOne(id, day(0))
            t.clock.nowMs += 1_000
            planning.series.removeFollowing(id, day(7))
            t.clock.nowMs += 1_000
            planning.series.removeFollowing(id, day(3))
            assertEquals(listOf(0, 3, 7), offered(id))

            t.clock.nowMs += 29.days.inWholeMilliseconds
            // rewrites the mark of +0 (undo of a restore) and re-points marks (restore of the later delete)
            assertTrue(planning.series.restore(id, day(0)))
            t.planner.writer.undo()
            assertTrue(planning.series.restore(id, day(7)))
            t.planner.writer.undo()
            t.planner.writer.redo()
            t.planner.writer.undo()
            assertEquals(listOf(0, 3, 7), offered(id))

            t.clock.nowMs += 2.days.inWholeMilliseconds
            assertEquals(emptyList(), offered(id), "a delete made 31 days ago is still offered")
        }
}
