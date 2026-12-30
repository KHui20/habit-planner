package com.kyle.planner.data

import com.kyle.planner.data.repo.RestoreResult
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.Project
import com.kyle.planner.sync.Hlc
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.Commands
import com.kyle.planner.ui.model.QuickAddDraft
import com.kyle.planner.ui.model.RepeatDraft
import com.kyle.planner.ui.model.RepeatKind
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

private const val DAY_MS = 86_400_000L

/** T-030, D66: Undo and Redo leave a deleted row with the date of the user's delete (test clock: 2026-12-24). */
class DeletedSinceTest {
    private val thu = LocalDate(2026, 12, 24)

    private class Device(
        name: String = "d",
    ) {
        val t = TestPlanner(name)
        var planner = t.planner
        val writer get() = planner.writer

        suspend fun task(
            title: String,
            project: String? = null,
        ): Item =
            Commands.quickAdd(
                AppEnv(planner),
                QuickAddDraft(title = title, projectId = project, placeOnDay = false),
                LocalDate(2026, 12, 24),
            )

        fun later(days: Int) {
            t.clock.nowMs += days * DAY_MS
        }

        /** What a restart of the app does: the history is gone, the database stays. */
        fun restart() {
            planner =
                Planner(
                    driver = t.driver,
                    clock = t.clock,
                    timeZones = { TimeZone.UTC },
                    ids = { "again-${t.clock.nowMs++}" },
                    deviceIds = { t.device },
                    context = EmptyCoroutineContext,
                )
        }

        /** Whole days between the start of the test and the date the trash has for each of its groups. */
        suspend fun dates(): Map<String, Long> =
            planner.trash.index().groups().associate {
                planner.trash.index().title(it.root) to (Hlc.decode(it.deletedClock).wallMs - TestPlanner.START_MS) / DAY_MS
            }
    }

    private fun device(block: suspend Device.() -> Unit) = runTest { Device().block() }

    @Test
    fun undoOfARestoreKeepsTheDateAndThePurgeCountsFromIt() =
        device {
            val task = task("a")
            planner.items.delete(task.id)
            later(10)
            assertIs<RestoreResult.Restored>(planner.trash.restore(TrashRef(task.id)))
            later(5)
            assertEquals(ReplayResult.DONE, writer.undo())
            assertEquals(mapOf("a" to 0L), dates())

            restart()
            assertEquals(mapOf("a" to 0L), dates())
            later(14) // day 29
            assertEquals(PurgeResult(), planner.trash.purge())
            later(1)
            assertEquals(setOf(task.id), planner.trash.purge().items)
        }

    @Test
    fun redoOfADeleteKeepsItsDateHoweverOften() =
        device {
            val task = task("a")
            planner.items.delete(task.id)
            repeat(3) {
                later(4)
                assertEquals(ReplayResult.DONE, writer.undo())
                assertEquals(emptyMap(), dates())
                later(4)
                assertEquals(ReplayResult.DONE, writer.redo())
                assertEquals(mapOf("a" to 0L), dates())
            }
        }

    @Test
    fun aDeleteMadeByHandAfterwardsStartsANewDate() =
        device {
            val task = task("a")
            planner.items.delete(task.id)
            later(3)
            writer.undo()
            writer.redo() // the row now carries the mark
            later(3)
            planner.trash.restore(TrashRef(task.id))
            later(3)
            planner.items.delete(task.id)
            assertEquals(mapOf("a" to 9L), dates())

            // and this delete keeps its own date
            later(3)
            writer.undo()
            writer.redo()
            assertEquals(mapOf("a" to 9L), dates())
        }

    @Test
    fun aProjectKeepsItsDateWithEverythingDeletedWithIt() =
        device {
            planner.projects.create(Project("p", "P"))
            val parent = task("parent", project = "p")
            val sub = Commands.addSubtask(AppEnv(planner), parent, "sub")
            val own = task("own", project = "p")
            planner.items.delete(own.id) // a delete of its own, day 0
            later(2)
            planner.projects.delete("p") // day 2
            later(8)
            planner.trash.restore(TrashRef("p", isProject = true))
            writer.undo()

            assertEquals(mapOf("P" to 2L, "own" to 0L), dates())
            val listed = planner.trash.index()
            assertEquals(listOf("P", "own"), listed.groups().map { listed.title(it.root) })
            later(20) // day 30: only the task deleted on day 0 is due
            assertEquals(setOf(own.id), planner.trash.purge().items)
            later(2)
            val last = planner.trash.purge()
            assertEquals(setOf(parent.id, sub.id), last.items)
            assertEquals(setOf("p"), last.projects)
        }

    @Test
    fun showDeletedStopsAtTheOriginalDate() =
        device {
            val habit =
                Commands.quickAdd(
                    AppEnv(planner),
                    QuickAddDraft(title = "h", kind = ItemKind.HABIT, repeat = RepeatDraft(RepeatKind.DAILY)),
                    thu,
                )
            later(1)
            planner.items.delete(habit.id) // Friday
            later(4)
            planner.trash.restore(TrashRef(habit.id))
            writer.undo()

            val calendar = AppEnv(planner).planning.calendar
            val days = calendar.observe(thu, LocalDate(2026, 12, 27), withDeleted = true)
            val ghosts =
                days
                    .first()
                    .days
                    .filter { it.ghosts.isNotEmpty() }
                    .map { it.date }
            assertEquals(listOf(thu, LocalDate(2026, 12, 25)), ghosts)
        }

    @Test
    fun anotherDeviceGetsTheSameDateWhicheverOrderTheChangesArriveIn() =
        device {
            val task = task("a")
            planner.items.delete(task.id)
            later(6)
            writer.undo()
            writer.redo()
            val changes = planner.changes.all()

            for (order in listOf(changes, changes.reversed())) {
                val other = Device("e")
                other.t.clock.nowMs = t.clock.nowMs
                other.writer.applyRemote(order)
                assertEquals(mapOf("a" to 0L), other.dates())

                // a delete by hand there, after another restore, wins and dates the row anew on both
                other.later(4)
                other.planner.trash.restore(TrashRef(task.id))
                other.planner.items.delete(task.id)
                assertEquals(mapOf("a" to 10L), other.dates())
            }
        }
}
