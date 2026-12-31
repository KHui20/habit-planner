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

    // ---------------- D72: the record of each "this and following" ----------------

    /** The days of 0..12 where "Show deleted" offers Restore: of a deleted line or of a stopped repeat. */
    private suspend fun anyOffer(id: String) =
        (0..12).filter { offset ->
            val rows =
                com.kyle.planner.planning
                    .PlanningStore(t.planner)
                    .loadDeleted(day(offset), day(offset))
            (rows.removed + rows.stopped).count { it.item.id == id } == 1
        }

    private suspend fun days(id: String) = (0..6).filter { shown(id, it) != null }

    private fun later(ms: Long = 1_000) {
        t.clock.nowMs += ms
    }

    @Test
    fun aStoppedRepeatIsOfferedForThirtyDaysFromItsDeleteAndNotAfter() =
        runBlocking {
            val id = repeating()
            later()
            planning.series.removeFollowing(id, day(0))
            later()
            planning.backlog.addToDay(id, day(0))
            later(20.days.inWholeMilliseconds)
            // Undo and Redo of the delete itself must not give it a new date
            t.planner.writer.undo()
            t.planner.writer.undo()
            t.planner.writer.redo()
            t.planner.writer.redo()
            later(9.days.inWholeMilliseconds)
            assertEquals(listOf(0), anyOffer(id))

            later(2.days.inWholeMilliseconds)
            assertEquals(emptyList(), anyOffer(id), "offered 31 days after the delete")
            assertTrue(!planning.series.restore(id, day(0)))
            assertEquals(listOf(0), days(id))
        }

    @Test
    fun thePurgeAndTheTrashLeaveNothingOfAStoppedRepeatBehind() =
        runBlocking {
            val id = repeating()
            change(id, 3, SeriesScope.THIS_AND_FOLLOWING, SeriesValues(notes = "SECRET following"))
            change(id, 4, SeriesScope.THIS_ONE, SeriesValues(notes = "SECRET covered day"))
            val timer = planning.days.startTimer(id, day(0))
            later(60_000)
            planning.days.stopTimer(timer.id)
            later()
            planning.series.removeOne(id, day(4))
            planning.days.moveToDate(id, day(1), day(4))
            later()
            planning.series.removeFollowing(id, day(2))
            later()
            planning.backlog.addToDay(id, day(2))
            assertTrue(holding("following:").isNotEmpty())

            // to the trash and back: Restore on the day is still there
            later()
            t.planner.items.delete(id)
            assertEquals(emptyList(), anyOffer(id), "an item in the trash has no day to restore")
            later()
            t.planner.trash.restore(TrashRef(id))
            // +2 for the repeat; +4 had a line of its own, offered by itself once +2 is no longer deleted
            assertEquals(listOf(2, 4), anyOffer(id))

            later()
            t.planner.items.delete(id)
            later(31.days.inWholeMilliseconds)
            t.planner.trash.purge()
            assertEquals(emptyList(), holding("following:"), "the record of the delete is left")
            assertEquals(emptyList(), holding("SECRET"), "text of the erased item is left")
        }

    /**
     * A "this one" day restored while the repeat is stopped keeps the text and tick that are its own. Text that only
     * came from the series is not copied to it: moved after the repeat is back, it takes the target day's, exactly as
     * a day that was never deleted does (model seeds 350 and 724).
     */
    private suspend fun restoredAndMoved(
        deleted: Boolean,
        ownNotes: String?,
    ): Pair<List<String?>, OccurrenceStatus?> {
        val id = repeating()
        change(id, 3, SeriesScope.THIS_AND_FOLLOWING, SeriesValues(notes = "from day three"))
        if (ownNotes != null) change(id, 5, SeriesScope.THIS_ONE, SeriesValues(notes = ownNotes))
        later()
        planning.days.setStatus(id, day(5), OccurrenceStatus.DONE)
        if (deleted) {
            later()
            planning.series.removeOne(id, day(5))
            later()
            planning.series.removeFollowing(id, day(2))
            later()
            assertTrue(planning.series.restore(id, day(5)))
        }
        val whileStopped = shown(id, 5)!!.item.notes
        if (deleted) {
            later()
            assertTrue(planning.series.restore(id, day(2)))
        }
        val whileRunning = shown(id, 5)!!.item.notes
        later()
        planning.series.removeOne(id, day(1))
        later()
        planning.days.moveToDate(id, day(5), day(1))
        val moved = shown(id, 1)!!.item.notes
        later()
        assertTrue(planning.days.undoMove(id, day(5)))
        return listOf(whileStopped, whileRunning, moved, shown(id, 5)!!.item.notes) to shown(id, 5)!!.status
    }

    @Test
    fun aRestoredDayKeepsItsOwnNotesAndTickThroughALaterMove() =
        runBlocking {
            val (notes, status) = restoredAndMoved(deleted = true, ownNotes = "typed for this day")
            assertEquals(List(4) { "typed for this day" }, notes)
            assertEquals(OccurrenceStatus.DONE, status)
        }

    @Test
    fun aRestoredDayWithoutNotesOfItsOwnBehavesAsOneNeverDeletedDoes() =
        runBlocking {
            val restored = restoredAndMoved(deleted = true, ownNotes = null)
            t.planner.items.delete(
                t.planner.db.itemQueries
                    .selectLive()
                    .executeAsList()
                    .single()
                    .id,
            )
            val untouched = TesterSeriesSafetyTest().restoredAndMoved(deleted = false, ownNotes = null)
            assertEquals(untouched, restored)
        }
}
