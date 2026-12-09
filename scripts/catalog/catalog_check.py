#!/usr/bin/env python3
"""SQLite and intent-matcher validation for the shipped task catalog."""
from __future__ import annotations
import json
import pathlib
import re
import sqlite3
import sys

ROOT = pathlib.Path(__file__).resolve().parents[2]
CATALOG_PATH = ROOT / "scripts/catalog/task_catalog.json"
FRESH_PATH = ROOT / "scripts/catalog/fresh_test.py"
REFERENCE_PATH = ROOT / "app/src/test/resources/catalog_reference.jsonl"
REPORT_PATH = ROOT / "catalog-report.md"
DATA = json.loads(CATALOG_PATH.read_text(encoding="utf-8"))
TASKS = DATA["tasks"]
BY_ID = {t["id"]: t for t in TASKS}
GLOBAL_NOT = DATA["global_not"]
AUTO = float(DATA["thresholds"]["auto_run"])
ASK = float(DATA["thresholds"]["ask"])
STOP = {"the","a","an","i","me","my","do","does","did","you","is","are","to","of","in","on","for","have","what","show","please"}

def normalize(raw: str) -> str:
    value = raw.lower().replace("’", "'")
    value = re.sub(r"\bmis\s+call\b", "misscall", value)
    value = re.sub(r"\bmiss\s+calls\b", "misscalls", value)
    value = re.sub(r"\bmsgs?\b", "message", value)
    value = re.sub(r"\bnotifs?\b", "notification", value)
    value = re.sub(r"\b(\d+)\s*(hours?|hrs?|minutes?|mins?|days?)\b", r"\1 \2", value)
    value = value.replace("'", "")
    value = re.sub(r"[^a-z0-9%<> ]", " ", value)
    value = re.sub(r"\s+", " ", value).strip()
    value = re.sub(r"\b(?:last|past)\s+\d+\s+(?:hours?|minutes?|days?)\b", "timewindow", value)
    return re.sub(r"\b(?:last night|last week|last month|last year)\b", "timewindow", value)

def normalize_for_learning(task: dict, raw: str) -> str:
    value=raw
    slots=set(task.get("slots",[]))
    if "ACTOR" in slots:
        value=re.sub(r"(?i)\\b(?:from|by|with|via|on)\\s+([a-z][a-z0-9_' -]{0,35}?)(?=\\s+(?:today|yesterday|tonight|last|past|this|between|and|as well|plus|then)\\b|[?.!,]|$)",r"\\g<0>".replace("", ""),value) if False else value
        value=re.sub(r"(?i)(\\b(?:from|by|with|via|on)\\s+)[a-z][a-z0-9_' -]{0,35}?(?=\\s+(?:today|yesterday|tonight|last|past|this|between|and|as well|plus|then)\\b|[?.!,]|$)",r"\\1<actor>",value)
    if "SOURCE" in slots:
        value=re.sub(r"(?i)(\\b(?:from|by|with|via|on)\\s+)[a-z][a-z0-9_' -]{0,35}?(?=\\s+(?:today|yesterday|tonight|last|past|this|between|and|as well|plus|then)\\b|[?.!,]|$)",r"\\1<source>",value)
    if "TEXT" in slots:
        value=re.sub(r"(?i)(\\b(?:containing|about|with the word|regarding|mention|search\\s+(?:my\\s+)?(?:sms|messages?)\\s+for|search\\s+for|find\\s+for)\\s+)[a-z0-9][a-z0-9 _'-]{0,79}?(?=\\s+(?:today|yesterday|tonight|last|past|this|between|and|as well|plus|then)\\b|[?.!,]|$)",r"\\1<text>",value)
    if "TIME" in slots:
        value=re.sub(r"(?i)\\bbetween\\s+.+?\\s+and\\s+.+?(?=\\s+(?:and|also|plus|then|&)\\s+|[?.!,]|$)","<time>",value)
        value=re.sub(r"(?i)\\b(?:last|past)\\s*\\d+\\s*(?:hours?|hrs?|minutes?|mins?|days?)\\b|\\b(?:today|yesterday|tonight|last night|last week|last month|last year|this week|this month|since morning|since noon|since evening|this morning|this afternoon|this evening|yesterday morning|yesterday evening)\\b","<time>",value)
    if "DURATION" in slots:
        value=re.sub(r"(?i)\\b\\d+\\s*(?:seconds?|secs?|minutes?|mins?|hours?|hrs?)\\b","<duration>",value)
    return normalize(value)

