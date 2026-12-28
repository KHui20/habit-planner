@file:Suppress(
    "CyclomaticComplexMethod",
    "LongMethod",
    "ReturnCount",
    "TooGenericExceptionCaught",
    "SwallowedException",
    "LoopWithTooManyJumpStatements",
    "NestedBlockDepth",
    "LargeClass",
    "TooManyFunctions",
    "MaxLineLength",
    "FunctionNaming",
)
@file:OptIn(ExperimentalTestApi::class)

package com.kyle.planner.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import com.kyle.planner.data.JvmDriverFactory
import com.kyle.planner.data.Planner
import com.kyle.planner.data.TestClock
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.Commands
import com.kyle.planner.ui.model.InMemoryDevicePrefs
import com.kyle.planner.ui.model.QuickAddDraft
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZone
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals

/** Holds the next write to the item table until released: a slow disk. */
private class SlowDriver(
    private val real: SqlDriver,
) : SqlDriver by real {
    val armed = AtomicBoolean()
    val entered = CountDownLatch(1)
    val release = CountDownLatch(1)

    override fun execute(
        identifier: Int?,
        sql: String,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<Long> {
        if (sql.startsWith("UPDATE item SET title") && armed.compareAndSet(true, false)) {
            entered.countDown()
            release.await(10, TimeUnit.SECONDS)
        }
        return real.execute(identifier, sql, parameters, binders)
    }
}

/**
 * T-025 changed how the item page decides what is unsaved. What the field shows when the page is left has to be what
 * is stored, also when the user typed while the previous autosave was still being written.
 */
class TesterAutoSaveRaceTest {
    @Test
    fun textTakenBackWhileItsAutosaveIsBeingWrittenIsStillSaved() =
        runDesktopComposeUiTest(width = 420, height = 900) {
            val file = Files.createTempDirectory("race").resolve("planner.db")
            val driver = SlowDriver(JvmDriverFactory(file).create())
            val ids = AtomicInteger()
            val planner = Planner(driver, TestClock(UI_NOW), { TimeZone.UTC }, ids = { "r-${ids.incrementAndGet()}" })
            val env = AppEnv(planner, { TimeZone.UTC }, InMemoryDevicePrefs())
            val item: Item = runBlocking { Commands.quickAdd(env, QuickAddDraft(title = "Milk", kind = ItemKind.TASK), THU) }
            setContent { App { env } }
            waitUntil(timeoutMillis = 10_000) { onAllNodes(hasTestTag(RowTags.row(item.id))).fetchSemanticsNodes().isNotEmpty() }
            onAllNodes(hasTestTag(RowTags.row(item.id))).onFirst().performClick()
            waitUntil(timeoutMillis = 10_000) { onAllNodes(hasTestTag(UiTags.TITLE_FIELD)).fetchSemanticsNodes().isNotEmpty() }
            val field = onAllNodes(hasTestTag(UiTags.TITLE_FIELD)).onFirst()

            driver.armed.set(true)
            field.performTextReplacement("Milka")
            mainClock.advanceTimeBy(1_000)
            waitUntil(timeoutMillis = 10_000) { driver.entered.count == 0L }
            // the typo is taken back while the write of it is still under way
            field.performTextReplacement("Milk")
            waitForIdle()
            driver.release.countDown()
            repeat(5) {
                Thread.sleep(100)
                mainClock.advanceTimeBy(1_000)
                waitForIdle()
            }
            field.assertTextContains("Milk")
            onAllNodes(hasTestTag(UiTags.BACK)).onFirst().performClick()
            waitForIdle()
            Thread.sleep(300)
            waitForIdle()

            assertEquals("Milk", runBlocking { planner.items.get(item.id)?.title }, "stored differs from what the page showed")
        }
}
