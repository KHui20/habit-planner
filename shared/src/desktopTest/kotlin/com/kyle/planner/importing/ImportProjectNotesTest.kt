package com.kyle.planner.importing

import com.kyle.planner.data.TestPlanner
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.planning.Planning
import com.kyle.planner.planning.PlanningStore
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.Commands
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 2026-12-24, the day of [TestPlanner.START_MS]. */
private val TODAY = LocalDate(2026, 12, 24)
private val TOMORROW = LocalDate(2026, 12, 25)

/** D49 (project notes), D50 (an absent field keeps the app's value), and skip / unskip after an import. */
class ImportProjectNotesTest {
    private val t = TestPlanner("a")
    private val planner get() = t.planner
    private val planning = Planning(planner)
    private val env = AppEnv(planner, { TimeZone.UTC })

    private suspend fun apply(f: ImportFile) = planning.importer.apply(f)

    private suspend fun project() =
        planner.projects
            .observeAll()
            .first()
            .single()

    /** A file with one project whose "notes" is [notes] as JSON; null leaves the key out. */
    private fun withNotes(notes: String?): ImportFile {
        val field = if (notes == null) "" else ""","notes":$notes"""
        return importFile("""{"externalId":"P","name":"P"$field}""")
    }

    @Test
    fun projectNotesAreStoredUpdatedKeptWhenAbsentAndCleared() =
        runBlocking {
            assertEquals(ImportSummary(projectsAdded = 1), apply(withNotes(""""line1\nline2"""")))
            assertEquals("line1\nline2", project().notes)

            assertEquals(ImportSummary(unchanged = 1), apply(withNotes(null)))
            assertEquals("line1\nline2", project().notes)

            val preview = planning.importer.preview(withNotes(""""new""""))
            assertEquals(ImportSummary(projectsUpdated = 1), preview)
            assertEquals(preview, apply(withNotes(""""new"""")))
            assertEquals("new", project().notes)
            val changes = t.rows("change_log")
            assertTrue(apply(withNotes(""""new"""")).changesNothing)
            assertEquals(changes, t.rows("change_log"))

            assertEquals(ImportSummary(projectsUpdated = 1), apply(withNotes("null")))
            assertEquals("", project().notes)
            assertTrue(apply(withNotes("\"\"")).changesNothing)
        }

    @Test
    fun aProjectWithoutNotesLogsNone() =
        runBlocking {
            apply(withNotes(""""""""))
            assertNull(project().notes)
            assertTrue(apply(withNotes("null")).changesNothing)
            Commands.editProject(env, project().id, "Renamed", 0, "")
            assertNull(project().notes)
            assertTrue(t.rows("change_log").none { "notes" in it })
        }

    @Test
    fun notesEditedInTheAppAreSyncedAndTheFileWinsOnlyWhereItSaysSomething() =
        runBlocking {
            apply(withNotes(null))
            Commands.editProject(env, project().id, "P", 0, "mine")
            assertEquals("mine", project().notes)
            // a rename without notes leaves them
            Commands.editProject(env, project().id, "Other", 0)
            assertEquals("mine", project().notes)
            apply(withNotes(null))
            assertEquals("P" to "mine", project().name to project().notes)

            val other = TestPlanner("b")
            other.planner.writer.applyRemote(planner.changes.all())
            assertEquals(t.rows("project"), other.rows("project"))

            apply(withNotes(""""theirs""""))
            assertEquals("theirs", project().notes)
        }

    @Test
    fun skippingAndUnskippingADayKeepsWhatTheImportStated() =
        runBlocking {
            val done = importFile(projectJson("P", "P", taskJson("A", "A", """"done":true""")))
            apply(done)
            val id =
                planner.items
                    .observeAll()
                    .first()
                    .single()
                    .id

            suspend fun stated() = planner.items.get(id)?.doneOverride

            planning.backlog.addToDay(id, TODAY)
            planning.backlog.addToDay(id, TOMORROW)
            planning.days.setStatus(id, TODAY, OccurrenceStatus.SKIPPED)
            assertEquals(true, stated())
            planning.days.setStatus(id, TODAY, OccurrenceStatus.OPEN)
            assertEquals(true, stated())
            assertTrue(apply(done).changesNothing)

            // a tick, and an untick of that tick, still replace it
            planning.days.setStatus(id, TODAY, OccurrenceStatus.DONE)
            planning.days.setStatus(id, TODAY, OccurrenceStatus.OPEN)
            assertEquals(false, stated())
            // a skip of a ticked day says nothing about the task: another day may still be ticked
            planning.days.setStatus(id, TODAY, OccurrenceStatus.DONE)
            planning.days.setStatus(id, TOMORROW, OccurrenceStatus.DONE)
            planning.days.setStatus(id, TOMORROW, OccurrenceStatus.SKIPPED)
            assertEquals(true, stated())
            assertTrue(id in PlanningStore(planner).loadAll().doneItemIds)
        }
}