def edit_one(a: str, b: str) -> bool:
    if abs(len(a)-len(b)) > 1: return False
    i=j=edits=0
    while i<len(a) and j<len(b):
        if a[i]==b[j]: i+=1; j+=1
        else:
            edits+=1
            if edits>1: return False
            if len(a)>len(b): i+=1
            elif len(b)>len(a): j+=1
            else: i+=1; j+=1
    return edits + (i<len(a) or j<len(b)) <= 1

def phrase_match(text: str, tokens: list[str], raw: str) -> bool:
    phrase = normalize(raw)
    if phrase == "<num>": return any(t.isdigit() for t in tokens)
    if f" {phrase} " in f" {text} ": return True
    if " " in phrase or len(phrase)<7: return False
    return any(len(t)>=6 and edit_one(t,phrase) for t in tokens)

def cue(raw: str, slot: str) -> bool:
    patterns = {
      "TIME": r"\b(today|yesterday|tonight|last|past|since|between|morning|evening|noon)\b",
      "ACTOR": r"\b(from|by|with|on|via)\s+\w+|\bdid\s+(?!anyone|someone|somebody|anybody)\w+\s+(call|text|message|ring)\b|\bwho\s+did\s+i\s+(call|phone|text)\b",
      "SOURCE": r"\b(from|by|with|on|via)\s+\w+|\b(?:did|what did)\s+\w+\s+(notify|alert|message)\b|\b\w+\s+(?:alerts?|notifications?)\b",
      "TEXT": r"\b(containing|about|with the word|regarding|mention|find|search)\b",
      "DURATION": r"\b\d+\s*(seconds?|secs?|minutes?|mins?|hours?|hrs?)\b",
    }
    return bool(re.search(patterns.get(slot, r"(?!)"),raw,re.I))

def similarity(a: str,b: str) -> float:
    left={x for x in a.split() if len(x)>1 and x not in STOP}
    right={x for x in b.split() if len(x)>1 and x not in STOP}
    return len(left&right)/len(left|right) if left and right else 0.0

def match(raw: str) -> dict:
    text=normalize(raw)
    tokens=text.split()
    scored=[]
    for task in TASKS:
        phrase_hits=[any(phrase_match(text,tokens,w) for w in g["words"]) for g in task.get("groups",[])]
        slots=task.get("slots",[])
        slot_resolved={slot:cue(raw,slot) for slot in slots}
        slot_group_slot=next((slot for slot in task.get("needs",[]) if slot in {"ACTOR","SOURCE","TEXT"}),None)
        if slot_group_slot is None:
            entity_slots=[slot for slot in slots if slot in {"ACTOR","SOURCE","TEXT"}]
            slot_group_slot=entity_slots[0] if len(entity_slots)==1 else None
        hits=[phrase_hits[i] or (g.get("slot") and slot_group_slot is not None and slot_resolved.get(slot_group_slot,False)) for i,g in enumerate(task.get("groups",[]))]
        if any(g.get("must") and not hits[i] for i,g in enumerate(task.get("groups",[]))): continue
        weights=[float(g.get("weight",1)) for g in task.get("groups",[])]
        matched=sum(weights[i] for i,h in enumerate(hits) if h)
        total=max(sum(weights),0.0001)
        learning_text=normalize_for_learning(task,raw)
        score=.85*matched/total + .15*max((similarity(learning_text,normalize_for_learning(task,e)) for e in task["examples"]),default=0)
        for group in task.get("not",[]):
            words=group if isinstance(group,list) else [group]
            if any(phrase_match(text,tokens,w) for w in words): score-=.3
        if task["kind"]!="web" and any(phrase_match(text,tokens,w) for w in GLOBAL_NOT):
            score-=float(DATA.get("global_not_penalty",.4))
        for need in task.get("needs",[]):
            if not cue(raw,need): score*=.6
        groups=sum(1 for hit in hits if hit)
        score=max(0,min(1,score))
        band="auto" if score>=AUTO else "ask" if score>=ASK else "unknown"
        scored.append((score,matched,groups,task["id"],band))
    scored.sort(key=lambda x:(-x[0],-x[1],-x[2],x[3]))
    if not scored: return {"task":None,"score":0.0,"decision":"unknown","band":"unknown"}
    score,_,_,task_id,band=scored[0]
    return {"task":task_id,"score":round(score,6),"decision":"run" if band=="auto" else band,"band":band}

