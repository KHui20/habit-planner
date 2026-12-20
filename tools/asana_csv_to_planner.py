#!/usr/bin/env python3
"""Convert an Asana project CSV export into a Planner import file (format planner-import v1).

Usage:
    python tools/asana_csv_to_planner.py <asana_export.csv> <out.json> [--include-completed]

Rules (D21, D22; see coordination/DECISIONS.md):
- Each Asana section ("Section/Column") becomes a Planner project.
- Only open tasks are exported, unless --include-completed is given.
- A completed task that has open descendants is kept, marked done, so its subtasks stay in place.
- Subtasks are linked by the "Parent task" column, which holds the parent's NAME. If a parent name
  matches more than one task, conversion stops with an error instead of guessing.
- externalId is "asana:<Task ID>" for tasks and "asana-section:<section name>" for projects.
Standard library only; reads UTF-8 with or without BOM.
"""
import csv
import json
import sys
from collections import defaultdict

PRIORITY = {"high": "high", "medium": "medium", "low": "low"}


def main(argv):
    args = [a for a in argv[1:] if not a.startswith("--")]
    include_completed = "--include-completed" in argv
    if len(args) != 2:
        sys.exit(__doc__)
    src, out = args
    with open(src, newline="", encoding="utf-8-sig") as f:
        rows = list(csv.DictReader(f))

    by_id = {r["Task ID"]: r for r in rows}
    by_name = defaultdict(list)
    for r in rows:
        by_name[r["Name"]].append(r)

    errors = []
    parent_of = {}
    for r in rows:
        pname = r["Parent task"]
        if not pname:
            continue
        matches = by_name.get(pname, [])
        if len(matches) != 1:
            errors.append(f'Task {r["Task ID"]} "{r["Name"]}": parent "{pname}" matches {len(matches)} tasks')
        else:
            parent_of[r["Task ID"]] = matches[0]["Task ID"]
    if errors:
        sys.exit("Cannot resolve subtasks:\n  " + "\n  ".join(errors))

    children = defaultdict(list)
    for cid, pid in parent_of.items():
        children[pid].append(cid)

    def is_open(tid):
        return not by_id[tid]["Completed At"]

    keep = set()

    def visit(tid):
        """Keep a task if it is open (or completed tasks are wanted) or has a kept descendant."""
        kept_child = False
        for c in children[tid]:
            kept_child = visit(c) or kept_child
        if include_completed or is_open(tid) or kept_child:
            keep.add(tid)
            return True
        return False

    roots = [r["Task ID"] for r in rows if r["Task ID"] not in parent_of]
    for tid in roots:
        visit(tid)

    def task_json(tid):
        r = by_id[tid]
        t = {"externalId": f"asana:{tid}", "title": r["Name"].strip()}
        if r["Notes"]:
            t["notes"] = r["Notes"]
        if r["Due Date"]:
            t["dueDate"] = r["Due Date"]
        p = PRIORITY.get(r["Priority"].strip().lower())
        if p:
            t["priority"] = p
        t["done"] = not is_open(tid)
        t["subtasks"] = [task_json(c) for c in children[tid] if c in keep]
        return t

    projects = {}
    for tid in roots:
        if tid not in keep:
            continue
        section = by_id[tid]["Section/Column"].strip() or "Inbox"
        proj = projects.setdefault(section, {
            "externalId": f"asana-section:{section}",
            "name": section,
            "tasks": [],
        })
        proj["tasks"].append(task_json(tid))

    doc = {"format": "planner-import", "version": 1, "projects": list(projects.values())}
    with open(out, "w", encoding="utf-8") as f:
        json.dump(doc, f, ensure_ascii=False, indent=2)

    n_open = sum(1 for t in keep if is_open(t))
    n_done = len(keep) - n_open
    print(f"{len(projects)} projects, {len(keep)} tasks ({n_open} open, {n_done} completed kept as parents)")


if __name__ == "__main__":
    main(sys.argv)
