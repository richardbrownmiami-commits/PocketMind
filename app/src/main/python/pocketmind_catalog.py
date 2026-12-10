# PocketMind's MicroPython-owned catalogue, SQL planner and answer renderer.
# Python selects tasks, extracts slots, builds bound SQL and interprets Room results.
import json

def _u(*codepoints):
    return "".join(chr(value) for value in codepoints)

_PM_CATALOG = None
_PM_TASKS = {}
_PM_SCHEMA = {}
_PM_SCHEMA_CATALOG = {}

def load_catalog(raw_json):
    global _PM_CATALOG, _PM_TASKS
    root = json.loads(raw_json)
    if not isinstance(root, dict) or root.get("version") != 1:
        raise ValueError("unsupported task catalogue")
    tasks = root.get("tasks")
    if not isinstance(tasks, list) or len(tasks) < 1 or len(tasks) > 256:
        raise ValueError("invalid task list")
    by_id = {}
    for task in tasks:
        if not isinstance(task, dict):
            raise ValueError("invalid task")
        task_id = task.get("id")
        if not isinstance(task_id, str) or not task_id or task_id in by_id:
            raise ValueError("invalid task id")
        if task.get("kind") == "sql":
            raise ValueError("fixed SQL templates are disabled; use the Room schema planner")
        by_id[task_id] = task
    _PM_CATALOG = root
    _PM_TASKS = by_id
    return len(by_id)

def _build_schema_catalog(schema, event_types):
    event_columns = schema.get("events", [])
    columns = []
    for item in event_columns:
        if isinstance(item, dict) and item.get("name"):
            column_name = str(item.get("name"))
            if column_name not in columns:
                columns.append(column_name)
    capabilities = []
    if "event_type" in columns:
        capabilities.append("filter by event category")
    if "ts" in columns:
        capabilities.append("filter by date and time")
    if "actor" in columns:
        capabilities.append("filter by person or sender")
    if "source" in columns:
        capabilities.append("filter by app")
    if "title" in columns or "body" in columns:
        capabilities.append("search captured text")
    if "status" in columns:
        capabilities.append("filter by read, missed or pending status")
    if "duration_s" in columns:
        capabilities.append("summarize call duration")
    unique_event_types = []
    for item in event_types or []:
        event_type = str(item)
        if event_type not in unique_event_types:
            unique_event_types.append(event_type)
    table_names = list(schema.keys())
    return {
        "view": "events",
        "columns": columns,
        "event_types": unique_event_types,
        "capabilities": capabilities,
        "tables": table_names
    }

def _min_value(left, right):
    if left < right:
        return left
    return right

def _max_value(values):
    found = False
    best = 0.0
    for value in values:
        if not found or value > best:
            best = value
            found = True
    return best if found else 0.0

def _is_digit(character):
    code = ord(character)
    return 48 <= code <= 57

def _is_digit_string(value):
    if not value:
        return False
    for character in value:
        if not _is_digit(character):
            return False
    return True

def _is_alnum(character):
    code = ord(character)
    return (48 <= code <= 57) or (65 <= code <= 90) or (97 <= code <= 122)

def _any(values):
    for value in values:
        if value:
            return True
    return False

def _clip(value, limit):
    result = ""
    for character in str(value):
        if len(result) >= limit:
            break
        result += character
    return result

def _norm(value):
    value = str(value or "").lower().replace(_u(0x2019), "'").replace("'", "")
    out = ""
    for ch in value:
        code = ord(ch)
        if (48 <= code <= 57) or (97 <= code <= 122) or ch in "%<> " or code > 127:
            out += ch
        else:
            out += " "
    return " ".join(out.split())

def _phrase(text, phrase):
    p = _norm(phrase)
    if not p:
        return False
    padded = " " + text + " "
    return (" " + p + " ") in padded

def _jaccard(left, right):
    stop = ("the", "a", "an", "i", "me", "my", "do", "does", "did", "you", "is", "are", "to", "of", "in", "on", "for", "have", "what", "show", "please")
    a = []
    b = []
    for word in left.split():
        if len(word) > 1 and word not in stop and word not in a:
            a.append(word)
    for word in right.split():
        if len(word) > 1 and word not in stop and word not in b:
            b.append(word)
    if not a or not b:
        return 0.0
    intersection = 0
    for word in a:
        if word in b:
            intersection += 1
    union = len(a) + len(b) - intersection
    return float(intersection) / float(union)

