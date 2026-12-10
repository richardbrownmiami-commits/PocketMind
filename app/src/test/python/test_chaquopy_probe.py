import json
import os
import sqlite3
import tempfile
import unittest

from chaquopy_probe import doctor, run


class ChaquopyProbeTest(unittest.TestCase):
    def test_stdlib_and_read_only_attach_contract(self):
        with tempfile.TemporaryDirectory() as directory:
            result = json.loads(run(
                os.path.join(directory, "capture.db"),
                os.path.join(directory, "brain.db"),
            ))
        self.assertTrue(result["ok"], result.get("error"))
        self.assertEqual(result["attached_rows"], 1)
        self.assertTrue(result["capture_read_only"])
        self.assertTrue(result["query_only"])
        self.assertTrue(all(result["imports"].values()))

    def test_doctor_reads_room_schema_without_returning_private_content(self):
        with tempfile.TemporaryDirectory(prefix="pocketmind doctor ") as directory:
            capture = os.path.join(directory, "capture.db")
            brain = os.path.join(directory, "brain.db")
            db = sqlite3.connect(capture)
            db.executescript("""
                CREATE TABLE notifications(
                    id INTEGER PRIMARY KEY, packageName TEXT, appName TEXT,
                    title TEXT, body TEXT, receivedAt INTEGER, isRead INTEGER
                );
                CREATE TABLE sms(
                    id INTEGER PRIMARY KEY, address TEXT, contactName TEXT,
                    body TEXT, receivedAt INTEGER, messageType INTEGER, isRead INTEGER
                );
                CREATE TABLE calls(
                    id INTEGER PRIMARY KEY, number TEXT, contactName TEXT,
                    date INTEGER, durationSeconds INTEGER, callType INTEGER
                );
                INSERT INTO notifications VALUES(
                    1, 'example.app', 'Example', 'private title', 'private body', 1000, 0
                );
            """)
            db.commit()
            db.close()

            report = json.loads(doctor(capture, brain))
            self.assertEqual(report["status"], "INCOMPLETE", report)
            checks = {item["name"]: item for item in report["checks"]}
            self.assertEqual(checks["capture_rows"]["detail"]["notifications"], 1)
            self.assertEqual(checks["capture_schema"]["status"], "PASS")
            self.assertEqual(checks["events_view"]["status"], "PASS")
            self.assertEqual(checks["stdlib_sqlite_attach"]["status"], "PASS")
            self.assertNotIn("private body", json.dumps(report))
            self.assertNotIn("private title", json.dumps(report))

    def test_doctor_fails_cleanly_for_missing_room_tables(self):
        with tempfile.TemporaryDirectory() as directory:
            capture = os.path.join(directory, "capture.db")
            brain = os.path.join(directory, "brain.db")
            sqlite3.connect(capture).close()
            report = json.loads(doctor(capture, brain))
            checks = {item["name"]: item for item in report["checks"]}
            self.assertEqual(report["status"], "FAIL")
            self.assertEqual(checks["capture_schema"]["status"], "FAIL")


if __name__ == "__main__":
    unittest.main()
