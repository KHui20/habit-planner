package com.kyle.planner.planning

/** Done / missed / skipped counts for a period; skipped days are not judged (A23). */
data class Completion(
    val done: Int,
    val missed: Int,
    val skipped: Int,
) {
    /** Rounded half up; null when nothing was judged. */
    val percent: Int?
        get() {
            val judged = done + missed
            return if (judged == 0) null else (done * PERCENT * 2 + judged) / (judged * 2)
        }

    private companion object {
        const val PERCENT = 100
    }
}
