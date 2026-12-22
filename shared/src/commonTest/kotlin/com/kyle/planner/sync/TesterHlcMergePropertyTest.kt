package com.kyle.planner.sync

import io.kotest.common.ExperimentalKotest
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val SEED = 20261222L
private const val ITERATIONS = 500
private const val NOW = 1_798_106_400_000L
private const val DAY_MS = 86_400_000L

private val devices = listOf("a", "b", "c", "dev-with-dash")
private val entities = listOf("i1", "i2", "i3")
private val fields = listOf("title", "notes", "priority", DELETED_FIELD)

/** Deliberately tiny domains, so equal clocks, equal ids and fights over one field happen all the time. */
private val arbChange: Arb<Change> =
    arbitrary {
        val device = Arb.element(devices).bind()
        val field = Arb.element(fields).bind()
        val value = if (field == DELETED_FIELD) JsonPrimitive(it.random.nextBoolean()) else JsonPrimitive("v" + it.random.nextInt(4))
        Change(
            "c" + it.random.nextInt(40),
            device,
            Hlc(it.random.nextLong(0, 4), it.random.nextInt(0, 3), device),
            FieldKey("item", Arb.element(entities).bind(), field),
            value,
        )
    }

private val arbChanges = Arb.list(arbChange, 0..30)

private val arbHlc: Arb<Hlc> =
    arbitrary {
        Hlc(
            Arb.long(0L..Hlc.MAX_WALL_MS).bind(),
            Arb.int(0..Hlc.MAX_COUNTER).bind(),
            Arb.element(devices + listOf("z", "0", "A-b-c")).bind(),
        )
    }

/** Per-field winner computed the slow way, from the documented total order (clock, then id, then value text). */
private fun referenceStore(changes: List<Change>): Store =
    changes.groupBy { it.key }.mapValues { (_, list) ->
        list
            .sortedWith(
                compareBy<Change> { it.hlc.wallMs }
                    .thenBy { it.hlc.counter }
                    .thenBy { it.hlc.deviceId }
                    .thenBy { it.id }
                    .thenBy { it.value.toString() },
            ).last()
    }

@OptIn(ExperimentalKotest::class)
private fun config(seed: Long = SEED) = PropTestConfig(seed = seed, iterations = ITERATIONS)

/**
 * Tester (T-020): property tests of the hybrid logical clock and of last-writer-wins merge (behaviour-rules section 9).
 * Every property runs from a fixed seed, so a failure reproduces.
 */
class TesterHlcMergePropertyTest {
    // ---------------- HLC ----------------

    @Test
    fun hlcTextRoundTripsAndSortsLikeTheClock() =
        runTest {
            checkAll(config(), arbHlc, arbHlc) { a, b ->
                assertEquals(a, Hlc.decode(a.encode()))
                assertEquals(a.compareTo(b).coerceIn(-1, 1), a.encode().compareTo(b.encode()).coerceIn(-1, 1), "$a vs $b")
            }
        }

    @Test
    fun hlcNeverMovesBackwardsWhateverThePhysicalClockDoes() =
        runTest {
            checkAll(config(), Arb.list(Arb.long(-10 * DAY_MS..10 * DAY_MS), 1..40)) { jumps ->
                var physical = NOW
                val clock = HlcClock("a", { physical })
                var previous = clock.last
                for (jump in jumps) {
                    physical = (physical + jump).coerceAtLeast(0)
                    val next = clock.tick()
                    assertTrue(next > previous, "$next after $previous")
                    assertTrue(next.wallMs >= physical)
                    previous = next
                }
            }
        }

    @Test
    fun hlcRestoredFromTheStoredValueContinuesAboveIt() =
        runTest {
            checkAll(config(), Arb.long(0L..2 * NOW), Arb.int(0..Hlc.MAX_COUNTER), Arb.long(0L..2 * NOW)) { wall, counter, physical ->
                val stored = Hlc(wall, counter, "a")
                val clock = HlcClock("a", { physical }, persisted = stored)
                assertTrue(clock.tick() > stored)
            }
        }

    @Test
    fun hlcReceiveIsAboveBothClocksAndRefusesMoreThan24HoursAhead() =
        runTest {
            val offsets = Arb.element(-5 * DAY_MS, -1L, 0L, 1L, DAY_MS - 1, DAY_MS, DAY_MS + 1, 3 * DAY_MS)
            checkAll(config(), offsets, Arb.int(0..5), offsets, Arb.int(0..5)) { localAhead, localCounter, remoteAhead, remoteCounter ->
                val local = Hlc(NOW + localAhead, localCounter, "a")
                val remote = Hlc(NOW + remoteAhead, remoteCounter, "b")
                val clock = HlcClock("a", { NOW }, persisted = local)
                when (val result = clock.receive(remote)) {
                    is ReceiveResult.Accepted -> {
                        assertTrue(remoteAhead <= DAY_MS)
                        assertTrue(result.hlc > local && result.hlc > remote, "${result.hlc} vs $local / $remote")
                        assertEquals("a", result.hlc.deviceId)
                        assertEquals(result.hlc, clock.last)
                    }
                    is ReceiveResult.Rejected -> {
                        assertTrue(remoteAhead > DAY_MS, "refused $remoteAhead")
                        assertEquals(local, clock.last, "a refused clock must not move ours")
                    }
                }
            }
        }

    @Test
    fun aFullCounterRollsIntoTheNextMillisecond() {
        val clock = HlcClock("a", { NOW }, persisted = Hlc(NOW, Hlc.MAX_COUNTER, "a"))
        assertEquals(Hlc(NOW + 1, 0, "a"), clock.tick())
    }

