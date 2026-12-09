import catalog_check as cc
FRESH = [  # (question, expected task)  -- written after tuning, never used to adjust anything
 ("did anyone ring me while i was in the meeting", "calls_missed_list"),
 ("what's the total number of calls i received this month", "calls_count"),
 ("how many messages came from mom yesterday", "sms_by_person"),
 ("tell me my latest sms please", "sms_last"),
 ("are there any alerts i haven't seen", "notif_unread"),
 ("notifications from whatsapp in the past 3 hours", "notif_by_app"),
 ("which app is sending me the most alerts", "notif_group_by_app"),
 ("how long was my longest call this week", "calls_duration"),
 ("who did i phone yesterday", "calls_outgoing"),
 ("show everything from priya", "activity_from_person"),
 ("what do i have pending in reminders", "reminders_pending"),
 ("is any alarm active", "alarms_enabled"),
 ("remind me to take medicine at 9 pm", "reminder_create"),
 ("what is 250 times 18", "calculator"),
 ("search the web for iphone 17 price", "web_search"),
 ("who invented the telephone", "wikipedia"),
 ("catch me up on what i missed", "inbox_summary"),
 ("texts containing otp", "sms_search"),
 ("did raj message me today", "sms_by_person"),
 ("count of unread texts", "sms_unread"),
 ("missed calls count for today", "calls_missed_count"),
 ("what was the last notification from alive", "notif_by_app"),
 ("anything from mom in the last 2 hours", "activity_from_person"),
 ("set a timer for 12 minutes", "timer_create"),
 ("wake me up at 6:15", "alarm_create"),
 ("what did you do today", "app_log_recent"),
 ("show me calls from bob", "calls_by_person"),
 ("when did i last get a message", "sms_last"),
 ("find notifications about delivery", "notif_search"),
 ("what all happened since morning", "activity_timeline"),
]
NEG = [  # chat, advice, definitions, statements -> must NOT auto-run a data/tool task
 "i hate it when people don't reply to my messages", "how can i reduce notifications on my phone", "what does missed call mean",
 "my mom called me a genius", "write me a poem about calls", "is it rude to ignore a text", "tell me something funny",
 "i got a new phone yesterday", "can you help me plan my day", "why is my battery draining so fast", "what is a reminder app",
 "do you like music", "good morning how did you sleep", "i will call you later", "thank you so much",
 "how do alarms work on android", "i am happy today", "explain what sms stands for", "should i buy a new phone", "i missed the bus today",
]
ok = run = tot = 0; miss = []
for q, t in FRESH:
    tot += 1; m = cc.match(q)
    if m["task"] == t and m["decision"] == "run": ok += 1
    else: miss.append((q, t, m["task"], m["score"], m["decision"]))
print("FRESH data/tool questions: %d/%d right task + auto-run" % (ok, tot))
for x in miss: print("   MISS", x)
wrong = [(q, cc.match(q)) for q in NEG if cc.match(q)["decision"] == "run"]
asked = [q for q in NEG if cc.match(q)["decision"] == "ask"]
print("FRESH chat/advice: %d/%d wrongly auto-ran, %d would show 'did you mean' buttons" % (len(wrong), len(NEG), len(asked)))
for q, m in wrong: print("   WRONG-RUN", q, "->", m["task"], m["score"])
print()
# the user's compound example, split on 'and does it' / 'as well'
for part in ["what last 4hours notification i have from alive", "does it gave any misscall as well", "read and check what last 4hours notification i have from alive"]:
    m = cc.match(part); print(part, "->", m["task"], m["score"], m["decision"], m["slots"])