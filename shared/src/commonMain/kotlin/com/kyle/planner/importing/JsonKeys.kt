package com.kyle.planner.importing

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonPrimitive

/**
 * The path of the first key that an object of [text] has twice, or null. The JSON parser keeps only the last of them,
 * which would silently drop, say, a whole "projects" list. [text] must be valid JSON.
 */
internal fun repeatedKey(text: String): String? {
    val open = ArrayDeque<Container>()
    var i = 0
    while (i < text.length) {
        when (text[i]) {
            '{', '[' -> open.addLast(Container(open.lastOrNull()?.childPath() ?: "$", text[i] == '['))
            '}', ']' -> open.removeLast()
            ',' -> open.last().index++
            '"' -> {
                val end = closingQuote(text, i)
                val top = open.lastOrNull()
                if (top != null && !top.admits(text, i, end)) return top.childPath()
                i = end
            }
        }
        i++
    }
    return null
}

/** An object or list that is still open. */
private class Container(
    private val path: String,
    val isList: Boolean,
) {
    private val keys = mutableSetOf<String>()
    private var key = ""
    var index = 0

    /** Where the value now being read sits. */
    fun childPath() = if (isList) "$path[$index]" else "$path.$key"

    /** Notes the string [text] from [opening] to [closing] if it is a key; false if the object already has that key. */
    fun admits(
        text: String,
        opening: Int,
        closing: Int,
    ): Boolean {
        if (isList || !isKey(text, closing + 1)) return true
        // decoded, so that an escaped spelling of a key is the same key
        key = Json.parseToJsonElement(text.substring(opening, closing + 1)).jsonPrimitive.content
        return keys.add(key)
    }
}

private fun closingQuote(
    text: String,
    opening: Int,
): Int {
    var i = opening + 1
    while (text[i] != '"') i += if (text[i] == '\\') 2 else 1
    return i
}

private fun isKey(
    text: String,
    after: Int,
): Boolean {
    var i = after
    while (i < text.length && text[i].isWhitespace()) i++
    return i < text.length && text[i] == ':'
}
