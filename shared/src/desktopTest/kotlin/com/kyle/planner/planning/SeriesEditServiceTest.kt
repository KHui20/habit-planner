package com.kyle.planner.planning

import com.kyle.planner.data.ReplayResult
import com.kyle.planner.data.TestPlanner
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.Pinned
import com.kyle.planner.domain.Recurrence
import com.kyle.planner.domain.SeriesValues
import com.kyle.planner.importing.importFile
import com.kyle.planner.importing.projectJson
import com.kyle.planner.importing.taskJson
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.Commands
import com.kyle.planner.ui.model.QuickAddDraft
import com.kyle.planner.ui.model.RepeatDraft
import com.kyle.planner.ui.model.RepeatKind
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private fun date(day: Int) = LocalDate(2026, 12, day)

private val SEVEN = SeriesValues(start = Pinned(LocalTime(7, 0)))

private fun named(name: String) = SeriesValues(title = name)

/** T-036, D70: changes to a repeating item apply to one day, a day and later ones, or all. Today is 2026-12-24. */
class SeriesEditServiceTest {
    private class Device {
        val t = TestPlanner("d")
        val planner = t.planner
        val env = AppEnv(planner)
        val edits get() = env.planning.seriesEdits
        val days get() = env.planning.days

        /** A daily item at 09:00 that started on Monday the 21st. */
        suspend fun add(
            title: String = "Read",
            repeat: RepeatDraft = RepeatDraft(RepeatKind.DAILY),
            start: String = "09:00",
        ): Item = Commands.quickAdd(env, QuickAddDraft(title = title, kind = ItemKind.HABIT, repeat = repeat, start = start), date(21))

        suspend fun line(
            item: Item,
            day: Int,
        ): DayLine? = days.day(date(day)).lines.singleOrNull { it.item.id == item.id }

        suspend fun hours(
            item: Item,
            vararg on: Int,
        ) = on.map { line(item, it)?.start?.hour }

        suspend fun titles(
            item: Item,
            vararg on: Int,
        ) = on.map { line(item, it)?.item?.title }

        suspend fun shown(item: Item) = (21..27).filter { line(item, it) != null }

        suspend fun tick(
            item: Item,
            day: Int,
        ) = days.setStatus(item.id, date(day), OccurrenceStatus.DONE)

        suspend fun change(
            item: Item,
            day: Int,
            scope: SeriesScope,
            values: SeriesValues,
        ) = assertTrue(edits.change(item.id, date(day), scope, values))

        suspend fun rule(
            item: Item,
            day: Int,
            scope: SeriesScope,
            rule: Recurrence?,
        ) = edits.setRule(item.id, date(day), scope, rule)

        suspend fun master(item: Item) = planner.items.get(item.id)!!

        suspend fun undo() = assertEquals(ReplayResult.DONE, planner.writer.undo())

        suspend fun redo() = assertEquals(ReplayResult.DONE, planner.writer.redo())

        fun rows(table: String) = t.rows(table)
    }

    private fun device(block: suspend Device.() -> Unit) = runTest { Device().block() }

    @Test
    fun thisOneChangesThatDayOnlyAndOneUndoReversesIt() =
        device {
            val item = add()
            val before = rows("item") to rows("schedule")

            change(item, 24, SeriesScope.THIS_ONE, SEVEN)

            assertEquals(listOf(9, 7, 9), hours(item, 23, 24, 25))
            assertEquals(before, rows("item") to rows("schedule"))
            undo()
            assertEquals(listOf(9, 9, 9), hours(item, 23, 24, 25))
            redo()
            assertEquals(listOf(9, 7, 9), hours(item, 23, 24, 25))
        }

    @Test
    fun thisAndFollowingKeepsEarlierAndTickedDaysAndCoversDaysChangedOnTheirOwn() =
        device {
            val item = add()
            change(item, 26, SeriesScope.THIS_ONE, SeriesValues(start = Pinned(LocalTime(20, 0))))
            tick(item, 25)

            change(item, 24, SeriesScope.THIS_AND_FOLLOWING, SEVEN)

            assertEquals(listOf(9, 9, 9, 7, 9, 7, 7), hours(item, 21, 22, 23, 24, 25, 26, 27))
            assertEquals(LocalTime(7, 0), master(item).defaultStartTime)
            undo()
            assertEquals(listOf(9, 9, 20, 9), hours(item, 23, 24, 26, 27))
            assertEquals(LocalTime(9, 0), master(item).defaultStartTime)
        }

    @Test
    fun allChangesEveryUntickedDayBeforeAndAfter() =
        device {
            val item = add()
            tick(item, 22)
            change(item, 23, SeriesScope.THIS_ONE, SeriesValues(start = Pinned(LocalTime(20, 0))))
            change(item, 25, SeriesScope.THIS_AND_FOLLOWING, SeriesValues(start = Pinned(LocalTime(18, 0))))

            change(item, 24, SeriesScope.ALL, SEVEN)

            assertEquals(listOf(7, 9, 7, 7, 7, 7), hours(item, 21, 22, 23, 24, 25, 26))
        }

