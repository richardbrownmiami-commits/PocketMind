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
            _validate_template(task.get("sql", ""), task.get("count_sql", ""))
        by_id[task_id] = task
    _PM_CATALOG = root
    _PM_TASKS = by_id
    return len(by_id)

def _validate_template(sql, count_sql):
    for statement in (sql, count_sql):
        upper = statement.upper()
        if not statement or ";" in statement or "--" in statement or "/*" in statement:
            raise ValueError("unsafe catalogue SQL")
        if not upper.lstrip().startswith("SELECT ") or " FROM EVENTS" not in upper:
            raise ValueError("catalogue SQL must read events")
        for word in (" INSERT ", " UPDATE ", " DELETE ", " DROP ", " ALTER ", " CREATE ", " PRAGMA ", " ATTACH ", " DETACH "):
            if word in " " + upper + " ":
                raise ValueError("catalogue SQL is read-only")
        if "FROM " not in upper:
            raise ValueError("catalogue SQL has no source")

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

def _task_schema_supported(task):
    profile = _PM_SCHEMA_CATALOG
    columns = profile.get("columns", [])
    sql = (task.get("sql", "") + " " + task.get("count_sql", "")).lower()
    if ":actor" in sql and "actor" not in columns:
        return False
    if ":source" in sql and "source" not in columns:
        return False
    if ":text" in sql and "body" not in columns and "title" not in columns:
        return False
    if (":since" in sql or ":until" in sql) and "ts" not in columns:
        return False
    for field in ("event_type", "status", "direction", "duration_s", "title", "body", "source", "actor", "ts"):
        if field in sql and field not in columns:
            return False
    return True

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

def _cue(raw, slot):
    text = raw.lower()
    if slot == "TIME":
        return _any([x in text for x in ("today", "yesterday", "tonight", "last", "past", "since", "between", "morning", "evening", "noon")])
    if slot in ("ACTOR", "SOURCE"):
        return _any([x in text for x in (" from ", " by ", " with ", " via ", " on ")])
    if slot == "TEXT":
        return _any([x in text for x in (" containing ", " about ", " with the word ", " regarding ", " mention ", " find ", " search ")])
    if slot == "DURATION":
        return _any([_is_digit(ch) for ch in text]) and _any([x in text for x in ("second", "minute", "hour", "min", "sec")])
    return False

