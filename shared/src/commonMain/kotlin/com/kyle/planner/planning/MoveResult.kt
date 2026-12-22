package com.kyle.planner.planning

import com.kyle.planner.domain.Occurrence

sealed interface MoveResult {
    data class Moved(
        val source: Occurrence,
        val target: Occurrence,
    ) : MoveResult

    data object AlreadyOnTarget : MoveResult

    data object NotOnSourceDay : MoveResult

    data class Undone(
        val undo: UndoMove,
    ) : MoveResult

    data object MovedAwayFromTarget : MoveResult
}