    @Test
    fun causalityHoldsAcrossSkewedDevicesExchangingMessages() {
        repeat(300) { seed ->
            val random = Random(SEED + seed)
            val skew = devices.associateWith { random.nextLong(-3_600_000, 3_600_000) }
            var time = NOW
            val clocks = devices.associateWith { id -> HlcClock(id, { time + skew.getValue(id) }) }
            val mail = devices.associateWith { mutableListOf<Hlc>() }
            val seen = devices.associateWith { Hlc(0, 0, it) }.toMutableMap()
            repeat(60) {
                time += random.nextLong(0, 5)
                val device = devices.random(random)
                val clock = clocks.getValue(device)
                val inbox = mail.getValue(device)
                if (inbox.isNotEmpty() && random.nextBoolean()) {
                    val remote = inbox.removeAt(random.nextInt(inbox.size))
                    val merged = (clock.receive(remote) as ReceiveResult.Accepted).hlc
                    assertTrue(merged > remote && merged > seen.getValue(device), "seed $seed")
                    seen[device] = merged
                } else {
                    val sent = clock.tick()
                    assertTrue(sent > seen.getValue(device), "seed $seed")
                    seen[device] = sent
                    mail
                        .filterKeys { it != device }
                        .values
                        .random(random)
                        .add(sent)
                }
            }
        }
    }

    // ---------------- merge ----------------

    @Test
    fun mergeIsCommutative() =
        runTest {
            checkAll(config(), arbChanges, arbChanges) { x, y ->
                assertEquals(merge(foldChanges(x), foldChanges(y)), merge(foldChanges(y), foldChanges(x)))
            }
        }

    @Test
    fun mergeIsAssociative() =
        runTest {
            checkAll(config(), arbChanges, arbChanges, arbChanges) { x, y, z ->
                val (a, b, c) = Triple(foldChanges(x), foldChanges(y), foldChanges(z))
                assertEquals(merge(merge(a, b), c), merge(a, merge(b, c)))
            }
        }

    @Test
    fun mergeIsIdempotent() =
        runTest {
            checkAll(config(), arbChanges, arbChanges) { x, y ->
                val a = foldChanges(x)
                val b = foldChanges(y)
                assertEquals(a, merge(a, a))
                assertEquals(merge(a, b), merge(merge(a, b), b))
                assertEquals(a, x.fold(a) { acc, change -> acc.applyChange(change) }, "redelivery changes nothing")
            }
        }

    @Test
    fun replicasConvergeForAnyOrderWithDuplicatesAndRelays() =
        runTest {
            checkAll(config(), arbChanges, Arb.long(0L..Long.MAX_VALUE)) { changes, seed ->
                val random = Random(seed)
                val expected = referenceStore(changes)
                val replicas =
                    List(4) {
                        val delivery = (changes + changes.filter { random.nextInt(3) == 0 }).shuffled(random)
                        delivery.fold<Change, Store>(emptyMap()) { acc, change -> acc.applyChange(change) }
                    }
                replicas.forEach { assertEquals(expected, it) }
                // a replica that only ever hears two other replicas' states, never the changes themselves
                val (left, right) = changes.partition { random.nextBoolean() }
                assertEquals(expected, merge(foldChanges(right), foldChanges(left)))
                replicas.forEach { assertEquals(expected.project(), it.project()) }
            }
        }

    @Test
    fun aTombstoneHidesTheEntityExactlyWhenItIsTheWinningDeletedValue() =
        runTest {
            checkAll(config(), arbChanges) { changes ->
                val expected = referenceStore(changes)
                val projected = foldChanges(changes).project()
                for (id in entities) {
                    val known = expected.keys.any { it.entityId == id }
                    val deleted = expected[FieldKey("item", id, DELETED_FIELD)]?.value == JsonPrimitive(true)
                    assertEquals(known && !deleted, EntityKey("item", id) in projected, "$id")
                }
            }
        }

    @Test
    fun aLaterEditDoesNotResurrectADeletedEntityButALaterUndeleteDoes() {
        fun change(
            wall: Long,
            field: String,
            value: JsonPrimitive,
        ) = Change("c$wall", "a", Hlc(wall, 0, "a"), FieldKey("item", "i1", field), value)
        val gone = listOf(change(1, "title", JsonPrimitive("x")), change(2, DELETED_FIELD, JsonPrimitive(true)))
        val edited = foldChanges(gone + change(3, "title", JsonPrimitive("y")))
        assertTrue(edited.project().isEmpty())
        val back = edited.applyChange(change(4, DELETED_FIELD, JsonPrimitive(false)))
        assertEquals(JsonPrimitive("y"), back.project().getValue(EntityKey("item", "i1"))["title"])
    }

    @Test
    fun equalClocksAreBrokenByDeviceIdThenChangeIdSoBothSidesAgree() {
        val key = FieldKey("item", "i1", "title")
        val a = Change("z", "a", Hlc(5, 0, "a"), key, JsonPrimitive("from a"))
        val b = Change("a", "b", Hlc(5, 0, "b"), key, JsonPrimitive("from b"))
        assertTrue(b.beats(a) && !a.beats(b), "device id decides before change id")
        val twin = Change("zz", "a", Hlc(5, 0, "a"), key, JsonPrimitive("twin"))
        assertTrue(twin.beats(a) && !a.beats(twin))
        assertTrue(!a.beats(a))
    }
}