def _match_catalog(raw, learned, disabled):
    if _PM_CATALOG is None:
        raise ValueError("catalogue is not loaded")
    text = _norm(raw)
    tokens = text.split()
    candidates = []
    for task in _PM_CATALOG.get("tasks", []):
        if task.get("id") in disabled or (task.get("kind") == "sql" and not _task_schema_supported(task)):
            continue
        for item in learned or []:
            if not isinstance(item, dict) or item.get("task_id") != task.get("id"):
                continue
            task_slots = task.get("slots", [])
            rough_slots = {
                "actor": _extract_after(raw, (" from ", " by ", " with ", " of "), []) if "ACTOR" in task_slots else None,
                "source": _extract_after(raw, (" from ", " on ", " via "), []) if "SOURCE" in task_slots else None,
                "text": _extract_after(raw, (" containing ", " with the word ", " about ", " regarding ", " mention ", " search for ", " find "), []) if "TEXT" in task_slots else None
            }
            rough_since, rough_until = _time_bounds(raw, 0, 0) if "TIME" in task_slots else (None, None)
            rough_slots["since"], rough_slots["until"] = rough_since, rough_until
            if "TIME" in task_slots:
                for time_phrase in ("day before yesterday", "yesterday evening", "yesterday morning", "yesterday", "today", "last night", "last week", "this week", "last month", "this month", "this morning", "this afternoon", "this evening", "tonight", _u(0x906, 0x91c, 0x20, 0x938, 0x941, 0x92c, 0x939), _u(0x906, 0x91c, 0x20, 0x926, 0x94b, 0x92a, 0x939, 0x930), _u(0x915, 0x932, 0x20, 0x930, 0x93e, 0x924), _u(0x92a, 0x930, 0x938, 0x94b, 0x902), _u(0x906, 0x91c), _u(0x915, 0x932), _u(0xa05, 0xa71, 0xa1c, 0x20, 0xa38, 0xa35, 0xa47, 0xa30, 0xa47), _u(0xa15, 0xa71, 0xa32, 0xa4d, 0xa39, 0x20, 0xa30, 0xa3e, 0xa24), _u(0xa05, 0xa71, 0xa1c), _u(0xa15, 0xa71, 0xa32, 0xa4d, 0xa39)):
                    if time_phrase in raw.lower():
                        rough_slots["time_text"] = " " + time_phrase
                        break
            if item.get("normalized_question") == _learning_pattern(raw, rough_slots):
                learned_task = dict(task)
                learned_sql = item.get("sql")
                learned_count_sql = item.get("count_sql")
                if learned_sql and learned_count_sql:
                    try:
                        _validate_template(learned_sql, learned_count_sql)
                    except Exception:
                        continue
                    learned_task["sql"] = learned_sql
                    learned_task["count_sql"] = learned_count_sql
                if item.get("answer_template"):
                    learned_task["answer"] = item.get("answer_template")
                saved_slots = item.get("slot_schema")
                if isinstance(saved_slots, str):
                    try:
                        saved_slots = json.loads(saved_slots)
                    except Exception:
                        saved_slots = None
                if isinstance(saved_slots, list) and saved_slots:
                    if _any([slot not in ("TIME", "ACTOR", "SOURCE", "TEXT", "DURATION") for slot in saved_slots]):
                        continue
                    learned_task["slots"] = saved_slots
                if not _task_schema_supported(learned_task):
                    continue
                return learned_task, 1.0

    if _PM_CATALOG is None:
        raise ValueError("catalogue is not loaded")
    text = _norm(raw)
    tokens = text.split()
    candidates = []
    for task in _PM_CATALOG.get("tasks", []):
        if task.get("id") in disabled or (task.get("kind") == "sql" and not _task_schema_supported(task)):
            continue
        groups = task.get("groups", [])
        hits = []
        valid = True
        for group in groups:
            words = group.get("words", [])
            hit = _any([_phrase(text, word) for word in words if word != "<num>"])
            if "<num>" in words and _any([_is_digit_string(token) for token in tokens]):
                hit = True
            if group.get("slot"):
                slots = task.get("slots", [])
                slot_name = None
                for name in ("ACTOR", "SOURCE", "TEXT"):
                    if name in slots and _cue(raw, name):
                        slot_name = name
                        break
                hit = slot_name is not None
            hits.append(hit)
            if group.get("must") and not hit:
                valid = False
                break
        if not valid:
            continue
        total_weight = 0.0
        hit_weight = 0.0
        index = 0
        for group in groups:
            weight = float(group.get("weight", 1.0))
            total_weight += weight
            if index < len(hits) and hits[index]:
                hit_weight += weight
            index += 1
        score = 0.85 * hit_weight / _max_value([total_weight, 0.0001])
        examples = task.get("examples", [])
        if examples:
            score += 0.15 * _max_value([_jaccard(text, _norm(item)) for item in examples])
        for group in task.get("not", []):
            words = group if isinstance(group, list) else [group]
            if _any([_phrase(text, word) for word in words]):
                score -= 0.3
        if task.get("kind") != "web":
            if _any([_phrase(text, word) for word in _PM_CATALOG.get("global_not", [])]):
                score -= float(_PM_CATALOG.get("global_not_penalty", 0.4))
        for need in task.get("needs", []):
            if not _cue(raw, need):
                score *= 0.6
        score = _max_value([0.0, _min_value(1.0, score)])
        candidates.append((score, task))
    # Learned templates are matched above using their abstracted slot pattern.
    if not candidates:
        return None, 0.0
    best = candidates[0]
    candidate_index = 1
    while candidate_index < len(candidates):
        candidate = candidates[candidate_index]
        if candidate[0] > best[0] or (candidate[0] == best[0] and candidate[1].get("id", "") < best[1].get("id", "")):
            best = candidate
        candidate_index += 1
    return best[1], best[0]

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

def _build_query(sql, slots):
    values = {
        "since": slots.get("since"), "until": slots.get("until"),
        "actor": slots.get("actor"), "source": slots.get("source"),
        "text": slots.get("text")
    }
    names = []
    output = ""
    i = 0
    while i < len(sql):
        if sql[i] == ":":
            j = i + 1
            while j < len(sql) and (_is_alnum(sql[j]) or sql[j] == "_"):
                j += 1
            name = ""
            name_index = i + 1
            while name_index < j:
                name += sql[name_index]
                name_index += 1
            if name:
                if name not in values:
                    raise ValueError("unsupported SQL parameter")
                if name not in names:
                    names.append(name)
                output += "?" + str(names.index(name) + 1)
                i = j
                continue
        output += sql[i]
        i += 1
    return output, [values[name] for name in names]

