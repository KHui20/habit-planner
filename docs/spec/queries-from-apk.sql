-- SQL statements found in the 0.1.0 APK (SQLDelight-generated query text), extracted with
-- tools/dex_strings.py. Use them to rebuild the .sq files exactly. Fragments built at runtime are not listed.

INSERT INTO change_log(id, device_id, hlc, entity, entity_id, field, value_json, applied)
VALUES (?, ?, ?, ?, ?, ?, ?, ?);

INSERT OR IGNORE INTO meta(id, device_id) VALUES (1, ?);

INSERT OR REPLACE INTO field_clock(entity, entity_id, field, hlc, change_id, value_json)
VALUES (?, ?, ?, ?, ?, ?);

INSERT OR REPLACE INTO peer_cursor(device_id, seq) VALUES (?, ?);

SELECT DISTINCT item_id FROM occurrence WHERE status = 'DONE' AND deleted = 0;

SELECT EXISTS(SELECT 1 FROM change_log WHERE id = ?);

SELECT applied FROM change_log
WHERE id = ? AND hlc = ? AND entity = ? AND entity_id = ? AND field = ? AND value_json = ?;

SELECT change_log.id, change_log.device_id, change_log.hlc, change_log.entity, change_log.entity_id, change_log.field, change_log.value_json, change_log.applied FROM change_log ORDER BY hlc, id;

SELECT change_log.id, change_log.device_id, change_log.hlc, change_log.entity, change_log.entity_id, change_log.field, change_log.value_json, change_log.applied FROM change_log WHERE applied = 0 ORDER BY hlc, id;

SELECT change_log.id, change_log.device_id, change_log.hlc, change_log.entity, change_log.entity_id, change_log.field, change_log.value_json, change_log.applied FROM change_log WHERE device_id = ? AND hlc > ? ORDER BY hlc;

SELECT change_log.id, change_log.device_id, change_log.hlc, change_log.entity, change_log.entity_id, change_log.field, change_log.value_json, change_log.applied FROM change_log WHERE entity = ? AND entity_id = ? ORDER BY hlc, id;

SELECT count(*) FROM change_log;

SELECT day_setting.id, day_setting.cascade_times FROM day_setting WHERE id >= ? AND id <= ? ORDER BY id;

SELECT field_clock.entity, field_clock.entity_id, field_clock.field, field_clock.hlc, field_clock.change_id, field_clock.value_json FROM field_clock ORDER BY entity, entity_id, field;

SELECT field_clock.entity, field_clock.entity_id, field_clock.field, field_clock.hlc, field_clock.change_id, field_clock.value_json FROM field_clock WHERE entity = ? AND entity_id = ?;

SELECT field_clock.entity, field_clock.entity_id, field_clock.field, field_clock.hlc, field_clock.change_id, field_clock.value_json FROM field_clock WHERE entity = ? AND entity_id = ? AND field = ?;

SELECT id, deleted FROM item WHERE parent_id;

SELECT item.id, item.kind, item.title, item.notes, item.project_id, item.parent_id, item.priority, item.due_date, item.default_start_time, item.default_minutes, item.target_minutes, item.sort_key, item.archived, item.deleted FROM item WHERE deleted = 0 ORDER BY sort_key, id;

SELECT item.id, item.kind, item.title, item.notes, item.project_id, item.parent_id, item.priority, item.due_date, item.default_start_time, item.default_minutes, item.target_minutes, item.sort_key, item.archived, item.deleted FROM item WHERE id = ?;

SELECT meta.id, meta.device_id, meta.last_hlc FROM meta WHERE id = 1;

SELECT o.id, o.item_id, o.date, o.status, o.moved_to, o.planned_start, o.planned_minutes, o.start_day_offset, o.sort_key, o.completed_at, o.pushed, o.deleted FROM occurrence o JOIN item i ON i.id = o.item_id
WHERE o.date >= ? AND o.date <= ? AND o.deleted = 0 AND i.deleted = 0
ORDER BY o.date, o.sort_key, o.id;

