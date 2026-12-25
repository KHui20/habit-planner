@file:OptIn(ExperimentalTestApi::class)

package com.kyle.planner.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.kyle.planner.data.JvmDriverFactory
import com.kyle.planner.data.Planner
import com.kyle.planner.data.TestClock
import com.kyle.planner.data.TrashRef
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.Commands
import com.kyle.planner.ui.model.FileDevicePrefs
import com.kyle.planner.ui.model.QuickAddDraft
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val DAY_MS = 86_400_000L

/** T-022 on screen: what is hidden by default, the two switches, Restore, Undo move and the purge at start. */
class TrashUiTest {
    private fun Phone.add(
        title: String,
        start: String = "",
    ) = data { Commands.quickAdd(this, QuickAddDraft(title = title, start = start), THU) }

    private fun Phone.switchOn(tag: String) {
        tap(UiTags.NAV_SETTINGS)
        tap(tag)
    }

    @Test
    fun aDeletedTaskIsHiddenUntilShowDeletedAndRestoreBringsItBack() =
        onPhone {
            val task = add("Doomed")
            tap(RowTags.row(task.id))
            tap(UiTags.DETAIL_MENU)
            tap(UiTags.option("Delete…"))
            awaitText("Logged time stays in stats")
            tapText("Delete")
            awaitTag(UiTags.FIRST_HINT)
            assertFalse(exists(hasText("Deleted")))

            tap(UiTags.NAV_SETTINGS)
            awaitTag(UiTags.SHOW_DELETED)
            ui.onNodeWithTag(UiTags.SHOW_DELETED).assertIsOff()
            ui.onNodeWithTag(UiTags.SHOW_MOVED).assertIsOff()
            tap(UiTags.SHOW_DELETED)
            tap(UiTags.NAV_TODAY)
            awaitTag(RowTags.deleted(task.id))
            tap(RowTags.restore(task.id))

            awaitTag(RowTags.row(task.id))
            awaitText("Restored “Doomed”")
            awaitGone(hasTestTag(RowTags.deleted(task.id)))
        }

    @Test
    fun thePlanListsADeletedSubtreeAndRestoreBringsAllOfItBack() =
        onPhone {
            val parent = data { Commands.quickAdd(this, QuickAddDraft(title = "Parent", placeOnDay = false), THU) }
            val child = data { Commands.addSubtask(this, parent, "Child") }
            data { planner.items.delete(parent.id) }
            tap(UiTags.NAV_PLAN)
            awaitTag(UiTags.FAB)
            assertFalse(exists(hasTestTag(RowTags.deleted(parent.id))))

            switchOn(UiTags.SHOW_DELETED)
            tap(UiTags.NAV_PLAN)
            awaitTag(RowTags.deleted(parent.id))
            awaitTag(RowTags.deleted(child.id))
            assertFalse(exists(hasTestTag(RowTags.restore(child.id))), "one Restore for what went together")
            tap(RowTags.restore(parent.id))

            awaitTag(UiTags.node(parent.id))
            awaitText("with 1 subtask")
            assertNotNull(data { planner.items.get(child.id) })
        }

    @Test
    fun movedLinesAreHiddenUntilShowMoved() =
        onPhone {
            val task = add("Later")
            tap(RowTags.tomorrow(task.id))
            awaitGone(hasTestTag(RowTags.row(task.id)))
            assertFalse(exists(hasText("Undo move")))

            switchOn(UiTags.SHOW_MOVED)
            tap(UiTags.NAV_TODAY)
            awaitTag(RowTags.row(task.id))
            tapText("Undo move")

            awaitTag(RowTags.tomorrow(task.id))
            assertEquals(
                1,
                data {
                    planning.days
                        .day(THU)
                        .lines.size
                },
            )
        }

