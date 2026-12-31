@file:Suppress("FunctionNaming", "LongMethod", "CyclomaticComplexMethod", "MaxLineLength", "NestedBlockDepth")
@file:OptIn(ExperimentalTestApi::class)

package com.kyle.planner.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.kyle.planner.data.JvmDriverFactory
import com.kyle.planner.data.Planner
import com.kyle.planner.data.TestClock
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.Project
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.Commands
import com.kyle.planner.ui.model.InMemoryDevicePrefs
import com.kyle.planner.ui.model.QuickAddDraft
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZone
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals

/** The words of the top bars and switches that must never wrap or be cut. */
private val WORDS = setOf("Plan", "New project", "Task", "Habit", "List", "Calendar", "Day", "Week", "Month", "Stats", "Settings")

/** Anything this far from the top can belong to a top bar, a switch row or the row under the Plan bar. */
private const val TOP = 140f

/**
 * T-025 round 2: every top bar at every width from 320 to 780 dp and text size up to 2x, upright and on its side. One
 * app, resized in place, so that the steps can be fine enough to hit the widths where the Plan bar changes shape.
 */
class TesterTopBarSweepTest {
    private var width by mutableStateOf(420)
    private var height by mutableStateOf(800)
    private var scale by mutableStateOf(1f)
    private val problems = linkedMapOf<String, MutableList<String>>()

    private fun ComposeUiTest.check(
        screen: String,
        buttons: List<String>,
        words: List<String>,
    ) {
        waitForIdle()
        val at = "${width}x$height x$scale"
        val root = onAllNodes(isRoot(), useUnmergedTree = true).onFirst().fetchSemanticsNode()

        fun add(problem: String) = problems.getOrPut("$screen: $problem") { mutableListOf() }.add(at)
        val seen = mutableSetOf<String>()
        val found = mutableSetOf<String>()

        fun walk(node: SemanticsNode) {
            val tag = node.config.getOrNull(SemanticsProperties.TestTag)
            if (tag != null && tag in buttons) {
                found += tag
                val bounds = node.boundsInRoot
                val touch = node.touchBoundsInRoot
                if (bounds.left < 0 || bounds.right > width + 0.5f || bounds.width < 39f) add("$tag off screen or squeezed")
                if (touch.width < 47.5f || touch.height < 47.5f) add("$tag touch target under 48 dp")
            }
            val results = mutableListOf<TextLayoutResult>()
            node.config
                .getOrNull(SemanticsActions.GetTextLayoutResult)
                ?.action
                ?.invoke(results)
            val layout = results.firstOrNull()
            if (layout != null && node.boundsInRoot.top < TOP) {
                val text = layout.layoutInput.text.text
                if (text in WORDS) {
                    seen += text
                    val needs = layout.multiParagraph.maxIntrinsicWidth
                    if (layout.lineCount > 1) add("'$text' on ${layout.lineCount} lines")
                    if (needs > node.size.width + 0.5f && layout.lineCount == 1) add("'$text' cut")
                    if (node.positionInRoot.x + node.size.width > width + 0.5f) add("'$text' runs off the screen")
                }
            }
            node.children.forEach(::walk)
        }
        walk(root)
        (buttons - found).forEach { add("$it missing") }
        (words - seen).forEach { add("'$it' not shown") }
    }

    private fun ComposeUiTest.sweep(
        screen: String,
        widths: IntProgression,
        heights: List<Int>,
        buttons: (Int) -> List<String>,
        words: List<String>,
    ) {
        for (h in heights) {
            for (s in listOf(1f, 1.15f, 1.3f, 1.5f, 1.8f, 2f)) {
                for (w in widths) {
                    width = w
                    height = h
                    scale = s
                    check(screen, buttons(h), words)
                }
            }
        }
        width = 420
        height = 800
        scale = 1f
        waitForIdle()
    }

