@file:Suppress("TooManyFunctions", "LargeClass")

package com.kyle.planner.data

import com.kyle.planner.data.Undoable.Companion.FRI
import com.kyle.planner.data.Undoable.Companion.NEXT_MON
import com.kyle.planner.data.Undoable.Companion.SAT
import com.kyle.planner.data.Undoable.Companion.THU
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.OccurrenceId
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.importing.ImportTask
import com.kyle.planner.planning.AlarmPort
import com.kyle.planner.planning.Reminder
import com.kyle.planner.planning.ReminderRegistry
import com.kyle.planner.sync.Change
import com.kyle.planner.sync.FieldKey
import com.kyle.planner.sync.Hlc
import com.kyle.planner.ui.model.Commands
import com.kyle.planner.ui.model.RepeatDraft
import com.kyle.planner.ui.model.RepeatKind
import com.kyle.planner.ui.setDone
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalTime
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private const val DAY_MS = 86_400_000L

private fun at(
    hour: Int,
    minute: Int = 0,
) = LocalTime(hour, minute)

/** T-025: every user change undoes and redoes to the identical state (test clock: Thursday 2026-12-24 10:00). */
class HistoryTest {
    private fun undoable(block: suspend Undoable.() -> Unit) = runTest { Undoable().block() }

    // ---------------- every kind of change ----------------

    @Test
    fun adding() =
        undoable {
            roundTrip("add a task to today") { task("Task", start = "09:00", minutes = "30") }
            roundTrip("add a task to the Plan list") { task("Later", date = null) }
            roundTrip("add a habit") { habit("Run", start = "07:00") }
            val project = roundTrip("new project") { Commands.createProject(env, "Work") }
            val parent = roundTrip("add a task to a project") { task("In project", date = null, project = project.id) }
            roundTrip("add a subtask") { Commands.addSubtask(env, parent, "Sub") }
            roundTrip("add to a day") { planning.backlog.addToDay(parent.id, FRI) }
        }

    @Test
    fun editingAnItem() =
        undoable {
            val item = task("Task")
            val items = planner.items
            roundTrip("title") { items.update(item.id) { it.copy(title = "Renamed") } }
            roundTrip("notes") { items.update(item.id) { it.copy(notes = "line 1\nline 2") } }
            roundTrip("priority") { items.update(item.id) { it.copy(priority = 3) } }
            roundTrip("due") { items.update(item.id) { it.copy(dueDate = FRI) } }
            roundTrip("default time") { items.update(item.id) { it.copy(defaultStartTime = at(8), defaultMinutes = 20) } }
            roundTrip("target") { items.update(item.id) { it.copy(targetMinutes = 45) } }
            roundTrip("reminder on") { items.update(item.id) { it.copy(reminderMinutesBefore = 10) } }
            roundTrip("reminder off") { items.update(item.id) { it.copy(reminderMinutesBefore = null) } }
            roundTrip("repeat") { Commands.setRepeat(env, item.id, RepeatDraft(RepeatKind.DAILY), THU) }
            roundTrip("repeat ends") { Commands.setRepeat(env, item.id, RepeatDraft(), SAT) }
        }

    @Test
    fun tickingSkippingAndRemoving() =
        undoable {
            val item = task("Task")
            val habit = habit("Run")
            val days = planning.days
            roundTrip("tick") { days.setStatus(item.id, THU, OccurrenceStatus.DONE) }
            roundTrip("untick") { days.setStatus(item.id, THU, OccurrenceStatus.OPEN) }
            roundTrip("tick a habit's day") { days.setStatus(habit.id, FRI, OccurrenceStatus.DONE) }
            roundTrip("skip") { days.setStatus(habit.id, THU, OccurrenceStatus.SKIPPED) }
            roundTrip("unskip") { days.setStatus(habit.id, THU, OccurrenceStatus.OPEN) }
            roundTrip("remove a one-off line") { planning.backlog.removeFromDay(item.id, THU) }
            roundTrip("add it back over the removed line") { planning.backlog.addToDay(item.id, THU) }
            roundTrip("remove a scheduled line") { planning.backlog.removeFromDay(habit.id, SAT) }

            val sub = Commands.addSubtask(env, item, "Sub")
            roundTrip("tick a subtask") { setDone(env, sub, THU, true) }
            days.setStatus(sub.id, FRI, OccurrenceStatus.DONE)
            roundTrip("untick a subtask done on two days") { setDone(env, sub, THU, false) }
        }

