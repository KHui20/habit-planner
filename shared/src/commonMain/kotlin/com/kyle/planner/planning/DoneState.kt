package com.kyle.planner.planning

import com.kyle.planner.domain.Item

/**
 * Which tasks are done: those with a done occurrence on any day, except where [Item.doneOverride] states otherwise
 * (set by an import where the task's day lines cannot say what the file says, and replaced by the user's next tick or
 * untick).
 */
object DoneState {
    fun doneItemIds(
        withDoneOccurrence: Collection<String>,
        items: List<Item>,
    ): Set<String> {
        val done = withDoneOccurrence.toMutableSet()
        items.forEach {
            when (it.doneOverride) {
                true -> done += it.id
                false -> done -= it.id
                null -> Unit
            }
        }
        return done
    }
}