def make_db() -> sqlite3.Connection:
    db=sqlite3.connect(":memory:")
    db.executescript("""
      CREATE TABLE notifications(id INTEGER, appName TEXT, receivedAt INTEGER, isRead INTEGER, title TEXT, body TEXT);
      CREATE TABLE sms(id INTEGER, receivedAt INTEGER, isRead INTEGER, messageType INTEGER, contactName TEXT, address TEXT, body TEXT);
      CREATE TABLE calls(id INTEGER, date INTEGER, contactName TEXT, number TEXT, callType INTEGER, durationSeconds INTEGER);
      CREATE TABLE reminders(id INTEGER, triggerAt INTEGER, completed INTEGER, title TEXT, notes TEXT);
      CREATE TABLE alarms(id INTEGER, triggerAt INTEGER, isTimer INTEGER, label TEXT, enabled INTEGER);
      CREATE TABLE app_log(id INTEGER, timestamp INTEGER, redactedText TEXT, error TEXT, route TEXT, elapsedMs INTEGER);
    """)
    db.executemany("INSERT INTO calls VALUES (?,?,?,?,?,?)",[
      (1,1000,"Sam","+15550000001",3,0),
      (2,2000,"Lee","+15550000002",3,0),
      (3,3000,"Sam","+15550000001",1,60),
    ])
    db.executemany("INSERT INTO sms VALUES (?,?,?,?,?,?,?)",[
      (1,1100,0,1,"Sam","+15550000001","hello"),
      (2,2100,0,1,"Lee","+15550000002","OTP code"),
      (3,3100,1,1,"Sam","+15550000001","delivery"),
    ])
    db.executemany("INSERT INTO notifications VALUES (?,?,?,?,?,?)",[
      (1,"Alive",1200,0,"Payment received","paid"),
      (2,"WhatsApp",2200,1,"New message","hello"),
      (3,"Alive",3200,0,"Delivery","arriving"),
      (4,"Gmail",3900,1,"Invoice","ready"),
    ])
    db.execute("INSERT INTO reminders VALUES (1,4000,0,'Dentist','Checkup')")
    db.executemany("INSERT INTO alarms VALUES (?,?,?,?,?)",[(1,5000,0,"Wake",1),(2,6000,1,"Tea",1)])
    db.execute("INSERT INTO app_log VALUES (1,7000,'last question','failure','catalog',12)")
    view_sql=(ROOT / "scripts/catalog/events_view.sql").read_text(encoding="utf-8")
    db.executescript(view_sql)
    return db

def validate_sql() -> tuple[int,int,list[str]]:
    db=make_db()
    failures=[]
    sql_count=0
    count_sql_count=0
    for task in TASKS:
        if task["kind"]!="sql": continue
        sql_count+=1
        for field in ("sql","count_sql"):
            sql=task.get(field)
            if not sql: continue
            if field=="count_sql": count_sql_count+=1
            params=set(re.findall(r":([a-zA-Z][a-zA-Z0-9_]*)",sql))
            args={p:None for p in params}
            args.update({"since":None,"until":None,"actor":None,"source":None,"text":None})
            try:
                db.execute(sql,args).fetchall()
            except Exception as exc:
                failures.append(f"{task['id']}.{field}: {exc}")
    if not failures:
        checks = {
            "calls_count": 3,
            "calls_missed_count": 2,
            "sms_count": 3,
            "notif_count": 4,
        }
        for task_id, expected in checks.items():
            task=BY_ID[task_id]
            try:
                row=db.execute(task["sql"],{"since":0,"until":4000,"actor":None,"source":None,"text":None}).fetchone()
                actual=row[0] if row else None
                if actual != expected:
                    failures.append(f"{task_id}: expected {expected}, got {actual}")
            except Exception as exc:
                failures.append(f"{task_id} seeded contract: {exc}")
    db.close()
    return sql_count,count_sql_count,failures

def test_sets():
    held_out=[
      ("did i get any phone calls", "calls_count"),
      ("how many alerts came in today", "notif_count"),
      ("show messages from sam", "sms_by_person"),
      ("show missed calls", "calls_missed_list"),
      ("texts with the word otp", "sms_search"),
      ("which app sent the most alerts", "notif_group_by_app"),
    ]
    chat=[
      "i hate it when people don't reply to my messages","how can i reduce notifications on my phone",
      "what does missed call mean","my mom called me a genius","write me a poem about calls",
      "is it rude to ignore a text","tell me something funny","i got a new phone yesterday",
      "can you help me plan my day","why is my battery draining so fast","what is a reminder app",
      "do you like music","good morning how did you sleep","i will call you later","thank you so much",
      "how do alarms work on android","i am happy today","explain what sms stands for","should i buy a new phone",
      "i missed the bus today"
    ]
    fresh=[]
    if FRESH_PATH.exists():
        import importlib.util
        spec=importlib.util.spec_from_file_location("catalog_fresh_test",FRESH_PATH)
        module=importlib.util.module_from_spec(spec)
        sys.modules[spec.name]=module
        spec.loader.exec_module(module)
        fresh=list(module.FRESH)
        chat.extend(module.NEG)
    return held_out,fresh,chat

