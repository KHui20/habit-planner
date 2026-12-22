@file:Suppress("MaxLineLength", "LargeClass", "LongMethod", "FunctionNaming", "CyclomaticComplexMethod", "NestedBlockDepth")

package com.kyle.planner.data

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.kyle.planner.db.PlannerDatabase
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.OccurrenceId
import com.kyle.planner.sync.Change
import com.kyle.planner.sync.DELETED_FIELD
import com.kyle.planner.sync.FieldKey
import com.kyle.planner.sync.Hlc
import com.kyle.planner.sync.applyChange
import com.kyle.planner.sync.beats
import com.kyle.planner.sync.foldChanges
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant

private const val SOAK_SEED = 20261222
private const val SCENARIOS = 5_200
private const val OPS_PER_SCENARIO = 24
private const val START = 1_798_106_400_000L
private const val HOUR = 3_600_000L
private const val DAY = 24 * HOUR

private val TABLES =
    listOf(
        "meta",
        "peer_cursor",
        "change_log",
        "day_setting",
        "field_clock",
        "item",
        "occurrence",
        "project",
        "schedule",
        "settings",
        "time_entry",
    )

/** A running timer, as the app reads it: a half-synced entry with no occurrence or start yet is not one. */
private const val RUNNING =
    "SELECT id FROM time_entry WHERE ended_at IS NULL AND deleted = 0 AND started_at IS NOT NULL AND occurrence_id IS NOT NULL"

private fun SqlDriver.table(sql: String): List<List<String?>> =
    executeQuery(null, sql, { cursor ->
        val rows = mutableListOf<List<String?>>()
        val columns =
            sql
                .substringAfter("SELECT ")
                .substringBefore(" FROM")
                .split(",")
                .size
        while (cursor.next().value) rows += List(columns) { cursor.getString(it) }
        QueryResult.Value(rows)
    }, 0).value

/** What the run actually exercised, so the soak cannot pass by doing nothing. */
private class Coverage {
    val scenarios = AtomicInteger()
    val localWrites = AtomicInteger()
    val delivered = AtomicInteger()
    val duplicates = AtomicInteger()
    val quarantined = AtomicInteger()
    val released = AtomicInteger()
    val timerStarts = AtomicInteger()
    val deletes = AtomicInteger()
    val reCreates = AtomicInteger()
    val equalClockPairs = AtomicInteger()
    val restarts = AtomicInteger()
    val brokenCycles = AtomicInteger()
}

/**
 * One SQLite replica with its own wall clock, beside a pure model of it: the set of changes it has applied, whose
 * [foldChanges] the database must equal at every step. The model is fed from what was delivered, not read back.
 */
