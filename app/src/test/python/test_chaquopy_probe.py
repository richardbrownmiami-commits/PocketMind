import json
import os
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

    def test_doctor_inspects_xlsx_store_without_returning_event_content(self):
        with tempfile.TemporaryDirectory(prefix="pocketmind doctor ") as directory:
            workbook = os.path.join(directory, "pocketmind.xlsx")
            report = json.loads(doctor(workbook))
            self.assertEqual(report["status"], "INCOMPLETE", report)
            checks = {item["name"]: item for item in report["checks"]}
            self.assertEqual(checks["xlsx_store"]["status"], "PASS")
            self.assertEqual(checks["capture_rows"]["status"], "PASS")
            self.assertEqual(len(checks["capture_rows"]["detail"]), 9)
            self.assertNotIn("private body", json.dumps(report))

    def test_doctor_fails_cleanly_for_invalid_workbook_path(self):
        with tempfile.TemporaryDirectory() as directory:
            report = json.loads(doctor(directory))
            self.assertEqual(report["status"], "FAIL")
            self.assertEqual(report["checks"][0]["name"], "doctor")


if __name__ == "__main__":
    unittest.main()