def _extract_after(raw, markers, known):
    lowered = raw.lower()
    candidate = None
    start = -1
    marker_used = ""
    for marker in markers:
        pos = lowered.find(marker)
        if pos >= 0 and (start < 0 or pos < start):
            start = pos
            marker_used = marker
    if start >= 0:
        cursor = start + len(marker_used)
        candidate = ""
        while cursor < len(raw):
            candidate += raw[cursor]
            cursor += 1
        candidate = candidate.strip(" ?.!,")
        for stop in (" today", " yesterday", " tonight", " last ", " past ", " this ", " since ", " between "):
            pos = candidate.lower().find(stop)
            if pos >= 0:
                candidate = _clip(candidate, pos).strip()
    if not candidate:
        return None
    candidate = _clip(candidate, 64)
    if candidate.lower() in ("person", "someone", "somebody", "anyone", "anybody", "contact", "app", "application"):
        return None
    for name in known or []:
        if str(name).lower() == candidate.lower():
            return str(name)
    for name in known or []:
        if candidate.lower() in str(name).lower() or str(name).lower() in candidate.lower():
            return str(name)
    return candidate if not known else None

def _time_bounds(raw, now_ms, offset_minutes, time_hint=None):
    aliases = {
        _u(0x906, 0x91c): "today", _u(0x915, 0x932): "yesterday", _u(0x92a, 0x930, 0x938, 0x94b, 0x902): "day before yesterday",
        _u(0x906, 0x91c, 0x20, 0x938, 0x941, 0x92c, 0x939): "this morning", _u(0x906, 0x91c, 0x20, 0x926, 0x94b, 0x92a, 0x939, 0x930): "this afternoon", _u(0x915, 0x932, 0x20, 0x930, 0x93e, 0x924): "last night",
        _u(0xa05, 0xa71, 0xa1c): "today", _u(0xa15, 0xa71, 0xa32, 0xa4d, 0xa39): "yesterday", _u(0xa05, 0xa71, 0xa1c, 0x20, 0xa38, 0xa35, 0xa47, 0xa30, 0xa47): "this morning", _u(0xa15, 0xa71, 0xa32, 0xa4d, 0xa39, 0x20, 0xa30, 0xa3e, 0xa24): "last night"
    }
    hint = aliases.get(time_hint, time_hint) if time_hint else None
    text = (raw + " " + (hint or "")).lower()
    offset = int(offset_minutes or 0) * 60000
    local_now = int(now_ms) + offset
    day = local_now - (local_now % 86400000)
    since = None
    until = None
    if "day before yesterday" in text:
        since, until = day - 2 * 86400000 - offset, day - 86400000 - 1 - offset
    elif "today" in text:
        since, until = day - offset, day + 86400000 - 1 - offset
    elif "yesterday evening" in text:
        since, until = day - 86400000 + 18 * 3600000 - offset, day - 1 - offset
    elif "yesterday morning" in text:
        since, until = day - 86400000 - offset, day - 86400000 + 12 * 3600000 - 1 - offset
    elif "last night" in text:
        since, until = day - 86400000 + 18 * 3600000 - offset, day + 6 * 3600000 - 1 - offset
    elif "yesterday" in text:
        since, until = day - 86400000 - offset, day - 1 - offset
    elif "this morning" in text:
        since, until = day - offset, _min_value(int(now_ms), day + 12 * 3600000 - 1 - offset)
    elif "this afternoon" in text:
        since, until = day + 12 * 3600000 - offset, _min_value(int(now_ms), day + 18 * 3600000 - 1 - offset)
    elif "this evening" in text or "tonight" in text:
        since, until = day + 18 * 3600000 - offset, day + 86400000 - 1 - offset
    elif "since morning" in text:
        since, until = day + 6 * 3600000 - offset, int(now_ms)
    elif "this week" in text or "last week" in text:
        weekday = ((day // 86400000) + 3) % 7
        week_start = day - weekday * 86400000
        if "last week" in text:
            since, until = week_start - 7 * 86400000 - offset, week_start - 1 - offset
        else:
            since, until = week_start - offset, int(now_ms)
    else:
        words = text.split()
        for i in range(len(words) - 2):
            if words[i] in ("last", "past") and _is_digit_string(words[i + 1]):
                amount = int(words[i + 1])
                unit = words[i + 2].rstrip("s")
                scale = {"minute": 60000, "hour": 3600000, "day": 86400000}.get(unit)
                if scale and 1 <= amount <= 365:
                    since, until = int(now_ms) - amount * scale, int(now_ms)
                    break
    return since, until

def _learning_pattern(raw, slots):
    value = _norm(raw)
    for key, marker in (("actor", "<actor>"), ("source", "<source>"), ("text", "<text>")):
        candidate = slots.get(key)
        if candidate:
            value = value.replace(_norm(candidate), marker)
    if slots.get("since") is not None or slots.get("until") is not None or slots.get("time_text"):
        time_text = _norm(slots.get("time_text", "")).strip()
        if time_text:
            value = value.replace(time_text, "<time>")
        time_words = ("day before yesterday", "yesterday evening", "yesterday morning", "yesterday", "today", "last night", "last week", "this week", "last month", "this month", "this morning", "this afternoon", "this evening", "tonight", _u(0x906, 0x91c, 0x20, 0x938, 0x941, 0x92c, 0x939), _u(0x906, 0x91c, 0x20, 0x926, 0x94b, 0x92a, 0x939, 0x930), _u(0x915, 0x932, 0x20, 0x930, 0x93e, 0x924), _u(0x92a, 0x930, 0x938, 0x94b, 0x902), _u(0x906, 0x91c), _u(0x915, 0x932), _u(0xa05, 0xa71, 0xa1c, 0x20, 0xa38, 0xa35, 0xa47, 0xa30, 0xa47), _u(0xa15, 0xa71, 0xa32, 0xa4d, 0xa39, 0x20, 0xa30, 0xa3e, 0xa24), _u(0xa05, 0xa71, 0xa1c), _u(0xa15, 0xa71, 0xa32, 0xa4d, 0xa39))
        for phrase in time_words:
            value = value.replace(phrase, "<time>")
        words = value.split()
        abstracted = []
        index = 0
        while index < len(words):
            if index + 2 < len(words) and words[index] in ("last", "past") and _is_digit_string(words[index + 1]) and words[index + 2].rstrip("s") in ("minute", "hour", "day"):
                abstracted.append("<time>")
                index += 3
            else:
                abstracted.append(words[index])
                index += 1
        value = " ".join(abstracted)
    return " ".join(value.split())

def _external_search_intent(question):
    # External/current-information requests must never be reinterpreted as local event queries.
    cues = ("search the web", "search web", "web search", "webserch", "internet",
            "latest news", "today news", "todays news", "news about", "news from", "headlines", "current news",
            "weather", "forecast", "temperature in", "weather in")
    return _any([_phrase(question, cue) for cue in cues])

def catalog_answer(request):
    plan = request.get("plan", {})
    rows = request.get("rows", [])
    total = int(request.get("total", 0))
    if not isinstance(plan, dict) or not isinstance(rows, list):
        raise ValueError("invalid SQL result")
    slots = plan.get("slots", {})
    template = plan.get("answer_template", "")
    first = rows[0] if rows else {}
    def relative(value):
        try:
            minutes = abs(int(request.get("now_ms", 0)) - int(value)) // 60000
        except Exception:
            return ""
        if minutes < 1: return "just now"
        if minutes < 60: return str(minutes) + " min ago"
        if minutes < 1440: return str(minutes // 60) + " hr ago"
        return str(minutes // 1440) + " days ago"
    formatted = []
    for row_index in range(_min_value(10, len(rows))):
        row = rows[row_index]
        who = row.get("actor") or row.get("source") or "Unknown"
        parts = ["SNo " + str(row.get("sno"))] if row.get("sno") is not None else []
        parts.append(str(who))
        if row.get("event_type"): parts.append(str(row.get("event_type")))
        if row.get("total") is not None: parts.append(str(row.get("total")) + " records")
        if row.get("title"): parts.append(_clip(row.get("title"), 100))
        if row.get("body"): parts.append(_clip(row.get("body"), 140))
        rel = relative(row.get("ts"))
        if rel: parts.append(rel)
        formatted.append(_u(0x20, 0x2014, 0x20).join(parts))
    replacements = {
        "total": str(total), "rows": "; ".join(formatted) if formatted else "No rows",
        "time_text": slots.get("time_text", ""), "actor": slots.get("actor") or "that person",
        "source": slots.get("source") or "that app", "time_rel": relative(first.get("ts")),
        "status": str(first.get("status") or ""), "body": _clip(first.get("body") or "", 240),
        "seconds": str(first.get("seconds") or first.get("duration_s") or "0"),
        "calls": str(first.get("calls") or total),
        "longest": str(first.get("longest") or first.get("duration_s") or "0"),
        "text": slots.get("text") or ""
    }
    answer = template
    for key, value in replacements.items():
        answer = answer.replace("{" + key + "}", value)
    if total == 0 and not rows:
        target = slots.get("actor") or slots.get("source") or slots.get("text")
        if target:
            answer = "I found no captured records matching " + str(target) + "."
        else:
            answer = "I found no captured " + str(plan.get("title", "records")).lower() + " records."
    return " ".join(answer.split())



# Dynamic, schema-bound local SQL planner. Fixed SQL task templates are intentionally absent.
_PM_ROOM_SCHEMA_SAMPLE = {
    "view": "events",
    "columns": ("event_type", "ts", "source", "actor", "title", "body",
                "status", "direction", "duration_s")
}

def _dynamic_event_type(question, selected):
    aliases = {
        "sms": ("sms", "message", "messages", "text", "texts", _u(0x90f,0x938,0x90f,0x92e,0x90f,0x938), _u(0x938,0x902,0x926,0x947,0x936), _u(0xa38,0xa41,0xa28,0xa47,0xa39,0xa47)),
        "call": ("call", "calls", "called", "phone", "phone call", "phone calls", "ring", "rings", "rang", "phoned", "missed call", "missed calls"),
        "notification": ("notification", "notifications", "alerts", "alert"),
        "reminder": ("reminder", "reminders"),
        "alarm": ("alarm", "alarms"),
        "timer": ("timer", "timers"),
        "app_log": ("app log", "logs", "errors", "crashes"),
        "activity": ("inbox", "timeline", "all activity", "activity feed", "all events", "all records", "what all happened", "everything from")
    }
    if selected:
        value = str(selected).lower()
        if value.startswith("notif"):
            return "notification", 0.98
        if value.startswith("activity") or value.startswith("inbox"):
            return "activity", 0.98
        for event, words in aliases.items():
            if value.startswith(event) or any(value.startswith(word.replace(" ", "_")) for word in words):
                return event, 0.98
    found = []
    for event, words in aliases.items():
        if _any([_phrase(question, word) for word in words]):
            found.append(event)
    if len(found) == 1:
        return found[0], 1.0
    if len(found) > 1:
        return None, 0.0
    return None, 0.0

def _dynamic_limit(raw):
    words = _norm(raw).split()
    values = {"one":1,"two":2,"three":3,"four":4,"five":5,
              "six":6,"seven":7,"eight":8,"nine":9,"ten":10}
    for index in range(len(words)):
        word = words[index]
        if word in ("last", "latest", "newest", "recent", "show"):
            token_index = index + 1
            while token_index < len(words) and token_index < index + 4:
                token = words[token_index]
                if _is_digit_string(token) and 1 <= int(token) <= 10:
                    return int(token)
                if token in values:
                    return values[token]
                token_index += 1
    return 1 if _any([_phrase(" " + _norm(raw) + " ", cue) for cue in
                      ("latest", "last", "most recent", "newest", "last message")]) else 10

def _dynamic_action(question):
    cues = ("show", "check", "list", "find", "search", "get", "read",
            "latest", "last", "new", "newest", "recent", "count", "how many",
            "total", "any", "who", "what happened", "what all happened", "did", "have", "do i have",
            "are there", "is there", "received", "got", "unread", "missed",
            "pending", "outgoing", "incoming", "enabled", "disabled", "summary", "timeline",
            "which", "most", "from", "by", "with", "today", "yesterday", "since",
            _u(0x926,0x93f,0x916,0x93e,0x913), _u(0xa26,0xa3f,0xa16,0xa3e,0xa13))
    return _any([_phrase(question, cue) for cue in cues])

def _nonlocal_task_match(question, selected):
    if selected and selected in _PM_TASKS:
        if _PM_TASKS[selected].get("kind") in ("tool", "web"):
            return True
    for task in _PM_TASKS.values():
        if task.get("kind") not in ("tool", "web"):
            continue
        groups = task.get("groups", [])
        total = 0.0
        matched = 0.0
        valid = True
        for group in groups:
            if group.get("slot"):
                continue
            weight = float(group.get("weight", 1))
            total += weight
            hit = _any([_phrase(question, word) for word in group.get("words", [])])
            if group.get("must") and not hit:
                valid = False
            if hit:
                matched += weight
        if not valid or total <= 0:
            continue
        example_score = 0.0
        for example in task.get("examples", []):
            example_score = _max_value([example_score, _jaccard(question, _norm(example))])
        score = 0.85 * matched / total + 0.15 * example_score
        if score >= 0.58:
            return True
    return False

def _dynamic_confidence(question, event, learned):
    action = _dynamic_action(question) or _any([_phrase(question, word) for word in (_u(0x926,0x93f,0x916,0x93e,0x913), _u(0xa26,0xa3f,0xa16,0xa3e,0xa13))])
    example_score = 0.0
    for item in learned or []:
        if not isinstance(item, dict):
            continue
        example = _norm(item.get("normalized_question", ""))
        if example:
            runs = int(item.get("successful_runs", 1))
            if runs < 1:
                runs = 1
            if runs > 4:
                runs = 4
            reliability = 0.6 + 0.1 * runs
            example_score = _max_value([example_score, _jaccard(question, example) * reliability])
            if question == example:
                example_score = 1.0
    score = 0.38 + (0.16 if event else 0.0) + (0.20 if action else 0.0) + 0.26 * example_score
    return _min_value(1.0, score), example_score

def _dynamic_ask(question, confidence, reason, event=None):
    if event:
        return {
            "route": "ASK", "confidence": confidence, "reason": reason,
            "answer": "What would you like me to check in PocketMind's " + event.replace("_", " ") + " records?",
            "missing_slot": "QUERY_INTENT"
        }
    return {
        "route": "ASK", "confidence": confidence, "reason": reason,
        "answer": "Which PocketMind records do you mean—SMS/messages, calls, notifications, reminders, alarms, or app logs?",
        "missing_slot": "EVENT_TYPE"
    }

def catalog_plan(request):
    raw = request.get("text", "")
    if not isinstance(raw, str) or not raw.strip() or len(raw) > 4000:
        raise ValueError("invalid question")
    schema = request.get("schema", {})
    if not isinstance(schema, dict) or "events" not in schema:
        return {"route": "SCHEMA_UNAVAILABLE", "message": "PocketMind's events view is not available."}
    global _PM_SCHEMA, _PM_SCHEMA_CATALOG
    _PM_SCHEMA.clear()
    _PM_SCHEMA.update(schema)
    _PM_SCHEMA_CATALOG = _build_schema_catalog(schema, request.get("event_types", []))
    available = []
    for item in schema.get("events", []):
        if isinstance(item, dict) and item.get("name"):
            available.append(str(item.get("name")))
    available = [name for name in available if name in _PM_ROOM_SCHEMA_SAMPLE["columns"]]
    if "event_type" not in available or "ts" not in available:
        return {"route": "SCHEMA_UNAVAILABLE", "message": "PocketMind's Room events view needs event_type and ts."}

    question = _norm(raw)
    selected = request.get("selected_task_id")
    if _external_search_intent(question):
        return {"route": "NO_MATCH", "confidence": 1.0, "reason": "external_search_not_local_data"}
    if selected and selected in _PM_TASKS and _PM_TASKS[selected].get("kind") in ("tool", "web"):
        return {"route": "NO_MATCH", "confidence": 1.0, "reason": "selected_non_local_task"}
    if _any([phrase in question for phrase in ("what data", "what can you see", "what do you have access", "what is stored", "show database schema", "show catalogue", "show catalog")]):
        types = _PM_SCHEMA_CATALOG.get("event_types", [])
        capabilities = ", ".join(_PM_SCHEMA_CATALOG.get("capabilities", []))
        return {"route": "CATALOG_INFO",
                "answer": "PocketMind's Room events view contains: " + ", ".join(available) +
                ". Captured event categories: " + (", ".join(types) if types else "none yet") +
                ". I can filter by event category and timestamp, search available text, and order matching rows by timestamp with a computed SNo."}

    event, event_strength = _dynamic_event_type(question, selected)
    if event is None and _nonlocal_task_match(question, None):
        return {"route": "NO_MATCH", "confidence": 1.0, "reason": "non_local_task"}
    learned = request.get("learned_templates", [])
    confidence, example_score = _dynamic_confidence(question, event, learned)
    action = _dynamic_action(question)
    if event is None:
        if action:
            return _dynamic_ask(question, confidence, "event_type_ambiguous_or_missing")
        return {"route": "NO_MATCH", "confidence": confidence, "reason": "not_a_local_retrieval_question"}
    if not action and example_score < 0.45:
        if question in ("sms", "message", "messages", "text", "texts", "call", "calls",
                        "notification", "notifications", "reminder", "reminders", "alarm", "alarms"):
            return _dynamic_ask(question, confidence, "low_example_confidence", event)
        return {"route": "NO_MATCH", "confidence": confidence, "reason": "not_a_local_retrieval_question"}
    if confidence < 0.58:
        return _dynamic_ask(question, confidence, "low_example_confidence", event)

    # Empty event categories are still queryable: the events view defines the schema,
    # while event_types only reports categories that currently have stored rows.
    required = ["event_type", "ts"]
    optional = ["source", "actor", "title", "body", "status", "direction", "duration_s"]
    columns = [name for name in optional if name in available]
    for name in required:
        if name not in available:
            return {"route": "SCHEMA_UNAVAILABLE", "message": "Required event field is missing: " + name}

    slots = {}
    now_ms = int(request.get("now_ms", 0))
    offset = int(request.get("timezone_offset_minutes", 0))
    since, until = _time_bounds(raw, now_ms, offset)
    if since is None and _any([_phrase(question, phrase) for phrase in
            ("since last check", "since i last checked", "since you last checked", "since last time")]):
        return {"route": "ASK", "confidence": confidence, "missing_slot": "TIME",
                "answer": "What time should I start checking from?",
                "reason": "new_since_last_check_needs_time_watermark"}
    slots["since"], slots["until"] = since, until
    slots["time_text"] = ""
    for phrase in ("day before yesterday", "yesterday evening", "yesterday morning",
                   "yesterday", "today", "last night", "last week", "this week",
                   "this morning", "this afternoon", "this evening", "tonight"):
        if phrase in question:
            slots["time_text"] = " " + phrase
            break
    actors = request.get("actors", [])
    sources = request.get("sources", [])
    source_name_present = _any([_phrase(question, str(known)) for known in sources or []])
    if "actor" in columns and event in ("sms", "call", "activity"):
        actor = None
        for known in actors or []:
            if _phrase(question, str(known)):
                actor = str(known)
                break
        if actor is None and not (event == "activity" and source_name_present):
            actor = _extract_after(raw, (" from ", " by ", " with ", " of "), actors)
        slots["actor"] = actor
        if actor is None and _any([_phrase(question, phrase) for phrase in
                ("by person", "from person", "with person", "from someone", "by someone")]):
            return {"route": "ASK", "confidence": confidence, "missing_slot": "ACTOR",
                    "answer": "Which person should I look for?", "reason": "person_filter_missing"}
    if "source" in columns:
        source = None
        for known in sources or []:
            if _phrase(question, str(known)):
                source = str(known)
                break
        if source is None and event == "notification":
            source = _extract_after(raw, (" from ", " on ", " via "), sources)
        slots["source"] = source
    if "body" in columns or "title" in columns:
        slots["text"] = _extract_after(raw, (" containing ", " with the word ", " about ",
                    " regarding ", " mention ", " search for ", " find "), [])

    where = []
    args = []
    def bind(value):
        args.append(value)
        return "?" + str(len(args))
    query_event_types = ["notification", "sms", "call", "reminder", "alarm", "timer", "app_log"] if event == "activity" else [event]
    if len(query_event_types) == 1:
        where.append("event_type = " + bind(query_event_types[0]))
    else:
        event_parameters = [bind(value) for value in query_event_types]
        where.append("event_type IN (" + ", ".join(event_parameters) + ")")
    status = None
    for phrase, value in (("missed", "missed"), ("unread", "unread"),
                          ("unread notification", "unread"), ("pending", "pending"),
                          ("completed", "completed"), ("enabled", "enabled"),
                          ("disabled", "disabled"), ("read", "read")):
        if _phrase(question, phrase):
            status = value
            break
    if status and "status" in columns:
        where.append("status = " + bind(status))
    direction = None
    if _phrase(question, "outgoing"):
        direction = "outgoing"
    elif _phrase(question, "incoming"):
        direction = "incoming"
    if direction and "direction" in columns:
        where.append("direction = " + bind(direction))
    if since is not None:
        where.append("ts >= " + bind(since))
    if until is not None:
        where.append("ts <= " + bind(until))
    if slots.get("actor") and "actor" in columns:
        where.append("actor LIKE '%' || " + bind(slots["actor"]) + " || '%'")
    if slots.get("source") and "source" in columns:
        where.append("source LIKE '%' || " + bind(slots["source"]) + " || '%'")
    if slots.get("text"):
        text_fields = [field for field in ("title", "body") if field in columns]
        if text_fields:
            parameter = bind(slots["text"])
            where.append("(" + " OR ".join(field + " LIKE '%' || " + parameter + " || '%'" for field in text_fields) + ")")

    where_sql = " AND ".join(where)
    count_sql = "SELECT COUNT(*) AS total FROM events WHERE " + where_sql
    count_args = list(args)
    is_count = _any([_phrase(question, cue) for cue in ("how many", "count", "total", "number of")])
    group_by_source = event == "notification" and _any([_phrase(question, cue) for cue in
                       ("which app", "most", "by app", "group by app", "top apps")])
    limit = _dynamic_limit(raw)
    bounded_limit = int(limit)
    if bounded_limit < 1:
        bounded_limit = 1
    if bounded_limit > 10:
        bounded_limit = 10
    if is_count:
        sql = count_sql
        query_args = list(args)
        answer_template = "There are {total} " + event.replace("_", " ") + " records{time_text}."
    elif group_by_source:
        sql = ("SELECT ROW_NUMBER() OVER (ORDER BY COUNT(*) DESC, source ASC) AS sno, " +
               "source, COUNT(*) AS total FROM events WHERE " + where_sql +
               " AND source IS NOT NULL GROUP BY source ORDER BY sno ASC LIMIT " + str(bounded_limit))
        query_args = list(args)
        answer_template = "Notification counts by app: {rows}."
    else:
        order_fields = ["ts ASC"]
        for field in ("event_type", "actor", "source", "title", "body"):
            if field in columns and field != "event_type":
                order_fields.append("COALESCE(" + field + ", '') ASC")
        selected_columns = ["event_type", "ts"] + columns
        projection = ", ".join(selected_columns)
        sql = ("SELECT ROW_NUMBER() OVER (ORDER BY " + ", ".join(order_fields) +
               ") AS sno, " + projection + " FROM events WHERE " + where_sql +
               " ORDER BY sno DESC LIMIT " + str(bounded_limit))
        query_args = list(args)
        answer_template = ("Latest " if limit == 1 else str(limit) + " latest ") + event.replace("_", " ") + " records: {rows}."
    if len(sql) > 4096 or len(count_sql) > 4096 or len(query_args) > 16:
        raise ValueError("dynamic query exceeds safety limits")
    normalized = _learning_pattern(raw, slots)
    return {
        "route": "SQL_QUERY",
        "task_id": "dynamic_events",
        "title": event.replace("_", " "),
        "confidence": confidence,
        "reason": "schema_bound_dynamic_query",
        "sql": sql,
        "args": query_args,
        "count_sql": count_sql,
        "count_args": count_args,
        "answer_template": answer_template,
        "slots": slots,
        "slot_schema": ["TIME", "ACTOR", "SOURCE", "TEXT"],
        "learn_template": {
            "task_id": "dynamic_events",
            "normalized_question": normalized,
            "sql": sql,
            "count_sql": count_sql,
            "answer_template": answer_template,
            "slot_schema": json.dumps(["TIME", "ACTOR", "SOURCE", "TEXT"])
        }
    }

