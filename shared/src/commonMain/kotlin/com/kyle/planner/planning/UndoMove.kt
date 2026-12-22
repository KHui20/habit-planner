package com.kyle.planner.planning

import com.kyle.planner.domain.Occurrence

/** What "Undo move" writes: the reopened source line, the removal of the moved-to line, and settled pushed lines. */
data class UndoMove(
    val restored: Occurrence,
    val targetRemoval: Removal?,
    val restores: List<Occurrence> = emptyList(),
)
