"""PocketMind local-first intent engine. JSON-lines in/out; no Android, SQL, DB, or network access."""
import json

def _u(*codepoints):
    return "".join([chr(value) for value in codepoints])
try:
    import unicodedata
except ImportError:
    unicodedata = None

VERSION = "0.2.0"
MAX_INPUT_CHARS = 4000
MAX_LIMIT = 100

EVENT_ALIASES = {
    "call": ("calls", "call", "calls", "called", "missed call", "phone call", _u(0x915, 0x949, 0x932), _u(0xa15, 0xa3e, 0xa32)),
    "sms": ("sms", "sms", "text", "texts", "text message", "message", "messages",
            _u(0x938, 0x902, 0x926, 0x947, 0x936), _u(0x92e, 0x948, 0x938, 0x947, 0x91c), _u(0x90f, 0x938, 0x90f, 0x92e, 0x90f, 0x938), _u(0xa38, 0xa41, 0xa28, 0xa47, 0xa39, 0xa3e), _u(0xa38, 0xa41, 0xa28, 0xa47, 0xa39, 0xa47), _u(0xa2e, 0xa48, 0xa38, 0xa47, 0xa1c)),
    "notification": ("notifications", "notification", "alert", "alerts",
                     _u(0x938, 0x942, 0x91a, 0x928, 0x93e), _u(0x928, 0x94b, 0x91f, 0x93f, 0x92b, 0x93f, 0x915, 0x947, 0x936, 0x928), _u(0xa05, 0xa32, 0xa30, 0xa1f), _u(0xa28, 0xa4b, 0xa1f, 0xa40, 0xa2b, 0xa3f, 0xa15, 0xa47, 0xa38, 0xa3c, 0xa28)),
    "reminder": ("reminders", "reminder", "task", "tasks", _u(0x92f, 0x93e, 0x926), _u(0x930, 0x93f, 0x92e, 0x93e, 0x907, 0x902, 0x921, 0x930), _u(0xa2f, 0xa3e, 0xa26), _u(0xa30, 0xa40, 0xa2e, 0xa3e, 0xa08, 0xa02, 0xa21, 0xa30)),
    "alarm": ("alarms", "alarm", "timer", "timers", _u(0x905, 0x932, 0x93e, 0x930, 0x94d, 0x92e), _u(0x91f, 0x93e, 0x907, 0x92e, 0x930), _u(0xa05, 0xa32, 0xa3e, 0xa30, 0xa2e), _u(0xa1f, 0xa3e, 0xa08, 0xa2e, 0xa30)),
}
ACTION_WORDS = {
    "COUNT": ("how many", "count", "number of", _u(0x915, 0x93f, 0x924, 0x928, 0x947), _u(0x915, 0x93f, 0x924, 0x928, 0x940), _u(0x917, 0x93f, 0x928, 0x94b), _u(0xa15, 0xa3f, 0xa70, 0xa28, 0xa47), _u(0xa15, 0xa3f, 0xa70, 0xa28, 0xa40, 0xa06, 0xa02)),
    "LATEST": ("latest", "newest", "most recent", "last", _u(0x938, 0x92c, 0x938, 0x947, 0x20, 0x928, 0x92f, 0x93e), _u(0x928, 0x935, 0x940, 0x928, 0x924, 0x92e), _u(0xa24, 0xa3e, 0xa1c, 0xa3c, 0xa3e)),
    "SEARCH": ("search", "containing", "with the word", _u(0x91c, 0x93f, 0x938, 0x92e, 0x947, 0x902), "jisme", _u(0xa32, 0xa71, 0xa2d, 0xa4b), _u(0xa16, 0xa4b, 0xa1c, 0xa4b)),
    "LIST": ("show", "list", "display", "fetch", "get", "read", "find", "check",
             _u(0x926, 0x93f, 0x916, 0x93e, 0x913), "dikhao", _u(0x926, 0x93f, 0x916, 0x93e), _u(0xa2c, 0xa41, 0xa32, 0xa3e, 0xa13), _u(0xa26, 0xa3f, 0xa16, 0xa3e, 0xa13), _u(0xa35, 0xa3f, 0xa16, 0xa3e, 0xa13)),
}
DEVICE_ACTIONS = {
    "reminder_create": ("remind me", "create reminder", "set a reminder", _u(0x92f, 0x93e, 0x926, 0x20, 0x926, 0x93f, 0x932, 0x93e, 0x928, 0x93e),
                        _u(0x92f, 0x93e, 0x926, 0x20, 0x915, 0x930, 0x93e), "yaad dila", _u(0xa2e, 0xa48, 0xa28, 0xa42, 0xa70, 0x20, 0xa2f, 0xa3e, 0xa26, 0x20, 0xa15, 0xa30, 0xa3e, 0xa08, 0xa02), _u(0xa2f, 0xa3e, 0xa26, 0x20, 0xa15, 0xa30, 0xa35, 0xa3e)),
    "alarm_create": ("set alarm", "wake me", "alarm for", _u(0x905, 0x932, 0x93e, 0x930, 0x94d, 0x92e, 0x20, 0x932, 0x917, 0x93e, 0x913), _u(0xa05, 0xa32, 0xa3e, 0xa30, 0xa2e, 0x20, 0xa32, 0xa17, 0xa3e, 0xa13)),
    "timer_create": ("set timer", "timer for", _u(0x91f, 0x93e, 0x907, 0x92e, 0x930, 0x20, 0x932, 0x917, 0x93e, 0x913), _u(0xa1f, 0xa3e, 0xa08, 0xa2e, 0xa30, 0x20, 0xa32, 0xa17, 0xa3e, 0xa13)),
}
CONVERSATION_MARKERS = (
    "hello", "hi", "hey", "thanks", "thank you", "good morning",
    _u(0x928, 0x92e, 0x938, 0x94d, 0x924, 0x947), _u(0x927, 0x928, 0x94d, 0x92f, 0x935, 0x93e, 0x926), _u(0xa38, 0xa24, 0x20, 0xa38, 0xa4d, 0xa30, 0xa40, 0x20, 0xa05, 0xa15, 0xa3e, 0xa32), _u(0xa27, 0xa70, 0xa28, 0xa35, 0xa3e, 0xa26),
)
CONCEPTUAL_MARKERS = ("what is", "what's", "what are", "explain", "tell me about", _u(0x915, 0x94d, 0x92f, 0x93e, 0x20, 0x939, 0x948), _u(0x915, 0x94d, 0x92f, 0x93e, 0x20, 0x939, 0x94b, 0x924, 0x93e), _u(0xa15, 0xa40, 0x20, 0xa39, 0xa48), _u(0xa15, 0xa40, 0x20, 0xa39, 0xa41, 0xa70, 0xa26, 0xa3e))
QUERY_MARKERS = ("how many", "who", "what", "when", "where", "did", "does", "do", "has", "have", "any", "my", _u(0x92e, 0x947, 0x930, 0x947), _u(0x92e, 0x947, 0x930, 0x940), _u(0x92e, 0x947, 0x930, 0x93e), _u(0xa2e, 0xa47, 0xa30, 0xa47), _u(0xa2e, 0xa47, 0xa30, 0xa40), _u(0xa2e, 0xa47, 0xa30, 0xa3e), _u(0x915, 0x93f, 0x924, 0x928, 0x947), _u(0x915, 0x93f, 0x924, 0x928, 0x940), _u(0xa15, 0xa3f, 0xa70, 0xa28, 0xa47), _u(0xa15, 0xa3f, 0xa70, 0xa28, 0xa40, 0xa06, 0xa02))
FOLLOW_UP_TIMES = (
    "day before yesterday", "yesterday evening", "yesterday morning",
    "today", "yesterday", "this morning", "this afternoon", "this evening",
    "last night", "last week", "this week", "last month", "this month",
    "since morning", "since noon", "since evening",
)

