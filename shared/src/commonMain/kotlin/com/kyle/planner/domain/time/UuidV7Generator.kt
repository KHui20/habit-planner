package com.kyle.planner.domain.time

import kotlin.random.Random
import kotlin.time.Clock

/** RFC 9562 UUIDv7: 48-bit Unix milliseconds, version 7, 12 random bits, variant 10, 62 random bits. */
class UuidV7Generator(
    private val clock: Clock,
    private val random: Random = Random,
) : IdGenerator {
    override fun newId(): String {
        val millis = clock.now().toEpochMilliseconds() and TIMESTAMP_MASK
        val msb = (millis shl VERSION_AND_RAND_A_BITS) or VERSION_7 or (random.nextLong() and RAND_A_MASK)
        val lsb = (random.nextLong() and RAND_B_MASK) or VARIANT_RFC
        return format(msb, lsb)
    }

    companion object {
        private const val TIMESTAMP_MASK = 0xFFFF_FFFF_FFFFL
        private const val VERSION_AND_RAND_A_BITS = 16
        private const val VERSION_7 = 0x7000L
        private const val RAND_A_MASK = 0x0FFFL
        private const val RAND_B_MASK = 0x3FFF_FFFF_FFFF_FFFFL
        private const val VARIANT_RFC = Long.MIN_VALUE
        private const val HEX_RADIX = 16
        private const val LONG_HEX_WIDTH = 16
        private val DASH_POSITIONS = listOf(8, 12, 16, 20)

        fun format(
            msb: Long,
            lsb: Long,
        ): String =
            buildString {
                (hex(msb) + hex(lsb)).forEachIndexed { index, c ->
                    if (index in DASH_POSITIONS) append('-')
                    append(c)
                }
            }

        private fun hex(value: Long): String = value.toULong().toString(HEX_RADIX).padStart(LONG_HEX_WIDTH, '0')
    }
}
