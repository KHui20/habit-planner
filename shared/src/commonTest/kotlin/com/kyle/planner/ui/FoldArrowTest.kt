package com.kyle.planner.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class FoldArrowTest {
    @Test
    fun aHiddenListPointsRightAndAShownOneDown() {
        assertEquals(PlannerIcons.chevronRight, PlannerIcons.fold(shown = false))
        assertEquals(PlannerIcons.expandMore, PlannerIcons.fold(shown = true))
    }
}