def _normalise_preserving_case(value):
    if unicodedata is not None and hasattr(unicodedata, "normalize"):
        value = unicodedata.normalize("NFKC", value)
    value = value.replace(_u(0x2019), "'")
    value = value.replace("\\t", " ").replace("\\r", " ").replace("\\n", " ")
    return " ".join(value.split())

def _normalise(value):
    return _normalise_preserving_case(value).lower()

def _word_char(char):
    # Keep word-boundary detection within the minimum MicroPython string API.
    code = ord(char)
    return (code >= 48 and code <= 57) or (code >= 65 and code <= 90) or (code >= 97 and code <= 122) or char == "_" or code > 127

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

def _truncate(value, limit):
    result = ""
    index = 0
    while index < len(value) and index < limit:
        result += value[index]
        index += 1
    return result

def _extract_calculation(text):
    value = text.strip().rstrip("?").strip()
    prefixes = ("what is ", "what's ", "whats ", "calculate ", "compute ", "work out ", "how much is ")
    for prefix in prefixes:
        if value.startswith(prefix):
            remainder = ""
            index = len(prefix)
            while index < len(value):
                remainder += value[index]
                index += 1
            value = remainder.strip()
            break
    replacements = (("percentage", "%"), ("percent", "%"), ("plus", "+"),
                    ("minus", "-"), ("multiplied by", "*"), ("times", "*"),
                    ("divided by", "/"))
    for source, target in replacements:
        value = value.replace(source, target)
    if not value or len(value) > 256:
        return None
    allowed = "0123456789 +-*/×÷%^().of"
    for char in value:
        if char not in allowed:
            return None
    digits = 0
    operators = 0
    for char in value:
        if char >= "0" and char <= "9":
            digits += 1
        if char in "+-*/×÷%^":
            operators += 1
    if digits < 2 or operators == 0:
        return None
    return value

