import json
import unittest
import pocketmind_engine as engine

class EngineTests(unittest.TestCase):
    def plan(self, text):
        return engine.handle({"text": text})

    def test_smalltalk_stays_local(self):
        p = self.plan("Hello PocketMind")
        self.assertEqual(p["route"], "CONVERSATION")
        self.assertFalse(p["requires_ai"])

    def test_device_data_is_a_plan_not_sql(self):
        p = self.plan("Show my missed calls yesterday")
        self.assertEqual(p["route"], "DEVICE_DATA")
        self.assertEqual(p["query"]["event_types"], ["calls"])
        self.assertEqual(p["query"]["status"], "MISSED")
        self.assertNotIn("sql", p)

    def test_hindi_data_query(self):
        p = self.plan("मेरे SMS दिखाओ")
        self.assertEqual(p["route"], "DEVICE_DATA")
        self.assertEqual(p["query"]["event_types"], ["sms"])

    def test_alarm_is_confirmation_gated(self):
        p = self.plan("Set alarm for 7 am")
        self.assertEqual(p["route"], "DEVICE_ACTION")
        self.assertTrue(p["action"]["requires_confirmation"])

    def test_open_ended_uses_ai_fallback(self):
        p = self.plan("Explain quantum entanglement")
        self.assertEqual(p["route"], "AI_REQUIRED")
        self.assertTrue(p["requires_ai"])

    def test_rejects_empty_or_oversized_input(self):
        for value in ("", "x" * 4001):
            with self.assertRaises(ValueError):
                engine.handle({"text": value})

    def test_line_protocol_returns_json(self):
        response = json.loads(engine.process_line('{"text":"hello"}'))
        self.assertTrue(response["ok"])
        self.assertEqual(response["plan"]["route"], "CONVERSATION")

if __name__ == "__main__":
    unittest.main()