    private fun ComposeUiTest.tap(tag: String) {
        waitUntil(timeoutMillis = 10_000) { onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }
        val node = onAllNodes(hasTestTag(tag)).onFirst()
        runCatching { node.performScrollTo() }
        node.performClick()
        waitForIdle()
    }

    @Test
    fun everyTopBarKeepsItsWordsAndButtonsAtEveryWidthAndTextSize() =
        runDesktopComposeUiTest(width = 800, height = 900) {
            val file = Files.createTempDirectory("sweep").resolve("planner.db")
            val ids = AtomicInteger()
            val planner =
                Planner(JvmDriverFactory(file).create(), TestClock(UI_NOW), { TimeZone.UTC }, ids = { "s-${ids.incrementAndGet()}" })
            val env = AppEnv(planner, { TimeZone.UTC }, InMemoryDevicePrefs())
            val (task, habit) =
                runBlocking {
                    planner.projects.create(Project("p", "Home renovation and garden", sortKey = "a"))
                    val t = Commands.quickAdd(env, QuickAddDraft(title = "Water the plants", projectId = "p"), THU)
                    val h = Commands.quickAdd(env, QuickAddDraft(title = "Run", kind = ItemKind.HABIT), THU)
                    t.id to h.id
                }
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(1f, scale)) {
                    Box(Modifier.requiredSize(width.dp, height.dp)) { App { env } }
                }
            }
            val pair = { _: Int -> listOf(UiTags.UNDO, UiTags.REDO) }
            // a phone on its side gives the calendar one button for both
            val onCalendar = { h: Int -> if (h < 500) listOf(UiTags.HISTORY_MENU) else listOf(UiTags.UNDO, UiTags.REDO) }
            val tall = listOf(780)
            val both = listOf(780, 360)

            tap(RowTags.row(task))
            sweep("task page", 320..780 step 12, both, pair, listOf("Task"))
            tap(UiTags.crumb("p"))
            // the page is empty until the project has been read: wait, or the first size is checked too early
            waitUntil(timeoutMillis = 10_000) { onAllNodes(hasText("New project")).fetchSemanticsNodes().isNotEmpty() }
            sweep("project page", 320..780 step 4, both, pair, listOf("Plan", "New project"))
            tap(UiTags.BACK)
            tap(UiTags.BACK)
            tap(RowTags.row(habit))
            // the bar says "Task" until the item has been read
            waitUntil(timeoutMillis = 10_000) { onAllNodes(hasText("Habit")).fetchSemanticsNodes().isNotEmpty() }
            sweep("habit page", 320..780 step 12, both, pair, listOf("Habit"))
            tap(UiTags.BACK)
            sweep("today list", 320..780 step 20, tall, pair, listOf("List", "Calendar"))
            tap(CalendarTags.MODE_CALENDAR)
            for (view in listOf("Day", "Week", "Month")) {
                onAllNodes(hasText(view)).onFirst().performClick()
                waitForIdle()
                sweep("calendar $view", 320..780 step 20, tall, pair, listOf("List", "Calendar", "Day", "Week", "Month"))
                sweep(
                    "calendar $view on its side",
                    560..920 step 20,
                    listOf(360),
                    onCalendar,
                    listOf("List", "Calendar", "Day", "Week", "Month"),
                )
            }
            tap(UiTags.NAV_PLAN)
            sweep("plan tab", 320..780 step 4, both, pair, listOf("Plan", "New project"))
            tap(UiTags.NAV_STATS)
            sweep("stats", 320..780 step 20, both, pair, emptyList())
            tap(UiTags.NAV_SETTINGS)
            sweep("settings", 320..780 step 20, both, pair, emptyList())

            val report = problems.map { (problem, at) -> "$problem at ${at.size} sizes, e.g. ${at.take(6)}" }
            println("SWEEP:\n" + report.joinToString("\n"))
            assertEquals(emptyList(), report)
        }
}