def _route(text):
    if _extract_calculation(text) is not None:
        return "CALCULATION", None
    if _contains(text, CONVERSATION_MARKERS):
        return "CONVERSATION", None
    for action, phrases in DEVICE_ACTIONS.items():
        if _contains(text, phrases):
            return "DEVICE_ACTION", action
    retrieval_phrases = []
    for phrases in ACTION_WORDS.values():
        for phrase in phrases:
            retrieval_phrases.append(phrase)
    for event_id, aliases in EVENT_ALIASES.items():
        if _contains(text, aliases):
            if _contains(text, CONCEPTUAL_MARKERS):
                return "AI_REQUIRED", None
            if _contains(text, retrieval_phrases) or _contains(text, QUERY_MARKERS):
                return "DEVICE_DATA", event_id
            return "AI_REQUIRED", None
    return "AI_REQUIRED", None

def _time_filter(text):
    english_phrases = (
        "day before yesterday", "yesterday evening", "yesterday morning",
        "this afternoon", "this morning", "this evening", "last night",
        "last week", "last month", "this week", "this month", "today", "yesterday",
        "since morning", "since noon", "since evening"
    )
    for phrase in english_phrases:
        if _contains(text, (phrase,)):
            return phrase
    words = text.split()
    index = 0
    while index + 2 < len(words):
        if words[index] in ("past", "last"):
            number = words[index + 1]
            unit = words[index + 2]
            digits = True
            if len(number) < 1 or len(number) > 5:
                digits = False
            for char in number:
                code = ord(char)
                if code < 48 or code > 57:
                    digits = False
            if digits and unit in ("minute", "minutes", "hour", "hours", "day", "days"):
                return "past " + number + " " + unit
        index += 1
    local_phrases = (
        _u(0x906, 0x91c), _u(0x915, 0x932), _u(0x92a, 0x930, 0x938, 0x94b, 0x902),
        _u(0x906, 0x91c, 0x20, 0x938, 0x941, 0x92c, 0x939),
        _u(0x906, 0x91c, 0x20, 0x926, 0x94b, 0x92a, 0x939, 0x930),
        _u(0x915, 0x932, 0x20, 0x930, 0x93e, 0x924),
        _u(0xa05, 0xa71, 0xa1c), _u(0xa15, 0xa71, 0xa32, 0xa4d, 0xa39),
        _u(0xa05, 0xa71, 0xa1c, 0x20, 0xa38, 0xa35, 0xa47, 0xa30, 0xa47),
        _u(0xa15, 0xa71, 0xa32, 0xa4d, 0xa39, 0x20, 0xa30, 0xa3e, 0xa24)
    )
    for phrase in local_phrases:
        if _contains(text, (phrase,)):
            return phrase
    return None

