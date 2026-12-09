import json
import unittest
import pocketmind_engine as engine

class EngineTests(unittest.TestCase):
    def plan(self, text, context=None):
        return engine.handle({"text": text, "context": context})

    def test_calculation_is_planned_locally(self):
        p = self.plan("What is 15% of 2400?")
        self.assertEqual(p["route"], "CALCULATION")
        self.assertEqual(p["calculation"]["expression"], "15% of 2400")
        self.assertFalse(p["requires_ai"])
        percentage = self.plan("What is 25 percentage of 200?")
        self.assertEqual(percentage["route"], "CALCULATION")
        self.assertEqual(percentage["calculation"]["expression"], "25 % of 200")

    def test_unsafe_calculation_is_not_planned(self):
        self.assertEqual(self.plan("What is 15% of salary?")["route"], "AI_REQUIRED")

    def test_smalltalk_stays_local(self):
        p = self.plan("Hello PocketMind")
        self.assertEqual(p["route"], "CONVERSATION")
        self.assertFalse(p["requires_ai"])

    def test_hi_does_not_match_inside_this(self):
        p = self.plan("Show my calls this week")
        self.assertEqual(p["route"], "DEVICE_DATA")
        self.assertEqual(p["query"]["time_hint"], "this week")

    def test_device_data_is_a_plan_not_sql(self):
        p = self.plan("Show my missed calls yesterday")
        self.assertEqual(p["route"], "DEVICE_DATA")
        self.assertEqual(p["query"]["event_types"], ["call"])
        self.assertEqual(p["query"]["status"], "MISSED")
        self.assertNotIn("sql", p)

    def test_hindi_data_query(self):
        p = self.plan("मेरे एसएमएस दिखाओ")
        self.assertEqual(p["route"], "DEVICE_DATA")
        self.assertEqual(p["query"]["event_types"], ["sms"])

    def test_punjabi_data_query(self):
        p = self.plan("ਮੇਰੇ ਸੁਨੇਹੇ ਦਿਖਾਓ")
        self.assertEqual(p["route"], "DEVICE_DATA")
        self.assertEqual(p["query"]["event_types"], ["sms"])

    def test_alarm_is_confirmation_gated(self):
        p = self.plan("Set alarm for 7 am")
        self.assertEqual(p["route"], "DEVICE_ACTION")
        self.assertTrue(p["action"]["requires_confirmation"])

    def test_reminder_plan_contains_bounded_slots(self):
        p = self.plan("Remind me to call mom tomorrow at 7 pm")
        self.assertEqual(p["route"], "DEVICE_ACTION")
        self.assertEqual(p["action"]["id"], "reminder_create")
        self.assertTrue(p["action"]["requires_confirmation"])
        self.assertEqual(p["action"]["parameters"]["title"], "call mom")
        self.assertEqual(p["action"]["parameters"]["when"], "tomorrow at 7 pm")

    def test_alarm_plan_contains_time(self):
        p = self.plan("Set alarm for 7 am")
        self.assertEqual(p["route"], "DEVICE_ACTION")
        self.assertEqual(p["action"]["parameters"]["label"], "Alarm")
        self.assertEqual(p["action"]["parameters"]["when"], "7 am")

    def test_timer_plan_converts_hours_to_minutes(self):
        p = self.plan("Set timer for 2 hours")
        self.assertEqual(p["route"], "DEVICE_ACTION")
        self.assertEqual(p["action"]["parameters"]["minutes"], 120)

    def test_incomplete_action_uses_ai_fallback(self):
        self.assertEqual(self.plan("Remind me to call mom").get("route"), "AI_REQUIRED")
        self.assertEqual(self.plan("Set timer for 0 minutes").get("route"), "AI_REQUIRED")

    def test_advertised_time_phrases_and_day_durations_are_extracted(self):
        phrases = (
            "day before yesterday", "yesterday evening", "yesterday morning",
            "this month", "last month", "since evening"
        )
        for phrase in phrases:
            with self.subTest(phrase=phrase):
                plan = self.plan("Show my SMS " + phrase)
                self.assertEqual(plan["route"], "DEVICE_DATA")
                self.assertEqual(plan["query"]["time_hint"], phrase)
        for phrase in ("past 3 days", "last 2 days"):
            with self.subTest(phrase=phrase):
                plan = self.plan("Show my SMS from " + phrase)
                self.assertEqual(plan["query"]["time_hint"], "past " + phrase.split()[-2] + " days")

    def test_expanded_time_follow_ups_reuse_prior_event(self):
        first = self.plan("Show my SMS yesterday")
        for phrase in engine.FOLLOW_UP_TIMES:
            with self.subTest(phrase=phrase):
                next_plan = self.plan(phrase, first)
                self.assertEqual(next_plan["route"], "DEVICE_DATA")
                self.assertEqual(next_plan["query"]["event_types"], ["sms"])
                self.assertEqual(next_plan["query"]["time_hint"], phrase)

    def test_contextual_time_follow_up(self):
        first = self.plan("Show my SMS yesterday")
        next_plan = self.plan("today", first)
        self.assertEqual(next_plan["route"], "DEVICE_DATA")
        self.assertEqual(next_plan["query"]["event_types"], ["sms"])
        self.assertEqual(next_plan["query"]["time_hint"], "today")
        self.assertEqual(next_plan["reason"], "contextual_time_follow_up")

    def test_invalid_context_is_not_used(self):
        p = self.plan("today", {"query": {"event_types": ["raw_sql"]}})
        self.assertEqual(p["route"], "AI_REQUIRED")

    def test_follow_up_context_is_whitelisted_and_bounded(self):
        p = self.plan("today", {"query": {
            "event_types": ["sms"], "aggregation": "DROP",
            "limit": 9999, "injected_sql": "SELECT *",
            "actor": "x" * 80, "status": "UNKNOWN"
        }})
        self.assertEqual(p["query"]["aggregation"], "LIST")
        self.assertEqual(p["query"]["limit"], 20)
        self.assertEqual(len(p["query"]["actor"]), 32)
        self.assertNotIn("injected_sql", p["query"])
        self.assertIsNone(p["query"]["status"])

    def test_conceptual_sms_question_uses_ai_fallback(self):
        self.assertEqual(self.plan("What is SMS?")["route"], "AI_REQUIRED")

    def test_bare_event_word_does_not_trigger_device_lookup(self):
        self.assertEqual(self.plan("SMS")["route"], "AI_REQUIRED")

    def test_explicit_sms_retrieval_stays_local(self):
        p = self.plan("Show my SMS")
        self.assertEqual(p["route"], "DEVICE_DATA")
        self.assertEqual(p["query"]["event_types"], ["sms"])

    def test_sms_content_search_has_bounded_query_text(self):
        p = self.plan("Search my SMS for package delivery")
        self.assertEqual(p["route"], "DEVICE_DATA")
        self.assertEqual(p["query"]["aggregation"], "SEARCH")
        self.assertEqual(p["query"]["text"], "package delivery")
        self.assertEqual(self.plan("Search my calls for Alice")["query"]["aggregation"], "LIST")
        self.assertEqual(self.plan("Search my SMS for " + "x" * 101)["query"]["aggregation"], "LIST")

    def test_notification_app_and_unread_filters_are_extracted(self):
        p = self.plan("Show my unread notifications from Gmail")
        self.assertEqual(p["route"], "DEVICE_DATA")
        self.assertEqual(p["query"]["event_types"], ["notification"])
        self.assertEqual(p["query"]["source"], "gmail")
        self.assertEqual(p["query"]["status"], "UNREAD")
        recent = self.plan("How many notifications from WhatsApp today?")
        self.assertEqual(recent["query"]["source"], "whatsapp")
        self.assertIsNone(recent["query"]["status"])
        self.assertIsNone(self.plan("Show my calls from Alice")["query"]["source"])

    def test_memory_save_is_confirmation_gated_and_bounded(self):
        p = self.plan("Remember that my favorite color is blue")
        self.assertEqual(p["route"], "DEVICE_ACTION")
        self.assertEqual(p["action"]["id"], "memory_save")
        self.assertTrue(p["action"]["requires_confirmation"])
        self.assertEqual(p["action"]["parameters"], {"key": "favorite color", "value": "blue"})
        preserved = self.plan("REMEMBER THAT my favorite movie is The Matrix")
        self.assertEqual(preserved["action"]["parameters"], {"key": "favorite movie", "value": "The Matrix"})
        self.assertEqual(self.plan("remember my " + "x" * 81 + " is y")["route"], "AI_REQUIRED")

    def test_memory_recall_is_local(self):
        p = self.plan("What do you remember about my favorite color?")
        self.assertEqual(p["route"], "MEMORY_RECALL")
        self.assertEqual(p["memory"]["key"], "favorite color")
        self.assertFalse(p["requires_ai"])

    def test_open_ended_uses_ai_fallback(self):
        p = self.plan("Explain quantum entanglement")
        self.assertEqual(p["route"], "AI_REQUIRED")
        self.assertTrue(p["requires_ai"])

    def test_rejects_empty_or_oversized_input(self):
        for value in ("", "x" * 4001):
            with self.assertRaises(ValueError):
                engine.handle({"text": value})

    def test_line_protocol_returns_ascii_json_for_unicode_input(self):
        response = engine.process_line('{"text":"क्या मुझे कोई कॉल आया","context":null}')
        self.assertTrue(response.isascii())
        parsed = json.loads(response)
        self.assertTrue(parsed["ok"])

    def test_line_protocol_returns_json(self):
        response = json.loads(engine.process_line('{"text":"hello"}'))
        self.assertTrue(response["ok"])
        self.assertEqual(response["plan"]["route"], "CONVERSATION")


    def test_one_hundred_alarm_questions_extract_the_expected_action_and_time(self):
        commands = (
            "Set alarm for {}", "Please set alarm for {}", "Wake me at {}",
            "Wake me up at {}", "Alarm for {}", "Create alarm for {}",
            "Please create alarm for {}", "Set an alarm for {}",
            "Please set an alarm for {}", "I need an alarm for {}",
        )
        times = (
            "7 am", "8:15 am", "tomorrow at 6 am", "tonight at 10 pm",
            "7:30 am", "in 20 minutes", "on Friday at 7 am",
            "tomorrow", "today at 9 pm", "in 2 hours",
        )
        questions = [command.format(when) for command in commands for when in times]
        self.assertEqual(100, len(set(questions)))
        for question in questions:
            with self.subTest(question=question):
                plan = self.plan(question)
                self.assertEqual("DEVICE_ACTION", plan["route"])
                self.assertEqual("alarm_create", plan["action"]["id"])
                self.assertTrue(plan["action"]["requires_confirmation"])
                self.assertTrue(plan["action"]["parameters"]["when"])

    def test_one_hundred_reminder_questions_extract_title_and_time(self):
        commands = (
            "Remind me to", "Please remind me to", "Can you remind me to",
            "Could you remind me to", "Kindly remind me to",
            "Please, remind me to", "Would you remind me to",
            "I need you to remind me to", "Remind me to please",
            "Could you please remind me to",
        )
        tasks = (
            "call mom", "buy groceries", "take medicine", "check email",
            "feed the cat", "pay the bill", "charge my phone",
            "water the plants", "send the report", "lock the door",
        )
        times = (
            "tomorrow at 7 pm", "at 8 am", "in 20 minutes",
            "on Friday at 9 am", "tonight at 8 pm", "tomorrow",
            "today at 6 pm", "in 2 hours", "on Monday at 8:30 am",
            "at 11:15 am",
        )
        questions = [command + " " + task + " " + when
                     for command in commands for task, when in zip(tasks, times)]
        self.assertEqual(100, len(set(questions)))
        for question in questions:
            with self.subTest(question=question):
                plan = self.plan(question)
                self.assertEqual("DEVICE_ACTION", plan["route"])
                self.assertEqual("reminder_create", plan["action"]["id"])
                self.assertTrue(plan["action"]["requires_confirmation"])
                self.assertTrue(plan["action"]["parameters"]["title"])
                self.assertTrue(plan["action"]["parameters"]["when"])

    def test_one_hundred_web_search_questions_are_routed_to_provider_tool_loop(self):
        prompts = (
            "Search the web for {}", "Look up {} online",
            "Find current information about {}", "What are the latest updates on {}",
            "Search online for {}", "Find reliable sources about {}",
            "Can you research {} on the internet",
            "Check the web for information about {}",
            "Find recent articles about {}", "Look for official information on {}",
        )
        topics = (
            "Android 11 platform security patches", "ARMv7 native compatibility",
            "MicroPython embedded runtime", "Kotlin coroutine testing",
            "SQLite query optimization", "mobile application accessibility",
            "Brave Search API documentation", "Tavily Search API documentation",
            "Android foreground service limits", "offline assistant architecture",
        )
        questions = [prompt.format(topic) for prompt in prompts for topic in topics]
        self.assertEqual(100, len(set(questions)))
        for question in questions:
            with self.subTest(question=question):
                plan = self.plan(question)
                # Web search is an online provider tool, not a local Python/Room action.
                self.assertEqual("AI_REQUIRED", plan["route"])
                self.assertTrue(plan["requires_ai"])


if __name__ == "__main__":
    unittest.main()
