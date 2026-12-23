@file:Suppress("FunctionNaming", "MaxLineLength")
@file:OptIn(ExperimentalTestApi::class)

package com.kyle.planner.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.kyle.planner.data.JvmDriverFactory
import com.kyle.planner.data.Planner
import com.kyle.planner.data.TestClock
import com.kyle.planner.ui.model.AppEnv
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZone
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals

private const val WAIT_MS = 30_000L

/** The real [App] on a database file; the system file dialog hands over [pick], or nothing (dialog cancelled). */
private class Importing(
    val ui: ComposeUiTest,
) {
    private val ids = AtomicInteger()
    private val driver = JvmDriverFactory(Files.createTempDirectory("tester-import-ui").resolve("planner.db")).create()
    val env = AppEnv(Planner(driver, TestClock(UI_NOW), { TimeZone.UTC }, ids = { "u-${ids.incrementAndGet()}" }), { TimeZone.UTC })
    var pick: PickedFile? = null

    fun file(text: String) {
        val bytes = text.encodeToByteArray()
        pick = PickedFile { limit -> bytes.copyOf(minOf(limit, bytes.size)) }
    }

    fun start() {
        val override: ((PickedFile) -> Unit) -> Unit = { onPicked -> pick?.let(onPicked) }
        ui.setContent { CompositionLocalProvider(LocalImportPickerOverride provides override) { App(darkTheme = false) { env } } }
    }

    fun close() = driver.close()

    fun changes() =
        runBlocking {
            env.planner.changes
                .all()
                .size
        }

    fun titles() =
        runBlocking {
            env.planner.items
                .observeAll()
                .first()
                .map { it.title }
        }

    private fun count(matcher: SemanticsMatcher) = ui.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().size

    fun await(matcher: SemanticsMatcher) = ui.waitUntil("shown: ${matcher.description}", WAIT_MS) { count(matcher) > 0 }

    fun sees(text: String) = await(hasText(text, substring = true))

    fun awaitGone(matcher: SemanticsMatcher) = ui.waitUntil("gone: ${matcher.description}", WAIT_MS) { count(matcher) == 0 }

    fun tap(matcher: SemanticsMatcher) {
        await(matcher)
        val node = ui.onNode(matcher)
        runCatching { node.performScrollTo() }
        node.performClick()
        ui.waitForIdle()
    }

    fun openImport() {
        tap(hasTestTag(UiTags.NAV_SETTINGS))
        tap(hasTestTag(UiTags.IMPORT))
    }
}

private fun importing(block: Importing.() -> Unit) =
    runDesktopComposeUiTest(width = 420, height = 900) {
        val phone = Importing(this)
        try {
            phone.block()
        } finally {
            phone.close()
        }
    }

/** Tester (T-017): Settings > Import projects. */
class TesterImportUiTest {
    @Test
    fun theRealAsanaFileIsPreviewedCancelledThenImported() =
        importing {
            file(File("../docs/import/asana-open-tasks.json").readText())
            start()
            val before = changes()
            openImport()
            sees("Projects: 25 to add, 0 to update")
            sees("Tasks and subtasks: 103 to add, 0 to update")
            sees("Nothing is deleted.")
            tap(hasText("Cancel"))
            awaitGone(hasTestTag(UiTags.IMPORT_PREVIEW))
            assertEquals(before, changes(), "Cancel writes nothing")

            tap(hasTestTag(UiTags.IMPORT))
            tap(hasTestTag(UiTags.IMPORT_CONFIRM))
            sees("Imported: 25 projects and 103 tasks added, 0 updated")
            assertEquals(103, titles().size)
            tap(hasTestTag(UiTags.NAV_PLAN))
            sees("Daily Canto Anki")

            openImport()
            sees("Nothing to import")
            sees("128 rows already match the file")
        }

    @Test
    fun aBadFileListsTheFirstErrorsWithTheirPathsAndCountsTheRest() =
        importing {
            val tasks = (0 until 14).joinToString(",") { """{"title":"t$it"}""" }
            file("""{"format":"planner-import","version":1,"projects":[{"externalId":"P","name":"Fine","tasks":[$tasks]}]}""")
            start()
            val before = changes()
            openImport()
            sees("Nothing was imported")
            for (i in 0 until 10) await(hasText("\$.projects[0].tasks[$i].externalId: is missing"))
            sees("…and 4 more errors")
            tap(hasText("Close"))
            awaitGone(hasTestTag(UiTags.IMPORT_ERRORS))
            assertEquals(before, changes())
        }

    @Test
    fun anUnreadableFileAndACancelledPickerDoNotCrashOrWrite() =
        importing {
            start()
            val before = changes()
            openImport()
            ui.waitForIdle()
            assertEquals(before, changes())
            pick = PickedFile { throw IOException("gone from the card") }
            tap(hasTestTag(UiTags.IMPORT))
            sees("Nothing was imported")
            sees("The file could not be read (gone from the card)")
            tap(hasText("Close"))
            assertEquals(before, changes())
        }

    @Test
    fun aRestoreAndItsTicksAreAnnouncedBeforeAnythingChanges() =
        importing {
            fun doc(done: Boolean) =
                """{"format":"planner-import","version":1,"projects":[{"externalId":"P","name":"Thesis","tasks":[
                   {"externalId":"A","title":"Outline","done":$done}]}]}"""
            file(doc(false))
            start()
            openImport()
            tap(hasTestTag(UiTags.IMPORT_CONFIRM))
            sees("Imported: 1 project and 1 task added, 0 updated")
            runBlocking {
                val item =
                    env.planner.items
                        .observeAll()
                        .first()
                        .single()
                env.planning.backlog.addToDay(item.id, env.planner.today())
                env.planner.projects.delete(
                    env.planner.projects
                        .observeAll()
                        .first()
                        .single()
                        .id,
                )
            }
            val before = changes()
            file(doc(true))
            tap(hasTestTag(UiTags.IMPORT))
            sees("will be restored and updated: 1 project, 1 task.")
            sees("Days: 1 to tick, 0 to untick.")
            sees("1 will be marked done, 0 reopened.")
            assertEquals(before, changes(), "the preview writes nothing")
            tap(hasTestTag(UiTags.IMPORT_CONFIRM))
            sees(", 2 restored")
            assertEquals(listOf("Outline"), titles())
        }
}
