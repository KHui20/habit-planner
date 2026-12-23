package com.kyle.planner.domain

data class Project(
    val id: String,
    val name: String,
    val color: Long = 0L,
    val archived: Boolean = false,
    val sortKey: String = "",
    val deleted: Boolean = false,
    /** The id in the system the project was imported from; unique among projects. */
    val externalId: String? = null,
    /** Null until notes are written; "" once they are cleared. */
    val notes: String? = null,
)
