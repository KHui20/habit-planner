-- Schema v2 of Planner 0.1.0, extracted verbatim from the APK (SQLDelight-generated CREATE statements).
-- v1 -> v2 migration: ALTER TABLE occurrence ADD COLUMN pushed (listed below).
-- T-019 must make SQLDelight generate exactly these statements.

ALTER TABLE occurrence ADD COLUMN pushed TEXT NOT NULL DEFAULT '[]'

CREATE INDEX change_log_device_hlc ON change_log(device_id, hlc)

CREATE INDEX change_log_entity ON change_log(entity, entity_id)

CREATE INDEX item_parent ON item(parent_id)

CREATE INDEX item_project ON item(project_id)

CREATE INDEX occurrence_date ON occurrence(date)

CREATE INDEX occurrence_item_date ON occurrence(item_id, date)

CREATE INDEX schedule_item ON schedule(item_id)

CREATE INDEX time_entry_occurrence ON time_entry(occurrence_id)

CREATE TABLE change_log (
    id TEXT NOT NULL,
    device_id TEXT NOT NULL,
    hlc TEXT NOT NULL,
    entity TEXT NOT NULL,
    entity_id TEXT NOT NULL,
    field TEXT NOT NULL,
    value_json TEXT NOT NULL,
    applied INTEGER NOT NULL,
    UNIQUE (id, hlc, entity, entity_id, field, value_json)
)

CREATE TABLE day_setting (
    id TEXT NOT NULL PRIMARY KEY,
    cascade_times INTEGER NOT NULL DEFAULT 1
)

CREATE TABLE field_clock (
    entity TEXT NOT NULL,
    entity_id TEXT NOT NULL,
    field TEXT NOT NULL,
    hlc TEXT NOT NULL,
    change_id TEXT NOT NULL,
    value_json TEXT NOT NULL,
    PRIMARY KEY (entity, entity_id, field)
)

CREATE TABLE item (
    id TEXT NOT NULL PRIMARY KEY,
    kind TEXT NOT NULL DEFAULT 'TASK',
    title TEXT NOT NULL DEFAULT '',
    notes TEXT NOT NULL DEFAULT '',
    project_id TEXT,
    parent_id TEXT,
    priority INTEGER NOT NULL DEFAULT 0,
    due_date TEXT,
    default_start_time TEXT,
    default_minutes INTEGER,
    target_minutes INTEGER,
    sort_key TEXT NOT NULL DEFAULT '',
    archived INTEGER NOT NULL DEFAULT 0,
    deleted INTEGER NOT NULL DEFAULT 0
)

CREATE TABLE meta (
    id INTEGER NOT NULL PRIMARY KEY CHECK (id = 1),
    device_id TEXT NOT NULL,
    last_hlc TEXT
)

CREATE TABLE occurrence (
    id TEXT NOT NULL PRIMARY KEY,
    item_id TEXT NOT NULL,
    date TEXT NOT NULL,
    status TEXT NOT NULL DEFAULT 'OPEN',
    moved_to TEXT,
    planned_start TEXT,
    planned_minutes INTEGER,
    start_day_offset INTEGER NOT NULL DEFAULT 0,
    sort_key TEXT NOT NULL DEFAULT '',
    completed_at INTEGER,
    -- JSON list of the lines a move's placement pushed (PushedJson), kept on the MOVED line for "Undo move".
    pushed TEXT NOT NULL DEFAULT '[]',
    deleted INTEGER NOT NULL DEFAULT 0
)

CREATE TABLE peer_cursor (
    device_id TEXT NOT NULL PRIMARY KEY,
    seq INTEGER NOT NULL
)

CREATE TABLE project (
    id TEXT NOT NULL PRIMARY KEY,
    name TEXT NOT NULL DEFAULT '',
    color INTEGER NOT NULL DEFAULT 0,
    archived INTEGER NOT NULL DEFAULT 0,
    sort_key TEXT NOT NULL DEFAULT '',
    deleted INTEGER NOT NULL DEFAULT 0
)

CREATE TABLE schedule (
    id TEXT NOT NULL PRIMARY KEY,
    item_id TEXT,
    rule TEXT NOT NULL DEFAULT '{"type":"daily"}',
    start_date TEXT,
    end_date TEXT,
    deleted INTEGER NOT NULL DEFAULT 0
)

CREATE TABLE settings (
    id TEXT NOT NULL PRIMARY KEY,
    day_start TEXT NOT NULL DEFAULT '00:00',
    cascade_default INTEGER NOT NULL DEFAULT 1,
    time_zone TEXT
)

CREATE TABLE time_entry (
    id TEXT NOT NULL PRIMARY KEY,
    occurrence_id TEXT,
    started_at INTEGER,
    ended_at INTEGER,
    manual INTEGER NOT NULL DEFAULT 0,
    deleted INTEGER NOT NULL DEFAULT 0
)