def _external_search_intent(question):
    # External/current-information requests must never be reinterpreted as local event queries.
    cues = ("search the web", "search web", "web search", "webserch", "internet",
            "latest news", "today news", "todays news", "news about", "current news",
            "weather", "forecast", "temperature in", "weather in")
    return _any([_phrase(question, cue) for cue in cues])

def _requested_list_limit(question):
    # Bound explicit "last N messages/texts" requests to the Room gateway's 10-row cap.
    words = question.split()
    for index in range(len(words) - 1):
        number = words[index]
        if number in ("last", "latest", "recent"):
            continue
        if _is_digit_string(number) and 1 <= int(number) <= 10:
            tail = " ".join(words[index + 1:index + 4])
            if _any([_phrase(tail, word) for word in ("message", "messages", "sms", "text", "texts")]):
                return int(number)
        if number in ("one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten"):
            values = {"one": 1, "two": 2, "three": 3, "four": 4, "five": 5,
                      "six": 6, "seven": 7, "eight": 8, "nine": 9, "ten": 10}
            tail = " ".join(words[index + 1:index + 4])
            if _any([_phrase(tail, word) for word in ("message", "messages", "sms", "text", "texts")]):
                return values[number]
    return None

def catalog_plan(request):
    raw = request.get("text", "")
    if not isinstance(raw, str) or not raw.strip() or len(raw) > 4000:
        raise ValueError("invalid question")
    schema = request.get("schema", {})
    if not isinstance(schema, dict):
        raise ValueError("schema snapshot is invalid")
    _PM_SCHEMA.clear()
    _PM_SCHEMA.update(schema)
    if "events" not in schema:
        return {"route": "SCHEMA_UNAVAILABLE", "message": "PocketMind's events view is not available."}
    global _PM_SCHEMA_CATALOG
    _PM_SCHEMA_CATALOG = _build_schema_catalog(schema, request.get("event_types", []))
    if "event_type" not in _PM_SCHEMA_CATALOG.get("columns", []) or "ts" not in _PM_SCHEMA_CATALOG.get("columns", []):
        return {"route": "SCHEMA_UNAVAILABLE", "message": "PocketMind's events view is missing required event columns."}
    question = _norm(raw)
    if _external_search_intent(question):
        return {"route": "NO_MATCH", "confidence": 1.0, "reason": "external_search_not_local_data"}
    if _any([phrase in question for phrase in ("what data", "what can you see", "what do you have access", "what is stored", "show database schema", "show catalogue", "show catalog")]):
        types = _PM_SCHEMA_CATALOG.get("event_types", [])
        categories = ", ".join(types) if types else "no captured event categories yet"
        capabilities = ", ".join(_PM_SCHEMA_CATALOG.get("capabilities", []))
        tables = ", ".join(_PM_SCHEMA_CATALOG.get("tables", []))
        return {"route": "CATALOG_INFO", "answer": "I inspected PocketMind's Room schema. Its local tables and views include: " + tables + ". I query captured records through the events view. Available event categories: " + categories + ". Event fields: " + ", ".join(_PM_SCHEMA_CATALOG.get("columns", [])) + ". I can " + capabilities + "."}
    learned = request.get("learned_templates", [])
    disabled = request.get("disabled_task_ids", [])
    if not isinstance(disabled, list):
        disabled = []
    selected = request.get("selected_task_id")
    legacy_query = None
    if selected:
        if selected not in _PM_TASKS or selected in disabled:
            return {"route": "NO_MATCH", "confidence": 0.0}
        task = _PM_TASKS[selected]
        if task.get("kind") != "sql":
            return {"route": "NO_MATCH", "confidence": 1.0}
        if not _task_schema_supported(task):
            return {"route": "SCHEMA_UNAVAILABLE", "message": "This query template needs columns that are not present in the Room events view."}
        score = 1.0
    else:
        task, score = _match_catalog(raw, learned, disabled)
    thresholds = _PM_CATALOG.get("thresholds", {})
    if task is not None and task.get("kind") != "sql":
        return {"route": "NO_MATCH", "confidence": score, "reason": "non_sql_task_not_local_data"}
    if task is None or score < float(thresholds.get("ask", 0.5)):
        try:
            legacy = _plan(_normalise(raw), request.get("context"), _normalise_preserving_case(raw))
        except Exception:
            legacy = None
        if isinstance(legacy, dict) and legacy.get("route") == "DEVICE_DATA":
            query = legacy.get("query") or {}
            event_types = query.get("event_types") or []
            event = event_types[0] if event_types else None
            aggregation = query.get("aggregation", "LIST")
            status = query.get("status")
            actor = query.get("actor")
            source = query.get("source")
            search_text = query.get("text")
            if isinstance(actor, str) and actor.lower() in ("person", "someone", "somebody", "anyone", "anybody", "contact"):
                actor = None
            if isinstance(source, str) and source.lower() in ("app", "application", "phone", "device"):
                source = None
            task_id = None
            if len(event_types) > 1:
                if "inbox" in raw.lower() or "summary" in raw.lower():
                    task_id = "inbox_summary"
                elif actor:
                    task_id = "activity_from_person"
                else:
                    task_id = "activity_timeline"
            elif event == "call":
                if status == "MISSED":
                    task_id = "calls_missed_count" if aggregation == "COUNT" else "calls_missed_list"
                elif "outgoing" in raw.lower() or "outbound" in raw.lower():
                    task_id = "calls_outgoing"
                elif "duration" in raw.lower() or "longest" in raw.lower():
                    task_id = "calls_duration"
                elif aggregation == "COUNT":
                    task_id = "calls_count"
                elif actor:
                    task_id = "calls_by_person"
                else:
                    task_id = "calls_last"
            elif event == "sms":
                if aggregation == "COUNT":
                    task_id = "sms_count"
                elif aggregation == "SEARCH":
                    task_id = "sms_search"
                elif actor:
                    task_id = "sms_by_person"
                elif "unread" in raw.lower():
                    task_id = "sms_unread"
                else:
                    task_id = "sms_last"
            elif event == "notification":
                if status == "UNREAD":
                    task_id = "notif_unread"
                elif aggregation == "COUNT":
                    task_id = "notif_count"
                elif aggregation == "SEARCH":
                    task_id = "notif_search"
                elif source:
                    task_id = "notif_by_app"
                else:
                    task_id = "notif_last"
            elif event == "reminder":
                task_id = "reminders_pending"
            elif event in ("alarm", "timer"):
                task_id = "alarms_enabled"
            if task_id and task_id not in disabled:
                task = _PM_TASKS.get(task_id)
                score = _max_value([score, 0.78])
                legacy_query = query
    if task is None or task.get("kind") != "sql" or score < float(thresholds.get("ask", 0.5)) or not _task_schema_supported(task):
        return {"route": "NO_MATCH", "confidence": score}
    known_actors = request.get("actors", [])
    known_sources = request.get("sources", [])
    slots = {}
    time_hint = legacy_query.get("time_hint") if isinstance(legacy_query, dict) else None
    if "TIME" in task.get("slots", []):
        since, until = _time_bounds(raw, request.get("now_ms", 0), request.get("timezone_offset_minutes", 0), time_hint)
        slots["since"], slots["until"] = since, until
        for phrase in ("day before yesterday", "yesterday evening", "yesterday morning", "yesterday", "today", "last night", "last week", "this week", "last month", "this month", "tonight", "this morning", "this afternoon", "this evening", _u(0x906, 0x91c, 0x20, 0x938, 0x941, 0x92c, 0x939), _u(0x906, 0x91c, 0x20, 0x926, 0x94b, 0x92a, 0x939, 0x930), _u(0x915, 0x932, 0x20, 0x930, 0x93e, 0x924), _u(0x92a, 0x930, 0x938, 0x94b, 0x902), _u(0x906, 0x91c), _u(0x915, 0x932), _u(0xa05, 0xa71, 0xa1c, 0x20, 0xa38, 0xa35, 0xa47, 0xa30, 0xa47), _u(0xa15, 0xa71, 0xa32, 0xa4d, 0xa39, 0x20, 0xa30, 0xa3e, 0xa24), _u(0xa05, 0xa71, 0xa1c), _u(0xa15, 0xa71, 0xa32, 0xa4d, 0xa39)):
            if phrase in raw.lower():
                slots["time_text"] = " " + phrase
                break
        if not slots.get("time_text") and time_hint:
            slots["time_text"] = " " + str(time_hint)
    else:
        slots["since"], slots["until"], slots["time_text"] = None, None, ""
    if "time_text" not in slots:
        slots["time_text"] = ""
    if "ACTOR" in task.get("slots", []):
        resolved_actor = _extract_after(raw, (" from ", " by ", " with ", " of "), known_actors)
        if resolved_actor is None and not known_actors and isinstance(legacy_query, dict):
            resolved_actor = legacy_query.get("actor")
        slots["actor"] = resolved_actor
    if "SOURCE" in task.get("slots", []):
        resolved_source = _extract_after(raw, (" from ", " on ", " via "), known_sources)
        if resolved_source is None and not known_sources and isinstance(legacy_query, dict):
            resolved_source = legacy_query.get("source")
        slots["source"] = resolved_source
    if "TEXT" in task.get("slots", []):
        slots["text"] = (legacy_query.get("text") if isinstance(legacy_query, dict) else None) or _extract_after(raw, (" containing ", " with the word ", " about ", " regarding ", " mention ", " search for ", " find "), [])
    missing = None
    for need in task.get("needs", []):
        if need == "ACTOR" and not slots.get("actor"):
            missing = need
        elif need == "SOURCE" and not slots.get("source"):
            missing = need
        elif need == "TEXT" and not slots.get("text"):
            missing = need
        elif need == "TIME" and since is None and until is None:
            missing = need
        if missing:
            break
    if missing:
        prompts = {"ACTOR": "Which person should I look for?", "SOURCE": "Which app should I check?", "TEXT": "What word or phrase should I search for?", "TIME": "What time period should I use?"}
        return {"route": "ASK", "task_id": task.get("id"), "title": task.get("title"), "confidence": score, "missing_slot": missing, "answer": prompts.get(missing, "Please clarify the question."), "slots": slots, "slot_schema": task.get("slots", []), "buttons": task.get("buttons", [])}
    sql_template = task.get("sql", "")
    answer_template = task.get("answer", "")
    requested_limit = _requested_list_limit(question)
    if task.get("id") == "sms_last" and requested_limit is not None:
        sql_template = sql_template.replace("LIMIT 1", "LIMIT " + str(requested_limit))
        answer_template = str(requested_limit) + " recent messages: {rows}."
    sql, args = _build_query(sql_template, slots)
    count_sql, count_args = _build_query(task.get("count_sql", ""), slots)
    if len(sql) > 4096 or len(count_sql) > 4096 or len(args) > 16 or len(count_args) > 16:
        raise ValueError("query plan exceeds safety limits")
    return {
        "route": "SQL_QUERY", "task_id": task.get("id"), "title": task.get("title"),
        "confidence": score, "sql": sql, "args": args,
        "count_sql": count_sql, "count_args": count_args,
        "answer_template": answer_template, "slots": slots,
        "slot_schema": task.get("slots", []), "buttons": task.get("buttons", []),
        "learn_template": {
            "task_id": task.get("id"), "normalized_question": _learning_pattern(raw, slots),
            "sql": task.get("sql", ""), "count_sql": task.get("count_sql", ""),
            "answer_template": task.get("answer", ""),
            "slot_schema": json.dumps(task.get("slots", []))
        }
    }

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
    for row_index in range(_min_value(5, len(rows))):
        row = rows[row_index]
        who = row.get("actor") or row.get("source") or "Unknown"
        parts = ["SNo " + str(row.get("sno"))] if row.get("sno") is not None else []
        parts.append(str(who))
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
        "app_log": ("app log", "logs", "errors", "crashes")
    }
    if selected:
        value = str(selected).lower()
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
    for index, word in enumerate(words):
        if word in ("last", "latest", "newest", "recent", "show"):
            for token in words[index + 1:index + 4]:
                if _is_digit_string(token) and 1 <= int(token) <= 10:
                    return int(token)
                if token in values:
                    return values[token]
    return 1 if _any([_phrase(" " + _norm(raw) + " ", cue) for cue in
                      ("latest", "last", "most recent", "newest", "last message")]) else 10