private class Replica(
    val name: String,
    val driver: SqlDriver,
    private val world: World,
) {
    var skew = 0L
    private var nextId = 0
    private var lastRow = 0L
    val applied = LinkedHashSet<Change>()
    val waiting = LinkedHashSet<Change>()
    var model: Map<FieldKey, Change> = emptyMap()
    lateinit var planner: Planner

    val now: Long get() = world.time + skew

    fun reset() {
        TABLES.forEach { driver.execute(null, "DELETE FROM $it", 0) }
        skew = 0
        nextId = 0
        lastRow = 0
        applied.clear()
        waiting.clear()
        model = emptyMap()
        open()
    }

    fun open() {
        planner =
            Planner(
                driver,
                object : Clock {
                    override fun now() = Instant.fromEpochMilliseconds(this@Replica.now)
                },
                { TimeZone.UTC },
                ids = { "$name-${++nextId}" },
                deviceIds = { name },
                context = EmptyCoroutineContext,
            )
    }

    /** Every change this replica holds (applied or waiting), as another device would receive them. */
    fun held(): List<Change> = applied.toList() + waiting

    private fun accept(change: Change) {
        applied += change
        model = model.applyChange(change)
    }

    /** Picks up the rows this device wrote itself since the last call (timer stops included). */
    fun absorbLocal(skip: Set<Change> = emptySet()) {
        val rows =
            driver.table(
                "SELECT id,device_id,hlc,entity,entity_id,field,value_json,rowid FROM change_log WHERE rowid > $lastRow ORDER BY rowid",
            )
        for (row in rows) {
            lastRow = row[7]!!.toLong()
            val change =
                Change(
                    row[0]!!,
                    row[1]!!,
                    Hlc.decode(row[2]!!),
                    FieldKey(row[3]!!, row[4]!!, row[5]!!),
                    Json.parseToJsonElement(row[6]!!),
                )
            if (change.deviceId == name && change !in skip) {
                accept(change)
                world.coverage.localWrites.incrementAndGet()
            }
        }
    }

    suspend fun receive(
        changes: List<Change>,
        context: String,
    ) {
        val limit = now + DAY
        val releasedFirst = waiting.filter { it.hlc.wallMs <= limit }
        releasedFirst.forEach {
            waiting -= it
            accept(it)
        }
        world.coverage.released.addAndGet(releasedFirst.size)
        val expected =
            changes.map { change ->
                when {
                    change in applied -> ApplyOutcome.DUPLICATE.also { world.coverage.duplicates.incrementAndGet() }
                    change.hlc.wallMs > limit -> {
                        waiting += change
                        world.coverage.quarantined.incrementAndGet()
                        ApplyOutcome.QUARANTINED
                    }
                    else -> {
                        val outcome = if (change.beats(model[change.key])) ApplyOutcome.WON else ApplyOutcome.LOST
                        waiting -= change
                        accept(change)
                        outcome
                    }
                }
            }
        val outcomes = planner.writer.applyRemote(changes)
        for ((i, change) in changes.withIndex()) {
            // a tombstone earlier in this batch may have stopped one of our timers, which then beats a delivered stop
            val beatenByOurOwnStop =
                expected[i] == ApplyOutcome.WON &&
                    outcomes[i] == ApplyOutcome.LOST &&
                    change.key.field == "endedAt" &&
                    clocks().getValue(change.key)[0]!!.endsWith("-$name")
            if (!beatenByOurOwnStop) assertEquals(expected[i], outcomes[i], "$context: $change")
        }
        world.coverage.delivered.addAndGet(changes.size)
        absorbLocal(changes.toSet())
    }

    suspend fun retry(context: String) {
        val limit = now + DAY
        val released = waiting.filter { it.hlc.wallMs <= limit }
        val stillWaiting = waiting.size - released.size
        val outcomes = planner.writer.retryQuarantined()
        assertEquals(stillWaiting, outcomes.count { it == ApplyOutcome.QUARANTINED }, context)
        assertEquals(released.size + stillWaiting, outcomes.size, context)
        released.forEach {
            waiting -= it
            accept(it)
        }
        world.coverage.released.addAndGet(released.size)
        absorbLocal()
    }

    fun clocks(): Map<FieldKey, List<String?>> =
        driver
            .table("SELECT entity,entity_id,field,hlc,change_id,value_json FROM field_clock")
            .associate { FieldKey(it[0]!!, it[1]!!, it[2]!!) to it.drop(3) }

    fun assertMatchesModel(context: String) {
        assertEquals(model.mapValues { listOf(it.value.hlc.encode(), it.value.id, it.value.value.toString()) }, clocks(), context)
    }

    /** The entity tables hold exactly the winning values. */
    fun assertTablesMatchModel(context: String) {
        val byEntity = model.values.groupBy { it.key.entity }
        for ((entity, changes) in byEntity) {
            val spec = checkNotNull(Entities.byName(entity))
            val columns = spec.columns.map { it.name }
            val rows = driver.table("SELECT ${(listOf("id") + columns).joinToString(",")} FROM ${spec.table}").associateBy { it[0]!! }
            assertEquals(changes.map { it.key.entityId }.toSet(), rows.keys, "$context $entity ids")
            for (change in changes) {
                val column = checkNotNull(spec.column(change.key.field))
                val expected = column.encode(change.value).getOrThrow()?.toString()
                assertEquals(expected, rows.getValue(change.key.entityId)[1 + columns.indexOf(column.name)], "$context ${change.key}")
            }
        }
    }

    suspend fun tree(): Map<String, String?> =
        planner.items
            .observeAll()
            .first()
            .associate { it.id to it.parentId }
}

