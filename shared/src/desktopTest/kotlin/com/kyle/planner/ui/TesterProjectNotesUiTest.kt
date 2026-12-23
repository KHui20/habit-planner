@file:Suppress("FunctionNaming", "MaxLineLength")
@file:OptIn(ExperimentalTestApi::class)

package com.kyle.planner.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.Project
import com.kyle.planner.importing.ImportFile
import com.kyle.planner.importing.ImportProject
import com.kyle.planner.importing.ImportTask
import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals

private fun Phone.stored(): Project =
    data {
        planner.projects
            .observeAll()
            .first()
            .single()
    }

private fun Phone.logged(): Int = data { planner.changes.all().size }

private fun Phone.edit(id: String) {
    tap(UiTags.projectMenu(id))
    tap(UiTags.option("Edit project…"))
    awaitTag(UiTags.PROJECT_NOTES)
}

private fun Phone.closeAfter(tag: String) {
    tap(tag)
    awaitGone(hasTestTag(UiTags.PROJECT_NOTES))
    ui.waitForIdle()
}

private fun Phone.until(condition: () -> Boolean) = ui.waitUntil("condition", 10_000) { condition() }

/** Tester (T-017, D49): project notes in Edit project, and against a later import. */
class TesterProjectNotesUiTest {
    @Test
    fun importedNotesAreShownSurviveARenameAndTheFileWinsAgainOnReImport() =
        onPhone {
            fun file(notes: String?) =
                ImportFile(listOf(ImportProject("x", "Thesis", notes = notes, tasks = listOf(ImportTask("a", "Outline")))))
            data { planning.importer.apply(file("From the file\nsecond line")) }
            val id = stored().id
            tap(UiTags.NAV_PLAN)
            edit(id)
            await(hasText("From the file\nsecond line"))

            type(UiTags.PROMPT_FIELD, "Renamed")
            closeAfter(UiTags.SAVE)
            until { stored().name == "Renamed" }
            assertEquals("From the file\nsecond line", stored().notes, "renaming keeps the notes")

            edit(id)
            type(UiTags.PROJECT_NOTES, "")
            closeAfter(UiTags.SAVE)
            until { stored().notes == "" }
            assertEquals("Renamed", stored().name)

            // absent keeps what the app has (D50), a stated value wins (D40)
            val silent = data { planning.importer.apply(file(null)) }
            assertEquals("" to 1, stored().notes to silent.projectsUpdated, "only the name is the file's again")
            val again = data { planning.importer.apply(file("From the file\nsecond line")) }
            assertEquals("From the file\nsecond line" to 1, stored().notes to again.projectsUpdated)
        }

    @Test
    fun cancelAndABlankNameChangeNothingAndAProjectWithoutNotesGetsNone() =
        onPhone {
            data {
                planner.projects.create(Project("p", "Plain", sortKey = "a"))
                planner.items.create(Item("t", ItemKind.TASK, "Task", projectId = "p", sortKey = "a"))
            }
            tap(UiTags.NAV_PLAN)
            val before = logged()
            edit("p")
            closeAfter(UiTags.SAVE)
            assertEquals(before, logged(), "saving without a change writes nothing")
            assertEquals(null, stored().notes)

            edit("p")
            type(UiTags.PROJECT_NOTES, "typed and thrown away")
            tapText("Cancel")
            awaitGone(hasTestTag(UiTags.PROJECT_NOTES))
            edit("p")
            type(UiTags.PROMPT_FIELD, "   ")
            type(UiTags.PROJECT_NOTES, "typed with a blank name")
            ui.onNodeWithTag(UiTags.SAVE).assertIsNotEnabled()
            tapText("Cancel")
            awaitGone(hasTestTag(UiTags.PROJECT_NOTES))
            assertEquals(before, logged())
        }

    @Test
    fun longUnicodeNotesKeepEveryControlReachableAtALargeFontAndSurviveARestart() =
        onPhone(fontScale = 2f) {
            val notes = (1..200).joinToString("\n") { "$it Ä ü 漢字 \uD83C\uDFAF a rather long line of project notes that wraps" }
            data {
                planner.projects.create(Project("p", "Plain", sortKey = "a"))
                planner.items.create(Item("t", ItemKind.TASK, "Task", projectId = "p", sortKey = "a"))
            }
            tap(UiTags.NAV_PLAN)
            edit("p")
            type(UiTags.PROJECT_NOTES, notes)
            ui.onNodeWithTag(UiTags.SAVE).assertIsDisplayed()
            ui.onNodeWithTag(UiTags.PROMPT_FIELD).performScrollTo().assertIsDisplayed()
            ui.onNodeWithTag(UiTags.projectColor("None")).performScrollTo().assertIsDisplayed()
            closeAfter(UiTags.SAVE)
            until { stored().notes == notes }
            restart()
            tap(UiTags.NAV_PLAN)
            edit("p")
            ui.onNodeWithTag(UiTags.SAVE).assertIsDisplayed()
            type(UiTags.PROMPT_FIELD, "Still here")
            closeAfter(UiTags.SAVE)
            until { stored().name == "Still here" }
            assertEquals(notes, stored().notes)
        }
}
