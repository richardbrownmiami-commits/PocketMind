"""PocketMind local-first intent engine. JSON-lines in/out; no Android, SQL, DB, or network access."""
import json
import re
try:
    import unicodedata
except ImportError:
    unicodedata = None

VERSION = "0.2.0"
MAX_INPUT_CHARS = 4000
MAX_LIMIT = 100

EVENT_ALIASES = {
    "call": ("calls", "call", "calls", "called", "missed call", "phone call", "\u0915\u0949\u0932", "\u0a15\u0a3e\u0a32"),
    "sms": ("sms", "sms", "text", "texts", "text message", "message", "messages",
            "\u0938\u0902\u0926\u0947\u0936", "\u092e\u0948\u0938\u0947\u091c", "\u090f\u0938\u090f\u092e\u090f\u0938", "\u0a38\u0a41\u0a28\u0a47\u0a39\u0a3e", "\u0a38\u0a41\u0a28\u0a47\u0a39\u0a47", "\u0a2e\u0a48\u0a38\u0a47\u0a1c"),
    "notification": ("notifications", "notification", "alert", "alerts",
                     "\u0938\u0942\u091a\u0928\u093e", "\u0928\u094b\u091f\u093f\u092b\u093f\u0915\u0947\u0936\u0928", "\u0a05\u0a32\u0a30\u0a1f", "\u0a28\u0a4b\u0a1f\u0a40\u0a2b\u0a3f\u0a15\u0a47\u0a38\u0a3c\u0a28"),
    "reminder": ("reminders", "reminder", "task", "tasks", "\u092f\u093e\u0926", "\u0930\u093f\u092e\u093e\u0907\u0902\u0921\u0930", "\u0a2f\u0a3e\u0a26", "\u0a30\u0a40\u0a2e\u0a3e\u0a08\u0a02\u0a21\u0a30"),
    "alarm": ("alarms", "alarm", "timer", "timers", "\u0905\u0932\u093e\u0930\u094d\u092e", "\u091f\u093e\u0907\u092e\u0930", "\u0a05\u0a32\u0a3e\u0a30\u0a2e", "\u0a1f\u0a3e\u0a08\u0a2e\u0a30"),
}
ACTION_WORDS = {
    "COUNT": ("how many", "count", "number of", "\u0915\u093f\u0924\u0928\u0947", "\u0915\u093f\u0924\u0928\u0940", "\u0917\u093f\u0928\u094b", "\u0a15\u0a3f\u0a70\u0a28\u0a47", "\u0a15\u0a3f\u0a70\u0a28\u0a40\u0a06\u0a02"),
    "LATEST": ("latest", "newest", "most recent", "last", "\u0938\u092c\u0938\u0947 \u0928\u092f\u093e", "\u0928\u0935\u0940\u0928\u0924\u092e", "\u0a24\u0a3e\u0a1c\u0a3c\u0a3e"),
    "SEARCH": ("search", "containing", "with the word", "\u091c\u093f\u0938\u092e\u0947\u0902", "jisme", "\u0a32\u0a71\u0a2d\u0a4b", "\u0a16\u0a4b\u0a1c\u0a4b"),
    "LIST": ("show", "list", "display", "fetch", "get", "read", "find", "check",
             "\u0926\u093f\u0916\u093e\u0913", "dikhao", "\u0926\u093f\u0916\u093e", "\u0a2c\u0a41\u0a32\u0a3e\u0a13", "\u0a26\u0a3f\u0a16\u0a3e\u0a13", "\u0a35\u0a3f\u0a16\u0a3e\u0a13"),
}
DEVICE_ACTIONS = {
    "reminder_create": ("remind me", "create reminder", "set a reminder", "\u092f\u093e\u0926 \u0926\u093f\u0932\u093e\u0928\u093e",
                        "\u092f\u093e\u0926 \u0915\u0930\u093e", "yaad dila", "\u0a2e\u0a48\u0a28\u0a42\u0a70 \u0a2f\u0a3e\u0a26 \u0a15\u0a30\u0a3e\u0a08\u0a02", "\u0a2f\u0a3e\u0a26 \u0a15\u0a30\u0a35\u0a3e"),
    "alarm_create": ("set alarm", "wake me", "alarm for", "\u0905\u0932\u093e\u0930\u094d\u092e \u0932\u0917\u093e\u0913", "\u0a05\u0a32\u0a3e\u0a30\u0a2e \u0a32\u0a17\u0a3e\u0a13"),
    "timer_create": ("set timer", "timer for", "\u091f\u093e\u0907\u092e\u0930 \u0932\u0917\u093e\u0913", "\u0a1f\u0a3e\u0a08\u0a2e\u0a30 \u0a32\u0a17\u0a3e\u0a13"),
}
CONVERSATION_MARKERS = (
    "hello", "hi", "hey", "thanks", "thank you", "good morning",
    "\u0928\u092e\u0938\u094d\u0924\u0947", "\u0927\u0928\u094d\u092f\u0935\u093e\u0926", "\u0a38\u0a24 \u0a38\u0a4d\u0a30\u0a40 \u0a05\u0a15\u0a3e\u0a32", "\u0a27\u0a70\u0a28\u0a35\u0a3e\u0a26",
)
CONCEPTUAL_MARKERS = ("what is", "what's", "what are", "explain", "tell me about", "\u0915\u094d\u092f\u093e \u0939\u0948", "\u0915\u094d\u092f\u093e \u0939\u094b\u0924\u093e", "\u0a15\u0a40 \u0a39\u0a48", "\u0a15\u0a40 \u0a39\u0a41\u0a70\u0a26\u0a3e")
QUERY_MARKERS = ("how many", "who", "what", "when", "where", "did", "does", "do", "has", "have", "any", "my", "\u092e\u0947\u0930\u0947", "\u092e\u0947\u0930\u0940", "\u092e\u0947\u0930\u093e", "\u0a2e\u0a47\u0a30\u0a47", "\u0a2e\u0a47\u0a30\u0a40", "\u0a2e\u0a47\u0a30\u0a3e", "\u0915\u093f\u0924\u0928\u0947", "\u0915\u093f\u0924\u0928\u0940", "\u0a15\u0a3f\u0a70\u0a28\u0a47", "\u0a15\u0a3f\u0a70\u0a28\u0a40\u0a06\u0a02")
FOLLOW_UP_TIMES = (
    "today", "yesterday", "this morning", "this afternoon", "this evening",
    "last night", "last week", "this week", "since morning", "since noon",
)

