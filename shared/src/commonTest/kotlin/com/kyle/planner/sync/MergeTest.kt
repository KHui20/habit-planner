package com.kyle.planner.sync

import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MergeTest {
    private fun change(
        id: String,
        wall: Long,
        device: String,
        field: String,
        value: Any?,
        entityId: String = "i1",
    ) = Change(
        id,
        device,
        Hlc(wall, 0, device),
        FieldKey("item", entityId, field),
        when (value) {
            is Boolean -> JsonPrimitive(value)
            is Number -> JsonPrimitive(value)
            else -> JsonPrimitive(value as String?)
        },
    )

    @Test
    fun laterClockWinsPerField() {
        val old = change("c1", 1, "a", "title", "old")
        val new = change("c2", 2, "b", "title", "new")
        assertTrue(new.beats(old))
        assertFalse(old.beats(new))
        assertTrue(old.beats(null))
        assertEquals(new, foldChanges(listOf(new, old)).values.single())
    }

    @Test
    fun foldIsOrderIndependent() {
        val changes =
            listOf(
                change("c1", 1, "a", "title", "x"),
                change("c2", 1, "b", "title", "y"),
                change("c3", 3, "a", "notes", "n"),
                change("c4", 2, "b", "notes", "m"),
            )
        val expected = foldChanges(changes)
        listOf(changes.reversed(), changes.shuffled(kotlin.random.Random(1)), changes.drop(2) + changes.take(2)).forEach {
            assertEquals(expected, foldChanges(it))
        }
        assertEquals(expected, merge(foldChanges(changes.take(2)), foldChanges(changes.drop(2))))
        assertEquals(expected, merge(foldChanges(changes.drop(2)), foldChanges(changes.take(2))))
    }

    @Test
    fun projectDropsTombstonedEntities() {
        val state =
            foldChanges(
                listOf(
                    change("c1", 1, "a", "title", "kept", entityId = "i1"),
                    change("c2", 1, "a", "title", "gone", entityId = "i2"),
                    change("c3", 2, "a", DELETED_FIELD, true, entityId = "i2"),
                ),
            )
        assertEquals(mapOf(EntityKey("item", "i1") to mapOf("title" to JsonPrimitive("kept"))), state.project())
    }
}