    @Test
    fun aCascadeMoveAndItsUndoMove() =
        undoable {
            val moved = task("Moved", start = "08:30", minutes = "90")
            task("Stays", start = "11:00", minutes = "30")
            val first = task("First tomorrow", date = FRI, start = "09:00", minutes = "30")
            val second = task("Second tomorrow", date = FRI, start = "09:30", minutes = "30")
            planning.days.startTimer(moved.id, THU)

            roundTrip("move with cascade") { planning.days.moveToDate(moved.id, THU, FRI) }

            val pushed = planner.occurrences.get(first.id, FRI)!!
            assertEquals(at(10), pushed.plannedStart, "the move pushed the line in its way")
            assertNotEquals(at(9, 30), planner.occurrences.get(second.id, FRI)!!.plannedStart)
            assertTrue(planner.timeEntries.get(timer())!!.endedAt != null, "the move stopped the timer")
            writer.undo()
            assertEquals(at(9), planner.occurrences.get(first.id, FRI)!!.plannedStart)
            assertNull(planner.timeEntries.get(timer())!!.endedAt, "and Undo starts it again")
            writer.redo()

            roundTrip("the Undo move button") { assertTrue(planning.days.undoMove(moved.id, THU)) }
        }

    private suspend fun Undoable.timer(): String =
        planner.db.timeEntryQueries
            .selectLive()
            .executeAsList()
            .single()
            .id

    @Test
    fun aTickedLineMovedComesBackTickedByUndo() =
        undoable {
            val item = task("Task", start = "09:00", minutes = "15")
            planning.days.setStatus(item.id, THU, OccurrenceStatus.DONE)
            val ticked = planner.occurrences.get(item.id, THU)

            roundTrip("move a ticked line") { planning.days.moveToDate(item.id, THU, FRI) }
            assertEquals(OccurrenceStatus.OPEN, planner.occurrences.get(item.id, FRI)!!.status)

            writer.undo()
            assertEquals(ticked, planner.occurrences.get(item.id, THU))
            assertNull(planner.occurrences.get(item.id, FRI))
        }

    @Test
    fun timesOrderAndCopies() =
        undoable {
            val a = task("A", start = "09:00", minutes = "30")
            val b = task("B", start = "09:30", minutes = "30")
            val c = task("C")
            val d = task("D")
            val timeline = planning.timeline
            roundTrip("set a time") { timeline.setTimeFrame(c.id, THU, at(12), 15) }
            roundTrip("clear a time") { timeline.setTimeFrame(c.id, THU, null, null) }
            roundTrip("resize, cascading") { timeline.resize(a.id, THU, 90) }
            roundTrip("drag a timed line") { timeline.moveTo(b.id, THU, 0) }
            roundTrip("drag a checklist line") { timeline.moveTo(d.id, THU, 0) }
            roundTrip("cascade off") { timeline.setCascade(THU, false) }
            roundTrip("cascade on again") { timeline.setCascade(THU, true) }
            roundTrip("drag in the calendar to another day and time") { planning.calendar.drop(a.id, THU, FRI, at(14), 30) }
            roundTrip("drag in the calendar to another time") { planning.calendar.drop(a.id, FRI, FRI, at(15), 30) }
            roundTrip("copy a line") { Commands.copyTo(env, planning.days.day(THU).timed.first(), SAT) }
            roundTrip("copy a day") { planning.copy.copyDay(THU, NEXT_MON) }
            roundTrip("copy a week") { planning.copy.copyWeek(THU, NEXT_MON.plusWeek()) }
        }

    private fun kotlinx.datetime.LocalDate.plusWeek() = kotlinx.datetime.LocalDate.fromEpochDays(toEpochDays() + 7)

    @Test
    fun timersAndLoggedTime() =
        undoable {
            val a = task("A")
            val b = task("B")
            roundTrip("start a timer") { planning.days.startTimer(a.id, THU) }
            val second = roundTrip("start another, which stops the first") { planning.days.startTimer(b.id, THU) }
            roundTrip("stop it") { planning.days.stopTimer(second.id) }
            roundTrip("log time") { Commands.logTime(env, a.id, THU, 25) }
        }

    @Test
    fun projects() =
        undoable {
            val a = project("a")
            project("b")
            project("c")
            val item = task("Task", project = a.id)
            val sub = Commands.addSubtask(env, item, "Sub")
            habitIn(a.id)
            planning.days.startTimer(sub.id, THU)

            roundTrip("rename, recolour and write notes") { Commands.editProject(env, a.id, "Renamed", 0xFF00FF00, "Notes") }
            roundTrip("reorder") { Commands.moveProject(env, "c", 0) }
            roundTrip("delete a project") { planner.projects.delete(a.id) }
            roundTrip("restore it") { planner.trash.restore(TrashRef(a.id, true)) }
        }

