"""Transactional XLSX persistence for PocketMind.

The workbook is the durable record store. Each persistent event/entity has a
fixed worksheet and fixed, entity-derived column order. Writes are committed
by replacing a fully written temporary workbook in the same private directory.
"""
import json
import os
import tempfile
import threading
from datetime import datetime, timezone

try:
    from openpyxl import Workbook, load_workbook
except ImportError as exc:  # Fail explicitly: never fall back to a different store.
    raise RuntimeError("PocketMind XLSX storage requires openpyxl") from exc

SCHEMA_VERSION = 1
META_SHEET = "_PocketMind"
SHEETS = {
    "Notifications": ("id", "packageName", "appName", "title", "body", "receivedAt", "isRead"),
    "SMS": ("id", "address", "contactName", "body", "receivedAt", "messageType", "isRead"),
    "Calls": ("id", "number", "contactName", "date", "durationSeconds", "callType"),
    "Reminders": ("id", "title", "notes", "triggerAt", "createdAt", "completed"),
    "Alarms": ("id", "label", "triggerAt", "isTimer", "enabled"),
    "Calculations": ("id", "expression", "result", "createdAt"),
    "Memory": ("id", "key", "value", "updatedAt"),
    "Tool Logs": ("id", "toolName", "arguments", "resultSummary", "createdAt", "succeeded"),
    "Chat Messages": ("id", "role", "content", "createdAt"),
}
TABLE_TO_SHEET = {
    "notifications": "Notifications", "sms": "SMS", "calls": "Calls",
    "reminders": "Reminders", "alarms": "Alarms", "calc_history": "Calculations",
    "memory": "Memory", "tool_log": "Tool Logs", "chat_messages": "Chat Messages",
}
_LOCK = threading.RLock()


def _validate_path(path):
    if not isinstance(path, str) or not path:
        raise ValueError("A workbook path is required")
    parent = os.path.dirname(os.path.abspath(path))
    if not os.path.isdir(parent):
        os.makedirs(parent, exist_ok=True)
    return os.path.abspath(path)


def _new_workbook():
    wb = Workbook()
    wb.remove(wb.active)
    for name, headers in SHEETS.items():
        ws = wb.create_sheet(name)
        ws.append(list(headers))
        ws.freeze_panes = "A2"
        ws.auto_filter.ref = "A1:" + _column_letter(len(headers)) + "1"
    meta = wb.create_sheet(META_SHEET)
    meta.sheet_state = "hidden"
    meta.append(["schema_version", SCHEMA_VERSION])
    meta.append(["created_at_utc", datetime.now(timezone.utc).isoformat()])
    return wb


def _column_letter(number):
    result = ""
    while number:
        number, remainder = divmod(number - 1, 26)
        result = chr(65 + remainder) + result
    return result


def _open(path, create=True):
    if os.path.exists(path):
        wb = load_workbook(path, read_only=False, data_only=False)
        _validate_schema(wb)
        return wb
    if not create:
        raise FileNotFoundError(path)
    return _new_workbook()


def _validate_schema(wb):
    for name, headers in SHEETS.items():
        if name not in wb.sheetnames:
            raise ValueError("Workbook is missing required worksheet: " + name)
        actual = tuple(cell.value for cell in wb[name][1])
        if actual != headers:
            raise ValueError("Unexpected fixed columns in worksheet: " + name)
    if META_SHEET not in wb.sheetnames:
        raise ValueError("Workbook metadata worksheet is missing")
    version = wb[META_SHEET].cell(1, 2).value
    if version != SCHEMA_VERSION:
        raise ValueError("Unsupported workbook schema version: " + str(version))


def _atomic_save(wb, path):
    directory = os.path.dirname(path)
    fd, temp_path = tempfile.mkstemp(prefix=".pocketmind-", suffix=".xlsx", dir=directory)
    os.close(fd)
    try:
        wb.save(temp_path)
        with open(temp_path, "rb") as stream:
            os.fsync(stream.fileno())
        os.replace(temp_path, path)
    finally:
        if os.path.exists(temp_path):
            os.remove(temp_path)


def _cell_value(value):
    if value is None:
        return None
    if isinstance(value, (str, int, float, bool)):
        return value
    raise ValueError("Unsupported workbook cell value type: " + type(value).__name__)


def _rows(ws, headers):
    result = []
    for values in ws.iter_rows(min_row=2, values_only=True):
        if not values or all(value is None for value in values):
            continue
        result.append({key: value for key, value in zip(headers, values)})
    return result


def initialize(path):
    path = _validate_path(path)
    with _LOCK:
        wb = _open(path)
        if not os.path.exists(path):
            _atomic_save(wb, path)
        wb.close()
    return json.dumps({"ok": True, "schema_version": SCHEMA_VERSION,
                       "worksheets": list(SHEETS.keys())})


def snapshot(path):
    path = _validate_path(path)
    with _LOCK:
        wb = _open(path)
        try:
            data = {}
            for table, sheet in TABLE_TO_SHEET.items():
                data[table] = _rows(wb[sheet], SHEETS[sheet])
            return json.dumps({"ok": True, "tables": data}, ensure_ascii=False)
        finally:
            wb.close()


