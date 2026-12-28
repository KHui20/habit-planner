@file:OptIn(ExperimentalTestApi::class)

package com.kyle.planner.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.kyle.planner.data.JvmDriverFactory
import com.kyle.planner.data.Planner
import com.kyle.planner.data.TestClock
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.Commands
import com.kyle.planner.ui.model.ExportMessages
import com.kyle.planner.ui.model.QuickAddDraft
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZone
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** T-024 on screen: Settings, the dates, and what is handed to the platform (here a recorder instead of a dialog). */
class ExportUiTest {
    private val sent = mutableListOf<Pair<String, String>>()
    private var answer: ExportResult = ExportResult.Saved("/somewhere/log.csv")

    private val env: AppEnv by lazy {
        val driver = JvmDriverFactory(Files.createTempDirectory("export").resolve("planner.db")).create()
        AppEnv(Planner(driver, TestClock(UI_NOW), { TimeZone.UTC }), { TimeZone.UTC })
    }

    private fun onSettings(block: androidx.compose.ui.test.DesktopComposeUiTest.() -> Unit) =
        runDesktopComposeUiTest(width = 400, height = 900) {
            val recorder =
                ExportTarget { name, bytes ->
                    sent.add(name to bytes.decodeToString())
                    answer
                }
            setContent {
                CompositionLocalProvider(LocalExportTargetOverride provides recorder) { App(darkTheme = false) { env } }
            }
            click(UiTags.NAV_SETTINGS)
            block()
        }

    private fun androidx.compose.ui.test.DesktopComposeUiTest.await(text: String) =
        waitUntil("shown: $text", 15_000) { onAllNodes(hasText(text, substring = true), true).fetchSemanticsNodes().isNotEmpty() }

    private fun androidx.compose.ui.test.DesktopComposeUiTest.click(tag: String) {
        waitUntil("shown: $tag", 15_000) { onAllNodes(hasTestTag(tag), true).fetchSemanticsNodes().isNotEmpty() }
        val node = onNodeWithTag(tag)
        runCatching { node.performScrollTo() }
        node.performClick()
        waitForIdle()
    }

    private fun logSomething() =
        runBlocking {
            val item = Commands.quickAdd(env, QuickAddDraft(title = "Read, then rest"), THU)
            Commands.logTime(env, item.id, THU, 25)
        }

    @Test
    fun thisWeekIsExportedByDefault() {
        logSomething()
        onSettings {
            click(UiTags.EXPORT)
            await("Mon, Dec 21, 2026")
            await("Sun, Dec 27, 2026")
            click(UiTags.EXPORT_CONFIRM)
            await("Saved to /somewhere/log.csv")
        }

        val (name, text) = sent.single()
        assertEquals("planner-time-log_2026-12-21_to_2026-12-27.csv", name)
        // logged by hand, so no start or end (D62)
        assertTrue("2026-12-24,\"Read, then rest\",task,,,,,25,yes\r\n" in text, text)
    }

    @Test
    fun aRangeWithNothingLoggedSaysSoAndSendsNothing() {
        onSettings {
            click(UiTags.EXPORT)
            click(UiTags.EXPORT_CONFIRM)
            await("there is nothing to export")
        }

        assertTrue(sent.isEmpty())
    }

    @Test
    fun aFailureAndNoShareTargetAreSaid() {
        logSomething()
        answer = ExportResult.NoShareTarget
        onSettings {
            click(UiTags.EXPORT)
            click(UiTags.EXPORT_CONFIRM)
            await(ExportMessages.NO_TARGET)
            answer = ExportResult.Failed
            click(UiTags.EXPORT)
            click(UiTags.EXPORT_CONFIRM)
            await(ExportMessages.FAILED)
        }
    }

    @Test
    fun anEndBeforeTheStartCannotBeExported() {
        onSettings {
            click(UiTags.EXPORT)
            click(UiTags.EXPORT_FROM)
            await("December 31, 2026")
            onAllNodes(hasText("December 31, 2026", substring = true))[0].performClick()
            onAllNodes(hasText("OK"))[0].performClick()
            await(ExportMessages.BACKWARDS)
            onNodeWithTag(UiTags.EXPORT_CONFIRM).assertIsNotEnabled()
        }

        assertTrue(sent.isEmpty())
    }
}
