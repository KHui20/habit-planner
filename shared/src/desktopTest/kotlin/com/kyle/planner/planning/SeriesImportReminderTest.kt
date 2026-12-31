package com.kyle.planner.planning

import com.kyle.planner.data.TestPlanner
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.Recurrence
import com.kyle.planner.domain.Schedule
import com.kyle.planner.importing.importFile
import com.kyle.planner.importing.projectJson
import com.kyle.planner.importing.taskJson
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.time.Instant

private val TODAY = LocalDate(2026, 12, 24)

/** T-035: a deleted day is left alone by reminders and by an import of the same item. */
class SeriesImportReminderTest {
    private val t = TestPlanner("a")
    private val planner = t.planner
    private val planning = Planning(planner)

    private class Alarms :
        AlarmPort,
        ReminderRegistry,
        ShownReminders {
        val set = mutableMapOf<String, Instant>()
        val shown = mutableListOf<String>()
        private var remembered = emptyList<Reminder>()

        override fun set(reminder: Reminder) {
            set[reminder.key] = reminder.fireAt
        }

        override fun cancel(key: String) {
            set.remove(key)
        }

        override fun setTopUp(at: Instant) = Unit

        override fun cancelTopUp() = Unit

        override fun load() = remembered

        override fun save(reminders: List<Reminder>) {
            remembered = reminders
        }

        override fun keys() = shown.toList()

        override fun dismiss(key: String) {
            shown.remove(key)
        }
    }

    @Test
    fun theAlarmsAndTheShownNotificationOfADeletedDayGo() =
        runBlocking {
            planner.items.create(
                Item(
                    "h",
                    ItemKind.HABIT,
                    "h",
                    defaultStartTime = LocalTime(12, 0),
                    defaultMinutes = 10,
                    reminderMinutesBefore = 0,
                ),
            )
            planner.schedules.create(Schedule("s", "h", Recurrence.Daily, TODAY))
            val fake = Alarms()
            planning.reminders.reschedule(fake, fake)
            assertEquals(true, "h:2026-12-24" in fake.set && "h:2026-12-25" in fake.set)
            fake.shown += "h:2026-12-24"

            planning.series.removeOne("h", TODAY)
            planning.reminders.reschedule(fake, fake)
            planning.reminders.dismissOutdated(fake)

            assertFalse("h:2026-12-24" in fake.set)
            assertEquals(true, "h:2026-12-25" in fake.set)
            assertEquals(emptyList(), fake.shown)

            planning.series.removeFollowing("h", LocalDate(2026, 12, 25))
            planning.reminders.reschedule(fake, fake)
            assertEquals(emptySet(), fake.set.keys)
        }

    @Test
    fun anImportOfTheSameItemLeavesADeletedDayDeleted() =
        runBlocking {
            fun file(done: Boolean) = importFile(projectJson("P", "P", taskJson("x", "X", if (done) """"done":true""" else "")))
            planning.importer.apply(file(done = false))
            val id =
                planner.items
                    .observeAll()
                    .first()
                    .single()
                    .id
            planner.schedules.create(Schedule("s", id, Recurrence.Daily, TODAY))
            planning.backlog.addToDay(id, TODAY)
            planning.series.removeOne(id, TODAY)
            val before = t.rows("occurrence")

            planning.importer.apply(file(done = true))
            planning.importer.apply(file(done = false))

            assertEquals(before, t.rows("occurrence"))
            assertEquals(
                emptyList(),
                planning.days
                    .day(TODAY)
                    .lines,
            )
        }
}
