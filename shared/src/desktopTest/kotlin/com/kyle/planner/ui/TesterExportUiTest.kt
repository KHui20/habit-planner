@file:OptIn(ExperimentalTestApi::class)

package com.kyle.planner.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import com.kyle.planner.data.JvmDriverFactory
import com.kyle.planner.data.Planner
import com.kyle.planner.data.TestClock
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.Commands
import com.kyle.planner.ui.model.ExportMessages
import com.kyle.planner.ui.model.QuickAddDraft
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

/** T-024 on screen: the edges of the date dialog, and that the whole path writes nothing. */
class TesterExportUiTest {
    private val directory = Files.createTempDirectory("tester-export-ui").toFile()
    private val clock = TestClock(UI_NOW)
    private val env: AppEnv by lazy {
        val driver = JvmDriverFactory(File(directory, "planner.db").toPath()).create()
        AppEnv(Planner(driver, clock, { TimeZone.UTC }), { TimeZone.UTC })
    }
    private val sent = mutableListOf<String>()

    private fun onSettings(
        fontScale: Float = 1f,
        width: Int = 400,
        block: DesktopComposeUiTest.() -> Unit,
    ) = runDesktopComposeUiTest(width = width, height = 900) {
        val recorder =
            ExportTarget { name, _ ->
                sent.add(name)
                ExportResult.Shared
            }
        setContent {
            CompositionLocalProvider(
                LocalExportTargetOverride provides recorder,
                LocalDensity provides Density(1f, fontScale),
            ) { App(darkTheme = false) { env } }
        }
        click(UiTags.NAV_SETTINGS)
        block()
    }

    private fun DesktopComposeUiTest.await(text: String) =
        waitUntil("shown: $text", 15_000) { onAllNodes(hasText(text, substring = true), true).fetchSemanticsNodes().isNotEmpty() }

    private fun DesktopComposeUiTest.click(tag: String) {
        waitUntil("shown: $tag", 15_000) { onAllNodes(hasTestTag(tag), true).fetchSemanticsNodes().isNotEmpty() }
        val node = onNodeWithTag(tag)
        runCatching { node.performScrollTo() }
        node.performClick()
        waitForIdle()
    }

    private fun DesktopComposeUiTest.pick(
        field: String,
        day: String,
    ) {
        click(field)
        await(day)
        onAllNodes(hasText(day, substring = true)).onFirst().performClick()
        onAllNodes(hasText("OK")).onFirst().performClick()
        waitForIdle()
    }

    private fun logOn(
        day: LocalDate,
        minutes: Int = 25,
    ) = runBlocking {
        val item = Commands.quickAdd(env, QuickAddDraft(title = "Read"), day)
        Commands.logTime(env, item.id, day, minutes)
    }

    private fun files() = directory.listFiles()!!.sortedBy { it.name }.map { it.name to it.readBytes().toList() }

    @Test
    fun theSameDayCanBeFromAndToAndAWrongOrderCanBePutRight() {
        logOn(THU)
        onSettings {
            val before = files()
            click(UiTags.EXPORT)
            pick(UiTags.EXPORT_FROM, "December 31, 2026")
            await(ExportMessages.BACKWARDS)
            onNodeWithTag(UiTags.EXPORT_CONFIRM).assertIsNotEnabled()

            pick(UiTags.EXPORT_FROM, "December 24, 2026")
            onNodeWithTag(UiTags.EXPORT_CONFIRM).assertIsEnabled()
            pick(UiTags.EXPORT_TO, "December 24, 2026")
            onNodeWithTag(UiTags.EXPORT_CONFIRM).assertIsEnabled()
            click(UiTags.EXPORT_CONFIRM)
            waitUntil("handed over", 15_000) { sent.isNotEmpty() }

            assertEquals(before, files(), "the whole export path writes nothing")
        }
        assertEquals(listOf("planner-time-log_2026-12-24_to_2026-12-24.csv"), sent)
    }

    @Test
    fun cancelSendsNothingAndTheNextOpeningStartsAtThisWeekAgain() {
        logOn(THU)
        onSettings {
            click(UiTags.EXPORT)
            pick(UiTags.EXPORT_FROM, "December 1, 2026")
            await("Tue, Dec 1, 2026")
            onAllNodes(hasText("Cancel")).onFirst().performClick()
            waitForIdle()
            assertEquals(emptyList(), sent)

            click(UiTags.EXPORT)
            await("Mon, Dec 21, 2026")
            await("Sun, Dec 27, 2026")
        }
    }

    @Test
    fun beforeTheDayStartOnMondayThisWeekIsStillLastWeek() {
        runBlocking { env.planner.settings.update { it.copy(dayStart = LocalTime(2, 0)) } }
        clock.nowMs = Instant.parse("2026-12-28T01:30:00Z").toEpochMilliseconds()
        onSettings {
            click(UiTags.EXPORT)
            await("Mon, Dec 21, 2026")
            await("Sun, Dec 27, 2026")
        }
    }

    @Test
    fun thisWeekFollowsTheChosenTimeZoneAcrossTheNewYear() {
        runBlocking { env.planner.settings.update { it.copy(timeZoneId = "Europe/Berlin") } }
        clock.nowMs = Instant.parse("2026-12-27T23:30:00Z").toEpochMilliseconds()
        onSettings {
            click(UiTags.EXPORT)
            await("Mon, Dec 28, 2026")
            await("Sun, Jan 3, 2027")
        }
    }

    @Test
    fun atTwiceTheFontSizeOnASmallPhoneTheDialogCanStillBeUsed() {
        logOn(THU)
        onSettings(fontScale = 2f, width = 320) {
            click(UiTags.EXPORT)
            onNodeWithTag(UiTags.EXPORT_FROM).assertIsDisplayed()
            onNodeWithTag(UiTags.EXPORT_TO).assertIsDisplayed()
            onNodeWithTag(UiTags.EXPORT_CONFIRM).assertIsDisplayed()
            click(UiTags.EXPORT_CONFIRM)
            waitUntil("handed over", 15_000) { sent.isNotEmpty() }
        }
    }
}