def main() -> int:
    from build_catalog import validate
    validate(DATA)
    sql_count,count_sql_count,sql_failures=validate_sql()
    held,fresh,chat=test_sets()
    examples=[(e,t["id"]) for t in TASKS for e in t["examples"]]
    example_ok=sum(1 for q,expected in examples if match(q)["task"]==expected and match(q)["band"]=="auto")
    held_ok=sum(1 for q,expected in held if match(q)["task"]==expected and match(q)["band"]=="auto")
    fresh_ok=sum(1 for q,expected in fresh if match(q)["task"]==expected and match(q)["band"]=="auto")
    chat_auto=[q for q in chat if match(q)["band"]=="auto"]
    reference=[]
    for q,expected in examples+held+fresh+[(q,"CHAT") for q in chat]:
        m=match(q)
        reference.append(json.dumps({"question":q,"expected":expected,"task":m["task"],"score":m["score"],"band":m["band"]},ensure_ascii=False,sort_keys=True,separators=(",",":")))
    REFERENCE_PATH.parent.mkdir(parents=True,exist_ok=True)
    generated="\n".join(reference)+"\n"
    if "--write-reference" in sys.argv or "--dump" in sys.argv:
        REFERENCE_PATH.write_text(generated,encoding="utf-8")
    stale=not REFERENCE_PATH.exists() or REFERENCE_PATH.read_text(encoding="utf-8")!=generated
    reference_diffs=[]
    if stale and REFERENCE_PATH.exists():
        old_lines=REFERENCE_PATH.read_text(encoding="utf-8").splitlines()
        new_lines=generated.splitlines()
        for index,(old_line,new_line) in enumerate(zip(old_lines,new_lines)):
            if old_line != new_line:
                reference_diffs.append(f"line {index+1}: committed={old_line[:240]} generated={new_line[:240]}")
                if len(reference_diffs) >= 5: break
        if len(old_lines) != len(new_lines):
            reference_diffs.append(f"line counts: committed={len(old_lines)} generated={len(new_lines)}")
    report=[
      "# Catalog validation report","",
      f"- Catalog tasks: {len(TASKS)} (SQL: {sql_count}, tools: {sum(t['kind']=='tool' for t in TASKS)}, web: {sum(t['kind']=='web' for t in TASKS)})",
      f"- SQL tasks with count queries: {count_sql_count}/{sql_count}",
      f"- SQL templates executed: {sql_count + count_sql_count} total ({sql_count} main + {count_sql_count} count); failures: {len(sql_failures)}",
      f"- Built-in examples auto-matched: {example_ok}/{len(examples)}",
      f"- Held-out auto-matches: {held_ok}/{len(held)}",
      f"- Fresh data/tool auto-matches: {fresh_ok}/{len(fresh)}",
      f"- Chat/advice false auto-runs: {len(chat_auto)}/{len(chat)}",
      f"- Reference file current: {'yes' if not stale else 'no'}","",
      "## Reference differences","",*(["- "+x for x in reference_diffs] or ["- None"]),
      "## Per-task example failures","",
      *([f"- {task['id']}: " + "; ".join(repr(e) for e in task["examples"] if match(e)["task"] != task["id"] or match(e)["band"] != "auto")
         for task in TASKS if any(match(e)["task"] != task["id"] or match(e)["band"] != "auto" for e in task["examples"])] or ["- None"]),
      "## SQL failures","",*(["- "+x for x in sql_failures] or ["- None"]),
      "## Chat/advice false auto-runs","",*(["- "+q for q in chat_auto] or ["- None"]),
      "## Held-out misses","",*(["- "+repr((q,e,match(q))) for q,e in held if match(q)['task']!=e or match(q)['band']!='auto'] or ["- None"]),
      "## Fresh misses","",*(["- "+repr((q,e,match(q))) for q,e in fresh if match(q)['task']!=e or match(q)['band']!='auto'] or ["- None"]),
    ]
    REPORT_PATH.write_text("\n".join(report)+"\n",encoding="utf-8")
    print("\n".join(report))
    passed=not sql_failures and example_ok==len(examples) and held_ok/len(held)>=.95 and (not fresh or fresh_ok/len(fresh)>=.85) and len(chat_auto)/max(1,len(chat))<=.05 and not stale
    return 0 if passed else 1

if __name__=="__main__":
    raise SystemExit(main())