def get_rows(path, table):
    if table not in TABLE_TO_SHEET:
        raise ValueError("Unknown PocketMind table: " + str(table))
    data = json.loads(snapshot(path))
    return json.dumps({"ok": True, "rows": data["tables"][table]}, ensure_ascii=False)


def replace_all(path, tables_json):
    """Replace all event sheets in one atomic workbook commit (used for Room migration)."""
    path = _validate_path(path)
    tables = json.loads(tables_json)
    if not isinstance(tables, dict):
        raise ValueError("Migration payload must be an object")
    with _LOCK:
        wb = _new_workbook()
        try:
            for table, sheet in TABLE_TO_SHEET.items():
                rows = tables.get(table, [])
                if not isinstance(rows, list):
                    raise ValueError("Migration rows must be arrays: " + table)
                headers = SHEETS[sheet]
                ws = wb[sheet]
                for row in rows:
                    if not isinstance(row, dict):
                        raise ValueError("Invalid migration row in " + table)
                    unknown = set(row.keys()) - set(headers)
                    if unknown:
                        raise ValueError("Unknown fields in " + table + ": " + ", ".join(sorted(unknown)))
                    values = [_cell_value(row.get(header)) for header in headers]
                    ws.append(values)
                    for cell in ws[ws.max_row]:
                        if isinstance(cell.value, str):
                            cell.data_type = "s"
            _atomic_save(wb, path)
        finally:
            wb.close()
    return json.dumps({"ok": True, "migrated_tables": len(TABLE_TO_SHEET)})


def upsert(path, table, row_json):
    if table not in TABLE_TO_SHEET:
        raise ValueError("Unknown PocketMind table: " + str(table))
    row = json.loads(row_json)
    if not isinstance(row, dict) or not isinstance(row.get("id", 0), int) or row.get("id", 0) < 0:
        raise ValueError("Row id must be a non-negative integer")
    sheet = TABLE_TO_SHEET[table]
    headers = SHEETS[sheet]
    if set(row) - set(headers):
        raise ValueError("Row contains fields outside the fixed worksheet schema")
    path = _validate_path(path)
    with _LOCK:
        wb = _open(path)
        try:
            ws = wb[sheet]
            target = None
            if row.get("id", 0) == 0:
                row["id"] = max(
                    (ws.cell(index, 1).value or 0 for index in range(2, ws.max_row + 1)),
                    default=0,
                ) + 1
            for index in range(2, ws.max_row + 1):
                if ws.cell(index, 1).value == row["id"]:
                    target = index
                    break
            if target is None:
                target = ws.max_row + 1
            for column, header in enumerate(headers, 1):
                value = _cell_value(row.get(header))
                cell = ws.cell(target, column, value)
                if isinstance(value, str):
                    cell.data_type = "s"
            _atomic_save(wb, path)
        finally:
            wb.close()
    return json.dumps({"ok": True, "id": row["id"]})


def delete(path, table, row_id):
    if table not in TABLE_TO_SHEET:
        raise ValueError("Unknown PocketMind table: " + str(table))
    if not isinstance(row_id, int) or row_id < 1:
        raise ValueError("A positive integer row id is required")
    path = _validate_path(path)
    with _LOCK:
        wb = _open(path)
        try:
            ws = wb[TABLE_TO_SHEET[table]]
            for index in range(2, ws.max_row + 1):
                if ws.cell(index, 1).value == row_id:
                    ws.delete_rows(index, 1)
                    _atomic_save(wb, path)
                    return json.dumps({"ok": True, "deleted": True})
        finally:
            wb.close()
    return json.dumps({"ok": True, "deleted": False})


def query(path, table, filters_json, limit=100):
    if table not in TABLE_TO_SHEET:
        raise ValueError("Unknown PocketMind table: " + str(table))
    if not isinstance(limit, int) or not 1 <= limit <= 1000:
        raise ValueError("Query limit must be between 1 and 1000")
    filters = json.loads(filters_json)
    if not isinstance(filters, dict):
        raise ValueError("Query filters must be an object")
    sheet = TABLE_TO_SHEET[table]
    headers = SHEETS[sheet]
    if set(filters) - set(headers):
        raise ValueError("Query references columns outside the fixed worksheet schema")
    rows = json.loads(get_rows(path, table))["rows"]
    def matches(row):
        for column, condition in filters.items():
            actual = row.get(column)
            if isinstance(condition, dict):
                for operator, expected in condition.items():
                    if operator == "contains":
                        if expected is None or str(expected).casefold() not in str(actual or "").casefold():
                            return False
                    elif operator == "eq":
                        if actual != expected:
                            return False
                    elif operator == "gte":
                        if actual is None or actual < expected:
                            return False
                    elif operator == "lte":
                        if actual is None or actual > expected:
                            return False
                    else:
                        raise ValueError("Unsupported query operator: " + str(operator))
            elif actual != condition:
                return False
        return True
    matches_rows = [row for row in rows if matches(row)]
    matches_rows.sort(key=lambda item: item.get("id", 0) or 0, reverse=True)
    return json.dumps({"ok": True, "total_count": len(matches_rows),
                       "rows": matches_rows[:limit]}, ensure_ascii=False)
