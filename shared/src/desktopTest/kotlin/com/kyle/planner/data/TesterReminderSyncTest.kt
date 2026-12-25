@file:Suppress("MaxLineLength", "LongMethod", "MagicNumber", "TooManyFunctions")

package com.kyle.planner.data

import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.Project
import com.kyle.planner.importing.ImportFile
import com.kyle.planner.importing.ImportProject
import com.kyle.planner.importing.ImportTask
import com.kyle.planner.sync.Change
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Tester (T-023): what `reminderMinutesBefore`, and the writing of a cleared field as null, do to the log and to sync. */
class TesterReminderSyncTest {
    private fun task(
        id: String,
        reminder: Int? = null,
    ) = Item(id, ItemKind.TASK, id, sortKey = id, reminderMinutesBefore = reminder)

    /** The changes [block] appends, as "entity.field=value". */
    private suspend fun TestPlanner.written(block: suspend () -> Unit): List<String> {
        val before =
            planner.changes
                .all()
                .map { it.id }
                .toSet()
        block()
        return planner.changes
            .all()
            .filter { it.id !in before }
            .map { "${it.key.entity}.${it.key.field}=${it.value}" }
    }

    private suspend fun TestPlanner.remind(
        id: String,
        minutes: Int?,
    ) = planner.items.update(id) { it.copy(reminderMinutesBefore = minutes) }

    @Test
    fun settingAndClearingLogExactlyOneRowAndNothingElseIsRewritten(): Unit =
        runBlocking {
            val t = TestPlanner("a")
            val items = t.planner.items
            val creation = t.written { items.create(task("plain")) }
            assertTrue(creation.none { "reminder" in it || "externalId" in it || "doneOverride" in it }, "$creation")
            assertEquals(emptyList(), t.written { t.remind("plain", null) })
            assertEquals(listOf("item.title=\"x\""), t.written { items.update("plain") { it.copy(title = "x") } })
            assertEquals(listOf("item.reminderMinutesBefore=0"), t.written { t.remind("plain", 0) })
            assertEquals(emptyList(), t.written { t.remind("plain", 0) })
            assertEquals(listOf("item.title=\"y\""), t.written { items.update("plain") { it.copy(title = "y") } })
            assertEquals(listOf("item.reminderMinutesBefore=null"), t.written { t.remind("plain", null) })
            assertEquals(emptyList(), t.written { t.remind("plain", null) })
            assertEquals(listOf("item.title=\"z\""), t.written { items.update("plain") { it.copy(title = "z") } })
            assertNull(items.get("plain")?.reminderMinutesBefore)
            assertEquals(listOf("item.reminderMinutesBefore=1440"), t.written { t.remind("plain", 1440) })
        }

    @Test
    fun theOtherOptionalFieldsAreStillLeftAloneByEditsThatDoNotTouchThem(): Unit =
        runBlocking {
            val t = TestPlanner("a")
            t.planner.writer.write {
                it.items.create(
                    Item("i", ItemKind.TASK, "i", sortKey = "i", externalId = "ext", doneOverride = false),
                )
            }
            t.planner.writer.write { it.projects.create(Project("p", "p", sortKey = "p", externalId = "pe", notes = "n")) }
            assertEquals(listOf("item.reminderMinutesBefore=5"), t.written { t.remind("i", 5) })
            assertEquals(listOf("item.reminderMinutesBefore=null"), t.written { t.remind("i", null) })
            assertEquals(listOf("project.name=\"q\""), t.written { t.planner.projects.update("p") { it.copy(name = "q") } })
            val item = assertNotNull(t.planner.items.get("i"))
            assertEquals("ext" to false, item.externalId to item.doneOverride)
            val project = assertNotNull(t.planner.projects.get("p"))
            assertEquals("pe" to "n", project.externalId to project.notes)
            // the other side of the Writer change: an optional field that IS cleared now reaches the row
            assertEquals(listOf("project.notes=null"), t.written { t.planner.projects.update("p") { it.copy(notes = null) } })
            assertNull(
                t.planner.projects
                    .get("p")
                    ?.notes,
            )
        }

