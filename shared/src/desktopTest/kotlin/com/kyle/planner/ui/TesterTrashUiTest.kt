@file:Suppress("FunctionNaming", "MagicNumber")
@file:OptIn(ExperimentalTestApi::class)

package com.kyle.planner.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.kyle.planner.data.JvmDriverFactory
import com.kyle.planner.data.Planner
import com.kyle.planner.data.TestClock
import com.kyle.planner.data.TrashRef
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.Project
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.Commands
import com.kyle.planner.ui.model.QuickAddDraft
import com.kyle.planner.ui.model.RepeatDraft
import com.kyle.planner.ui.model.RepeatKind
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

private const val DAY_MS = 86_400_000L

/** Any text or description on screen that names one of the hidden rows (all their titles hold "ghost"). */
private val ghost =
    SemanticsMatcher("mentions a ghost") { node ->
        val texts =
            node.config
                .getOrNull(SemanticsProperties.Text)
                .orEmpty()
                .map { it.text } +
                node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        texts.any { it.contains("ghost", ignoreCase = true) }
    }

/** Tester (T-022) on screen. */
class TesterTrashUiTest {
    /** A live task with a deleted sub-task, a deleted timed task, a deleted habit, a deleted project and a moved line. */
    private fun Phone.hauntedApp(): List<String> =
        data {
            val project = Project("gp", "ghostproject", sortKey = "V")
            planner.projects.create(project)
            Commands.quickAdd(this, QuickAddDraft(title = "ghost in project", projectId = "gp"), THU)
            val live = Commands.quickAdd(this, QuickAddDraft(title = "Alive"), THU)
            val sub = Commands.addSubtask(this, live, "ghostsub")
            planning.backlog.addToDay(sub.id, THU)
            val timed = Commands.quickAdd(this, QuickAddDraft(title = "ghost timed", start = "09:00"), THU)
            val daily = RepeatDraft(RepeatKind.DAILY)
            val habit = Commands.quickAdd(this, QuickAddDraft(title = "ghost habit", kind = ItemKind.HABIT, repeat = daily), THU)
            val moved = Commands.quickAdd(this, QuickAddDraft(title = "Wandering", start = "14:00"), THU)
            planning.days.moveToDate(moved.id, THU, uiDay(1))
            planner.items.delete(sub.id)
            planner.items.delete(timed.id)
            planner.items.delete(habit.id)
            planner.projects.delete("gp")
            listOf(live.id, moved.id, timed.id)
        }

    private fun Phone.assertNoGhost(where: String) {
        ui.waitForIdle()
        assertFalse(exists(ghost), "a deleted row is named on $where")
    }

    @Test
    fun withTheSwitchesOffNothingDeletedOrMovedIsNamedAnywhere() =
        onPhone {
            val (live, moved) = hauntedApp()
            awaitTag(RowTags.row(live))
            assertNoGhost("Today")
            assertFalse(exists(hasTestTag(RowTags.row(moved))) || exists(hasText("Undo move")) || exists(hasText("Deleted")))
            nextDay()
            awaitTag(RowTags.row(moved))
            assertNoGhost("tomorrow")
            previousDay()
            tap(RowTags.row(live))
            awaitTag(UiTags.DETAIL_MENU)
            assertNoGhost("the item page of the parent")
            tap(UiTags.BACK)
            tap(UiTags.NAV_PLAN)
            awaitTag(UiTags.FAB)
            assertNoGhost("Plan")
            tap(UiTags.NAV_STATS)
            awaitTag(UiTags.stat("Today"))
            assertNoGhost("Stats")
            tap(UiTags.NAV_TODAY)
            tap(CalendarTags.MODE_CALENDAR)
            tap(CalendarTags.calendarView("MONTH"))
            awaitTag(CalendarTags.monthCell(THU))
            assertNoGhost("the month")
            tap(CalendarTags.calendarView("WEEK"))
            awaitTag(CalendarTags.weekAllDay(THU))
            assertNoGhost("the week")
            assertFalse(exists(hasTestTag(CalendarTags.ghostChip(moved, THU))))
            tap(CalendarTags.calendarView("DAY"))
            // the Day view is a grid (D68); only it has tick boxes with a date
            awaitTag(CalendarTags.tick(live, THU))
            assertNoGhost("the day view")
            val movedLine = listOf(CalendarTags.ghostChip(moved, THU), CalendarTags.allDayChip(moved, THU), CalendarTags.block(moved, THU))
            assertFalse(movedLine.any { exists(hasTestTag(it)) } || exists(hasTestTag(CalendarTags.tick(moved, THU))))
            assertFalse(listOf("Deleted", "(Deleted)", "Moved", "Wandering").any { exists(hasText(it, substring = true)) })
        }

