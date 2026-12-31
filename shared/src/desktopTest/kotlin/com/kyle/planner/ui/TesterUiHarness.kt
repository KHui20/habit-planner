@file:Suppress("FunctionNaming", "TooManyFunctions")
@file:OptIn(ExperimentalTestApi::class)

package com.kyle.planner.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import com.kyle.planner.data.JvmDriverFactory
import com.kyle.planner.data.Planner
import com.kyle.planner.data.TestClock
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.FileDevicePrefs
import com.kyle.planner.ui.model.InMemoryDevicePrefs
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

private const val WAIT_MS = 15_000L

/** 2026-12-24T10:00Z, a Thursday. */
internal const val UI_NOW = 1_798_106_400_000L

internal val THU = LocalDate(2026, 12, 24)

internal fun uiDay(offset: Int) = THU.plus(offset, DateTimeUnit.DAY)

/**
 * The real [App] on a real database file, in a headless window the shape of a phone. [restart] is "swipe the app away
 * and open it again": a new composition, a new driver and a new [Planner] over the same file.
 */
internal class Phone(
    val ui: DesktopComposeUiTest,
    fontScale: Float,
    /** Keep the device-only choices in files next to the database, as the desktop app does, so they survive [restart]. */
    private val keepPrefs: Boolean = false,
) {
    val clock = TestClock(UI_NOW)
    private val file = Files.createTempDirectory("ui").resolve("planner.db")
    private val ids = AtomicInteger()
    private val drivers = mutableListOf<app.cash.sqldelight.db.SqlDriver>()
    private var session by mutableStateOf(0)
    private var registry by mutableStateOf(SaveableStateRegistry(null) { true })
    private var alive by mutableStateOf(true)

    /** The test's own handle on the data, for arranging and checking; a second connection to the same file. */
    val env: AppEnv by lazy { open() }

    private fun open(): AppEnv {
        val driver = JvmDriverFactory(file).create().also { drivers += it }
        val planner = Planner(driver, clock, { TimeZone.UTC }, ids = { "ui-${ids.incrementAndGet()}" })
        val prefs = if (keepPrefs) FileDevicePrefs(file.resolveSibling(FileDevicePrefs.FILE_NAME)) else InMemoryDevicePrefs()
        return AppEnv(planner, { TimeZone.UTC }, prefs)
    }

    /** The app under test uses this one connection, so that its screens hear about its own writes. */
    private var shared: AppEnv? = null

    fun appEnv(): AppEnv = synchronized(this) { shared ?: env.also { shared = it } }

    init {
        ui.setContent {
            key(session) {
                if (alive) {
                    CompositionLocalProvider(
                        LocalDensity provides Density(1f, fontScale),
                        LocalSaveableStateRegistry provides registry,
                    ) {
                        App(darkTheme = session % 2 == 1) { appEnv() }
                    }
                }
            }
        }
    }

    /**
     * What Android does on rotation (the manifest declares no `configChanges`): the saved state is taken, the screen is
     * destroyed and a new one is built from that state. The process, and so the data, lives on. On a rotation the state
     * is not serialised, so the new screen is given the very objects that were saved, including what the old screen did
     * to them while being destroyed. [copied] is the other case, a state that went through a Parcel: values as saved.
     */
    fun recreate(copied: Boolean = false) {
        ui.waitForIdle()
        val saved = registry.performSave().let { map -> if (copied) map.mapValues { (_, list) -> list.map(::copy) } else map }
        alive = false
        ui.waitForIdle()
        registry = SaveableStateRegistry(saved) { true }
        alive = true
        ui.waitForIdle()
    }

    /** Arrange or check through the services, off the test's own clock. */
    fun <T> data(block: suspend AppEnv.() -> T): T = runBlocking { appEnv().block() }

    private fun copy(value: Any?): Any? = if (value is MutableState<*>) mutableStateOf(value.value) else value

    fun restart() {
        ui.waitForIdle()
        shared = open()
        session++
        ui.waitForIdle()
    }

    fun close() {
        drivers.forEach { it.close() }
    }

    fun id(title: String): String =
        data {
            planner.items
                .observeAll()
                .first()
                .first { it.title == title }
                .id
        }

    // ---------------- looking ----------------

    private fun count(matcher: SemanticsMatcher) = ui.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().size

    fun await(
        matcher: SemanticsMatcher,
        what: String = matcher.description,
    ) {
        try {
            ui.waitUntil("shown: $what", WAIT_MS) { count(matcher) > 0 }
        } catch (timeout: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("not shown: $what\n" + screen(), timeout)
        }
    }

    /** What is on screen, for the message of a failed wait. */
    private fun screen() =
        ui.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().joinToString("\n") { root ->
            generateSequence(listOf(root)) { level -> level.flatMap { it.children }.takeIf { it.isNotEmpty() } }
                .flatten()
                .mapNotNull { node ->
                    val tag = node.config.getOrNull(SemanticsProperties.TestTag)
                    val text = node.config.getOrNull(SemanticsProperties.Text)?.joinToString()
                    listOfNotNull(tag, text).takeIf { it.isNotEmpty() }?.joinToString(" = ")
                }.joinToString("\n")
        }

    fun awaitGone(matcher: SemanticsMatcher) = ui.waitUntil("gone: ${matcher.description}", WAIT_MS) { count(matcher) == 0 }

    fun awaitTag(tag: String) = await(hasTestTag(tag))

    fun awaitText(text: String) = await(hasText(text, substring = true))

    fun exists(matcher: SemanticsMatcher) = count(matcher) > 0

    fun inRow(
        itemId: String,
        text: String,
    ) = hasText(text, substring = true) and hasAnyAncestor(hasTestTag(RowTags.row(itemId)))

    /** The titles of the Today rows from top to bottom, as laid out on screen. */
    fun rowOrder(vararg titles: String): List<String> =
        titles.sortedBy { title ->
            ui
                .onAllNodes(hasTestTag(RowTags.row(id(title))), useUnmergedTree = true)
                .onFirst()
                .fetchSemanticsNode()
                .positionInRoot.y
        }

    // ---------------- touching ----------------

    fun click(matcher: SemanticsMatcher) {
        await(matcher)
        val node = ui.onAllNodes(matcher).onFirst()
        runCatching { node.performScrollTo() }
        node.performClick()
        ui.waitForIdle()
    }

    fun tap(tag: String) = click(hasTestTag(tag))

    fun tapText(text: String) = click(hasText(text))

    /** Flips a switch on the Settings tab and comes back to Today. */
    fun toggle(switchTag: String) {
        tap(UiTags.NAV_SETTINGS)
        tap(switchTag)
        tap(UiTags.NAV_TODAY)
    }

    fun type(
        tag: String,
        text: String,
    ) {
        awaitTag(tag)
        val node = ui.onAllNodes(hasTestTag(tag)).onFirst()
        runCatching { node.performScrollTo() }
        node.performTextClearance()
        node.performTextInput(text)
        ui.waitForIdle()
    }

    fun rowMenu(
        title: String,
        entry: String,
    ) {
        tap(RowTags.more(id(title)))
        tap(UiTags.option(entry))
    }

    /** Lets timers on screen tick after the wall clock moved. */
    fun tick(millis: Long) {
        clock.nowMs += millis
        ui.mainClock.advanceTimeBy(1_100)
        ui.waitForIdle()
    }

    fun nextDay() = tap(UiTags.DAY_NEXT)

    fun previousDay() = tap(UiTags.DAY_PREV)

    fun quickAdd(
        title: String,
        vararg choices: String,
        start: String = "",
        minutes: String = "",
        target: String = "",
    ) {
        tap(UiTags.FAB)
        type(UiTags.TITLE_FIELD, title)
        choices.forEach { tap(UiTags.option(it)) }
        if (start.isNotEmpty()) type(UiTags.START_FIELD, start)
        if (minutes.isNotEmpty()) type(UiTags.MINUTES_FIELD, minutes)
        if (target.isNotEmpty()) type(UiTags.TARGET_FIELD, target)
        tap(UiTags.SAVE)
        awaitGone(hasTestTag(UiTags.TITLE_FIELD))
    }

    /** Picks [date] in the open Material date picker and confirms. */
    fun pickDate(date: LocalDate) {
        val month =
            date.month.name
                .lowercase()
                .replaceFirstChar { it.uppercase() }
        click(hasText("$month ${date.day}, ${date.year}", substring = true))
        tapText("OK")
    }
}

/** Runs [body] against a fresh install of the app. */
internal fun onPhone(
    fontScale: Float = 1f,
    keepPrefs: Boolean = false,
    width: Int = 420,
    height: Int = 900,
    body: Phone.() -> Unit,
) = runDesktopComposeUiTest(width = width, height = height) {
    val phone = Phone(this, fontScale, keepPrefs)
    try {
        phone.body()
    } finally {
        phone.close()
    }
}
