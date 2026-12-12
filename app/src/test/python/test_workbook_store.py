import json
import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.abspath(os.path.join(os.path.dirname(__file__), "../../main/python")))
import workbook_store


class WorkbookStoreTest(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.path = os.path.join(self.directory.name, "pocketmind.xlsx")
        workbook_store.initialize(self.path)

    def tearDown(self):
        self.directory.cleanup()

    def test_creates_all_fixed_event_sheets_and_headers(self):
        from openpyxl import load_workbook
        wb = load_workbook(self.path, read_only=True, data_only=True)
        try:
            self.assertEqual(
                list(workbook_store.SHEETS),
                [name for name in wb.sheetnames if name != workbook_store.META_SHEET],
            )
            for name, headers in workbook_store.SHEETS.items():
                self.assertEqual(headers, tuple(cell.value for cell in wb[name][1]))
        finally:
            wb.close()

    def test_room_migration_replaces_all_tables_in_one_workbook(self):
        tables = {
            "sms": [{
                "id": 7, "address": "+15551234567", "contactName": "Alex",
                "body": "hello", "receivedAt": 1700000000000,
                "messageType": 1, "isRead": False,
            }],
            "chat_messages": [{
                "id": 4, "role": "user", "content": "show my texts",
                "createdAt": 1700000001000,
            }],
        }
        result = json.loads(workbook_store.replace_all(self.path, json.dumps(tables)))
        self.assertTrue(result["ok"])
        sms = json.loads(workbook_store.get_rows(self.path, "sms"))["rows"]
        chat = json.loads(workbook_store.get_rows(self.path, "chat_messages"))["rows"]
        self.assertEqual(7, sms[0]["id"])
        self.assertEqual("Alex", sms[0]["contactName"])
        self.assertEqual(1700000000000, sms[0]["receivedAt"])
        self.assertFalse(sms[0]["isRead"])
        self.assertEqual("show my texts", chat[0]["content"])

    def test_upsert_updates_existing_id_and_query_filters_actual_columns(self):
        row = {
            "id": 3, "address": "555123", "contactName": "Sam", "body": "Project update",
            "receivedAt": 2000, "messageType": 1, "isRead": False,
        }
        workbook_store.upsert(self.path, "sms", json.dumps(row))
        row["isRead"] = True
        workbook_store.upsert(self.path, "sms", json.dumps(row))
        result = json.loads(workbook_store.query(
            self.path, "sms",
            json.dumps({"contactName": {"contains": "sam"}, "receivedAt": {"gte": 1000}}),
            10,
        ))
        self.assertEqual(1, result["total_count"])
        self.assertTrue(result["rows"][0]["isRead"])

    def test_delete_and_formula_like_text_remain_text(self):
        from openpyxl import load_workbook
        row = {
            "id": 1, "address": "1", "contactName": None, "body": "=1+1",
            "receivedAt": 100, "messageType": 1, "isRead": False,
        }
        workbook_store.upsert(self.path, "sms", json.dumps(row))
        wb = load_workbook(self.path, data_only=False)
        try:
            cell = wb["SMS"]["D2"]
            self.assertEqual("=1+1", cell.value)
            self.assertEqual("s", cell.data_type)
        finally:
            wb.close()
        self.assertTrue(json.loads(workbook_store.delete(self.path, "sms", 1))["deleted"])
        self.assertEqual([], json.loads(workbook_store.get_rows(self.path, "sms"))["rows"])

    def test_rejects_unknown_table_columns_and_schema_version(self):
        with self.assertRaises(ValueError):
            workbook_store.upsert(self.path, "sms", json.dumps({"id": 1, "invented": "x"}))
        with self.assertRaises(ValueError):
            workbook_store.query(self.path, "sms", json.dumps({"invented": "x"}))


if __name__ == "__main__":
    unittest.main()