    @Test
    fun theSwitchesShowThemAreRememberedAcrossARestartAndWriteNothingToSync() =
        onPhone(keepPrefs = true) {
            val (live, moved, timed) = hauntedApp()
            awaitTag(RowTags.row(live))
            val log = data { planner.changes.all().size }
            toggle(UiTags.SHOW_DELETED)
            toggle(UiTags.SHOW_MOVED)
            assertEquals(log, data { planner.changes.all().size }, "a switch wrote to the change log")
            awaitTag(RowTags.deleted(timed))
            awaitTag(RowTags.row(moved))

            restart()
            awaitTag(RowTags.deleted(timed))
            awaitTag(RowTags.row(moved))
            tap(UiTags.NAV_SETTINGS)
            awaitTag(UiTags.SHOW_DELETED)
            ui.onNodeWithTag(UiTags.SHOW_DELETED).assertIsOn()
            ui.onNodeWithTag(UiTags.SHOW_MOVED).assertIsOn()
            tap(UiTags.SHOW_DELETED)
            tap(UiTags.SHOW_MOVED)
            restart()
            awaitTag(RowTags.row(live))
            assertNoGhost("Today after switching back off")
            tap(UiTags.NAV_SETTINGS)
            awaitTag(UiTags.SHOW_DELETED)
            ui.onNodeWithTag(UiTags.SHOW_DELETED).assertIsOff()
            ui.onNodeWithTag(UiTags.SHOW_MOVED).assertIsOff()
        }

    @Test
    fun aRowUnderADeletedProjectAsksForTheProjectFirstAndThenComesBack() =
        onPhone {
            val id =
                data {
                    planner.projects.create(Project("gp", "Home", sortKey = "V"))
                    val early = Commands.quickAdd(this, QuickAddDraft(title = "Early", projectId = "gp"), THU)
                    Commands.quickAdd(this, QuickAddDraft(title = "Late", projectId = "gp"), THU)
                    planner.items.delete(early.id)
                    planner.projects.delete("gp")
                    early.id
                }
            toggle(UiTags.SHOW_DELETED)
            // from the day's own list
            tap(RowTags.restore(id))
            awaitText("Restore “Home” first")
            assertNull(data { planner.items.get(id) })

            tap(UiTags.NAV_PLAN)
            tap(RowTags.restore("gp"))
            awaitText("Restored project “Home” with 1 task")
            assertNull(data { planner.items.get(id) }, "the task deleted on its own stays deleted")
            tap(RowTags.restore(id))
            awaitText("Restored “Early”")
            assertNotNull(data { planner.items.get(id) })
        }

    /**
     * Rows titled "ghost…" with logged time and without, deleted (the sub-task, habit and loose task with their project,
     * the moved one alone), plus a live task whose id is returned.
     */
    private fun Phone.loggedGhosts(later: LocalDate): String =
        data {
            planner.projects.create(Project("gp", "ghostproject", sortKey = "V"))
            val alive = Commands.quickAdd(this, QuickAddDraft(title = "Alive"), THU)
            Commands.quickAdd(this, QuickAddDraft(title = "ghostloose", projectId = "gp"), THU)
            val parent = Commands.quickAdd(this, QuickAddDraft(title = "ghostparent", projectId = "gp"), THU)
            val sub = Commands.addSubtask(this, parent, "ghostsub")
            planning.backlog.addToDay(sub.id, THU)
            val daily = RepeatDraft(RepeatKind.DAILY)
            val habit =
                Commands.quickAdd(
                    this,
                    QuickAddDraft(title = "ghosthabit", kind = ItemKind.HABIT, projectId = "gp", repeat = daily),
                    THU,
                )
            val moved = Commands.quickAdd(this, QuickAddDraft(title = "ghostmoved", start = "14:00"), THU)
            for (id in listOf(sub.id, habit.id, moved.id)) planning.timeLog.logTime(id, THU, 11)
            // dates that Stats' last seven days will still cover once the rows are erased
            for (id in listOf(sub.id, habit.id)) planning.timeLog.logTime(id, later, 13)
            planning.days.moveToDate(moved.id, THU, uiDay(1))
            planner.items.delete(moved.id)
            planner.projects.delete("gp")
            alive.id
        }

