package com.kyle.planner.domain.time

fun interface IdGenerator {
    fun newId(): String
}
