import json
import os
import tempfile
import unittest

from chaquopy_probe import run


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


if __name__ == "__main__":
    unittest.main()


    def test_doctor_reads_live_schema_without_returning_content(self):
        with tempfile.TemporaryDirectory() as directory:
            capture = os.path.join(directory, "capture.db")
            brain = os.path.join(directory, "brain.db")
            db = __import__("sqlite3").connect(capture)
            db.executescript("""
                CREATE TABLE notifications(id INTEGER PRIMARY KEY, appName TEXT, receivedAt INTEGER, title TEXT, body TEXT, isRead INTEGER);
                CREATE TABLE sms(id INTEGER PRIMARY KEY, address TEXT, contactName TEXT, body TEXT, receivedAt INTEGER, messageType INTEGER, isRead INTEGER);
                CREATE TABLE calls(id INTEGER PRIMARY KEY, number TEXT, contactName TEXT, date INTEGER, durationSeconds INTEGER, callType INTEGER);
                INSERT INTO notifications VALUES(1, 'Alive', 1000, 'private title', 'private body', 0);
            """)
            db.commit()
            db.close()
            report = json.loads(__import__("chaquopy_probe").doctor(capture, brain))
        self.assertEqual(report["status"], "INCOMPLETE")
        rows = next(item for item in report["checks"] if item["name"] == "capture_rows")
        self.assertEqual(rows["detail"]["notifications"], 1)
        self.assertNotIn("private body", json.dumps(report))
