#!/usr/bin/env python3
"""Validate the canonical catalog and copy it to the Android runtime asset."""
from __future__ import annotations
import json
import pathlib
import re
import shutil

ROOT = pathlib.Path(__file__).resolve().parents[2]
SOURCE = ROOT / "scripts/catalog/task_catalog.json"
TARGET = ROOT / "app/src/main/assets/task_catalog.json"
TEST_TARGET = ROOT / "app/src/test/resources/task_catalog.json"
ALLOWED_PARAMS = {"since", "until", "actor", "source", "text"}

def validate(data: dict) -> None:
    tasks = data.get("tasks")
    if not isinstance(tasks, list) or len(tasks) != 8:
        raise ValueError("Catalogue must contain exactly 8 action/web tasks; local SQL is schema-driven")
    ids = set()
    kinds = {"sql": 0, "tool": 0, "web": 0}
    for task in tasks:
        task_id = task.get("id")
        if not isinstance(task_id, str) or not re.fullmatch(r"[a-z][a-z0-9_]{1,63}", task_id):
            raise ValueError(f"Invalid task id: {task_id!r}")
        if task_id in ids:
            raise ValueError(f"Duplicate task id: {task_id}")
        ids.add(task_id)
        kind = task.get("kind")
        if kind not in kinds:
            raise ValueError(f"Invalid task kind for {task_id}: {kind}")
        kinds[kind] += 1
        if len(task.get("examples", [])) != 3:
            raise ValueError(f"{task_id} must have exactly three examples")
        if not isinstance(task.get("answer"), str) or not task["answer"].strip():
            raise ValueError(f"{task_id} must define a non-empty answer template")
        for group in task.get("groups", []):
            if not group.get("words"):
                raise ValueError(f"{task_id} contains an empty keyword group")
        if kind == "sql":
            if not task.get("count_sql"):
                raise ValueError(f"{task_id} must define a count_sql template")
            for key in ("sql", "count_sql"):
                sql = task.get(key)
                if not sql:
                    continue
                if ";" in sql or "--" in sql or "/*" in sql:
                    raise ValueError(f"{task_id}.{key} contains SQL separators/comments")
                if not re.search(r"^\s*SELECT\b.*\bFROM\s+events\b", sql, re.I | re.S):
                    raise ValueError(f"{task_id}.{key} must be a SELECT from events")
                if re.search(r"\b(INSERT|UPDATE|DELETE|REPLACE|DROP|ALTER|CREATE|PRAGMA|ATTACH|DETACH)\b", sql, re.I):
                    raise ValueError(f"{task_id}.{key} contains a write/schema keyword")
                tables = re.findall(r"\b(?:FROM|JOIN)\s+([a-z_][a-z0-9_]*)", sql, re.I)
                if not tables or any(t.lower() != "events" for t in tables):
                    raise ValueError(f"{task_id}.{key} reads outside events")
                params = set(re.findall(r":([a-zA-Z][a-zA-Z0-9_]*)", sql))
                if not params <= ALLOWED_PARAMS:
                    raise ValueError(f"{task_id}.{key} has unsupported parameters: {params - ALLOWED_PARAMS}")
    if kinds != {"sql": 0, "tool": 6, "web": 2}:
        raise ValueError(f"Fixed SQL templates are forbidden; expected 6 tools and 2 web tasks, got {kinds}")
    thresholds = data.get("thresholds", {})
    if thresholds.get("auto_run") != 0.8 or thresholds.get("ask") != 0.5:
        raise ValueError("Expected auto_run=0.80 and ask=0.50")

def main() -> None:
    data = json.loads(SOURCE.read_text(encoding="utf-8"))
    validate(data)
    for target in (TARGET, TEST_TARGET):
        target.parent.mkdir(parents=True, exist_ok=True)
        if not target.exists() or json.loads(target.read_text(encoding="utf-8")) != data:
            shutil.copyfile(SOURCE, target)
    print(f"Catalog valid and synced to runtime/test fixtures: {len(data['tasks'])} tasks (24 SQL, 6 tool, 2 web)")
if __name__ == "__main__":
    main()