    private suspend fun Undoable.habitIn(projectId: String): Item {
        val habit = habit("Stretch")
        planner.items.update(habit.id) { it.copy(projectId = projectId) }
        return habit
    }

    @Test
    fun deletingAndRestoringItems() =
        undoable {
            val item = task("Task", start = "09:00", minutes = "10")
            val sub = Commands.addSubtask(env, item, "Sub")
            Commands.addSubtask(env, sub, "Sub sub")
            planning.days.startTimer(item.id, THU)

            roundTrip("delete with subtasks") { planner.items.delete(item.id) }
            roundTrip("restore") { planner.trash.restore(TrashRef(item.id)) }
        }

    @Test
    fun theTrashKeepsItsGroupsWhenARestoreIsUndone() =
        undoable {
            val parent = task("Parent", date = null)
            val alone = Commands.addSubtask(env, parent, "Deleted on its own")
            val along = Commands.addSubtask(env, parent, "Goes with the parent")
            planner.items.delete(alone.id)
            t.clock.nowMs += DAY_MS
            planner.items.delete(parent.id)
            val grouped = snapshot()

            roundTrip("restore the parent") { planner.trash.restore(TrashRef(parent.id)) }
            writer.undo()
            assertEquals(grouped, snapshot())
            assertEquals(TrashRef(alone.id), planner.trash.index().rootOf(TrashRef(alone.id)))
            assertEquals(TrashRef(parent.id), planner.trash.index().rootOf(TrashRef(along.id)))
        }

    @Test
    fun settings() =
        undoable {
            roundTrip("day start, the first setting ever") { planner.settings.update { it.copy(dayStart = at(2)) } }
            roundTrip("cascade default") { planner.settings.update { it.copy(cascadeDefault = false) } }
            roundTrip("time zone") { planner.settings.update { it.copy(timeZoneId = "Europe/London") } }
            roundTrip("a day's switch against the default") { planning.timeline.setCascade(THU, true) }
        }

    @Test
    fun aDayWhoseSwitchWasUndoneFollowsTheDefaultAgain() =
        undoable {
            task("Task")
            planning.timeline.setCascade(THU, false)
            writer.undo()
            assertTrue(planning.days.day(THU).cascadeTimes)
            planner.settings.update { it.copy(cascadeDefault = false) }
            assertFalse(planning.days.day(THU).cascadeTimes, "nothing was said about the day itself")
            planning.timeline.setCascade(THU, false)
            planner.settings.update { it.copy(cascadeDefault = true) }
            assertFalse(planning.days.day(THU).cascadeTimes, "set again, it holds its own value")
        }

    // ---------------- import ----------------

    /** A file that adds, updates, ticks, unticks and takes rows out of the trash, some but not all of a group. */
    private suspend fun Undoable.beforeImport() {
        planning.importer.apply(
            importFile(
                ImportTask("t-tick", "To tick"),
                ImportTask("t-untick", "To untick"),
                ImportTask(
                    "t-trash",
                    "In the trash",
                    subtasks = listOf(ImportTask("s-back", "Comes back"), ImportTask("s-stays", "Stays")),
                ),
            ),
        )
        planning.backlog.addToDay(idOf("t-tick"), THU)
        planning.backlog.addToDay(idOf("t-untick"), THU)
        planning.days.setStatus(idOf("t-untick"), THU, OccurrenceStatus.DONE)
        t.clock.nowMs += 1_000
        planner.items.delete(idOf("t-trash"))
    }

    private fun Undoable.laterFile() =
        importFile(
            ImportTask("t-tick", "Ticked by the file", notes = "new notes", done = true),
            ImportTask("t-untick", "To untick"),
            ImportTask("t-trash", "Back", subtasks = listOf(ImportTask("s-back", "Comes back"))),
            ImportTask("t-new", "New", done = true, subtasks = listOf(ImportTask("s-new", "New sub"))),
            name = "Renamed by the file",
        )

    @Test
    fun anImport() =
        undoable {
            beforeImport()
            val before = snapshot()

            val summary = roundTrip("import") { planning.importer.apply(laterFile()) }

            assertEquals(2, summary.tasksAdded)
            assertEquals(2, summary.tasksRestored)
            assertEquals(1, summary.dayTicks)
            assertEquals(1, summary.dayUnticks)
            writer.undo()
            assertEquals(before, snapshot())
            val index = planner.trash.index()
            assertEquals(1, index.groups().size, "the rows left in the trash are still one group with the others")
        }

