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
    "call": ("calls", "call", "calls", "called", "missed call", "phone call", "कॉल", "ਕਾਲ"),
    "sms": ("sms", "sms", "text", "texts", "text message", "message", "messages",
            "संदेश", "मैसेज", "एसएमएस", "ਸੁਨੇਹਾ", "ਸੁਨੇਹੇ", "ਮੈਸੇਜ"),
    "notification": ("notifications", "notification", "alert", "alerts",
                     "सूचना", "नोटिफिकेशन", "ਅਲਰਟ", "ਨੋਟੀਫਿਕੇਸ਼ਨ"),
    "reminder": ("reminders", "reminder", "task", "tasks", "याद", "रिमाइंडर", "ਯਾਦ", "ਰੀਮਾਈਂਡਰ"),
    "alarm": ("alarms", "alarm", "timer", "timers", "अलार्म", "टाइमर", "ਅਲਾਰਮ", "ਟਾਈਮਰ"),
}
ACTION_WORDS = {
    "COUNT": ("how many", "count", "number of", "कितने", "कितनी", "गिनो", "ਕਿੰਨੇ", "ਕਿੰਨੀਆਂ"),
    "LATEST": ("latest", "newest", "most recent", "last", "सबसे नया", "नवीनतम", "ਤਾਜ਼ਾ"),
    "SEARCH": ("search", "containing", "with the word", "जिसमें", "jisme", "ਲੱਭੋ", "ਖੋਜੋ"),
    "LIST": ("show", "list", "display", "fetch", "get", "read", "find", "check",
             "दिखाओ", "dikhao", "दिखा", "ਬੁਲਾਓ", "ਦਿਖਾਓ", "ਵਿਖਾਓ"),
}
DEVICE_ACTIONS = {
    "reminder_create": ("remind me", "create reminder", "set a reminder", "याद दिलाना",
                        "याद करा", "yaad dila", "ਮੈਨੂੰ ਯਾਦ ਕਰਾਈਂ", "ਯਾਦ ਕਰਵਾ"),
    "alarm_create": ("set alarm", "wake me", "alarm for", "अलार्म लगाओ", "ਅਲਾਰਮ ਲਗਾਓ"),
    "timer_create": ("set timer", "timer for", "टाइमर लगाओ", "ਟਾਈਮਰ ਲਗਾਓ"),
}
CONVERSATION_MARKERS = (
    "hello", "hi", "hey", "thanks", "thank you", "good morning",
    "नमस्ते", "धन्यवाद", "ਸਤ ਸ੍ਰੀ ਅਕਾਲ", "ਧੰਨਵਾਦ",
)
CONCEPTUAL_MARKERS = ("what is", "what's", "what are", "explain", "tell me about", "क्या है", "क्या होता", "ਕੀ ਹੈ", "ਕੀ ਹੁੰਦਾ")
QUERY_MARKERS = ("how many", "who", "what", "when", "where", "did", "does", "do", "has", "have", "any", "my", "मेरे", "मेरी", "मेरा", "ਮੇਰੇ", "ਮੇਰੀ", "ਮੇਰਾ", "कितने", "कितनी", "ਕਿੰਨੇ", "ਕਿੰਨੀਆਂ")
FOLLOW_UP_TIMES = (
    "today", "yesterday", "this morning", "this afternoon", "this evening",
    "last night", "last week", "this week", "since morning", "since noon",
)

def _normalise(value):
    if unicodedata is not None and hasattr(unicodedata, "normalize"):
        value = unicodedata.normalize("NFKC", value)
    value = value.lower().replace("’", "'")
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
    for phrase in ("आज", "कल", "परसों", "आज सुबह", "आज दोपहर", "कल रात",
                   "ਅੱਜ", "ਕੱਲ੍ਹ", "ਅੱਜ ਸਵੇਰੇ", "ਕੱਲ੍ਹ ਰਾਤ"):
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
            "text": None, "status": "MISSED" if _contains(text, ("missed", "छूटी", "ਮਿਸਡ")) else None,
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
        return json.dumps({"ok": False, "error": str(exc)[:160]},
                          ensure_ascii=False, separators=(",", ":"))

def main():
    import sys
    for line in sys.stdin:
        print(process_line(line))

