@file:Suppress(
    "CyclomaticComplexMethod",
    "LongMethod",
    "TooManyFunctions",
    "LargeClass",
    "MaxLineLength",
    "FunctionNaming",
    "NestedBlockDepth",
)
@file:OptIn(ExperimentalTestApi::class)

package com.kyle.planner.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import com.kyle.planner.data.JvmDriverFactory
import com.kyle.planner.data.Planner
import com.kyle.planner.data.TestClock
import com.kyle.planner.domain.Item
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
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/** Holds the next write of an item's text columns until [release]d: a slow disk. */
private class Gate(
    private val real: SqlDriver,
) : SqlDriver by real {
    val armed = AtomicBoolean()

    @Volatile var entered = CountDownLatch(1)

    @Volatile var release = CountDownLatch(1)

    fun arm() {
        entered = CountDownLatch(1)
        release = CountDownLatch(1)
        armed.set(true)
    }

    override fun execute(
        identifier: Int?,
        sql: String,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<Long> {
        if ((sql.startsWith("UPDATE item SET title") || sql.startsWith("UPDATE item SET notes")) && armed.compareAndSet(true, false)) {
            entered.countDown()
            release.await(20, TimeUnit.SECONDS)
        }
        return real.execute(identifier, sql, parameters, binders)
    }
}

/**
 * A project holding task P, its subtasks A and B, and A1 under A. The real [App], with a saved-state registry of the
 * test's own so that [recreate] is what a rotation does on Android: save, throw the composition away, restore.
 */
private class ItemPages(
    val ui: DesktopComposeUiTest,
) {
    private val file = Files.createTempDirectory("round2").resolve("planner.db")
    val gate = Gate(JvmDriverFactory(file).create())
    private val ids = AtomicInteger()
    val planner = Planner(gate, TestClock(UI_NOW), { TimeZone.UTC }, ids = { "g-${ids.incrementAndGet()}" })
    val env = AppEnv(planner, { TimeZone.UTC }, InMemoryDevicePrefs())
    val items = LinkedHashMap<String, Item>()
    val projectId: String = runBlocking { Commands.createProject(env, "Home").id }

    // not a key(): that would change the composite key hashes under which rememberSaveable files its values
    private var shown by mutableStateOf(true)
    private var restored: Map<String, List<Any?>>? = null
    private var registry: SaveableStateRegistry? = null

    init {
        runBlocking {
            val p = Commands.quickAdd(env, QuickAddDraft(title = "P", projectId = projectId), THU)
            items["P"] = p
            val a = Commands.addSubtask(env, p, "A")
            items["A"] = a
            items["B"] = Commands.addSubtask(env, p, "B")
            items["G"] = Commands.addSubtask(env, a, "G")
        }
        ui.setContent {
            if (shown) {
                val own = remember { SaveableStateRegistry(restored) { true } }
                registry = own
                CompositionLocalProvider(LocalSaveableStateRegistry provides own) { App { env } }
            }
        }
    }

    val parents = mapOf("A" to "P", "B" to "P", "G" to "A")

    fun stored(node: String): Pair<String, String> =
        runBlocking { planner.items.get(items.getValue(node).id)!!.let { it.title to it.notes } }

    private fun count(matcher: SemanticsMatcher) = ui.onAllNodes(matcher).fetchSemanticsNodes().size

    /** Lets the app run a little at a time (16 ms frames, far below the 600 ms autosave) until [done]. */
    fun pump(
        what: String,
        done: () -> Boolean,
    ) {
        // a wide wall-clock bound, so that a loaded machine does not fail the gate
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
        while (System.nanoTime() < end) {
            if (done()) return
            ui.mainClock.advanceTimeByFrame()
            Thread.sleep(5)
        }
        fail("never happened: $what; on screen title=${fieldOrNull(UiTags.TITLE_FIELD)} notes=${fieldOrNull(UiTags.NOTES_FIELD)}")
    }

    fun fieldOrNull(tag: String): String? =
        ui
            .onAllNodes(hasTestTag(tag))
            .fetchSemanticsNodes()
            .firstOrNull()
            ?.config
            ?.getOrNull(SemanticsProperties.EditableText)
            ?.text

    /** [scroll] is off in menus and dialogs: scrolling there never returns while the test holds the clock. */
    fun press(
        matcher: SemanticsMatcher,
        scroll: Boolean = true,
    ) {
        pump("shown: ${matcher.description}") { count(matcher) > 0 }
        val node = ui.onAllNodes(matcher).onFirst()
        if (scroll) runCatching { node.performScrollTo() }
        ui.mainClock.advanceTimeByFrame()
        node.performClick()
        ui.mainClock.advanceTimeByFrame()
    }

    fun type(
        tag: String,
        text: String,
    ) {
        pump("field $tag") { count(hasTestTag(tag)) > 0 }
        ui.onAllNodes(hasTestTag(tag)).onFirst().performTextReplacement(text)
        ui.mainClock.advanceTimeByFrame()
    }

    /** Lets autosaves run and their writes finish. */
    fun settle() {
        repeat(6) {
            ui.mainClock.advanceTimeBy(400)
            Thread.sleep(40)
            ui.waitForIdle()
        }
    }

    fun recreate() {
        restored = registry!!.performSave()
        shown = false
        ui.mainClock.advanceTimeByFrame()
        ui.waitForIdle()
        shown = true
        ui.mainClock.advanceTimeByFrame()
    }

    fun openP() {
        press(hasTestTag(RowTags.row(items.getValue("P").id)))
        ui.mainClock.autoAdvance = false
        pump("P's page") { fieldOrNull(UiTags.TITLE_FIELD) == "P" }
    }

    /** A subtask's row on the page shown, by the title it has. */
    fun openChild(title: String) = press(hasText(title) and hasClickAction() and !hasTestTag(UiTags.TITLE_FIELD))

    fun crumb(node: String) = press(hasTestTag(UiTags.crumb(items.getValue(node).id)))

    fun back() = press(hasTestTag(UiTags.BACK))

    /** The row itself, in the trash or not: (deleted, title). */
    fun row(node: String) =
        planner.db.itemQueries
            .selectById(items.getValue(node).id)
            .executeAsOne()
            .let { it.deleted to it.title }

    fun undoDepth() = planner.writer.history.state.value.undo.size
}

private fun onPage(block: ItemPages.() -> Unit) =
    runDesktopComposeUiTest(width = 420, height = 1_400) {
        ItemPages(this).block()
    }

/**
 * T-025 round 2: whatever is done on item pages, text reaches the item it was typed on and no other, none of it is
 * lost, and the page shows what is stored.
 */
class TesterItemPageRound2Test {
    private data class Text(
        var title: String,
        var notes: String,
    )

    /**
     * Random typing and navigating, mostly faster than the autosave. Without Undo the stored text of every item must
     * end as the last thing typed on it; afterwards Undo all gives the start back and Redo all the end.
     */
    private fun ItemPages.wander(
        seed: Int,
        steps: Int,
    ) {
        val random = Random(seed)
        val base = undoDepth()
        val typed = items.keys.associateWith { Text(it, "") }
        val log = mutableListOf<String>()
        openP()
        var at = "P"
        var onProject = false
        var n = 0

        fun arrive() {
            pump("page of $at showing ${typed.getValue(at)} (seed $seed, ${log.takeLast(8)})") {
                fieldOrNull(UiTags.TITLE_FIELD) == typed.getValue(at).title && fieldOrNull(UiTags.NOTES_FIELD) == typed.getValue(at).notes
            }
        }
        repeat(steps) {
            val choice = random.nextInt(10)
            when {
                choice <= 1 -> {
                    typed.getValue(at).title = "$at t${++n}"
                    log += "title $at $n"
                    type(UiTags.TITLE_FIELD, typed.getValue(at).title)
                }
                choice <= 3 -> {
                    typed.getValue(at).notes = "$at n${++n}"
                    log += "notes $at $n"
                    type(UiTags.NOTES_FIELD, typed.getValue(at).notes)
                }
                choice <= 5 -> {
                    val children = parents.filterValues { it == at }.keys.toList()
                    if (children.isNotEmpty()) {
                        val child = children.random(random)
                        log += "open $child"
                        openChild(typed.getValue(child).title)
                        at = child
                        arrive()
                    }
                }
                choice == 6 -> {
                    val above = generateSequence(parents[at]) { parents[it] }.toList()
                    if (above.isNotEmpty()) {
                        val target = above.random(random)
                        log += "crumb $target"
                        crumb(target)
                        at = target
                        arrive()
                    } else {
                        log += "project and back"
                        press(hasTestTag(UiTags.crumb(projectId)))
                        onProject = true
                        pump("project page") { fieldOrNull(UiTags.TITLE_FIELD) == null }
                        if (random.nextBoolean()) {
                            back()
                            onProject = false
                        } else {
                            // away through the tabs, then in again from Today
                            press(hasTestTag(UiTags.NAV_STATS))
                            press(hasTestTag(UiTags.NAV_TODAY))
                            press(hasTestTag(RowTags.row(items.getValue("P").id)))
                            onProject = false
                        }
                        arrive()
                    }
                }
                choice == 7 -> {
                    log += "recreate"
                    recreate()
                    arrive()
                }
                choice == 8 -> {
                    log += "wait"
                    ui.mainClock.advanceTimeBy(random.nextLong(100, 900))
                    Thread.sleep(20)
                }
                else -> {
                    // Back, as long as it leads to another item page or to Today
                    log += "back"
                    back()
                    pump("page changed") { true }
                    // where Back goes depends on the way here: read it off the breadcrumb and the field
                    repeat(20) {
                        ui.mainClock.advanceTimeByFrame()
                        Thread.sleep(5)
                    }
                    if (fieldOrNull(UiTags.TITLE_FIELD) == null) {
                        log += "left the pages"
                        press(hasTestTag(UiTags.NAV_TODAY))
                        press(hasTestTag(RowTags.row(items.getValue("P").id)))
                        at = "P"
                    } else {
                        pump("a known title (seed $seed, ${log.takeLast(8)})") {
                            typed.values.any { it.title == fieldOrNull(UiTags.TITLE_FIELD) }
                        }
                        at = typed.entries.first { it.value.title == fieldOrNull(UiTags.TITLE_FIELD) }.key
                    }
                    arrive()
                }
            }
            assertTrue(!onProject)
        }
        settle()
        val expected = typed.mapValues { it.value.title to it.value.notes }

        fun all() = items.keys.associateWith { stored(it) }
        assertEquals(expected, all(), "seed $seed: $log")
        assertEquals(expected.getValue(at).first, fieldOrNull(UiTags.TITLE_FIELD), "seed $seed shown title")
        assertEquals(expected.getValue(at).second, fieldOrNull(UiTags.NOTES_FIELD), "seed $seed shown notes")
        runBlocking { while (undoDepth() > base) planner.writer.undo() }
        assertEquals(items.keys.associateWith { it to "" }, all(), "seed $seed undo all: $log")
        runBlocking {
            while (planner.writer.history.state.value.redo
                    .isNotEmpty()
            ) {
                planner.writer.redo()
            }
        }
        assertEquals(expected, all(), "seed $seed redo all: $log")
        ui.mainClock.autoAdvance = true
    }

    @Test
    fun wanderingBetweenItemPagesKeepsEveryTextOnItsItem() {
        val seeds = System.getenv("TESTER_PAGE_SEEDS")?.toInt() ?: 3
        for (seed in 1..seeds) onPage { wander(seed, 45) }
    }

    /** The same walk with Undo and Redo thrown in: nothing may cross over, and the page shows what is stored. */
    private fun ItemPages.wanderWithUndo(seed: Int) {
        val random = Random(seed)
        val base = undoDepth()
        val log = mutableListOf<String>()
        openP()
        var n = 0

        fun here(): String? = fieldOrNull(UiTags.TITLE_FIELD)?.substringBefore(' ')

        fun clean() {
            for (node in items.keys) {
                val (title, notes) = stored(node)
                assertTrue(title == node || title.startsWith("$node t"), "seed $seed: $node has title '$title' after $log")
                assertTrue(notes.isEmpty() || notes.startsWith("$node n"), "seed $seed: $node has notes '$notes' after $log")
            }
        }
        repeat(45) {
            pump("an item page") { here() != null }
            val at = here()!!
            when (random.nextInt(10)) {
                0, 1 -> type(UiTags.TITLE_FIELD, "$at t${++n}").also { log += "title $at $n" }
                2 -> type(UiTags.NOTES_FIELD, "$at n${++n}").also { log += "notes $at $n" }
                3 -> {
                    val child =
                        parents.filterValues { it == at }.keys.randomOrNull(random)
                    if (child != null) {
                        log += "open $child"
                        openChild(stored(child).first)
                    }
                }
                4 -> {
                    val target = parents[at]
                    if (target != null) {
                        log += "crumb $target"
                        crumb(target)
                    }
                }
                5 -> {
                    // only the text steps of this walk, never the creation of the items
                    if (undoDepth() > base) {
                        log += "undo"
                        press(hasTestTag(UiTags.UNDO))
                    }
                }
                6 -> {
                    if (planner.writer.history.state.value.redo
                            .isNotEmpty()
                    ) {
                        log += "redo"
                        press(hasTestTag(UiTags.REDO))
                    }
                }
                7 -> {
                    log += "recreate"
                    recreate()
                }
                else -> {
                    log += "wait"
                    ui.mainClock.advanceTimeBy(random.nextLong(100, 900))
                    Thread.sleep(20)
                }
            }
            repeat(15) {
                ui.mainClock.advanceTimeByFrame()
                Thread.sleep(4)
            }
            clean()
        }
        settle()
        clean()
        val at = here()!!
        assertEquals(stored(at).first, fieldOrNull(UiTags.TITLE_FIELD), "seed $seed shown title: $log")
        assertEquals(stored(at).second, fieldOrNull(UiTags.NOTES_FIELD), "seed $seed shown notes: $log")
        ui.mainClock.autoAdvance = true
    }

    @Test
    fun undoAndRedoBetweenTheTypingNeverMovesTextToAnotherItem() {
        val seeds = System.getenv("TESTER_PAGE_SEEDS")?.toInt() ?: 3
        for (seed in 1..seeds) onPage { wanderWithUndo(seed) }
    }

    @Test
    fun aSlowWriteWhileMovingBetweenItemsKeepsBothTexts() =
        onPage {
            openP()
            gate.arm()
            type(UiTags.TITLE_FIELD, "P first")
            ui.mainClock.advanceTimeBy(700)
            pump("the write under way") { gate.entered.count == 0L }
            type(UiTags.TITLE_FIELD, "P second")
            openChild("A")
            pump("A's page") { fieldOrNull(UiTags.TITLE_FIELD) == "A" }
            type(UiTags.TITLE_FIELD, "A typed")
            type(UiTags.NOTES_FIELD, "A notes")
            back()
            gate.release.countDown()
            settle()

            assertEquals("P second" to "", stored("P"))
            assertEquals("A typed" to "A notes", stored("A"))
            // what the field shows here is left open: a page reopened while its own write is still held shows the old text
            ui.mainClock.autoAdvance = true
        }

    @Test
    fun aRotationWhileAWriteIsSlowLosesNothing() =
        onPage {
            openP()
            gate.arm()
            type(UiTags.TITLE_FIELD, "P first")
            ui.mainClock.advanceTimeBy(700)
            pump("the write under way") { gate.entered.count == 0L }
            type(UiTags.TITLE_FIELD, "P second")
            recreate()
            gate.release.countDown()
            settle()

            assertEquals("P second" to "", stored("P"))
            assertEquals("P second", fieldOrNull(UiTags.TITLE_FIELD))
            ui.mainClock.autoAdvance = true
        }

    @Test
    fun aRotationBeforeTheAutosaveLosesNothing() =
        onPage {
            openP()
            openChild("A")
            pump("A's page") { fieldOrNull(UiTags.TITLE_FIELD) == "A" }
            type(UiTags.TITLE_FIELD, "A turned")
            type(UiTags.NOTES_FIELD, "A notes")
            recreate()
            pump("A's page again") { fieldOrNull(UiTags.TITLE_FIELD) == "A turned" }
            settle()

            assertEquals("A turned" to "A notes", stored("A"))
            assertEquals("P" to "", stored("P"))
            ui.mainClock.autoAdvance = true
        }

    @Test
    fun undoWhileTheAutosaveIsSlowTakesBackThatTextAndNotAnEarlierChange() =
        onPage {
            openP()
            type(UiTags.NOTES_FIELD, "kept")
            settle()
            gate.arm()
            type(UiTags.TITLE_FIELD, "P second")
            ui.mainClock.advanceTimeBy(700)
            pump("the write under way") { gate.entered.count == 0L }
            press(hasTestTag(UiTags.UNDO))
            gate.release.countDown()
            settle()

            assertEquals("P" to "kept", stored("P"))
            assertEquals("P", fieldOrNull(UiTags.TITLE_FIELD))
            assertEquals("kept", fieldOrNull(UiTags.NOTES_FIELD))
            press(hasTestTag(UiTags.REDO))
            settle()
            assertEquals("P second" to "kept", stored("P"))
            assertEquals("P second", fieldOrNull(UiTags.TITLE_FIELD))
            ui.mainClock.autoAdvance = true
        }

    @Test
    fun undoAfterTypingOnDuringASlowWriteTakesBackTheWholeVisitAndRedoBringsItBack() =
        onPage {
            openP()
            type(UiTags.NOTES_FIELD, "kept")
            settle()
            gate.arm()
            type(UiTags.TITLE_FIELD, "P second")
            ui.mainClock.advanceTimeBy(700)
            pump("the write under way") { gate.entered.count == 0L }
            type(UiTags.TITLE_FIELD, "P third")
            press(hasTestTag(UiTags.UNDO))
            gate.release.countDown()
            settle()

            assertEquals("P" to "kept", stored("P"))
            assertEquals("P", fieldOrNull(UiTags.TITLE_FIELD))
            press(hasTestTag(UiTags.REDO))
            settle()
            assertEquals("P third" to "kept", stored("P"))
            ui.mainClock.autoAdvance = true
        }

    @Test
    fun redoTappedWithTextStillUnsavedKeepsTheText() =
        onPage {
            openP()
            type(UiTags.TITLE_FIELD, "P one")
            settle()
            press(hasTestTag(UiTags.UNDO))
            settle()
            type(UiTags.TITLE_FIELD, "P two")
            press(hasTestTag(UiTags.REDO))
            settle()

            assertEquals("P two" to "", stored("P"))
            assertEquals("P two", fieldOrNull(UiTags.TITLE_FIELD))
            ui.mainClock.autoAdvance = true
        }

    @Test
    fun clearingATitleAndLeavingAtOnceChangesNoTitle() =
        onPage {
            openP()
            type(UiTags.TITLE_FIELD, "")
            openChild("A")
            pump("A's page") { fieldOrNull(UiTags.TITLE_FIELD) == "A" }
            type(UiTags.TITLE_FIELD, "")
            back()
            settle()

            assertEquals("P" to "", stored("P"))
            assertEquals("A" to "", stored("A"))
            ui.mainClock.autoAdvance = true
        }

    @Test
    fun deletingFromTheMenuAfterTypingKeepsTheTextAndOneUndoBringsItBack() =
        onPage {
            openP()
            openChild("A")
            pump("A's page") { fieldOrNull(UiTags.TITLE_FIELD) == "A" }
            type(UiTags.TITLE_FIELD, "A doomed")
            press(hasTestTag(UiTags.DETAIL_MENU))
            press(hasTestTag(UiTags.option("Delete…")), scroll = false)
            // a hand cannot get through menu and dialog inside the 600 ms of the autosave: let it run, as it would
            ui.mainClock.advanceTimeBy(700)
            press(hasText("Delete") and hasClickAction(), scroll = false)
            pump("back on P") { fieldOrNull(UiTags.TITLE_FIELD) == "P" }
            settle()

            assertEquals(true to "A doomed", row("A"), "in the trash, with what was typed")
            assertEquals("P" to "", stored("P"))
            // one Undo brings it back as it was deleted
            press(hasTestTag(UiTags.UNDO))
            settle()
            assertEquals(false to "A doomed", row("A"))
            ui.mainClock.autoAdvance = true
        }

    @Test
    fun textPendingWhenTheItemIsDeletedElsewhereDoesNotBringItBack() =
        onPage {
            openP()
            openChild("A")
            pump("A's page") { fieldOrNull(UiTags.TITLE_FIELD) == "A" }
            type(UiTags.TITLE_FIELD, "A late")
            runBlocking { planner.items.delete(items.getValue("A").id) }
            pump("back on P") { fieldOrNull(UiTags.TITLE_FIELD) == "P" }
            settle()

            assertTrue(row("A").first, "stays deleted")
            assertEquals("P" to "", stored("P"))
            ui.mainClock.autoAdvance = true
        }

    @Test
    fun undoingASubtasksCreationFromItsOwnPageAfterTypingLeavesTheParentAlone() =
        onPage {
            openP()
            val fresh = runBlocking { Commands.addSubtask(env, items.getValue("P"), "C") }
            openChild("C")
            pump("C's page") { fieldOrNull(UiTags.TITLE_FIELD) == "C" }
            type(UiTags.TITLE_FIELD, "C typed")
            press(hasTestTag(UiTags.UNDO))
            settle()
            assertEquals("C", fieldOrNull(UiTags.TITLE_FIELD), "first Undo takes the text back")
            press(hasTestTag(UiTags.UNDO))
            settle()

            assertEquals("P", fieldOrNull(UiTags.TITLE_FIELD), "second Undo takes the subtask back and its page closes")
            assertTrue(runBlocking { planner.items.get(fresh.id)?.deleted != false }, "the subtask is gone")
            assertEquals("P" to "", stored("P"))
            ui.mainClock.autoAdvance = true
        }
}