    @Test
    fun anUndoneImportCanBeImportedAgain() =
        undoable {
            roundTrip("first import") { planning.importer.apply(importFile(ImportTask("t", "Task"))) }
            writer.undo()
            assertEquals(emptyList(), planner.trash.index().groups(), "nothing to show under Show deleted")

            val again = planning.importer.apply(importFile(ImportTask("t", "Task")))

            assertEquals(1, again.tasksAdded)
            assertEquals(1, again.projectsAdded)
            assertEquals(0, again.tasksRestored + again.projectsRestored)
        }

    @Test
    fun anImportOfThousandsOfRowsIsOneSmallStep() =
        undoable {
            val tasks = (1..3_000).map { ImportTask("t$it", "Task $it", notes = "n".repeat(200)) }
            val before = snapshot()

            planning.importer.apply(importFile(*tasks.toTypedArray()))
            val after = snapshot()

            val step =
                writer.history.state.value.undo
                    .single()
                    .step
            assertEquals(3_001, step.size)
            assertTrue(step.values.all { it is RowStep.Created && it.hidden.size <= 2 }, "new rows keep a stamp, not their text")
            assertEquals(ReplayResult.DONE, writer.undo())
            assertEquals(before, snapshot())
            assertEquals(ReplayResult.DONE, writer.redo())
            assertEquals(after, snapshot())
        }

    // ---------------- the history itself ----------------

    @Test
    fun aLongRunUndoesAndRedoesStepByStep() =
        undoable {
            val project = project("p")
            val states = mutableListOf(snapshot())

            suspend fun step(change: suspend () -> Unit) {
                t.clock.nowMs += 1_000
                change()
                states += snapshot()
            }
            var id = ""
            step { id = task("Task", start = "09:00", minutes = "30", project = project.id).id }
            step { planning.days.setStatus(id, THU, OccurrenceStatus.DONE) }
            step { planning.days.moveToDate(id, THU, FRI) }
            step { planner.items.delete(id) }
            step { planner.trash.restore(TrashRef(id)) }
            step { planner.projects.delete(project.id) }
            step { planner.trash.restore(TrashRef(project.id, true)) }
            step { planning.backlog.removeFromDay(id, FRI) }
            step { planning.backlog.addToDay(id, FRI) }
            step { planning.days.startTimer(id, FRI) }
            step { planner.items.delete(id) }

            for (i in states.lastIndex - 1 downTo 0) {
                t.clock.nowMs += 1_000
                assertEquals(ReplayResult.DONE, writer.undo(), "undo to $i")
                assertEquals(states[i], snapshot(), "state $i on the way back")
            }
            for (i in 1..states.lastIndex) {
                t.clock.nowMs += 1_000
                assertEquals(ReplayResult.DONE, writer.redo(), "redo to $i")
                assertEquals(states[i], snapshot(), "state $i on the way forward")
            }
            assertEquals(ReplayResult.NOTHING, writer.redo())
        }

    @Test
    fun aNewChangeClearsRedoAndAChangeOfNothingDoesNot() =
        undoable {
            val item = task("Task")
            planner.items.update(item.id) { it.copy(title = "Renamed") }
            writer.undo()
            assertTrue(writer.history.canRedo)

            planner.items.update(item.id) { it.copy(title = "Task") }
            assertTrue(writer.history.canRedo, "writing what is there is no change")

            planner.items.update(item.id) { it.copy(priority = 1) }
            assertFalse(writer.history.canRedo)
            assertEquals(ReplayResult.NOTHING, writer.redo())
        }

    @Test
    fun onlyTheLastFiftyChangesAreKept() =
        undoable {
            val item = task("0")
            (1..60).forEach { n -> planner.items.update(item.id) { it.copy(title = "$n") } }

            var undone = 0
            while (writer.undo() == ReplayResult.DONE) undone++

            assertEquals(UNDO_LIMIT, undone)
            assertEquals("10", planner.items.get(item.id)?.title)
        }

    @Test
    fun undoIsAnOrdinaryWriteInTheChangeLog() =
        undoable {
            val item = task("Task")
            planner.items.update(item.id) { it.copy(title = "Renamed", priority = 2) }
            val logged = planner.changes.all()

            writer.undo()

            val added = planner.changes.all().drop(logged.size)
            assertEquals(setOf("title", "priority"), added.map { it.key.field }.toSet())
            assertEquals(2, added.size)
            assertTrue(added.all { it.hlc > logged.last().hlc })
        }

