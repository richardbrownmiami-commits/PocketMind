"""First-run Chaquopy compatibility gate. Uses only private test database paths."""
import datetime
import json
import math
import re
import sqlite3
import sys
import traceback


def run(capture_path, brain_path):
    capture_db = None
    brain_db = None
    try:
        capture_db = sqlite3.connect(capture_path)
        capture_db.execute(
            "CREATE TABLE notifications (id INTEGER PRIMARY KEY, body TEXT NOT NULL)"
        )
        capture_db.execute(
            "INSERT INTO notifications(id, body) VALUES (?, ?)",
            (1, "Chaquopy SQLite ATTACH probe"),
        )
        capture_db.commit()
        capture_db.close()
        capture_db = None

        brain_db = sqlite3.connect(brain_path, uri=True)
        capture_uri = "file:" + capture_path + "?mode=ro"
        brain_db.execute("ATTACH DATABASE ? AS capture", (capture_uri,))

        attached_rows = brain_db.execute(
            "SELECT id, body FROM capture.notifications ORDER BY id"
        ).fetchall()

        capture_read_only = False
        try:
            brain_db.execute(
                "INSERT INTO capture.notifications(id, body) VALUES (?, ?)",
                (2, "must not be written"),
            )
        except sqlite3.OperationalError as error:
            capture_read_only = "readonly" in str(error).lower()

        brain_db.execute("PRAGMA query_only=ON")
        query_only = brain_db.execute("PRAGMA query_only").fetchone()[0] == 1

        imports = {
            "sqlite3": sqlite3.sqlite_version,
            "json": json.loads(json.dumps({"ok": True}))["ok"],
            "re": re.fullmatch(r"pocketmind-[0-9]+", "pocketmind-11") is not None,
            "math": math.isclose(math.sqrt(81), 9.0),
            "datetime": datetime.datetime(2020, 1, 2).isoformat(),
        }
        ok = (
            all(bool(value) for value in imports.values())
            and len(attached_rows) == 1
            and attached_rows[0][1] == "Chaquopy SQLite ATTACH probe"
            and capture_read_only
            and query_only
        )
        return json.dumps({
            "ok": ok,
            "python_version": sys.version.split()[0],
            "sqlite_version": sqlite3.sqlite_version,
            "imports": imports,
            "attached_rows": len(attached_rows),
            "capture_read_only": capture_read_only,
            "query_only": query_only,
        })
    except Exception:
        return json.dumps({
            "ok": False,
            "python_version": sys.version.split()[0],
            "error": traceback.format_exc(),
        })
    finally:
        if brain_db is not None:
            brain_db.close()
        if capture_db is not None:
            capture_db.close()



def doctor(workbook_path):
    """Inspect the live XLSX event store and return counts, never event content."""
    import time
    started = time.perf_counter()
    try:
        import workbook_store
        initialized = json.loads(workbook_store.initialize(workbook_path))
        snapshot = json.loads(workbook_store.snapshot(workbook_path))
        tables = snapshot.get("tables", {})
        expected = ("notifications", "sms", "calls", "reminders", "alarms",
                    "calc_history", "memory", "tool_log", "chat_messages")
        counts = {name: len(tables.get(name, [])) for name in expected}
        present = all(name in tables for name in expected)
        checks = [
            {"name": "python_started", "status": "PASS",
             "detail": sys.version.split()[0]},
            {"name": "xlsx_store", "status": "PASS" if initialized.get("ok") and present else "FAIL",
             "detail": {"schema_version": initialized.get("schema_version"),
                        "worksheets": initialized.get("worksheets", [])}},
            {"name": "capture_rows", "status": "PASS" if present else "FAIL",
             "detail": counts},
        ]
        for name in ("skills_and_catalog", "schema_roles_coverage", "permissions",
                     "importers", "gateway_round_trip", "provider",
                     "sample_questions", "timing_and_memory"):
            checks.append({"name": name, "status": "NOT_CHECKED",
                           "detail": "Not yet connected to the Python brain and Android shell."})
        status = "FAIL" if any(item["status"] == "FAIL" for item in checks) else "INCOMPLETE"
        return json.dumps({
            "status": status, "checks": checks,
            "elapsed_ms": round((time.perf_counter() - started) * 1000, 2)
        })
    except Exception:
        return json.dumps({
            "status": "FAIL",
            "checks": [{"name": "doctor", "status": "FAIL",
                        "detail": traceback.format_exc()}]
        })