def _extract_actor(text):
    words = text.split()
    connector_index = 0
    while connector_index < len(words):
        if words[connector_index] in ("from", "by", "with"):
            actor_words = []
            word_index = connector_index + 1
            stop = False
            while word_index < len(words) and not stop:
                word = words[word_index]
                if word in ("today", "yesterday", "last", "this"):
                    break
                clean = ""
                char_index = 0
                while char_index < len(word):
                    char = word[char_index]
                    if char in "?.!,":
                        stop = True
                        break
                    clean += char
                    char_index += 1
                if clean:
                    actor_words.append(clean)
                if stop:
                    break
                word_index += 1
            actor = " ".join(actor_words)
            if len(actor) >= 2:
                return _truncate(actor, 32)
        connector_index += 1
    return None

def _aggregation(text):
    for name, phrases in ACTION_WORDS.items():
        if _contains(text, phrases):
            return name
    return "LIST"

def _extract_notification_source(text):
    words = text.split()
    connector_index = 0
    while connector_index < len(words):
        if words[connector_index] in ("from", "on", "via"):
            source_words = []
            word_index = connector_index + 1
            while word_index < len(words):
                word = words[word_index]
                clean = ""
                for char in word:
                    if char in "?.!,":
                        break
                    if char in "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789._-":
                        clean += char
                    else:
                        break
                if clean.lower() in ("today", "yesterday", "last", "this", "unread", "read", "with", "and", "for"):
                    break
                if clean:
                    source_words.append(clean)
                if len(clean) != len(word):
                    break
                word_index += 1
            source = " ".join(source_words).strip()
            if source and source.lower() not in ("my phone", "my device", "my notifications"):
                return _truncate(source, 64)
        connector_index += 1
    return None

def _notification_status(text):
    if _contains(text, ("unread", "not read", "haven't read", "have not read",
                        _u(0x928, 0x939, 0x940, 0x926), _u(0xa28, 0xa39, 0xa3e, 0xa5c, 0x20, 0xa2a, 0xa5c))):
        return "UNREAD"
    return None

def _extract_search_text(text):
    # Only accept an explicit search delimiter; never treat the whole question as FTS syntax.
    markers = (" for ", " containing ", " with the word ", " about ")
    start = -1
    marker = None
    for candidate in markers:
        position = text.find(candidate)
        if position >= 0 and (start < 0 or position < start):
            start = position
            marker = candidate
    if start < 0:
        return None
    value = _copy_range(text, start + len(marker), len(text)).strip(" .,!?:;?")
    if not value or len(value) > 100:
        return None
    words = value.split()
    if not words or len(words) > 10:
        return None
    for word in words:
        for char in word:
            code = ord(char)
            if not ((48 <= code <= 57) or (65 <= code <= 90) or (97 <= code <= 122) or code > 127 or char in "_'-"):
                return None
    return value

def _is_follow_up(text):
    for phrase in FOLLOW_UP_TIMES:
        if text == phrase:
            return phrase
    return None

def _copy_range(value, start, end):
    result = ""
    index = start
    while index < end and index < len(value):
        result += value[index]
        index += 1
    return result

def _extract_memory_save(text):
    prefixes = ("remember that ", "remember ", "save that ", "note that ")
    lowered = text.lower()
    remainder = None
    for prefix in prefixes:
        if lowered.startswith(prefix):
            remainder = _copy_range(text, len(prefix), len(text)).strip()
            break
    if remainder is None:
        return None
    lowered_remainder = remainder.lower()
    if lowered_remainder.startswith("my "):
        remainder = _copy_range(remainder, 3, len(remainder))
        lowered_remainder = remainder.lower()
    separator = None
    for candidate in (" is ", " = ", ": "):
        index = lowered_remainder.find(candidate)
        if index > 0:
            separator = (index, candidate)
            break
    if separator is None:
        return None
    index, token = separator
    key = _copy_range(remainder, 0, index).strip(" .,!?:;").lower()
    value = _copy_range(remainder, index + len(token), len(remainder)).strip(" .,!?:;")
    if key.startswith("my "):
        key = _copy_range(key, 3, len(key))
    if not key or not value or len(key) > 80 or len(value) > 500:
        return None
    return {"key": key, "value": value}

