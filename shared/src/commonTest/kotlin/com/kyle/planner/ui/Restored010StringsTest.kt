package com.kyle.planner.ui

import com.kyle.planner.ui.model.Messages
import kotlin.test.Test
import kotlin.test.assertEquals

/** Strings and test tags the 0.1.0 APK had (tester findings F-3 and F-4 of T-019), checked against the recovered values. */
class Restored010StringsTest {
    @Test
    fun missedRowMoveButtonTagIsOptionMissedItemId() {
        assertEquals("option_missed_item-1", RowTags.missedMove("item-1"))
        assertEquals(UiTags.option("missed_item-1"), RowTags.missedMove("item-1"))
    }

    @Test
    fun statsEmptyStreakTextHasTheTwoSpacesOf010() {
        // dex string of 0.1.0 (tools/dex_strings.py): dash, TWO spaces, text
        assertEquals("\u2014  Repeating items show their streaks here.", Messages.NO_STREAKS)
    }
}
