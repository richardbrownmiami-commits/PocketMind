# Small offline ML helpers for PocketMind's embedded MicroPython runtime.
# The classifier learns from local successful requests; no pretrained weights,
# network access, or third-party package is needed.
PM_ML_VERSION = "1.0"


def _pm_ml_tokens(value):
    result = []
    token = ""
    for char in value.lower():
        code = ord(char)
        if ((48 <= code <= 57) or (97 <= code <= 122) or code > 127):
            token += char
        elif token:
            if len(token) > 1:
                result.append(token)
            token = ""
    if len(token) > 1:
        result.append(token)
    return result


def _pm_ml_similarity(left, right):
    a = []
    b = []
    for token in _pm_ml_tokens(left):
        if token not in a:
            a.append(token)
    for token in _pm_ml_tokens(right):
        if token not in b:
            b.append(token)
    if not a or not b:
        return 0.0
    common = 0
    for token in a:
        if token in b:
            common += 1
    union_count = len(a) + len(b) - common
    # List-based Jaccard avoids MicroPython builds without the set builtin.
    return float(common) / float(union_count)


def _pm_ml_predict(text, examples):
    scores = {}
    support = {}
    if not isinstance(examples, list):
        return None
    start = len(examples) - 80
    if start < 0:
        start = 0
    for index in range(start, len(examples)):
        item = examples[index]
        if not isinstance(item, dict):
            continue
        sample = item.get("text")
        label = item.get("label")
        if not isinstance(sample, str) or not isinstance(label, str):
            continue
        if label not in ("device_data:sms", "device_data:call",
                         "device_data:notification", "conversation", "calculation"):
            continue
        score = _pm_ml_similarity(text, sample)
        if score <= 0.0:
            continue
        if label not in scores or score > scores[label]:
            scores[label] = score
        if score >= 0.25:
            support[label] = support.get(label, 0) + 1
    if not scores:
        return None
    ranked = sorted(scores.items(), key=lambda item: item[1], reverse=True)
    best_label, best_score = ranked[0]
    second_score = ranked[1][1] if len(ranked) > 1 else 0.0
    # Only generalize device-data reads. Never infer a write, alarm, or reminder.
    if not best_label.startswith("device_data:"):
        return None
    if best_score < 0.50 or best_score - second_score < 0.15:
        return None
    return {"label": best_label, "confidence": best_score,
            "support": support.get(best_label, 0)}


def _pm_ml_repeated_patterns(examples):
    counts = {}
    if not isinstance(examples, list):
        return []
    start = len(examples) - 80
    if start < 0:
        start = 0
    for index in range(start, len(examples)):
        item = examples[index]
        if not isinstance(item, dict):
            continue
        label = item.get("label")
        if isinstance(label, str) and label.startswith("device_data:"):
            counts[label] = counts.get(label, 0) + 1
    insights = []
    for label, count in counts.items():
        if count >= 3:
            insights.append({"intent": label, "observations": count})
    return insights


def _pm_ml_detect_anomaly(current_value, history):
    """Return a robust spike signal; history is a list of non-negative counts."""
    if not isinstance(current_value, int) or current_value < 0:
        return {"anomaly": False, "reason": "invalid_current"}
    values = []
    if isinstance(history, list):
        start = len(history) - 30
        if start < 0:
            start = 0
        for index in range(start, len(history)):
            value = history[index]
            if isinstance(value, int) and value >= 0:
                values.append(value)
    if len(values) < 5:
        return {"anomaly": False, "reason": "insufficient_history"}
    ordered = sorted(values)
    median = ordered[len(ordered) // 2]
    deviations = sorted([abs(value - median) for value in values])
    mad = deviations[len(deviations) // 2]
    spread = 4 * mad
    if spread < 3:
        spread = 3
    threshold = median + spread
    return {"anomaly": current_value > threshold,
            "baseline": median, "threshold": threshold,
            "current": current_value}


_pm_ml_base_handle = handle


def handle(request):
    result = _pm_ml_base_handle(request)
    examples = request.get("ml_examples", [])
    if not isinstance(examples, list):
        examples = []
    if result.get("route") == "AI_REQUIRED" and result.get("reason") == "local_engine_cannot_answer":
        prediction = _pm_ml_predict(request.get("text", ""), examples)
        if prediction is not None:
            kind = prediction["label"].split(":", 1)[1]
            result = {
                "route": "DEVICE_DATA",
                "confidence": prediction["confidence"],
                "intent": "retrieve_device_data",
                "entities": {"event_type": kind},
                "query": {
                    "event_types": [kind], "aggregation": "LIST",
                    "time_hint": None, "actor": None, "source": None,
                    "text": None, "status": None, "limit": 20
                },
                "action": None, "requires_ai": False,
                "reason": "on_device_knn_generalization",
                "version": "0.2.0",
                "input_language": "unicode"
            }
    insights = _pm_ml_repeated_patterns(examples)
    if insights:
        result["ml_insights"] = insights
    activity = request.get("ml_activity")
    if isinstance(activity, dict):
        current = activity.get("notification_count")
        history = activity.get("notification_history")
        result["ml_anomaly"] = _pm_ml_detect_anomaly(current, history)
    return result