def _dynamic_confidence(question, event, learned):
    action = _any([_phrase(question, word) for word in
                   ("show", "check", "list", "find", "search", "get", "read",
                    "latest", "last", "new", "newest", "recent", "count", "how many",
                    "total", "any", "who", "what happened", _u(0x926,0x93f,0x916,0x93e,0x913), _u(0xa26,0xa3f,0xa16,0xa3e,0xa13))])
    example_score = 0.0
    for item in learned or []:
        if not isinstance(item, dict):
            continue
        example = _norm(item.get("normalized_question", ""))
        if example:
            example_score = _max_value([example_score, _jaccard(question, example)])
            if question == example:
                example_score = 1.0
    score = 0.38 + (0.16 if event else 0.0) + (0.20 if action else 0.0) + 0.26 * example_score
    return _min_value(1.0, score), example_score

def _dynamic_ask(question, confidence, reason):
    return {
        "route": "ASK",
        "confidence": confidence,
        "reason": reason,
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
    if _external_search_intent(question):
        return {"route": "NO_MATCH", "confidence": 1.0, "reason": "external_search_not_local_data"}
    if _any([phrase in question for phrase in ("what data", "what can you see", "what do you have access", "what is stored", "show database schema", "show catalogue", "show catalog")]):
        types = _PM_SCHEMA_CATALOG.get("event_types", [])
        capabilities = ", ".join(_PM_SCHEMA_CATALOG.get("capabilities", []))
        return {"route": "CATALOG_INFO",
                "answer": "PocketMind's Room events view contains: " + ", ".join(available) +
                ". Captured event categories: " + (", ".join(types) if types else "none yet") +
                ". I can filter by event category and timestamp, search available text, and order matching rows by timestamp with a computed SNo."}

    selected = request.get("selected_task_id")
    event, event_strength = _dynamic_event_type(question, selected)
    learned = request.get("learned_templates", [])
    confidence, example_score = _dynamic_confidence(question, event, learned)
    if event is None:
        return _dynamic_ask(question, confidence, "event_type_ambiguous_or_missing")
    if confidence < 0.58:
        return _dynamic_ask(question, confidence, "low_example_confidence")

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
    if "actor" in columns and event in ("sms", "call"):
        actor = None
        for known in actors or []:
            if _phrase(question, str(known)):
                actor = str(known)
                break
        if actor is None:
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
    where.append("event_type = " + bind(event))
    status = None
    for phrase, value in (("missed", "missed"), ("unread", "unread"),
                          ("unread notification", "unread"), ("pending", "pending"),
                          ("completed", "completed"), ("outgoing", "outgoing"),
                          ("incoming", "incoming"), ("enabled", "enabled"),
                          ("disabled", "disabled"), ("read", "read")):
        if _phrase(question, phrase):
            status = value
            break
    if status and "status" in columns:
        where.append("status = " + bind(status))
    elif _phrase(question, "outgoing") and "direction" in columns:
        where.append("direction = " + bind("outgoing"))
    elif _phrase(question, "incoming") and "direction" in columns:
        where.append("direction = " + bind("incoming"))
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
    limit = _dynamic_limit(raw)
    if is_count:
        sql = count_sql
        query_args = list(args)
        answer_template = "There are {total} " + event.replace("_", " ") + " records{time_text}."
    else:
        order_fields = ["ts ASC"]
        for field in ("event_type", "actor", "source", "title", "body"):
            if field in columns and field != "event_type":
                order_fields.append("COALESCE(" + field + ", '') ASC")
        selected_columns = ["event_type", "ts"] + columns
        projection = ", ".join(selected_columns)
        sql = ("SELECT ROW_NUMBER() OVER (ORDER BY " + ", ".join(order_fields) +
               ") AS sno, " + projection + " FROM events WHERE " + where_sql +
               " ORDER BY sno DESC LIMIT " + str(max(1, min(10, int(limit)))))
        query_args = list(args)
        answer_template = ("Latest " if limit == 1 else str(limit) + " latest ") + event.replace("_", " ") + " records: {rows}."
    if len(sql) > 4096 or len(count_sql) > 4096 or len(query_args) > 16:
        raise ValueError("dynamic query exceeds safety limits")
    normalized = _learning_pattern(raw, slots)
    return {
        "route": "SQL_QUERY",
        "task_id": "dynamic_events",
        "title": event.replace("_", " ").title(),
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

