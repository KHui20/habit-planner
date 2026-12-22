package com.kyle.planner.sync

/**
 * Hybrid logical clock value. Encoded as `wallMs(15 digits)-counter(5 digits)-deviceId`, so the text
 * sorts in the same order as [compareTo].
 */
data class Hlc(
    val wallMs: Long,
    val counter: Int,
    val deviceId: String,
) : Comparable<Hlc> {
    init {
        require(wallMs in 0..MAX_WALL_MS) { "wallMs out of range: $wallMs" }
        require(counter in 0..MAX_COUNTER) { "counter out of range: $counter" }
        require(deviceId.isNotEmpty()) { "deviceId must not be empty" }
    }

    override fun compareTo(other: Hlc): Int = compareValuesBy(this, other, Hlc::wallMs, Hlc::counter, Hlc::deviceId)

    /** The encoded form, as in 0.1.0 (logs and messages show it instead of the data-class default). */
    override fun toString(): String = encode()

    fun encode(): String =
        wallMs.toString().padStart(WALL_DIGITS, '0') + SEP + counter.toString().padStart(COUNTER_DIGITS, '0') + SEP + deviceId

    companion object {
        const val MAX_WALL_MS = 999_999_999_999_999L
        const val MAX_COUNTER = 99_999
        private const val WALL_DIGITS = 15
        private const val COUNTER_DIGITS = 5
        private const val PARTS = 3
        private const val SEP = '-'

        fun decode(text: String): Hlc {
            val parts = text.split(SEP, limit = PARTS)
            require(parts.size == PARTS && parts[0].length == WALL_DIGITS && parts[1].length == COUNTER_DIGITS) {
                "not an encoded HLC: $text"
            }
            return Hlc(parts[0].toLong(), parts[1].toInt(), parts[2])
        }
    }
}
