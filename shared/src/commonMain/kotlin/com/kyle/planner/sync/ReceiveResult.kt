package com.kyle.planner.sync

sealed interface ReceiveResult {
    data class Accepted(
        val hlc: Hlc,
    ) : ReceiveResult

    data class Rejected(
        val remote: Hlc,
        val aheadMs: Long,
    ) : ReceiveResult
}
