package com.kyle.planner.planning

import com.kyle.planner.domain.Occurrence

/** How a line leaves a day: a scheduled line becomes SKIPPED, an ad-hoc line is tombstoned. */
sealed interface Removal {
    val occurrence: Occurrence

    data class Skip(
        override val occurrence: Occurrence,
    ) : Removal

    data class Tombstone(
        override val occurrence: Occurrence,
    ) : Removal
}
