"""PocketMind's local-first intent and orchestration engine.

Runtime contract: one JSON object per input line, one JSON object per output line.
This module deliberately does not access Android, the network, databases, or tools.
It produces bounded plans which the Kotlin host must validate and execute.
Compatible with MicroPython's standard-library subset (json/re/unicodedata).
"""
import json
import re
import unicodedata

VERSION = "0.1.0"
MAX_INPUT_CHARS = 4000
MAX_LIMIT = 100

# These IDs are logical event types, not SQL table or column names.
EVENT_ALIASES = {
    "call": ("calls", "call", "calls", "called", "missed call", "phone call"),
    "sms": ("sms", "sms", "text", "texts", "text message", "message", "messages"),
    "notification": ("notifications", "notification", "notifications", "alert", "alerts"),
    "reminder": ("reminders", "reminder", "reminders", "task", "tasks"),
    "alarm": ("alarms", "alarm", "alarms", "timer", "timers"),
}
ACTION_WORDS = {
    "list": ("show", "list", "display", "fetch", "get", "read", "find", "check", "dikhाओ", "दिखाओ", "dikhao"),
    "count": ("how many", "count", "number of", "कितने", "कितनी", "kinne"),
    "latest": ("latest", "newest", "most recent", "last"),
    "search": ("search", "containing", "with the word", "जिसमें", "jisme"),
}
DEVICE_ACTIONS = {
    "reminder_create": ("remind me", "create reminder", "set a reminder", "याद दिलाना", "yaad dila"),
    "alarm_create": ("set alarm", "wake me", "alarm for", "अलार्म", "alarm lagao"),
    "timer_create": ("set timer", "timer for", "टाइमर", "timer lagao"),
}
CONVERSATION_MARKERS = (
    "hello", "hi", "hey", "thanks", "thank you", "good morning",
    "नमस्ते", "धन्यवाद", "ਸਤ ਸ੍ਰੀ ਅਕਾਲ", "ਧੰਨਵਾਦ",
)
KNOWLEDGE_MARKERS = (
    "what is", "who is", "why", "explain", "how does", "how do",
    "meaning of", "define", "क्या है", "क्यों", "कैसे", "ਕਿਉਂ", "ਕੀ ਹੈ",
)

def _normalise(value):
    value = unicodedata.normalize("NFKC", value).lower().replace("’", "'")
    value = re.sub(r"[\t\r\n]+", " ", value)
    return re.sub(r"\s+", " ", value).strip()

def _contains(text, phrases):
    for phrase in phrases:
        if phrase in text:
            return True
    return False

def _route(text):
    if _contains(text, CONVERSATION_MARKERS):
        return "CONVERSATION"
    for action, phrases in DEVICE_ACTIONS.items():
        if _contains(text, phrases):
            return "DEVICE_ACTION", action
    for event_id, aliases in EVENT_ALIASES.items():
        if _contains(text, aliases[1:]):
            return "DEVICE_DATA", event_id
    if _contains(text, KNOWLEDGE_MARKERS):
        return "AI_REQUIRED"
    return "AI_REQUIRED"

def _time_filter(text):
    # Kotlin owns locale/time-zone interpretation. Preserve the user's bounded phrase
    # as a hint; Kotlin parses it using java.time and rejects invalid ranges.
    match = re.search(r"\b(?:today|yesterday|last night|this week|last week|last month|past \d{1,5} (?:minutes?|hours?|days?))\b", text)
    return match.group(0) if match else None

def _aggregation(text):
    for name, phrases in ACTION_WORDS.items():
        if _contains(text, phrases):
            return name.upper()
    return "LIST"

def _plan(text, previous):
    routed = _route(text)
    if isinstance(routed, tuple):
        route, target = routed
    else:
        route, target = routed, None

    if route == "CONVERSATION":
        return {
            "route": route, "confidence": 0.98, "intent": "smalltalk",
            "entities": {}, "query": None, "action": None,
            "requires_ai": False, "reason": "local_conversation"
        }

    if route == "DEVICE_ACTION":
        # Actions are proposals only. Kotlin must confirm and execute writes.
        return {
            "route": route, "confidence": 0.82, "intent": target,
            "entities": {}, "query": None,
            "action": {"id": target, "requires_confirmation": True},
            "requires_ai": False, "reason": "recognised_device_action"
        }

    if route == "DEVICE_DATA":
        query = {
            "event_types": [target],
            "aggregation": _aggregation(text),
            "time_hint": _time_filter(text),
            "actor": None, "source": None, "text": None,
            "status": "MISSED" if "missed" in text else None,
            "limit": 20
        }
        actor = re.search(r"\b(?:from|by|with) ([\w -]{2,32}?)(?:\s+(?:today|yesterday|last|this)\b|[?.!,]|$)", text)
        if actor:
            query["actor"] = actor.group(1).strip()[:32]
        return {
            "route": route, "confidence": 0.78, "intent": "retrieve_device_data",
            "entities": {"event_type": target}, "query": query, "action": None,
            "requires_ai": False, "reason": "recognised_device_data"
        }

    return {
        "route": "AI_REQUIRED", "confidence": 0.35, "intent": "open_ended_or_unmatched",
        "entities": {}, "query": None, "action": None,
        "requires_ai": True, "reason": "local_engine_cannot_answer"
    }

def handle(request):
    if not isinstance(request, dict):
        raise ValueError("request must be a JSON object")
    text = request.get("text", "")
    if not isinstance(text, str) or not text.strip() or len(text) > MAX_INPUT_CHARS:
        raise ValueError("text must contain 1..4000 characters")
    previous = request.get("context")
    if previous is not None and not isinstance(previous, dict):
        raise ValueError("context must be an object or null")
    result = _plan(_normalise(text), previous)
    result["version"] = VERSION
    result["input_language"] = "unicode"
    return result

def process_line(line):
    try:
        request = json.loads(line)
        return json.dumps({"ok": True, "plan": handle(request)}, ensure_ascii=False, separators=(",", ":"))
    except Exception as exc:
        return json.dumps({"ok": False, "error": str(exc)[:160]}, ensure_ascii=False, separators=(",", ":"))

def main():
    # MicroPython port can call process_line directly; this loop also supports host tests.
    import sys
    for line in sys.stdin:
        print(process_line(line))

if __name__ == "__main__":
    main()
