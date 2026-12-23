@file:OptIn(ExperimentalTestApi::class)

package com.kyle.planner.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.kyle.planner.data.JvmDriverFactory
import com.kyle.planner.data.Planner
import com.kyle.planner.data.TestClock
import com.kyle.planner.ui.model.AppEnv
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZone
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals

private const val WAIT_MS = 15_000L

private val GOOD =
    """
    {"format":"planner-import","version":1,"projects":[{"externalId":"P","name":"Imported project",
      "tasks":[{"externalId":"A","title":"Imported task","subtasks":[{"externalId":"A1","title":"Sub"}]}]}]}
    """.trimIndent()

private const val BAD =
    """{"format":"planner-import","version":1,"projects":[{"externalId":"P","name":"Fine","tasks":[{"title":"x"}]}]}"""

/** The real [App] on a database file, with the system file dialog replaced by [content]. */
private class ImportPhone(
    val ui: ComposeUiTest,
) {
    private val folder = Files.createTempDirectory("import-ui")
    private val ids = AtomicInteger()
    private val driver = JvmDriverFactory(folder.resolve("planner.db")).create()
    private val env =
        AppEnv(Planner(driver, TestClock(UI_NOW), { TimeZone.UTC }, ids = { "i-${ids.incrementAndGet()}" }), { TimeZone.UTC })
    var content = ""

    fun start() {
        val pick: ((PickedFile) -> Unit) -> Unit = { onPicked ->
            val bytes = content.encodeToByteArray()
            onPicked(PickedFile { limit -> bytes.copyOf(minOf(limit, bytes.size)) })
        }
        ui.setContent {
            CompositionLocalProvider(LocalImportPickerOverride provides pick) { App(darkTheme = false) { env } }
        }
    }

    fun close() = driver.close()

    fun projectNames(): List<String> =
        runBlocking {
            env.planner.projects
                .observeAll()
                .first()
                .map { it.name }
        }

    fun changes() = runBlocking { env.planner.changes.all() }

    private fun count(matcher: SemanticsMatcher) = ui.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().size

    fun await(matcher: SemanticsMatcher) = ui.waitUntil("shown: ${matcher.description}", WAIT_MS) { count(matcher) > 0 }

    fun awaitGone(matcher: SemanticsMatcher) = ui.waitUntil("gone: ${matcher.description}", WAIT_MS) { count(matcher) == 0 }

    fun tap(matcher: SemanticsMatcher) {
        await(matcher)
        ui.onNode(matcher).performClick()
    }

    fun until(condition: () -> Boolean) = ui.waitUntil("condition", WAIT_MS) { condition() }
}

private fun importTest(block: ImportPhone.() -> Unit) =
    runDesktopComposeUiTest(width = 420, height = 900) {
        val phone = ImportPhone(this)
        try {
            phone.block()
        } finally {
            phone.close()
        }
    }

class ImportUiTest {
    @Test
    fun aPickedFileIsPreviewedAndWrittenOnlyAfterConfirming() =
        importTest {
            content = GOOD
            start()
            tap(hasTestTag(UiTags.NAV_SETTINGS))

            tap(hasTestTag(UiTags.IMPORT))
            await(hasText("Projects: 1 to add, 0 to update"))
            await(hasText("Tasks and subtasks: 2 to add, 0 to update"))
            assertEquals(emptyList(), changes(), "the preview writes nothing")
            tap(hasText("Cancel"))
            awaitGone(hasTestTag(UiTags.IMPORT_PREVIEW))
            assertEquals(emptyList(), changes())

            tap(hasTestTag(UiTags.IMPORT))
            tap(hasTestTag(UiTags.IMPORT_CONFIRM))
            await(hasText("Imported: 1 project and 2 tasks added, 0 updated"))
            assertEquals(listOf("Imported project"), projectNames())
            tap(hasTestTag(UiTags.NAV_PLAN))
            await(hasText("Imported task"))

            // the same file again: nothing to do, and no Import button
            tap(hasTestTag(UiTags.NAV_SETTINGS))
            tap(hasTestTag(UiTags.IMPORT))
            await(hasText("Nothing to import"))
            await(hasText("3 rows already match the file"))
            awaitGone(hasTestTag(UiTags.IMPORT_CONFIRM))
            tap(hasText("Close"))
        }

    @Test
    fun aFileWithAnErrorShowsItsPathAndImportsNothing() =
        importTest {
            content = BAD
            start()
            tap(hasTestTag(UiTags.NAV_SETTINGS))
            tap(hasTestTag(UiTags.IMPORT))
            await(hasText("Nothing was imported"))
            await(hasText("\$.projects[0].tasks[0].externalId: is missing"))
            assertEquals(emptyList(), changes())
            tap(hasText("Close"))
            awaitGone(hasTestTag(UiTags.IMPORT_ERRORS))
        }
}