    @Test
    fun aTickedDayAskedAboutKeepsItsTimeWhileLaterOnesChange() =
        device {
            val item = add()
            tick(item, 24)

            change(item, 24, SeriesScope.THIS_AND_FOLLOWING, SEVEN)

            assertEquals(listOf(9, 9, 7), hours(item, 23, 24, 25))
        }

    @Test
    fun theListShowsTheNewestNameAndThisOneNeverChangesIt() =
        device {
            val item = add()
            change(item, 25, SeriesScope.THIS_ONE, named("Novel"))
            assertEquals(listOf("Read", "Novel", "Read"), titles(item, 24, 25, 26))
            assertEquals("Read", master(item).title)

            change(item, 24, SeriesScope.THIS_AND_FOLLOWING, named("Study"))

            assertEquals(listOf("Read", "Read", "Study", "Study", "Study"), titles(item, 21, 23, 24, 25, 26))
            assertEquals("Study", master(item).title)
        }

    @Test
    fun severalChangesFromDifferentDaysStackUp() =
        device {
            val item = add()
            change(item, 24, SeriesScope.THIS_AND_FOLLOWING, named("B"))
            change(item, 26, SeriesScope.THIS_AND_FOLLOWING, named("C"))
            assertEquals(listOf("Read", "B", "B", "C"), titles(item, 23, 24, 25, 26))

            change(item, 22, SeriesScope.THIS_AND_FOLLOWING, named("D"))
            assertEquals(listOf("Read", "D", "D", "D"), titles(item, 21, 22, 24, 26))

            change(item, 26, SeriesScope.ALL, named("E"))
            assertEquals(listOf("E", "E", "E", "E"), titles(item, 21, 22, 24, 26))
        }

    @Test
    fun differentFieldsChangedFromDifferentDaysDoNotWipeEachOther() =
        device {
            val item = add()
            change(item, 24, SeriesScope.THIS_AND_FOLLOWING, SEVEN)
            change(item, 26, SeriesScope.THIS_AND_FOLLOWING, named("Study"))
            change(item, 25, SeriesScope.THIS_ONE, SeriesValues(notes = "one day"))

            assertEquals(listOf(9, 7, 7, 7), hours(item, 23, 24, 25, 26))
            assertEquals(listOf("Read", "Read", "Read", "Study"), titles(item, 23, 24, 25, 26))
            assertEquals(listOf("", "one day", ""), listOf(24, 25, 26).map { line(item, it)!!.item.notes })
        }

    @Test
    fun aClearedStartTimeAndReminderAreKeptAsNone() =
        device {
            val item = add()
            planner.items.update(item.id) { it.copy(reminderMinutesBefore = 10) }

            change(item, 24, SeriesScope.THIS_AND_FOLLOWING, SeriesValues(start = Pinned(null)))
            change(item, 26, SeriesScope.THIS_ONE, SeriesValues(reminder = Pinned(null)))

            assertEquals(listOf(9, null, null), hours(item, 23, 24, 25))
            assertEquals(listOf(10, 10, null, 10), listOf(23, 25, 26, 27).map { line(item, it)!!.item.reminderMinutesBefore })
        }

    @Test
    fun aReminderOfOneDayOrOnePeriodRingsAlthoughTheItemHasNoneElsewhere() =
        device {
            val item = add()
            change(item, 25, SeriesScope.THIS_ONE, SeriesValues(reminder = Pinned(5)))
            assertNull(master(item).reminderMinutesBefore)
            val data = PlanningStore(planner).loadAll()

            val upcoming = Reminders.upcoming(data, t.clock.now(), TimeZone.UTC)

            assertEquals(listOf(date(25)), upcoming.map { it.date })
            assertEquals(Instant.parse("2026-12-25T08:55:00Z"), upcoming.single().fireAt)
        }

    @Test
    fun aMovedDayTakesItsOwnValuesAlong() =
        device {
            val item = add(repeat = RepeatDraft(RepeatKind.WEEKDAYS, weekdays = setOf(DayOfWeek.THURSDAY)))
            change(item, 24, SeriesScope.THIS_ONE, SeriesValues(title = "Novel", target = Pinned(40)))

            days.moveToDate(item.id, date(24), date(26))

            val moved = line(item, 26)!!
            assertEquals("Novel", moved.item.title)
            assertEquals(40, moved.item.targetMinutes)
        }

    @Test
    fun aDayDeletedAndRestoredKeepsItsValuesButANewLineThereDoesNot() =
        device {
            val item = add()
            change(item, 25, SeriesScope.THIS_ONE, named("Novel"))
            env.planning.series.removeOne(item.id, date(25))
            assertNull(line(item, 25))

            env.planning.series.restore(item.id, date(25))

            assertEquals("Novel", line(item, 25)?.item?.title)
        }