    @Test
    fun theCalendarShowsMovedAndDeletedChipsOnlyWhenAsked() =
        onPhone {
            val moved = add("Moved one", start = "09:00")
            val gone = add("Gone one")
            data {
                planning.days.moveToDate(moved.id, THU, uiDay(1))
                planner.items.delete(gone.id)
            }
            val movedChip = CalendarTags.ghostChip(moved.id, THU)
            val goneChip = CalendarTags.ghostChip(gone.id, THU)
            tap(CalendarTags.MODE_CALENDAR)
            tap(CalendarTags.calendarView("WEEK"))
            awaitTag(CalendarTags.block(moved.id, uiDay(1)))
            assertFalse(exists(hasTestTag(movedChip)) || exists(hasTestTag(goneChip)))

            switchOn(UiTags.SHOW_MOVED)
            tap(UiTags.SHOW_DELETED)
            tap(UiTags.NAV_TODAY)
            awaitTag(movedChip)
            tap(goneChip)
            tapText("Restore")
            awaitTag(CalendarTags.allDayChip(gone.id, THU))
            tap(movedChip)
            tapText("Undo move")
            awaitTag(CalendarTags.block(moved.id, THU))
            awaitGone(hasTestTag(movedChip))
        }

    @Test
    fun whatWasDeletedThirtyDaysAgoIsGoneAfterTheNextStart() =
        onPhone {
            val task = add("Old")
            data {
                planning.timeLog.logTime(task.id, THU, 12)
                // a day that is still within Stats' last seven after the erase
                planning.timeLog.logTime(task.id, THU.plus(31, DateTimeUnit.DAY), 3)
                planner.items.delete(task.id)
            }
            clock.nowMs += 29 * DAY_MS
            restart()
            awaitTag(UiTags.NAV_TODAY)
            assertEquals(TrashRef(task.id), data { planner.trash.index().rootOf(TrashRef(task.id)) })

            clock.nowMs += 2 * DAY_MS
            restart()
            awaitTag(UiTags.NAV_TODAY)
            assertNull(data { planner.trash.index().rootOf(TrashRef(task.id)) })
            assertEquals(12, data { planning.stats.summary(THU, THU).minutes })
            // D57: what was erased with time logged is still named in Stats
            tap(UiTags.NAV_STATS)
            awaitText("Old")
        }

    @Test
    fun aPurgeThatFailsDoesNotStopTheAppFromStarting() =
        runDesktopComposeUiTest(width = 420, height = 900) {
            val clock = TestClock(UI_NOW)
            val driver = JvmDriverFactory(Files.createTempDirectory("purge").resolve("planner.db")).create()
            var ids = 0
            val env = AppEnv(Planner(driver, clock, { TimeZone.UTC }, ids = { "id-${++ids}" }), { TimeZone.UTC })
            val task =
                runBlocking {
                    Commands.quickAdd(env, QuickAddDraft(title = "Old"), THU).also { env.planner.items.delete(it.id) }
                }
            driver.execute(null, "CREATE TRIGGER boom BEFORE DELETE ON item BEGIN SELECT RAISE(ABORT, 'boom'); END", 0)
            clock.nowMs += 40 * DAY_MS

            setContent { App { env } }

            waitUntil("the app is shown", 15_000) {
                onAllNodes(hasTestTag(UiTags.NAV_TODAY)).fetchSemanticsNodes().isNotEmpty()
            }
            assertNotNull(
                runBlocking {
                    env.planner.trash
                        .index()
                        .rootOf(TrashRef(task.id))
                },
            )
            driver.close()
        }

    @Test
    fun theSwitchesAreOffUntilSetAndAreKeptOnThisDevice() {
        val file = Files.createTempDirectory("prefs").resolve(FileDevicePrefs.FILE_NAME)
        val prefs = FileDevicePrefs(file)
        assertFalse(prefs.showDeleted)
        assertFalse(prefs.showMoved)
        prefs.hiddenProjects = setOf("p")
        prefs.showMoved = true

        val again = FileDevicePrefs(file)

        assertTrue(again.showMoved)
        assertFalse(again.showDeleted)
        assertEquals(setOf("p"), again.hiddenProjects)
        again.showMoved = false
        assertFalse(FileDevicePrefs(file).showMoved)
    }
}