private class World(
    val coverage: Coverage,
    pool: List<SqlDriver>,
) {
    var time = START
    private val all = pool.mapIndexed { i, driver -> Replica(('a' + i).toString(), driver, this) }
    private val today = LocalDate(2026, 12, 24)

    suspend fun run(seed: Int) {
        val random = Random(seed)
        time = START
        val replicas = all.take(random.nextInt(3, 6))
        replicas.forEach { it.reset() }
        // one scenario in three has clocks up to 30 hours apart, so changes are quarantined and released
        val skewed = seed % 3 == 0
        if (skewed) replicas.forEach { it.skew = random.nextLong(-30, 31) * HOUR }
        repeat(OPS_PER_SCENARIO) { step ->
            val context = "seed $seed step $step"
            // mostly equal clocks (device-id ties), sometimes moving on, sometimes jumping back
            when (random.nextInt(8)) {
                0 -> time += random.nextLong(1, 5_000)
                1 -> replicas.random(random).skew -= random.nextLong(1, 90_000)
                2 -> if (skewed) time += random.nextLong(1, 20) * HOUR
            }
            val replica = replicas.random(random)
            operate(replica, replicas, random, context)
            replica.assertMatchesModel(context)
        }
        converge(replicas, random, seed)
        coverage.scenarios.incrementAndGet()
    }

    private suspend fun operate(
        replica: Replica,
        replicas: List<Replica>,
        random: Random,
        context: String,
    ) {
        val planner = replica.planner
        val live =
            replica.driver
                .table("SELECT id FROM item WHERE deleted = 0 ORDER BY id")
                .map { it[0]!! }
        val gone = replica.driver.table("SELECT id FROM item WHERE deleted = 1").map { it[0]!! }
        when (random.nextInt(14)) {
            0, 1 -> {
                val id = "i${random.nextInt(6)}"
                if (id !in live) {
                    if (id in gone) coverage.reCreates.incrementAndGet()
                    val parent = live.filter { it != id }.randomOrNull(random).takeIf { random.nextBoolean() }
                    val kind = if (random.nextInt(4) == 0) ItemKind.HABIT else ItemKind.TASK
                    refusingCycles { planner.items.create(Item(id, kind, "t${random.nextInt(9)}", parentId = parent, sortKey = id)) }
                }
            }
            2 -> live.randomOrNull(random)?.let { id -> planner.items.update(id) { it.copy(title = "n${random.nextInt(9)}") } }
            3 ->
                live.randomOrNull(random)?.let { id ->
                    val parent = live.filter { it != id }.randomOrNull(random).takeIf { random.nextInt(4) > 0 }
                    refusingCycles { planner.items.update(id) { it.copy(parentId = parent) } }
                }
            4 ->
                live.randomOrNull(random)?.let {
                    planner.items.delete(it)
                    coverage.deletes.incrementAndGet()
                }
            5 ->
                live.randomOrNull(random)?.let {
                    planner.timeEntries.start(
                        "$context ${replica.name}",
                        OccurrenceId.of(it, today),
                        Instant.fromEpochMilliseconds(replica.now),
                    )
                    coverage.timerStarts.incrementAndGet()
                    assertEquals(1, replica.driver.table(RUNNING).size, context)
                }
            6 ->
                replica.driver
                    .table(RUNNING)
                    .randomOrNull(random)
                    ?.let { planner.timeEntries.stop(it[0]!!, Instant.fromEpochMilliseconds(replica.now)) }
            7 -> {
                replica.open()
                coverage.restarts.incrementAndGet()
            }
            8 -> replica.retry(context)
            else -> {
                // partial, reordered, duplicated delivery; the source may be relaying a third device's changes
                val source = replicas.filter { it !== replica }.random(random)
                val held = source.held()
                if (held.isNotEmpty()) {
                    val some = held.filter { random.nextInt(3) > 0 }
                    val twice = some.filter { random.nextInt(6) == 0 }
                    replica.receive((some + twice).shuffled(random), "$context ${replica.name} from ${source.name}")
                }
            }
        }
        replica.absorbLocal()
    }

    private suspend fun refusingCycles(write: suspend () -> Unit) {
        try {
            write()
        } catch (refused: IllegalArgumentException) {
            assertTrue(refused.message.orEmpty().contains("own"), refused.message)
        }
    }

    private suspend fun syncUntilSettled(
        replicas: List<Replica>,
        random: Random,
        seed: Int,
    ) {
        var rounds = 0
        do {
            val before = replicas.sumOf { it.applied.size }
            for (to in replicas) {
                to.retry("seed $seed final retry")
                for (from in replicas.shuffled(random)) {
                    if (from !== to) to.receive(from.held().shuffled(random), "seed $seed final ${to.name} from ${from.name}")
                }
            }
            rounds++
        } while (before != replicas.sumOf { it.applied.size } && rounds < 6)
        assertTrue(rounds < 6, "seed $seed did not settle")
    }

    /** Lets every clock catch up, then syncs everyone with everyone until nothing is new. */
    private suspend fun converge(
        replicas: List<Replica>,
        random: Random,
        seed: Int,
    ) {
        // a timer stopped by a remote delete is stamped by the receiver's clock, so a fast device can
        // produce one more change that the slow ones only accept after their clocks move on again
        var passes = 0
        do {
            time += 4 * DAY
            syncUntilSettled(replicas, random, seed)
            passes++
        } while (replicas.any { it.waiting.isNotEmpty() } && passes < 3)

        val expected = foldChanges(replicas.flatMap { it.applied })
        val clockValues = expected.values.map { it.hlc.wallMs to it.hlc.counter }
        coverage.equalClockPairs.addAndGet(clockValues.size - clockValues.distinct().size)
        val trees = replicas.map { it.tree() }
        for ((i, replica) in replicas.withIndex()) {
            val context = "seed $seed replica ${replica.name}"
            assertTrue(replica.waiting.isEmpty(), "$context still quarantines ${replica.waiting}")
            assertEquals(expected, replica.model, context)
            replica.assertMatchesModel(context)
            replica.assertTablesMatchModel(context)
            assertEquals(trees[0], trees[i], "$context shows a different tree")
            for (id in trees[i].keys) {
                val seen = mutableSetOf<String>()
                var cursor: String? = id
                while (cursor != null) {
                    assertTrue(seen.add(cursor), "$context: displayed parent cycle at $cursor")
                    cursor = trees[i][cursor]
                }
            }
            val runningOnDeleted =
                replica.driver.table(
                    "SELECT t.id FROM time_entry t, item i WHERE t.ended_at IS NULL AND t.started_at IS NOT NULL AND t.deleted = 0 " +
                        "AND i.deleted = 1 AND t.occurrence_id LIKE i.id || ':%'",
                )
            assertEquals(emptyList(), runningOnDeleted, "$context: a timer runs on a deleted item")
        }
        val storedParents =
            replicas[0].driver.table("SELECT id,parent_id FROM item WHERE deleted = 0").associate { it[0]!! to it[1] }
        if (storedParents != trees[0]) coverage.brokenCycles.incrementAndGet()
    }
}