def _extract_memory_key(text):
    prefixes = (
        "what do you remember about ", "do you remember ",
        "what is my ", "what's my ", "whats my ", "recall "
    )
    for prefix in prefixes:
        if text.startswith(prefix):
            key = _copy_range(text, len(prefix), len(text)).strip(" .,!?:;?")
            if key.startswith("my "):
                key = _copy_range(key, 3, len(key))
            if key and len(key) <= 80:
                return key
    return None

def _extract_action(text, action_id):
    # Return only bounded, explicit slots. Kotlin performs final validation and time parsing.
    words = text.split()
    if action_id == "timer_create":
        units = {"minute": 1, "minutes": 1, "min": 1, "mins": 1,
                 "hour": 60, "hours": 60, "hr": 60, "hrs": 60}
        index = 0
        while index + 1 < len(words):
            number = words[index]
            unit = words[index + 1].strip(".,!?")
            digits = len(number) > 0 and len(number) <= 5
            for char in number:
                if ord(char) < 48 or ord(char) > 57:
                    digits = False
            if digits and unit in units:
                minutes = int(number) * units[unit]
                if minutes >= 1 and minutes <= 10080:
                    return {"minutes": minutes, "label": "Timer"}
                return None
            index += 1
        return None

    time_start = -1
    time_words = ("tomorrow", "today", "tonight", "yesterday", "at", "on", "in", "for")
    index = 0
    while index < len(words):
        if words[index] in time_words:
            time_start = index
            break
        index += 1
    if time_start < 0:
        return None
    if words[time_start] == "for":
        time_start += 1
    when_words = []
    index = time_start
    while index < len(words):
        when_words.append(words[index])
        index += 1
    when_text = " ".join(when_words)
    if len(when_text) > 128:
        return None
    if action_id == "reminder_create":
        marker = -1
        index = 0
        while index + 2 < time_start:
            if words[index] == "remind" and words[index + 1] == "me" and words[index + 2] == "to":
                marker = index + 3
            index += 1
        if marker < 0:
            return None
        title_words = []
        index = marker
        while index < time_start:
            title_words.append(words[index])
            index += 1
        title = " ".join(title_words).strip(" .,!?:;")
        if not title or len(title) > 120:
            return None
        return {"title": title, "when": when_text}
    label_words = []
    index = 0
    while index < time_start:
        label_words.append(words[index])
        index += 1
    label = " ".join(label_words).strip(" .,!?:;")
    if label.startswith("set alarm"):
        label = "Alarm"
    if not label or label in ("set alarm", "alarm", "wake me"):
        label = "Alarm"
    if len(label) > 120:
        return None
    return {"label": label, "when": when_text}