    /** D57 on the phone: what the purge leaves of erased rows with logged time is named in Stats and nowhere else. */
    @Test
    fun whatIsErasedWithLoggedTimeIsNamedInStatsAndNowhereElse() =
        onPhone(keepPrefs = true) {
            val later = uiDay(31)
            val live = loggedGhosts(later)
            awaitTag(RowTags.row(live))
            toggle(UiTags.SHOW_DELETED)
            toggle(UiTags.SHOW_MOVED)
            // control: before the purge the same look does find them
            await(ghost, "the deleted rows before the purge")
            clock.nowMs += 31 * DAY_MS
            restart()
            awaitTag(UiTags.NAV_TODAY)
            assertEquals(emptyList(), data { planner.trash.index().groups() })

            assertNoGhost("Today")
            tap(UiTags.FAB)
            assertNoGhost("quick add")
            restart()
            awaitTag(UiTags.NAV_TODAY)
            tap(UiTags.NAV_PLAN)
            awaitTag(UiTags.FAB)
            assertNoGhost("Plan")
            assertFalse(exists(hasText("Deleted", substring = true)), "Plan still has a deleted section")
            tap(UiTags.NAV_STATS)
            awaitText("ghostsub")
            awaitText("ghosthabit")
            for (gone in listOf("ghostloose", "ghostparent", "ghostmoved", "ghostproject", "Deleted item")) {
                assertFalse(exists(hasText(gone, substring = true)), "Stats names $gone")
            }
            tap(UiTags.NAV_TODAY)
            tap(CalendarTags.MODE_CALENDAR)
            tap(CalendarTags.calendarView("MONTH"))
            awaitTag(CalendarTags.monthCell(later))
            assertNoGhost("the month")
            tap(CalendarTags.calendarView("WEEK"))
            awaitTag(CalendarTags.weekAllDay(later))
            assertNoGhost("the week")
            tap(CalendarTags.calendarView("DAY"))
            assertNoGhost("the day view")
            // back to the day one was moved to, and the day the erased rows had their lines
            repeat(30) { previousDay() }
            assertNoGhost("the day view of the move's target")
            previousDay()
            assertNoGhost("the day view of the erased lines")
        }

    /**
     * D55 as it happens on the phone: a released v2 database (one device) with an old delete is upgraded at first start;
     * the backup taken before the upgrade still holds the row, the upgraded database does not.
     */
    @Test
    fun anUpgradedSingleDeviceDatabaseLosesOldDeletesAtFirstStartAfterTheBackup() =
        runDesktopComposeUiTest(width = 420, height = 900) {
            val dir = Files.createTempDirectory("upgrade")
            val file = dir.resolve("planner.db")
            Files.write(file, requireNotNull(javaClass.classLoader.getResource("golden/v2/planner.db")).readBytes())

            fun query(
                name: String,
                sql: String,
            ): List<String> =
                DriverManager.getConnection("jdbc:sqlite:${dir.resolve(name)}").use { connection ->
                    connection.createStatement().use { statement ->
                        if (sql.startsWith("DELETE")) {
                            statement.executeUpdate(sql)
                            emptyList()
                        } else {
                            val result = statement.executeQuery(sql)
                            buildList { while (result.next()) add(result.getString(1)) }
                        }
                    }
                }
            query("planner.db", "DELETE FROM peer_cursor")
            query("planner.db", "DELETE FROM change_log WHERE device_id <> (SELECT device_id FROM meta)")
            val entries = query("planner.db", "SELECT id FROM time_entry ORDER BY id")
            assertEquals(listOf("binned"), query("planner.db", "SELECT id FROM item WHERE deleted = 1"))
            val clockOfDelete = "SELECT substr(hlc, 1, 15) FROM field_clock WHERE entity_id = 'binned' AND field = 'deleted'"
            val deletedAt = query("planner.db", clockOfDelete)
            val clock = TestClock(deletedAt.single().toLong() + 31 * DAY_MS)
            var env: AppEnv? = null

            setContent {
                App {
                    val planner = Planner(JvmDriverFactory(file).create(), clock, { TimeZone.UTC })
                    AppEnv(planner, { TimeZone.UTC }).also { env = it }
                }
            }
            waitUntil("the app is shown", 20_000) {
                onAllNodes(hasTestTag(UiTags.NAV_TODAY)).fetchSemanticsNodes().isNotEmpty()
            }

            assertNotNull(env)
            assertEquals(emptyList(), query("planner.db", "SELECT id FROM item WHERE id = 'binned'"))
            assertEquals(listOf("binned"), query("planner.db.bak-v2", "SELECT id FROM item WHERE deleted = 1"))
            assertEquals(listOf("2"), query("planner.db.bak-v2", "PRAGMA user_version"))
            assertEquals(entries, query("planner.db", "SELECT id FROM time_entry ORDER BY id"))
            assertNull(
                kotlinx.coroutines.runBlocking {
                    env!!
                        .planner.trash
                        .index()
                        .rootOf(TrashRef("binned"))
                },
            )
        }
}
