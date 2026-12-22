package com.kyle.planner.ui.model

import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.Project
import com.kyle.planner.domain.Recurrence
import com.kyle.planner.planning.BacklogNode
import com.kyle.planner.planning.DayLine
import com.kyle.planner.planning.DayPlan
import com.kyle.planner.planning.ProjectTree
import com.kyle.planner.planning.TimerState
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration

class DraftsTest {
    private val anchor = LocalDate(2026, 12, 22)

    @Test
    fun repeatDraftValidatesPerKind() {
        assertNull(RepeatDraft().problem())
        assertNull(RepeatDraft(RepeatKind.DAILY).problem())
        assertEquals("Pick at least one weekday", RepeatDraft(RepeatKind.WEEKDAYS).problem())
        assertNull(RepeatDraft(RepeatKind.WEEKDAYS, setOf(DayOfWeek.MONDAY)).problem())
        assertEquals("Enter a number of days from 1 to 365", RepeatDraft(RepeatKind.EVERY_N_DAYS, n = "0").problem())
        assertEquals("Enter a number of days from 1 to 365", RepeatDraft(RepeatKind.EVERY_N_DAYS, n = "366").problem())
        assertNull(RepeatDraft(RepeatKind.EVERY_N_DAYS, n = " 365 ").problem())
        assertEquals("Enter how many times per week, 1 to 7", RepeatDraft(RepeatKind.TIMES_PER_WEEK, n = "8").problem())
        assertNull(RepeatDraft(RepeatKind.TIMES_PER_WEEK, n = "7").problem())
    }

    @Test
    fun repeatDraftRoundTripsThroughRules() {
        val rules =
            listOf(
                null,
                Recurrence.Daily,
                Recurrence.Weekdays(setOf(DayOfWeek.TUESDAY, DayOfWeek.FRIDAY)),
                Recurrence.EveryNDays(4, anchor),
                Recurrence.TimesPerWeek(3),
            )
        for (rule in rules) assertEquals(rule, RepeatDraft.of(rule).rule(anchor))
    }

    @Test
    fun quickAddProblemsAreReportedInOrder() {
        assertEquals("Enter a title", QuickAddDraft().problem())
        assertEquals("Start time looks wrong; use 07:30", QuickAddDraft(title = "x", start = "99").problem())
        assertEquals("Duration must be 1 to 1440 minutes", QuickAddDraft(title = "x", minutes = "0").problem())
        assertEquals("Target must be 1 to 1440 minutes", QuickAddDraft(title = "x", target = "2000").problem())
        assertEquals(
            "Pick at least one weekday",
            QuickAddDraft(title = "x", repeat = RepeatDraft(RepeatKind.WEEKDAYS)).problem(),
        )
        assertNull(QuickAddDraft(title = " x ", start = "7:30", minutes = "30", target = "60").problem())
    }

    @Test
    fun quickAddItemKeepsStartAndMinutesAsDefaultsOnlyForRepeatingItems() {
        val once = QuickAddDraft(title = " Pay rent ", start = "0730", minutes = "15", target = "20").item("i1", "k")
        assertEquals("Pay rent", once.title)
        assertNull(once.defaultStartTime)
        assertNull(once.defaultMinutes)
        assertEquals(20, once.targetMinutes)

        val habit =
            QuickAddDraft(title = "Run", kind = ItemKind.HABIT, repeat = RepeatDraft(RepeatKind.DAILY), start = "0730", minutes = "15")
                .item("i2", "k")
        assertEquals(LocalTime(7, 30), habit.defaultStartTime)
        assertEquals(15, habit.defaultMinutes)
    }

    private fun dayLine(
        id: String,
        parent: String? = null,
        status: OccurrenceStatus = OccurrenceStatus.OPEN,
    ): DayLine {
        val item =
            com.kyle.planner.domain
                .Item(id, ItemKind.TASK, id, parentId = parent, sortKey = id)
        val occ =
            com.kyle.planner.domain
                .Occurrence(id, anchor, status)
        return DayLine(item, occ, false, false, emptyList(), null, TimerState(null, null, Duration.ZERO), null)
    }

    @Test
    fun nestUnderParentsListsChildrenRightUnderTheirParentAndSurvivesCycles() {
        val lines = listOf(dayLine("c1", "p"), dayLine("p"), dayLine("c2", "p"), dayLine("x"))
        val nested = nestUnderParents(lines).map { it.first.item.id to it.second }
        assertEquals(listOf("p" to 0, "c1" to 1, "c2" to 1, "x" to 0), nested)

        val cycle = listOf(dayLine("a", "b"), dayLine("b", "a"))
        assertEquals(setOf("a", "b"), nestUnderParents(cycle).map { it.first.item.id }.toSet())
        assertEquals(2, nestUnderParents(cycle).size)
    }

    @Test
    fun doneCountCountsTopLevelLinesAndIgnoresSkippedAndMoved() {
        val lines =
            listOf(
                dayLine("p", status = OccurrenceStatus.DONE),
                dayLine("c", "p"),
                dayLine("a"),
                dayLine("s", status = OccurrenceStatus.SKIPPED),
                dayLine("m", status = OccurrenceStatus.MOVED),
            )
        val plan = DayPlan(anchor, anchor, true, emptyList(), lines, emptyList())
        assertEquals(1 to 2, doneCount(plan))
    }

    private fun node(
        id: String,
        parent: String? = null,
        children: List<BacklogNode> = emptyList(),
    ) = BacklogNode(
        com.kyle.planner.domain
            .Item(id, ItemKind.TASK, id, parentId = parent, sortKey = id),
        false,
        null,
        children,
    )

    @Test
    fun planRowsShowChildrenOnlyUnderExpandedNodesAndHabitsLast() {
        val project = Project("p1", "Home")
        val tree = ProjectTree(project, listOf(node("t1", children = listOf(node("t2", "t1"))), node("t3")))
        val inbox = ProjectTree(null, emptyList())
        val habits =
            listOf(
                com.kyle.planner.domain
                    .Item("h2", ItemKind.HABIT, "H2", sortKey = "b"),
                com.kyle.planner.domain
                    .Item("h1", ItemKind.HABIT, "H1", sortKey = "a"),
            )

        val collapsed = planRows(listOf(tree, inbox), habits, emptySet())
        assertEquals(
            listOf("project_p1", "node_t1", "node_t3", "project_inbox", "habits", "habit_h1", "habit_h2"),
            collapsed.map { it.key },
        )
        assertEquals(true, (collapsed[3] as PlanRow.Header).empty)

        val open = planRows(listOf(tree), emptyList(), setOf("t1"), titleOf = { "Parent $it" })
        assertEquals(listOf("project_p1", "node_t1", "node_t2", "node_t3"), open.map { it.key })
        assertEquals(1, (open[2] as PlanRow.Node).depth)
        assertEquals(true, (open[1] as PlanRow.Node).expanded)
        assertNull((open[2] as PlanRow.Node).parentTitle)
    }
}
