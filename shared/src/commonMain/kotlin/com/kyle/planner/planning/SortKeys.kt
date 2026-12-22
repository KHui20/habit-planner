package com.kyle.planner.planning

/**
 * Fractional sort keys over a base-62 alphabet: [between] finds a key strictly between two existing ones,
 * [spread] makes evenly spaced fresh keys (used when no key fits between neighbours).
 */
object SortKeys {
    private const val BASE = 62
    private const val DIGITS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
    private val MID = DIGITS[BASE / 2]

    /** A key with `lo < key < hi` (null = open end), or null if the inputs are invalid or no key fits. */
    fun between(
        lo: String?,
        hi: String?,
    ): String? {
        val a = lo ?: ""
        val valid = (a + (hi ?: "")).all { it in DIGITS } && (hi == null || a < hi)
        if (!valid) return null
        return if (hi == null) above(a) else bounded(a, hi)
    }

    fun spread(n: Int): List<String> {
        var width = 1
        var capacity = BASE.toLong()
        while (capacity <= n.toLong() + 1) {
            width++
            capacity *= BASE
        }
        return List(n) { i -> encode((i + 1).toLong() * capacity / (n + 1), width) }
    }

    private fun bounded(
        a: String,
        b: String,
    ): String? {
        val n = a.commonPrefixWith(b).length
        if (n == a.length) return belowPrefix(a, b, n)
        val ca = DIGITS.indexOf(a[n])
        val cb = DIGITS.indexOf(b[n])
        return if (cb - ca >= 2) {
            a.take(n) + DIGITS[(ca + cb) / 2]
        } else {
            a.take(n + 1) + above(a.drop(n + 1))
        }
    }

    private fun belowPrefix(
        a: String,
        b: String,
        n: Int,
    ): String? {
        val c = DIGITS.indexOf(b[n])
        return when {
            c >= 2 -> a + DIGITS[c / 2]
            c == 1 -> a + "0" + MID
            (a + "0") < b -> bounded(a + "0", b)
            else -> null
        }
    }

    private fun above(a: String): String {
        val index = a.indexOfFirst { it != DIGITS.last() }
        return if (index < 0) {
            a + MID
        } else {
            a.take(index) + DIGITS[(DIGITS.indexOf(a[index]) + BASE + 1) / 2]
        }
    }

    private fun encode(
        value: Long,
        width: Int,
    ): String {
        val chars = CharArray(width)
        var v = value
        for (i in width - 1 downTo 0) {
            chars[i] = DIGITS[(v % BASE).toInt()]
            v /= BASE
        }
        return chars.concatToString()
    }
}
