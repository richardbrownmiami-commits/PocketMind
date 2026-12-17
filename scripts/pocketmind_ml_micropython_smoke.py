# Executed by the actual pinned MicroPython embed runtime.
examples = [{"text": "show sms", "label": "device_data:sms"}]
prediction = _pm_ml_predict("sms", examples)
assert prediction is not None
assert prediction["label"] == "device_data:sms"
plan = handle({"text": "sms", "ml_examples": examples})
assert plan["route"] == "DEVICE_DATA"
assert plan["version"] == "0.2.0"
patterns = _pm_ml_repeated_patterns([
    {"text": "show sms", "label": "device_data:sms"},
    {"text": "read sms", "label": "device_data:sms"},
    {"text": "sms please", "label": "device_data:sms"}
])
assert patterns[0]["observations"] == 3
anomaly = _pm_ml_detect_anomaly(20, [1, 1, 2, 1, 1, 1])
assert anomaly["anomaly"]
print("MICROPYTHON_SMOKE_OK")