def _normalise(value):
    if unicodedata is not None and hasattr(unicodedata, "normalize"):
        value = unicodedata.normalize("NFKC", value)
    value = value.lower().replace("\u2019", "'")
    value = re.sub(r"[\t\r\n]+", " ", value)
    return re.sub(r"\s+", " ", value).strip()

def _word_char(char):
    # Avoid regex lookbehind and Unicode-regex dependencies in MicroPython.
    return char.isalnum() or char == "_" or ord(char) > 127

def _contains(text, phrases):
    # Match complete words/phrases: "hi" must not match inside "this".
    for phrase in phrases:
        start = 0
        while True:
            index = text.find(phrase, start)
            if index < 0:
                break
            end = index + len(phrase)
            left_ok = index == 0 or not _word_char(text[index - 1])
            right_ok = end == len(text) or not _word_char(text[end])
            if left_ok and right_ok:
                return True
            start = index + 1
    return False

def _route(text):
    if _contains(text, CONVERSATION_MARKERS):
        return "CONVERSATION", None
    for action, phrases in DEVICE_ACTIONS.items():
        if _contains(text, phrases):
            return "DEVICE_ACTION", action
    retrieval_phrases = tuple(phrase for phrases in ACTION_WORDS.values() for phrase in phrases)
    for event_id, aliases in EVENT_ALIASES.items():
        if _contains(text, aliases[1:]):
            if _contains(text, CONCEPTUAL_MARKERS): return "AI_REQUIRED", None
            if _contains(text, retrieval_phrases) or _contains(text, QUERY_MARKERS): return "DEVICE_DATA", event_id
            return "AI_REQUIRED", None
    return "AI_REQUIRED", None