SELECT o.id, o.item_id, o.date, o.status, o.moved_to, o.planned_start, o.planned_minutes, o.start_day_offset, o.sort_key, o.completed_at, o.pushed, o.deleted FROM occurrence o JOIN item i ON i.id = o.item_id
WHERE o.status = 'OPEN' AND o.deleted = 0 AND i.deleted = 0
ORDER BY o.date, o.sort_key, o.id;

SELECT occurrence.id, occurrence.item_id, occurrence.date, occurrence.status, occurrence.moved_to, occurrence.planned_start, occurrence.planned_minutes, occurrence.start_day_offset, occurrence.sort_key, occurrence.completed_at, occurrence.pushed, occurrence.deleted FROM occurrence WHERE id = ?;

SELECT occurrence.id, occurrence.item_id, occurrence.date, occurrence.status, occurrence.moved_to, occurrence.planned_start, occurrence.planned_minutes, occurrence.start_day_offset, occurrence.sort_key, occurrence.completed_at, occurrence.pushed, occurrence.deleted FROM occurrence WHERE item_id = ? AND deleted = 0 ORDER BY date;

SELECT project.id, project.name, project.color, project.archived, project.sort_key, project.deleted FROM project WHERE deleted = 0 ORDER BY sort_key, id;

SELECT project.id, project.name, project.color, project.archived, project.sort_key, project.deleted FROM project WHERE id = ?;

SELECT s.id, s.item_id, s.rule, s.start_date, s.end_date, s.deleted FROM schedule s JOIN item i ON i.id = s.item_id
WHERE s.deleted = 0 AND i.deleted = 0 ORDER BY s.item_id, s.start_date;

SELECT schedule.id, schedule.item_id, schedule.rule, schedule.start_date, schedule.end_date, schedule.deleted FROM schedule WHERE id = ?;

SELECT schedule.id, schedule.item_id, schedule.rule, schedule.start_date, schedule.end_date, schedule.deleted FROM schedule WHERE item_id;

SELECT seq FROM peer_cursor WHERE device_id = ?;

SELECT settings.id, settings.day_start, settings.cascade_default, settings.time_zone FROM settings WHERE id = ?;

SELECT te.id, te.occurrence_id, te.started_at, te.ended_at, te.manual, te.deleted FROM time_entry te
LEFT JOIN item i ON i.id = substr(te.occurrence_id, 1, length(te.occurrence_id) - 11)
WHERE te.deleted = 0 AND coalesce(i.deleted, 0) = 0
ORDER BY te.started_at, te.id;

SELECT te.id, te.occurrence_id, te.started_at, te.ended_at, te.manual, te.deleted FROM time_entry te
LEFT JOIN item i ON i.id = substr(te.occurrence_id, 1, length(te.occurrence_id) - 11)
WHERE te.ended_at IS NULL AND te.started_at IS NOT NULL AND te.deleted = 0 AND coalesce(i.deleted, 0) = 0
ORDER BY te.started_at, te.id;

SELECT te.id, te.occurrence_id, te.started_at, te.ended_at, te.manual, te.deleted FROM time_entry te
LEFT JOIN item i ON i.id = substr(te.occurrence_id, 1, length(te.occurrence_id) - 11)
WHERE te.id = ? AND te.deleted = 0 AND coalesce(i.deleted, 0) = 0;

SELECT time_entry.id, time_entry.occurrence_id, time_entry.started_at, time_entry.ended_at, time_entry.manual, time_entry.deleted FROM time_entry WHERE ended_at IS NULL AND started_at IS NOT NULL AND deleted = 0 ORDER BY started_at, id;

SELECT time_entry.id, time_entry.occurrence_id, time_entry.started_at, time_entry.ended_at, time_entry.manual, time_entry.deleted FROM time_entry WHERE id = ?;
