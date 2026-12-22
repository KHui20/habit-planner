package com.kyle.planner.planning

/** One part of the breadcrumb project > parent > item. */
data class Crumb(
    val id: String,
    val title: String,
    val isProject: Boolean,
)
