CREATE VIEW events AS
SELECT 'notification' AS event_type, receivedAt AS ts,
       appName AS source, NULL AS actor, title, body,
       CASE WHEN isRead=1 THEN 'read' ELSE 'unread' END AS status,
       NULL AS direction, NULL AS duration_s
FROM notifications
UNION ALL
SELECT 'sms', receivedAt, NULL, COALESCE(contactName,address), NULL, body,
       CASE WHEN isRead=1 THEN 'read' ELSE 'unread' END,
       CASE WHEN messageType=2 THEN 'outgoing' ELSE 'incoming' END, NULL
FROM sms
UNION ALL
SELECT 'call', date, NULL, COALESCE(contactName,number), NULL, NULL,
       CASE WHEN callType=3 THEN 'missed' WHEN callType=2 THEN 'outgoing' ELSE 'answered' END,
       CASE WHEN callType=2 THEN 'outgoing' ELSE 'incoming' END, durationSeconds
FROM calls
UNION ALL
SELECT 'reminder', triggerAt, NULL, NULL, title, notes,
       CASE WHEN completed=1 THEN 'completed' ELSE 'pending' END, NULL, NULL
FROM reminders
UNION ALL
SELECT CASE WHEN isTimer=1 THEN 'timer' ELSE 'alarm' END, triggerAt,
       NULL, NULL, label, NULL,
       CASE WHEN enabled=1 THEN 'enabled' ELSE 'disabled' END, NULL, NULL
FROM alarms
UNION ALL
SELECT 'app_log', timestamp, NULL, NULL, redactedText, error, route, NULL, elapsedMs
FROM app_log;