/** Tester (T-020): database replicas converge and match the pure merge model (behaviour-rules sections 3 and 9). */
class TesterDbConvergenceSoakTest {
    private fun newDriver(): SqlDriver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { PlannerDatabase.Schema.create(it) }

    @Test
    fun replicasConvergeAndMatchTheModelOverMoreThanFiveThousandSeededScenarios() {
        val coverage = Coverage()
        val next = AtomicInteger()
        val workers = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
        runBlocking {
            List(workers) {
                async(Dispatchers.Default) {
                    val pool = List(5) { newDriver() }
                    val world = World(coverage, pool)
                    try {
                        while (true) {
                            val index = next.getAndIncrement()
                            if (index >= SCENARIOS) break
                            val seed = SOAK_SEED + index
                            runCatching { world.run(seed) }.getOrElse { throw AssertionError("soak failed, seed $seed: ${it.message}", it) }
                        }
                    } finally {
                        pool.forEach { it.close() }
                    }
                }
            }.awaitAll()
        }
        with(coverage) {
            val summary =
                "scenarios=${scenarios.get()} localWrites=${localWrites.get()} delivered=${delivered.get()} " +
                    "duplicates=${duplicates.get()} quarantined=${quarantined.get()} released=${released.get()} " +
                    "timerStarts=${timerStarts.get()} deletes=${deletes.get()} reCreates=${reCreates.get()} " +
                    "equalClockPairs=${equalClockPairs.get()} restarts=${restarts.get()} brokenCycles=${brokenCycles.get()}"
            println("soak $summary")
            assertTrue(scenarios.get() >= 5_000, summary)
            val exercised = listOf(quarantined, released, timerStarts, deletes, reCreates, equalClockPairs, restarts)
            assertTrue(exercised.all { it.get() > 100 } && duplicates.get() > 10_000 && brokenCycles.get() > 10, summary)
        }
    }

    /** D4/D9 across devices: the same habit ticked on two devices for one day is one row. */
    @Test
    fun theSameHabitDayWrittenOnTwoDevicesIsOneRowAfterSync() {
        runBlocking {
            val a = TestPlanner("a")
            val b = TestPlanner("b")
            val date = LocalDate(2026, 12, 24)
            a.planner.items.create(Item("h", ItemKind.HABIT, "H"))
            b.planner.writer.applyRemote(a.planner.changes.all())
            a.planner.occurrences.update("h", date) { it.copy(sortKey = "a") }
            b.planner.occurrences.update("h", date) { it.copy(sortKey = "b") }
            a.planner.writer.applyRemote(b.planner.changes.all())
            b.planner.writer.applyRemote(a.planner.changes.all())
            assertEquals(1, a.rows("occurrence").size)
            assertEquals(a.rows("occurrence"), b.rows("occurrence"))
            assertEquals(
                "b",
                a.planner.occurrences
                    .get("h", date)!!
                    .sortKey,
                "equal clocks: the higher device id wins",
            )
            val tombstone = Change("z", "z", Hlc(a.clock.nowMs + 1, 0, "z"), FieldKey("item", "h", DELETED_FIELD), JsonPrimitive(true))
            a.planner.writer.applyRemote(listOf(tombstone))
            a.planner.writer.applyRemote(b.planner.changes.all())
            assertNull(a.planner.items.get("h"), "redelivering older edits does not bring a tombstoned item back")
            a.driver.close()
            b.driver.close()
        }
    }
}
