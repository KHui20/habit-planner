package com.kyle.planner.sync

/**
 * Hybrid logical clock for one device. Never moves backwards; a remote clock more than [maxDriftMs]
 * ahead of local physical time is rejected (the caller quarantines the change).
 */
class HlcClock(
    val deviceId: String,
    private val physical: () -> Long,
    private val maxDriftMs: Long = DEFAULT_MAX_DRIFT_MS,
    persisted: Hlc? = null,
) {
    var last: Hlc = persisted?.copy(deviceId = deviceId) ?: Hlc(0L, 0, deviceId)
        private set

    fun tick(): Hlc {
        val wall = maxOf(last.wallMs, physical())
        val counter = if (wall == last.wallMs) last.counter + 1 else 0
        return advance(wall, counter)
    }

    fun receive(remote: Hlc): ReceiveResult {
        val pt = physical()
        val ahead = remote.wallMs - pt
        if (ahead > maxDriftMs) return ReceiveResult.Rejected(remote, ahead)
        val wall = maxOf(last.wallMs, maxOf(remote.wallMs, pt))
        val counter =
            when {
                wall == last.wallMs && wall == remote.wallMs -> maxOf(last.counter, remote.counter) + 1
                wall == last.wallMs -> last.counter + 1
                wall == remote.wallMs -> remote.counter + 1
                else -> 0
            }
        return ReceiveResult.Accepted(advance(wall, counter))
    }

    private fun advance(
        wall: Long,
        counter: Int,
    ): Hlc {
        val next = if (counter > Hlc.MAX_COUNTER) Hlc(wall + 1, 0, deviceId) else Hlc(wall, counter, deviceId)
        last = next
        return next
    }

    companion object {
        const val DEFAULT_MAX_DRIFT_MS = 86_400_000L
    }
}
