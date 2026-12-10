import json
import pathlib
import sqlite3
import unittest

import pocketmind_catalog as catalog


ROOT = pathlib.Path(__file__).resolve().parents[3]
CATALOG_PATH = ROOT / "src" / "main" / "assets" / "task_catalog.json"


class PythonCatalogTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        catalog.load_catalog(CATALOG_PATH.read_text(encoding="utf-8"))

    def request(self, text, **extra):
        value = {
            "text": text,
            "schema": {"events": [{"name": name} for name in ("event_type", "ts", "source", "actor", "title", "body", "status", "direction", "duration_s")]},
            "event_types": ["call", "sms", "notification", "reminder", "alarm"],
            "actors": ["Alice", "Bob"],
            "sources": ["WhatsApp", "Gmail"],
            "now_ms": 1735689600000,
            "timezone_offset_minutes": 0,
            "learned_templates": []
        }
        value.update(extra)
        return value

    def test_python_builds_parameterized_sql_for_room_events_view(self):
        plan = catalog.catalog_plan(self.request(
            "show missed calls yesterday",
            selected_task_id="calls_missed_list"
        ))
        self.assertEqual(plan["route"], "SQL_QUERY")
        self.assertIn("FROM events", plan["sql"])
        self.assertIn("?", plan["sql"])
        self.assertNotIn("yesterday", plan["sql"].lower())
        self.assertEqual(len(plan["args"]), len(set(
            int(value) for value in __import__("re").findall(r"\?(\d+)", plan["sql"])
        )))

    def test_python_asks_for_required_actor(self):
        plan = catalog.catalog_plan(self.request(
            "show calls by person",
            selected_task_id="calls_by_person"
        ))
        self.assertEqual(plan["route"], "ASK")
        self.assertEqual(plan["missing_slot"], "ACTOR")
        self.assertTrue(plan["answer"])

    def test_python_builds_a_runtime_catalogue_from_room_schema(self):
        plan = catalog.catalog_plan(self.request("what data can you see"))
        self.assertEqual(plan["route"], "CATALOG_INFO")
        self.assertIn("call", plan["answer"])
        self.assertIn("duration_s", plan["answer"])

    def test_schema_must_include_events(self):
        plan = catalog.catalog_plan({"text": "show calls", "schema": {}})
        self.assertEqual(plan["route"], "SCHEMA_UNAVAILABLE")

    def test_slot_values_are_bound_not_interpolated_into_sql(self):
        malicious = "Alice' OR 1=1 --"
        plan = catalog.catalog_plan(self.request(
            "show calls from " + malicious,
            selected_task_id="calls_by_person",
            actors=[]
        ))
        self.assertEqual(plan["route"], "SQL_QUERY")
        self.assertNotIn(malicious, plan["sql"])
        self.assertIn(malicious, plan["args"])

    def test_learned_template_routes_exact_question(self):
        pattern = "show my calls yesterday"
        plan = catalog.catalog_plan(self.request(
            pattern,
            learned_templates=[{
                "task_id": "calls_last",
                "normalized_question": pattern
            }]
        ))
        self.assertEqual(plan["route"], "SQL_QUERY")
        self.assertEqual(plan["task_id"], "dynamic_events")

    def test_saved_template_reuses_sql_for_new_actor_and_time_slots(self):
        first = catalog.catalog_plan(self.request(
            "show calls from Alice yesterday",
            selected_task_id="calls_by_person"
        ))
        learned = first["learn_template"]
        second = catalog.catalog_plan(self.request(
            "show calls from Bob today",
            learned_templates=[learned]
        ))
        self.assertEqual(second["route"], "SQL_QUERY")
        self.assertEqual(second["task_id"], "dynamic_events")
        self.assertEqual(second["slots"]["actor"], "Bob")
        self.assertGreaterEqual(second["confidence"], 0.58)

    def test_python_renders_rows_returned_by_room(self):
        plan = catalog.catalog_plan(self.request(
            "show missed calls yesterday",
            selected_task_id="calls_missed_list"
        ))
        answer = catalog.catalog_answer({
            "plan": plan,
            "rows": [{"sno": 9, "actor": "Alice", "status": "missed", "ts": 1735689500000}],
            "total": 1,
            "now_ms": 1735689600000
        })
        self.assertIsInstance(answer, str)
        self.assertTrue(answer)
        self.assertIn("SNo 9", answer)

    def test_latest_and_last_n_use_computed_sno_and_timestamp(self):
        plan = catalog.catalog_plan(self.request("show last 2 calls"))
        self.assertEqual(plan["route"], "SQL_QUERY")
        self.assertIn("ROW_NUMBER() OVER", plan["sql"])
        self.assertIn("ORDER BY sno DESC LIMIT 2", plan["sql"])
        self.assertNotRegex(plan["sql"], r"\b(id|event_id|ref_id)\b")
        db = sqlite3.connect(":memory:")
        db.execute("""CREATE TABLE events (
            event_type TEXT, ts INTEGER, source TEXT, actor TEXT, title TEXT,
            body TEXT, status TEXT, direction TEXT, duration_s INTEGER
        )""")
        db.executemany(
            "INSERT INTO events VALUES (?,?,?,?,?,?,?,?,?)",
            [
                ("call", 100, None, "A", None, None, "missed", "incoming", 0),
                ("call", 200, None, "B", None, None, "answered", "incoming", 30),
                ("call", 300, None, "C", None, None, "answered", "incoming", 60),
            ],
        )
        rows = db.execute(plan["sql"], plan["args"]).fetchall()
        self.assertEqual(len(rows), 2)
        self.assertEqual(rows[0][0], 3)
        self.assertEqual(rows[0][2], 300)
        self.assertEqual(rows[1][0], 2)
        db.close()

    def test_low_confidence_asks_before_query(self):
        plan = catalog.catalog_plan(self.request("sms"))
        self.assertEqual(plan["route"], "ASK")
        self.assertEqual(plan["missing_slot"], "QUERY_INTENT")

    def test_notification_grouping_is_generated_from_schema(self):
        plan = catalog.catalog_plan(self.request("which app sent the most alerts"))
        self.assertEqual(plan["route"], "SQL_QUERY")
        self.assertIn("GROUP BY source", plan["sql"])
        self.assertIn("COUNT(*)", plan["sql"])
        self.assertNotRegex(plan["sql"], r"\b(id|event_id|ref_id)\b")

    def test_activity_queries_span_only_the_pocketmind_events_view(self):
        plan = catalog.catalog_plan(self.request("show all activity from Alice yesterday"))
        self.assertEqual(plan["route"], "SQL_QUERY")
        self.assertIn("event_type IN (", plan["sql"])
        self.assertIn("Alice", plan["args"])
        self.assertIn("ts >= ?", plan["sql"])
        self.assertNotRegex(plan["sql"], r"\b(id|event_id|ref_id)\b")

    def test_local_sms_search_is_not_routed_to_web_search(self):
        plan = catalog.catalog_plan(self.request("search for messages containing otp"))
        self.assertEqual(plan["route"], "SQL_QUERY")
        self.assertIn("body LIKE", plan["sql"])
        self.assertIn("otp", plan["args"])

    def test_sms_direction_uses_direction_column(self):
        plan = catalog.catalog_plan(self.request("show outgoing sms"))
        self.assertEqual(plan["route"], "SQL_QUERY")
        self.assertIn("direction = ", plan["sql"])
        self.assertNotIn("status = ", plan["sql"])

    def test_chat_and_device_actions_do_not_become_local_event_queries(self):
        for question in ("hello", "what is sms", "what is 250 times 18", "set alarm for 5:50am"):
            plan = catalog.catalog_plan(self.request(question))
            self.assertEqual(plan["route"], "NO_MATCH", question)

    def test_new_since_last_check_requires_a_time_watermark(self):
        plan = catalog.catalog_plan(self.request("show new messages since last check"))
        self.assertEqual(plan["route"], "ASK")
        self.assertEqual(plan["missing_slot"], "TIME")

    def test_empty_event_type_is_still_queryable(self):
        plan = catalog.catalog_plan(self.request("check sms", event_types=["call", "notification"]))
        self.assertEqual(plan["route"], "SQL_QUERY")


if __name__ == "__main__":
    unittest.main()
