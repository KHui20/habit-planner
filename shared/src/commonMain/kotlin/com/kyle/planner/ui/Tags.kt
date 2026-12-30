package com.kyle.planner.ui

/** Test tags of the screens (the values are the 0.1.0 constants; the UI automation of T-020 finds nodes by them). */
object UiTags {
    const val SPLASH = "splash"
    const val OPEN_FAILED = "open_failed"
    const val NAV_TODAY = "nav_today"
    const val NAV_PLAN = "nav_plan"
    const val NAV_STATS = "nav_stats"
    const val NAV_SETTINGS = "nav_settings"
    const val DAY_TITLE = "day_title"
    const val DAY_PREV = "day_prev"
    const val DAY_NEXT = "day_next"
    const val DAY_MENU = "day_menu"
    const val CASCADE = "cascade_switch"
    const val FAB = "fab_add"
    const val UNDO = "undo"
    const val REDO = "redo"
    const val HISTORY_MENU = "history_menu"
    const val EMPTY = "empty_day"
    const val FIRST_HINT = "first_hint"
    const val TITLE_FIELD = "title_field"
    const val PROMPT_FIELD = "prompt_field"
    const val PROJECT_NOTES = "project_notes"
    const val START_FIELD = "start_field"
    const val MINUTES_FIELD = "minutes_field"
    const val TARGET_FIELD = "target_field"
    const val SAVE = "save"
    const val BACK = "back"
    const val DETAIL_MENU = "detail_menu"
    const val NOTES_FIELD = "notes_field"
    const val ADD_SUBTASK = "add_subtask"
    const val DAY_START = "day_start"
    const val CASCADE_DEFAULT = "cascade_default"
    const val ZONE_DEVICE = "zone_device"
    const val ZONE = "zone"
    const val VERSION = "version"
    const val SHOW_DELETED = "show_deleted"
    const val SHOW_MOVED = "show_moved"
    const val IMPORT = "import_projects"
    const val IMPORT_PREVIEW = "import_preview"
    const val IMPORT_ERRORS = "import_errors"
    const val IMPORT_CONFIRM = "import_confirm"
    const val EXPORT = "export_time_log"
    const val EXPORT_FROM = "export_from"
    const val EXPORT_TO = "export_to"
    const val EXPORT_CONFIRM = "export_confirm"
    const val EXPORT_PROBLEM = "export_problem"
    const val REMINDER_MINUTES = "reminder_minutes"
    const val REMINDER_NOTIFICATIONS = "reminder_notifications"
    const val REMINDER_EXACT = "reminder_exact"
    const val EXACT_PROMPT = "exact_prompt"
    const val EXACT_PROMPT_OPEN = "exact_prompt_open"
    const val EXACT_PROMPT_LATER = "exact_prompt_later"

    fun projectHandle(projectId: String): String = "project_handle_$projectId"

    fun projectArrow(projectId: String): String = "project_arrow_$projectId"

    fun projectMenu(projectId: String): String = "project_menu_$projectId"

    fun projectColor(name: String): String = "project_color_$name"

    fun node(itemId: String): String = "node_$itemId"

    fun toggle(itemId: String): String = "toggle_$itemId"

    fun addToday(itemId: String): String = "add_today_$itemId"

    fun option(name: String): String = "option_$name"

    fun crumb(id: String): String = "crumb_$id"

    fun stat(name: String): String = "stat_$name"
}

/** Test tags of one Today row. */
@Suppress("TooManyFunctions") // one tag for each part of a row
object RowTags {
    fun row(itemId: String): String = "row_$itemId"

    fun check(itemId: String): String = "check_$itemId"

    fun timer(itemId: String): String = "timer_$itemId"

    fun tomorrow(itemId: String): String = "tomorrow_$itemId"

    fun more(itemId: String): String = "more_$itemId"

    fun time(itemId: String): String = "time_$itemId"

    fun handle(itemId: String): String = "handle_$itemId"

    /** A greyed row of the trash, and its Restore button (a project row uses the project id). */
    fun deleted(id: String): String = "deleted_$id"

    fun restore(id: String): String = "restore_$id"

    /** A Missed row: tapping it shows its day. */
    fun missed(itemId: String): String = "missed_row_$itemId"

    /** "Move to today" on a Missed row; 0.1.0 built it as `UiTags.option("missed_" + itemId)`. */
    fun missedMove(itemId: String): String = UiTags.option("missed_$itemId")
}
