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


def doctor(capture_path, brain_path):
    """Inspect the live Room capture DB without returning message contents."""
    brain_db = None
    started = __import__("time").perf_counter()
    try:
        brain_db = sqlite3.connect(brain_path, timeout=1.0)
        brain_db.execute("CREATE TABLE IF NOT EXISTS schema_version(version INTEGER NOT NULL)")
        if brain_db.execute("SELECT 1 FROM schema_version LIMIT 1").fetchone() is None:
            brain_db.execute("INSERT INTO schema_version(version) VALUES (1)")
        capture_uri = "file:" + capture_path.replace("?", "%3f") + "?mode=ro"
        brain_db.execute("ATTACH DATABASE ? AS capture", (capture_uri,))
        names = {row[0] for row in brain_db.execute("SELECT name FROM capture.sqlite_master WHERE type='table'")}
        parts = []
        if "notifications" in names:
            parts.append("SELECT 'notification' event_type, receivedAt ts, appName source, NULL actor, title, body FROM capture.notifications")
        if "sms" in names:
            parts.append("SELECT 'sms', receivedAt, NULL, COALESCE(contactName,address), NULL, body FROM capture.sms")
        if "calls" in names:
            parts.append("SELECT 'call', date, NULL, COALESCE(contactName,number), NULL, NULL FROM capture.calls")
        if parts:
            brain_db.execute("CREATE TEMP VIEW events AS " + " UNION ALL ".join(parts))
        brain_db.commit()
        brain_db.execute("PRAGMA query_only=ON")
        imports = {
            "sqlite3": sqlite3.sqlite_version,
            "json": bool(json.loads(json.dumps({"ok": True}))["ok"]),
            "re": bool(re.fullmatch(r"pm+", "pmm")),
            "math": math.isclose(math.sqrt(81), 9.0),
            "datetime": datetime.datetime(2020, 1, 2).isoformat(),
        }
        counts = {}
        for table in ("notifications", "sms", "calls"):
            try:
                counts[table] = int(brain_db.execute("SELECT COUNT(*) FROM capture." + table).fetchone()[0])
            except Exception:
                counts[table] = None
        attached = any(row[1] == "capture" for row in brain_db.execute("PRAGMA database_list"))
        query_only = brain_db.execute("PRAGMA query_only").fetchone()[0] == 1
        brain_db.execute("PRAGMA query_only=OFF")
        capture_read_only = False
        try:
            brain_db.execute("DELETE FROM capture.notifications WHERE 0")
        except sqlite3.OperationalError as error:
            capture_read_only = "readonly" in str(error).lower()
        brain_db.execute("PRAGMA query_only=ON")
        checks = [
            {"name":"python_started","status":"PASS","detail":sys.version.split()[0]},
            {"name":"stdlib_sqlite_attach","status":"PASS" if all(bool(v) for v in imports.values()) and attached and query_only and capture_read_only else "FAIL",
             "detail":{"imports":imports,"sqlite_version":sqlite3.sqlite_version,"attached":attached,"query_only":query_only,"capture_read_only":capture_read_only}},
            {"name":"brain_db","status":"PASS","detail":{"schema_version":int(brain_db.execute("SELECT version FROM schema_version LIMIT 1").fetchone()[0])}},
            {"name":"capture_rows","status":"PASS" if all(v is not None for v in counts.values()) else "FAIL","detail":counts},
        ]
        for name in ("skills_and_catalog","schema_roles_coverage","permissions","importers","gateway_round_trip","provider","sample_questions","timing_and_memory"):
            checks.append({"name":name,"status":"NOT_CHECKED","detail":"Not yet connected to the Python brain and Android shell."})
        status = "FAIL" if any(item["status"] == "FAIL" for item in checks) else "INCOMPLETE"
        return json.dumps({"status":status,"checks":checks,"elapsed_ms":round((__import__("time").perf_counter()-started)*1000,2)})
    except Exception:
        return json.dumps({"status":"FAIL","checks":[{"name":"doctor","status":"FAIL","detail":traceback.format_exc()}]})
    finally:
        if brain_db is not None:
            brain_db.close()