    @Test
    fun deletingFromADayStillRestoresAfterTheSeriesWasSplitEarlier() =
        device {
            val item = add()
            env.planning.series.removeFollowing(item.id, date(26))
            change(item, 23, SeriesScope.THIS_AND_FOLLOWING, SEVEN)
            assertEquals(listOf(21, 22, 23, 24, 25), shown(item))

            env.planning.series.restore(item.id, date(26))

            assertEquals((21..27).toList(), shown(item))
            assertEquals(listOf(9, 7, 7), hours(item, 22, 23, 27))
        }

    @Test
    fun aDayDeletedOnItsOwnStaysDeletedThroughSeriesChanges() =
        device {
            val item = add()
            env.planning.series.removeOne(item.id, date(25))

            change(item, 23, SeriesScope.ALL, SEVEN)
            rule(item, 23, SeriesScope.ALL, Recurrence.Daily)
            rule(item, 23, SeriesScope.THIS_AND_FOLLOWING, Recurrence.Weekdays(DayOfWeek.entries.take(5).toSet()))

            assertNull(line(item, 25))
        }

    @Test
    fun aNewRepeatFromADayKeepsEarlierDaysAndTickedOnes() =
        device {
            val item = add()
            change(item, 27, SeriesScope.THIS_ONE, named("Novel"))
            tick(item, 25)
            days.setStatus(item.id, date(26), OccurrenceStatus.SKIPPED)

            rule(item, 24, SeriesScope.THIS_AND_FOLLOWING, Recurrence.Weekdays(setOf(DayOfWeek.THURSDAY)))

            assertEquals(listOf(21, 22, 23, 24, 25), shown(item))
            assertNull(line(item, 28))
            assertTrue(line(item, 31) != null)
            undo()
            assertEquals((21..27).toList(), shown(item))
            assertEquals("Novel", line(item, 27)?.item?.title)
        }

    @Test
    fun aNewRepeatForAllAppliesToEarlierDaysToo() =
        device {
            val item = add()

            rule(item, 24, SeriesScope.ALL, Recurrence.Weekdays(setOf(DayOfWeek.THURSDAY)))

            assertEquals(listOf(24), shown(item))
        }

    @Test
    fun onceFromADayEndsTheSeriesThereAndForAllLeavesOnlyTickedDays() =
        device {
            val item = add()
            tick(item, 22)

            rule(item, 24, SeriesScope.THIS_AND_FOLLOWING, null)
            assertEquals(listOf(21, 22, 23), shown(item))
            undo()

            rule(item, 24, SeriesScope.ALL, null)
            assertEquals(listOf(22), shown(item))
        }

    @Test
    fun aNewStartTimeCascadesOnItsOwnDayOnly() =
        device {
            val item = add()
            val other = add("Gym", start = "10:00")
            val cascade = env.planning.timeline
            cascade.setCascade(date(24), true)
            planner.items.update(item.id) { it.copy(defaultMinutes = 60) }

            change(item, 24, SeriesScope.THIS_AND_FOLLOWING, SeriesValues(start = Pinned(LocalTime(9, 30))))

            assertEquals(listOf(10, 10), hours(other, 25, 26))
            assertEquals(LocalTime(10, 30), line(other, 24)?.start)
        }

    @Test
    fun itemsWithoutARepeatAreNotTouchedByTheEngine() =
        device {
            val once = Commands.quickAdd(env, QuickAddDraft(title = "Once", start = "09:00"), date(24))
            env.planning.timeline.setTimeFrame(once.id, date(24), LocalTime(11, 0), 30)

            assertEquals(11, line(once, 24)?.start?.hour)
            assertTrue(rows("schedule").isEmpty())
        }

    @Test
    fun anImportSpeaksForTheWholeSeriesAndAnUnchangedOneLeavesItAlone() =
        device {
            fun file(name: String) = importFile(projectJson("P", "P", taskJson("t", name)))
            env.planning.importer.apply(file("From file"))
            val item =
                planner.items
                    .observeAll()
                    .first()
                    .single { it.title == "From file" }
            Commands.setRepeat(env, item.id, RepeatDraft(RepeatKind.DAILY), date(21))
            change(item, 23, SeriesScope.THIS_ONE, named("Mine"))
            change(item, 25, SeriesScope.THIS_AND_FOLLOWING, named("Later"))

            env.planning.importer.apply(file("Later"))
            assertEquals(listOf("From file", "Mine", "Later"), titles(item, 22, 23, 25))

            env.planning.importer.apply(file("Renamed"))
            assertEquals(listOf("Renamed", "Renamed", "Renamed"), titles(item, 22, 23, 25))
        }
}
