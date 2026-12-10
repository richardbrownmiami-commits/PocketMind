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
