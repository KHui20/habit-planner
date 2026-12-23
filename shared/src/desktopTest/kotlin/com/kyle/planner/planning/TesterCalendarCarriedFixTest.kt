package com.kyle.planner.planning

import com.kyle.planner.data.TestPlanner
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.Recurrence
import com.kyle.planner.domain.Schedule
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

private val MON = LocalDate(2026, 12, 21)
private val TUE = LocalDate(2026, 12, 22)

/** The fix carried from T-017: skip and unskip say nothing about an imported done state. */
class TesterCalendarCarriedFixTest {
    private val t = TestPlanner("fix")
    private val planning = Planning(t.planner)

    private suspend fun override() =
        t.planner.items
            .get("a")!!
            .doneOverride

    private suspend fun imported(
        done: Boolean,
        scheduled: Boolean,
    ) {
        t.planner.items.create(Item("a", ItemKind.TASK, "a", doneOverride = done))
        if (scheduled) {
            t.planner.schedules.create(Schedule("s", "a", Recurrence.Daily, MON))
        } else {
            planning.backlog.addToDay("a", MON)
            planning.backlog.addToDay("a", TUE)
        }
    }

    private suspend fun set(
        date: LocalDate,
        status: OccurrenceStatus,
    ) = planning.days.setStatus("a", date, status)

    @Test
    fun skipAndUnskipOfOneOfTwoTickedDaysKeepTheTaskDone() =
        runBlocking {
            imported(done = true, scheduled = false)
            set(MON, OccurrenceStatus.DONE)
            set(TUE, OccurrenceStatus.DONE)
            set(MON, OccurrenceStatus.SKIPPED)
            assertEquals(true, override(), "skip of a ticked day")
            set(MON, OccurrenceStatus.OPEN)
            assertEquals(true, override(), "unskip")
            planning.backlog.removeFromDay("a", MON)
            assertEquals(true, override(), "removing a day")
        }

    @Test
    fun skippingAScheduledTickedDayThroughRemoveKeepsTheTaskDone() =
        runBlocking {
            imported(done = true, scheduled = true)
            set(MON, OccurrenceStatus.DONE)
            set(TUE, OccurrenceStatus.DONE)
            planning.backlog.removeFromDay("a", MON)
            assertEquals(true, override())
            set(MON, OccurrenceStatus.OPEN)
            assertEquals(true, override())
        }

    @Test
    fun aRealUntickAndATickStillReplaceTheImportedState() =
        runBlocking {
            imported(done = true, scheduled = false)
            set(MON, OccurrenceStatus.DONE)
            set(MON, OccurrenceStatus.OPEN)
            assertEquals(false, override(), "untick")
            set(TUE, OccurrenceStatus.SKIPPED)
            assertEquals(false, override(), "skip says nothing")
            set(TUE, OccurrenceStatus.DONE)
            assertEquals(true, override(), "tick")
        }

    @Test
    fun aDragToAnotherDayNeverChangesTheImportedState() =
        runBlocking {
            for (done in listOf(true, false)) {
                val world = TestPlanner("drag$done")
                val p = Planning(world.planner)
                world.planner.items.create(Item("a", ItemKind.TASK, "a", doneOverride = done))
                p.backlog.addToDay("a", MON)
                p.calendar.drop("a", MON, TUE)
                assertEquals(
                    done,
                    world.planner.items
                        .get("a")!!
                        .doneOverride,
                )
                p.days.undoMove("a", MON)
                assertEquals(
                    done,
                    world.planner.items
                        .get("a")!!
                        .doneOverride,
                )
            }
        }
}