def _time_filter(text):
    match = re.search(
        r"\b(?:today|yesterday|last night|this week|last week|last month|"
        r"this morning|this afternoon|this evening|since morning|since noon|"
        r"past \d{1,5} (?:minutes?|hours?|days?))\b", text)
    if match:
        return match.group(0)
    for phrase in ("\u0906\u091c", "\u0915\u0932", "\u092a\u0930\u0938\u094b\u0902", "\u0906\u091c \u0938\u0941\u092c\u0939", "\u0906\u091c \u0926\u094b\u092a\u0939\u0930", "\u0915\u0932 \u0930\u093e\u0924",
                   "\u0a05\u0a71\u0a1c", "\u0a15\u0a71\u0a32\u0a4d\u0a39", "\u0a05\u0a71\u0a1c \u0a38\u0a35\u0a47\u0a30\u0a47", "\u0a15\u0a71\u0a32\u0a4d\u0a39 \u0a30\u0a3e\u0a24"):
        if _contains(text, (phrase,)):
            return phrase
    return None

def _aggregation(text):
    for name, phrases in ACTION_WORDS.items():
        if _contains(text, phrases):
            return name
    return "LIST"

def _is_follow_up(text):
    return next((phrase for phrase in FOLLOW_UP_TIMES if text == phrase), None)

def _plan(text, previous):
    # A bounded follow-up may inherit only the previous canonical event type.
    follow_up = _is_follow_up(text)
    if follow_up and isinstance(previous, dict):
        prior_query = previous.get("query")
        prior_types = prior_query.get("event_types") if isinstance(prior_query, dict) else None
        if isinstance(prior_types, list) and len(prior_types) == 1 and prior_types[0] in EVENT_ALIASES:
            aggregation = prior_query.get("aggregation")
            if aggregation not in ("LIST", "COUNT", "LATEST", "SEARCH"):
                aggregation = "LIST"
            limit = prior_query.get("limit", 20)
            if not isinstance(limit, int) or limit < 1 or limit > MAX_LIMIT:
                limit = 20
            actor = prior_query.get("actor")
            source = prior_query.get("source")
            query = {
                "event_types": [prior_types[0]], "aggregation": aggregation,
                "time_hint": follow_up,
                "actor": actor[:32] if isinstance(actor, str) else None,
                "source": source[:64] if isinstance(source, str) else None,
                "text": None,
                "status": prior_query.get("status") if prior_query.get("status") in ("MISSED", "READ", "UNREAD") else None,
                "limit": limit
            }
            return {
                "route": "DEVICE_DATA", "confidence": 0.82,
                "intent": "retrieve_device_data",
                "entities": {"event_type": prior_types[0]},
                "query": query, "action": None, "requires_ai": False,
                "reason": "contextual_time_follow_up"
            }

    route, target = _route(text)
    if route == "CONVERSATION":
        return {"route": route, "confidence": 0.98, "intent": "smalltalk",
                "entities": {}, "query": None, "action": None,
                "requires_ai": False, "reason": "local_conversation"}
    if route == "DEVICE_ACTION":
        return {"route": route, "confidence": 0.82, "intent": target,
                "entities": {}, "query": None,
                "action": {"id": target, "requires_confirmation": True},
                "requires_ai": False, "reason": "recognised_device_action"}
    if route == "DEVICE_DATA":
        query = {
            "event_types": [target], "aggregation": _aggregation(text),
            "time_hint": _time_filter(text), "actor": None, "source": None,
            "text": None, "status": "MISSED" if _contains(text, ("missed", "\u091b\u0942\u091f\u0940", "\u0a2e\u0a3f\u0a38\u0a21")) else None,
            "limit": 20
        }
        actor = re.search(r"\b(?:from|by|with) ([\w -]{2,32}?)(?:\s+(?:today|yesterday|last|this)\b|[?.!,]|$)", text)
        if actor:
            query["actor"] = actor.group(1).strip()[:32]
        return {"route": route, "confidence": 0.78, "intent": "retrieve_device_data",
                "entities": {"event_type": target}, "query": query, "action": None,
                "requires_ai": False, "reason": "recognised_device_data"}
    return {"route": "AI_REQUIRED", "confidence": 0.35,
            "intent": "open_ended_or_unmatched", "entities": {},
            "query": None, "action": None, "requires_ai": True,
            "reason": "local_engine_cannot_answer"}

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
        return json.dumps({"ok": True, "plan": handle(request)})
    except Exception as exc:
        return json.dumps({"ok": False, "error": str(exc)[:160]})

def main():
    import sys
    for line in sys.stdin:
        print(process_line(line))

