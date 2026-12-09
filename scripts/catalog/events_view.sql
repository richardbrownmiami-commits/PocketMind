CREATE VIEW events AS
SELECT id AS event_id, 'notification' AS event_type, receivedAt AS ts,
       appName AS source, NULL AS actor, title, body,
       CASE WHEN isRead=1 THEN 'read' ELSE 'unread' END AS status,
       NULL AS direction, NULL AS duration_s, 'notifications' AS ref_table, id AS ref_id
FROM notifications
UNION ALL
SELECT id, 'sms', receivedAt, NULL, COALESCE(contactName,address), NULL, body,
       CASE WHEN isRead=1 THEN 'read' ELSE 'unread' END,
       CASE WHEN messageType=2 THEN 'outgoing' ELSE 'incoming' END,
       NULL, 'sms', id
FROM sms
UNION ALL
SELECT id, 'call', date, NULL, COALESCE(contactName,number), NULL, NULL,
       CASE WHEN callType=3 THEN 'missed' WHEN callType=2 THEN 'outgoing' ELSE 'answered' END,
       CASE WHEN callType=2 THEN 'outgoing' ELSE 'incoming' END,
       durationSeconds, 'calls', id
FROM calls
UNION ALL
SELECT id, 'reminder', triggerAt, NULL, NULL, title, notes,
       CASE WHEN completed=1 THEN 'completed' ELSE 'pending' END,
       NULL, NULL, 'reminders', id
FROM reminders
UNION ALL
SELECT id, CASE WHEN isTimer=1 THEN 'timer' ELSE 'alarm' END, triggerAt,
       NULL, NULL, label, NULL,
       CASE WHEN enabled=1 THEN 'enabled' ELSE 'disabled' END,
       NULL, NULL, 'alarms', id
FROM alarms
UNION ALL
SELECT id, 'app_log', timestamp, NULL, NULL, redactedText, error, route,
       NULL, elapsedMs, 'app_log', id
FROM app_log;
