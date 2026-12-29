@file:OptIn(ExperimentalTestApi::class)

package com.kyle.planner.ui

import androidx.compose.ui.test.ExperimentalTestApi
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

/** Holds the first write of an item title until [release]d. */
private class HeldTitleWrite(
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

/** T-025 round 2: what is typed while an autosave is being written. */
class AutoSaveUiTest {
    @Test
    fun aTypoTakenBackDuringItsAutosaveIsStoredWithoutLeavingThePage() =
        runDesktopComposeUiTest(width = 420, height = 900) {
            val file = Files.createTempDirectory("autosave").resolve("planner.db")
            val driver = HeldTitleWrite(JvmDriverFactory(file).create())
            val ids = AtomicInteger()
            val planner = Planner(driver, TestClock(UI_NOW), { TimeZone.UTC }, ids = { "a-${ids.incrementAndGet()}" })
            val env = AppEnv(planner, { TimeZone.UTC }, InMemoryDevicePrefs())
            val item = runBlocking { Commands.quickAdd(env, QuickAddDraft(title = "Milk"), THU) }

            fun stored() = runBlocking { planner.items.get(item.id)?.title }
            setContent { App { env } }
            waitUntil(timeoutMillis = 10_000) { onAllNodes(hasTestTag(RowTags.row(item.id))).fetchSemanticsNodes().isNotEmpty() }
            onAllNodes(hasTestTag(RowTags.row(item.id))).onFirst().performClick()
            waitUntil(timeoutMillis = 10_000) { onAllNodes(hasTestTag(UiTags.TITLE_FIELD)).fetchSemanticsNodes().isNotEmpty() }
            val field = onAllNodes(hasTestTag(UiTags.TITLE_FIELD)).onFirst()

            driver.armed.set(true)
            field.performTextReplacement("Milka")
            mainClock.advanceTimeBy(1_000)
            waitUntil(timeoutMillis = 10_000) { driver.entered.count == 0L }
            field.performTextReplacement("Milk")
            waitForIdle()
            driver.release.countDown()
            repeat(10) {
                Thread.sleep(100)
                mainClock.advanceTimeBy(1_000)
                waitForIdle()
            }

            assertEquals("Milk", stored())
        }
}