    @Test
    fun replicasReceivingSetsAndClearsInAnyOrderConverge() {
        var clears = 0
        repeat(150) { seed ->
            runBlocking {
                val random = Random(seed)
                val devices = listOf(TestPlanner("a"), TestPlanner("b"), TestPlanner("c"))
                devices[0].planner.items.create(task("i", 10))
                devices[0].planner.items.create(task("j"))
                devices.drop(1).forEach { it.planner.writer.applyRemote(devices[0].planner.changes.all()) }
                repeat(25) {
                    val d = devices[random.nextInt(3)]
                    d.clock.nowMs += random.nextLong(0, 3)
                    val id = if (random.nextBoolean()) "i" else "j"
                    when (random.nextInt(6)) {
                        0, 1 -> d.remind(id, null)
                        2, 3 -> d.remind(id, random.nextInt(4) * 5)
                        4 -> d.planner.items.update(id) { it.copy(title = "t${random.nextInt(9)}") }
                        else -> d.planner.writer.applyRemote(devices[random.nextInt(3)].planner.changes.all())
                    }
                }
                val all: List<Change> = devices.flatMap { it.planner.changes.all() }.distinctBy { it.id }
                clears += all.count { it.key.field == "reminderMinutesBefore" && it.value == JsonNull }
                devices.forEach { d ->
                    val delivery = (all + all.shuffled(random).take(5)).shuffled(random)
                    var at = 0
                    while (at < delivery.size) {
                        val size = 1 + random.nextInt(6)
                        d.planner.writer.applyRemote(delivery.subList(at, minOf(at + size, delivery.size)))
                        at += size
                    }
                }
                val fresh = TestPlanner("z")
                fresh.planner.writer.applyRemote(all.shuffled(random))
                for (other in devices.drop(1) + fresh) {
                    assertEquals(devices[0].rows("item"), other.rows("item"), "seed $seed ${other.device} items")
                    assertEquals(devices[0].rows("field_clock"), other.rows("field_clock"), "seed $seed ${other.device} clocks")
                }
                for (id in listOf("i", "j")) {
                    val latest =
                        all
                            .filter { it.key.entityId == id && it.key.field == "reminderMinutesBefore" }
                            .maxByOrNull { it.hlc.encode() + it.id }
                    val expected = latest?.value?.takeUnless { it == JsonNull }?.let { (it as JsonPrimitive).content.toInt() }
                    assertEquals(
                        expected,
                        fresh.planner.items
                            .get(id)
                            ?.reminderMinutesBefore,
                        "seed $seed $id",
                    )
                }
            }
        }
        assertTrue(clears > 300, "too few clears: $clears")
    }

    @Test
    fun aRemoteValueOutOfRangeIsReadWithinRangeAndAWrongTypeIsRefused(): Unit =
        runBlocking {
            val a = TestPlanner("a")
            a.planner.items.create(task("i", 10))
            val set =
                a.planner.changes
                    .all()
                    .first { it.key.field == "reminderMinutesBefore" }
            val b = TestPlanner("b")
            b.planner.writer.applyRemote(a.planner.changes.all())
            b.clock.nowMs += 10
            b.remind("i", 20)
            val newer =
                b.planner.changes
                    .all()
                    .last()
            val wrong = newer.copy(id = "w", value = JsonPrimitive("soon"))
            assertEquals(listOf(ApplyOutcome.REJECTED), a.planner.writer.applyRemote(listOf(wrong)))
            a.planner.writer.applyRemote(listOf(newer.copy(id = "n", value = JsonPrimitive(Long.MIN_VALUE))))
            assertEquals(
                0,
                a.planner.items
                    .get("i")
                    ?.reminderMinutesBefore,
            )
            assertEquals(JsonPrimitive(10), set.value)
        }

    private fun file(done: Boolean = false) =
        ImportFile(listOf(ImportProject("P", "proj", tasks = listOf(ImportTask("T", "task", done = done)))))

    @Test
    fun aReImportAndARestoreByImportKeepTheReminder(): Unit =
        runBlocking {
            val t = TestPlanner("a")
            val planning =
                com.kyle.planner.planning
                    .Planning(t.planner)
            planning.importer.apply(file())
            val id =
                t.planner.items
                    .observeAll()
                    .first()
                    .single()
                    .id
            t.remind(id, 30)
            assertEquals(emptyList(), t.written { planning.importer.apply(file()) })
            val changed = t.written { planning.importer.apply(file(done = true)) }
            assertTrue(changed.none { "reminder" in it }, "$changed")
            t.planner.items.delete(id)
            val restored = t.written { planning.importer.apply(file()) }
            assertTrue(restored.none { "reminder" in it }, "$restored")
            assertEquals(
                30,
                t.planner.items
                    .get(id)
                    ?.reminderMinutesBefore,
            )
        }

    @Test
    fun aPurgeStubLosesItsReminderAndAnErasedItemLeavesNoReminderBehind(): Unit =
        runBlocking {
            val t = TestPlanner("a")
            val planning =
                com.kyle.planner.planning
                    .Planning(t.planner)
            val date = LocalDate(2026, 12, 24)
            t.planner.items.create(task("i", 10))
            t.planner.items.create(task("gone", 10))
            planning.timeLog.logTime("i", date, 5)
            t.planner.items.delete("i")
            t.planner.items.delete("gone")
            t.clock.nowMs += 31L * 86_400_000
            t.planner.trash.purge()
            assertEquals(1, t.rows("item").size, "only the stub of the item with logged time is left")
            assertNull(
                t.planner.items
                    .get("i")
                    ?.reminderMinutesBefore,
            )
            assertTrue(t.rows("field_clock").none { "reminderMinutesBefore" in it })
        }
}
