#!/usr/bin/env python3
"""Host-side tests for the PocketMind embedded ML helpers."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
engine = (ROOT / "app/src/main/python/pocketmind_engine.py").read_text(encoding="utf-8")
ml = (ROOT / "app/src/main/python/pocketmind_ml.py").read_text(encoding="utf-8")
namespace = {"__name__": "pocketmind_embedded"}
exec(compile(engine + "\n\n" + ml, "pocketmind_engine_with_ml.py", "exec"), namespace)


def check(condition, message):
    if not condition:
        raise AssertionError(message)


baseline = namespace["handle"]({"text": "show sms messages"})
check(baseline["route"] == "DEVICE_DATA", "deterministic SMS routing must remain intact")
incomplete_action = namespace["handle"]({"text": "set alarm"})
check(incomplete_action["route"] == "AI_REQUIRED",
      "incomplete device actions must continue to require AI/clarification")

examples = [{"text": "show sms", "label": "device_data:sms"}]
prediction = namespace["_pm_ml_predict"]("sms", examples)
check(prediction is not None and prediction["label"] == "device_data:sms",
      "learned SMS intent should generalize a short related request")
plan = namespace["handle"]({"text": "sms", "ml_examples": examples})
check(plan["route"] == "DEVICE_DATA", "learned request should become a read-only device-data plan")
check(plan["query"]["event_types"] == ["sms"], "learned plan should retain the SMS type")

patterns = namespace["_pm_ml_repeated_patterns"]([
    {"text": "show sms", "label": "device_data:sms"},
    {"text": "read sms", "label": "device_data:sms"},
    {"text": "sms please", "label": "device_data:sms"},
])
check(patterns and patterns[0]["observations"] == 3,
      "repeated read patterns should be counted")

anomaly = namespace["_pm_ml_detect_anomaly"](20, [1, 1, 2, 1, 1, 1])
check(anomaly["anomaly"] is True, "large notification-count spike should be flagged")
check(namespace["_pm_ml_detect_anomaly"](2, [1, 2])["anomaly"] is False,
      "short history must not trigger an anomaly")

activity_plan = namespace["handle"]({
    "text": "show sms messages",
    "ml_activity": {
        "notification_count": 20,
        "notification_history": [1, 1, 2, 1, 1, 1],
    },
})
check(activity_plan["ml_anomaly"]["anomaly"] is True,
      "notification activity supplied by Android should be attached to the planner result")

# The ML path is deliberately incapable of creating an Android write/action.
unsafe = namespace["handle"]({
    "text": "set alarm",
    "ml_examples": [{"text": "set alarm", "label": "device_data:sms"}],
})
check(unsafe["route"] == "AI_REQUIRED" and unsafe["reason"] == "action_parameters_missing",
      "ML must not override an incomplete device action")

print("PocketMind ML host tests passed")