def _plan(text, previous, memory_text=None):
    # A bounded follow-up may inherit only the previous canonical event type.
    follow_up = _is_follow_up(text)
    if follow_up and isinstance(previous, dict):
        prior_query = previous.get("query")
        prior_types = None
        if isinstance(prior_query, dict):
            prior_types = prior_query.get("event_types")
        if isinstance(prior_types, list) and len(prior_types) == 1 and prior_types[0] in EVENT_ALIASES:
            aggregation = prior_query.get("aggregation")
            if aggregation not in ("LIST", "COUNT", "LATEST", "SEARCH"):
                aggregation = "LIST"
            limit = prior_query.get("limit", 20)
            if not isinstance(limit, int) or limit < 1 or limit > MAX_LIMIT:
                limit = 20
            actor = prior_query.get("actor")
            if isinstance(actor, str):
                actor = _truncate(actor, 32)
            else:
                actor = None
            source = prior_query.get("source")
            if isinstance(source, str):
                source = _truncate(source, 64)
            else:
                source = None
            status = prior_query.get("status")
            if status not in ("MISSED", "READ", "UNREAD"):
                status = None
            query = {
                "event_types": [prior_types[0]], "aggregation": aggregation,
                "time_hint": follow_up,
                "actor": actor,
                "source": source,
                "text": None,
                "status": status,
                "limit": limit
            }
            return {
                "route": "DEVICE_DATA", "confidence": 0.82,
                "intent": "retrieve_device_data",
                "entities": {"event_type": prior_types[0]},
                "query": query, "action": None, "requires_ai": False,
                "reason": "contextual_time_follow_up"
            }

    memory_save = _extract_memory_save(memory_text if memory_text is not None else text)
    if memory_save is not None:
        return {"route": "DEVICE_ACTION", "confidence": 0.88,
                "intent": "memory_save", "entities": {}, "query": None,
                "action": {"id": "memory_save", "requires_confirmation": True,
                           "parameters": memory_save},
                "requires_ai": False, "reason": "explicit_local_memory_save"}
    memory_key = _extract_memory_key(text)
    if memory_key is not None:
        return {"route": "MEMORY_RECALL", "confidence": 0.86,
                "intent": "memory_recall", "entities": {},
                "memory": {"key": memory_key}, "query": None, "action": None,
                "requires_ai": False, "reason": "explicit_local_memory_recall"}

    route, target = _route(text)
    if route == "CALCULATION":
        return {"route": route, "confidence": 0.94, "intent": "calculate",
                "entities": {}, "query": None,
                "calculation": {"expression": _extract_calculation(text)},
                "action": None, "requires_ai": False,
                "reason": "deterministic_local_calculation"}
    if route == "CONVERSATION":
        return {"route": route, "confidence": 0.98, "intent": "smalltalk",
                "entities": {}, "query": None, "action": None,
                "requires_ai": False, "reason": "local_conversation"}
    if route == "DEVICE_ACTION":
        parameters = _extract_action(text, target)
        if parameters is None:
            return {"route": "AI_REQUIRED", "confidence": 0.35,
                    "intent": "incomplete_device_action", "entities": {},
                    "query": None, "action": None, "requires_ai": True,
                    "reason": "action_parameters_missing"}
        return {"route": route, "confidence": 0.86, "intent": target,
                "entities": {}, "query": None,
                "action": {"id": target, "requires_confirmation": True,
                           "parameters": parameters},
                "requires_ai": False, "reason": "recognised_device_action"}
    if route == "DEVICE_DATA":
        status = None
        if _contains(text, ("missed", _u(0x91b, 0x942, 0x91f, 0x940), _u(0xa2e, 0xa3f, 0xa38, 0xa21))):
            status = "MISSED"
        aggregation = _aggregation(text)
        search_text = _extract_search_text(text) if aggregation == "SEARCH" else None
        if aggregation == "SEARCH" and (target != "sms" or search_text is None):
            aggregation = "LIST"
        source = _extract_notification_source(text) if target == "notification" else None
        if target == "notification":
            status = _notification_status(text)
        query = {
            "event_types": [target], "aggregation": aggregation,
            "time_hint": _time_filter(text), "actor": None, "source": source,
            "text": search_text, "status": status,
            "limit": 20
        }
        actor = _extract_actor(text) if target != "notification" else None
        if actor:
            query["actor"] = actor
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
    result = _plan(_normalise(text), previous, _normalise_preserving_case(text))
    result["version"] = VERSION
    result["input_language"] = "unicode"
    return result

def _hex4(value):
    digits = "0123456789abcdef"
    value = int(value)
    return digits[(value >> 12) & 15] + digits[(value >> 8) & 15] + digits[(value >> 4) & 15] + digits[value & 15]

def _ascii_json(value):
    encoded = json.dumps(value)
    result = ""
    for char in encoded:
        code = ord(char)
        if code <= 127:
            result += char
        elif code <= 0xffff:
            result += "\\u" + _hex4(code)
        else:
            code -= 0x10000
            high = 0xd800 + (code >> 10)
            low = 0xdc00 + (code & 0x3ff)
            result += "\\u" + _hex4(high) + "\\u" + _hex4(low)
    return result

def process_line(line):
    try:
        request = json.loads(line)
        operation = request.get("op") if isinstance(request, dict) else None
        if operation == "catalog_plan":
            return _ascii_json({"ok": True, "plan": catalog_plan(request)})
        if operation == "catalog_answer":
            return _ascii_json({"ok": True, "answer": catalog_answer(request)})
        return _ascii_json({"ok": True, "plan": handle(request)})
    except Exception as exc:
        return _ascii_json({"ok": False, "error": _truncate(str(exc), 160)})

def main():
    import sys
    for line in sys.stdin:
        print(process_line(line))