    @Test
    fun aPurgeIsNotAStepAndAStepOnErasedRowsIsRefused() =
        undoable {
            val old = task("Old")
            val item = task("Task")
            planner.items.delete(old.id)
            planner.items.update(item.id) { it.copy(title = "Renamed") }
            writer.undo()
            val depth = writer.history.depth
            t.clock.nowMs += 31 * DAY_MS

            assertEquals(setOf(old.id), planner.trash.purge().items)

            assertEquals(depth, writer.history.depth)
            assertTrue(writer.history.canRedo, "an automatic write leaves redo alone")
            val logged = planner.changes.all()
            val now = snapshot()
            assertEquals(ReplayResult.REFUSED, writer.undo(), "the delete's row is gone")
            assertEquals(now, snapshot())
            assertEquals(logged, planner.changes.all(), "nothing was written")
            assertFalse(writer.history.canUndo, "the steps under it go too")
            assertTrue(writer.history.canRedo)
        }

    @Test
    fun aStepIsNotAppliedInPartOverALaterChangeFromElsewhere() =
        undoable {
            val a = task("A")
            val b = task("B")
            writer.asOneStep {
                planner.items.update(a.id) { it.copy(title = "A2") }
                planner.items.update(b.id) { it.copy(title = "B2") }
            }
            remote(b.id, "title", JsonPrimitive("From elsewhere"))
            val now = snapshot()

            assertEquals(ReplayResult.REFUSED, writer.undo())
            assertEquals(now, snapshot())
        }

    @Test
    fun aRedoIsNotAppliedOverALaterChangeFromElsewhere() =
        undoable {
            val a = task("A")
            planner.items.update(a.id) { it.copy(title = "A2") }
            writer.undo()
            remote(a.id, "title", JsonPrimitive("From elsewhere"))

            assertEquals(ReplayResult.REFUSED, writer.redo())
            assertEquals("From elsewhere", planner.items.get(a.id)?.title)
            assertFalse(writer.history.canRedo)
        }

    @Test
    fun anAddIsNotTakenBackFromUnderARowFromElsewhere() =
        undoable {
            val parent = task("Parent", date = null)
            remote("other", "title", JsonPrimitive("Their subtask"))
            remote("other", "parentId", JsonPrimitive(parent.id))

            assertEquals(ReplayResult.REFUSED, writer.undo())
            assertEquals("Parent", planner.items.get(parent.id)?.title)
        }

    private suspend fun Undoable.remote(
        itemId: String,
        field: String,
        value: JsonPrimitive,
    ) {
        t.clock.nowMs += 1_000
        val hlc = Hlc(t.clock.nowMs, 0, "peer")
        writer.applyRemote(listOf(Change("peer-$field-${t.clock.nowMs}", "peer", hlc, FieldKey("item", itemId, field), value)))
    }

    @Test
    fun anUndoneAddIsErasedByThePurgeLikeAnyDeletedRow() =
        undoable {
            val project = Commands.createProject(env, "Gone")
            val item = task("Gone too", project = project.id)
            writer.undo()
            writer.undo()
            t.clock.nowMs += 31 * DAY_MS

            val erased = planner.trash.purge()

            assertEquals(setOf(item.id), erased.items)
            assertEquals(setOf(project.id), erased.projects)
            assertEquals(ReplayResult.REFUSED, writer.redo())
        }

    @Test
    fun clearedHistoryIsGone() =
        undoable {
            task("Task")
            writer.history.clear()
            assertEquals(ReplayResult.NOTHING, writer.undo())
            assertFalse(writer.history.canRedo)
        }

    // ---------------- side effects ----------------

    private class Alarms :
        AlarmPort,
        ReminderRegistry {
        val set = mutableMapOf<String, Reminder>()
        private var saved = emptyList<Reminder>()

        override fun set(reminder: Reminder) {
            set[reminder.key] = reminder
        }

        override fun cancel(key: String) {
            set -= key
        }

        override fun setTopUp(at: Instant) = Unit

        override fun cancelTopUp() = Unit

        override fun load() = saved

        override fun save(reminders: List<Reminder>) {
            saved = reminders
        }
    }

    @Test
    fun remindersFollowUndoAndRedo() =
        undoable {
            val item = task("Task", start = "15:00", minutes = "30")
            val alarms = Alarms()
            val key = OccurrenceId.of(item.id, THU)

            suspend fun ringing(): Boolean {
                planning.reminders.reschedule(alarms, alarms)
                return key in alarms.set
            }
            planner.items.update(item.id) { it.copy(reminderMinutesBefore = 10) }
            assertTrue(ringing())
            writer.undo()
            assertFalse(ringing())
            writer.redo()
            assertTrue(ringing())
            planning.days.setStatus(item.id, THU, OccurrenceStatus.DONE)
            assertFalse(ringing())
            writer.undo()
            assertTrue(ringing())
        }
}
