@file:Suppress("FunctionNaming", "MaxLineLength")

package com.kyle.planner.data

import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.OccurrenceId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Ignore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private const val MINUTE = 60_000L
private const val HOUR = 60 * MINUTE

/** 2026-12-24T19:00Z. */
private const val SEVEN_PM = 1_798_138_800_000L

private val today = LocalDate(2026, 12, 24)

/**
 * Tester (T-020): the three D17 cases and the D18 case. They describe what T-012 (sync) has to deliver and fail on
 * today's single-device code, so they stay ignored until then (behaviour-rules section 9).
 */
class TesterDeferredSyncTest {
    private suspend fun TestPlanner.sync(from: TestPlanner) = planner.writer.applyRemote(from.planner.changes.all())

    private suspend fun TestPlanner.shownParents() =
        planner.items
            .observeAll()
            .first()
            .associate { it.id to it.parentId }

    /** The stored row: the repository hides entries of deleted items. */
    private fun TestPlanner.entry(id: String) =
        assertNotNull(
            planner.db.timeEntryQueries
                .selectById(id)
                .executeAsOne()
                .toDomainOrNull(),
        )

    @Test
    @Ignore("Deferred to T-012 (D17/D18)")
    fun r31_cascadeDeleteAndDescendantCountFollowTheDisplayedTree() =
        runTest {
            val a = TestPlanner("a")
            val b = TestPlanner("b")
            a.planner.items.create(Item("p", ItemKind.TASK, "P"))
            a.planner.items.create(Item("q", ItemKind.TASK, "Q"))
            b.sync(a)
            a.planner.items.update("p") { it.copy(parentId = "q") }
            b.clock.nowMs += MINUTE
            b.planner.items.update("q") { it.copy(parentId = "p") }
            a.sync(b)
            // the older edge (p -> q) is broken on screen: p is top level and q is shown as p's subtask
            assertEquals(mapOf("p" to null, "q" to "p"), a.shownParents())
            assertEquals(0, a.planner.items.descendantCount("q"), "q has no subtasks on screen")
            a.planner.items.delete("q")
            assertNotNull(a.planner.items.get("p"), "deleting the subtask must not delete the task above it")
        }

    @Test
    @Ignore("Deferred to T-012 (D17/D18)")
    fun r32_aTimerStoppedByARemoteTombstoneFromAFastClockEndsNoLaterThanNow() =
        runTest {
            val a = TestPlanner("a")
            val b = TestPlanner("b")
            a.clock.nowMs = SEVEN_PM - HOUR
            a.planner.items.create(Item("h1", ItemKind.HABIT, "H"))
            b.sync(a)
            a.planner.timeEntries.start("t1", OccurrenceId.of("h1", today), a.clock.now())
            b.clock.nowMs = SEVEN_PM + 2 * HOUR // B's clock is two hours fast
            b.planner.items.delete("h1")
            a.clock.nowMs = SEVEN_PM
            a.sync(b)
            assertNull(a.planner.items.get("h1"))
            val endedAt = assertNotNull(a.entry("t1").endedAt)
            assertTrue(endedAt <= Instant.fromEpochMilliseconds(SEVEN_PM), "ended at $endedAt")
        }

    @Test
    @Ignore("Deferred to T-012 (D17/D18)")
    fun r32_aTombstoneReleasedFromQuarantineNeverEndsATimerInTheFuture() =
        runTest {
            val a = TestPlanner("a")
            val c = TestPlanner("c")
            a.clock.nowMs = SEVEN_PM
            a.planner.items.create(Item("h1", ItemKind.HABIT, "H"))
            c.sync(a)
            a.planner.timeEntries.start("t1", OccurrenceId.of("h1", today), a.clock.now())
            c.clock.nowMs = SEVEN_PM + 30 * HOUR
            c.planner.items.delete("h1")
            assertTrue(ApplyOutcome.QUARANTINED in a.sync(c))
            assertNull(a.entry("t1").endedAt)
            a.clock.nowMs = SEVEN_PM + 7 * HOUR // now only 23 hours behind: released
            a.planner.writer.retryQuarantined()
            assertNull(a.planner.items.get("h1"))
            val endedAt = assertNotNull(a.entry("t1").endedAt)
            assertTrue(endedAt <= a.clock.now(), "ended at $endedAt, now ${a.clock.now()}")
        }

    @Test
    @Ignore("Deferred to T-012 (D17/D18)")
    fun d18_aSubtaskCreatedWhileItsParentIsDeletedElsewhereSurvivesAsATopLevelTask() =
        runTest {
            val a = TestPlanner("a")
            val b = TestPlanner("b")
            a.planner.items.create(Item("t", ItemKind.TASK, "T"))
            a.planner.items.create(Item("s1", ItemKind.TASK, "S1", parentId = "t"))
            b.sync(a)
            a.clock.nowMs += MINUTE
            a.planner.items.delete("t")
            b.clock.nowMs += 2 * MINUTE
            b.planner.items.create(Item("s2", ItemKind.TASK, "S2", parentId = "t"))
            a.sync(b)
            b.sync(a)
            for (device in listOf(a, b)) {
                assertNull(device.planner.items.get("t"), device.device)
                assertNull(device.planner.items.get("s1"), device.device)
                assertEquals(mapOf<String, String?>("s2" to null), device.shownParents(), "${device.device}: s2 is top level")
            }
        }
}
