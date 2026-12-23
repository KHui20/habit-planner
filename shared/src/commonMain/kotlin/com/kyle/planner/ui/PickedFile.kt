package com.kyle.planner.ui

/** A file the user picked. [read] returns at most [limit] bytes of it; it reads the disk, so call it off the main thread. */
fun interface PickedFile {
    fun read(limit: Int): ByteArray
}
