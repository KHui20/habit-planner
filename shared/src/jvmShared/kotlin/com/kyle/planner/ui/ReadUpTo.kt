package com.kyle.planner.ui

import java.io.ByteArrayOutputStream
import java.io.InputStream

/** At most [limit] bytes from the start of the stream (InputStream.readNBytes needs Android 13). */
internal fun InputStream.readUpTo(limit: Int): ByteArray {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var left = limit
    while (left > 0) {
        val n = read(buffer, 0, minOf(left, buffer.size))
        if (n < 0) break
        out.write(buffer, 0, n)
        left -= n
    }
    return out.toByteArray()
}
