package com.pocketmind

import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test

class MicroPythonPlanValidatorTest {
    @Test fun jniJsonTransportEscapesEveryNonAsciiCodeUnit() {
        val escaped = escapeNonAsciiJson("""{"text":"नमस्ते 😀"}""")
        assertTrue(escaped.all { it.code <= 0x7f })
        val expected = "{\"text\":\"" + "\\u0928\\u092e\\u0938\\u094d\\u0924\\u0947 \\ud83d\\ude00" + "\"}"
        assertEquals(expected, escaped)
    }

    @Test fun acceptsCanonicalSmsPlan() {
        val response = JSONObject("""{"ok":true,"plan":{"version":"0.2.0","route":"DEVICE_DATA","query":{"event_types":["sms"],"aggregation":"COUNT","limit":20,"time_hint":"today","actor":null,"source":null,"status":null}}}""")
        val route = MicroPythonPlanValidator.validate(response)
        assertTrue(route is MicroPythonRoute.DeviceData)
        assertTrue((route as MicroPythonRoute.DeviceData).intent.kind == LocalIntentKind.SMS)
        assertTrue(route.intent.action == LocalQueryAction.COUNT)
    }
    @Test fun acceptsBoundedSmsSearchAndRejectsUnsafeSearchPlans() {
        val valid = JSONObject("""{"ok":true,"plan":{"version":"0.2.0","route":"DEVICE_DATA","query":{"event_types":["sms"],"aggregation":"SEARCH","limit":20,"text":"package delivery","actor":null,"source":null,"status":null,"time_hint":null}}}""")
        val route = MicroPythonPlanValidator.validate(valid)
        assertTrue(route is MicroPythonRoute.DeviceData)
        route as MicroPythonRoute.DeviceData
        assertTrue(route.intent.action == LocalQueryAction.SEARCH)
        assertTrue(route.intent.searchText == "package delivery")
        val calls = JSONObject("""{"ok":true,"plan":{"version":"0.2.0","route":"DEVICE_DATA","query":{"event_types":["call"],"aggregation":"SEARCH","limit":20,"text":"Alice"}}}""")
        assertTrue(MicroPythonPlanValidator.validate(calls) == MicroPythonRoute.AiFallback)
        val missingText = JSONObject("""{"ok":true,"plan":{"version":"0.2.0","route":"DEVICE_DATA","query":{"event_types":["sms"],"aggregation":"SEARCH","limit":20,"text":null}}}""")
        assertTrue(MicroPythonPlanValidator.validate(missingText) == MicroPythonRoute.AiFallback)
        val extraText = JSONObject("""{"ok":true,"plan":{"version":"0.2.0","route":"DEVICE_DATA","query":{"event_types":["sms"],"aggregation":"LIST","limit":20,"text":"ignored"}}}""")
        assertTrue(MicroPythonPlanValidator.validate(extraText) == MicroPythonRoute.AiFallback)
    }

    @Test fun acceptsNotificationAppAndUnreadFiltersOnlyForNotifications() {
        val valid = JSONObject("""{"ok":true,"plan":{"version":"0.2.0","route":"DEVICE_DATA","query":{"event_types":["notification"],"aggregation":"LIST","limit":20,"source":"gmail","status":"UNREAD","actor":null,"text":null,"time_hint":null}}}""")
        val route = MicroPythonPlanValidator.validate(valid)
        assertTrue(route is MicroPythonRoute.DeviceData)
        route as MicroPythonRoute.DeviceData
        assertTrue(route.intent.kind == LocalIntentKind.NOTIFICATIONS)
        assertTrue(route.intent.source == "gmail")
        assertTrue(route.intent.unreadOnly)
        val smsUnread = JSONObject("""{"ok":true,"plan":{"version":"0.2.0","route":"DEVICE_DATA","query":{"event_types":["sms"],"aggregation":"LIST","limit":20,"status":"UNREAD"}}}""")
        assertTrue(MicroPythonPlanValidator.validate(smsUnread) == MicroPythonRoute.AiFallback)
        val callSource = JSONObject("""{"ok":true,"plan":{"version":"0.2.0","route":"DEVICE_DATA","query":{"event_types":["call"],"aggregation":"LIST","limit":20,"source":"gmail"}}}""")
        assertTrue(MicroPythonPlanValidator.validate(callSource) == MicroPythonRoute.AiFallback)
    }

    @Test fun acceptsOnlyBoundedSafeCalculationExpressions() {
        val valid = JSONObject("""{"ok":true,"plan":{"version":"0.2.0","route":"CALCULATION","calculation":{"expression":"15% of 2400"}}}""")
        val route = MicroPythonPlanValidator.validate(valid)
        assertTrue(route is MicroPythonRoute.Calculation)
        assertTrue((route as MicroPythonRoute.Calculation).expression == "15% of 2400")
        val invalid = JSONObject("""{"ok":true,"plan":{"version":"0.2.0","route":"CALCULATION","calculation":{"expression":"1 + delete * 2"}}}""")
        assertTrue(MicroPythonPlanValidator.validate(invalid) == MicroPythonRoute.AiFallback)
    }

    @Test fun rejectsUnknownEventType() {
        val response = JSONObject("""{"ok":true,"plan":{"version":"0.2.0","route":"DEVICE_DATA","query":{"event_types":["raw_sql"],"aggregation":"LIST","limit":20}}}""")
        assertTrue(MicroPythonPlanValidator.validate(response) == MicroPythonRoute.AiFallback)
    }
    @Test fun rejectsUnsupportedAggregation() {
        val response = JSONObject("""{"ok":true,"plan":{"version":"0.2.0","route":"DEVICE_DATA","query":{"event_types":["sms"],"aggregation":"DROP TABLE","limit":20}}}""")
        assertTrue(MicroPythonPlanValidator.validate(response) == MicroPythonRoute.AiFallback)
    }

    @Test fun validatesMemorySaveOnlyWithConfirmationAndExactFields() {
        val valid = JSONObject("""{"ok":true,"plan":{"version":"0.2.0","route":"DEVICE_ACTION","action":{"id":"memory_save","requires_confirmation":true,"parameters":{"key":"favorite color","value":"blue"}}}}""")
        val route = MicroPythonPlanValidator.validate(valid)
        assertTrue(route is MicroPythonRoute.DeviceAction)
        route as MicroPythonRoute.DeviceAction
        assertTrue(route.toolName == "memory_save")
        assertTrue(route.arguments.getString("key") == "favorite color")
        assertTrue(route.arguments.getString("value") == "blue")
        val unconfirmed = JSONObject("""{"ok":true,"plan":{"version":"0.2.0","route":"DEVICE_ACTION","action":{"id":"memory_save","requires_confirmation":false,"parameters":{"key":"x","value":"y"}}}}""")
        assertTrue(MicroPythonPlanValidator.validate(unconfirmed) == MicroPythonRoute.AiFallback)
        val extra = JSONObject("""{"ok":true,"plan":{"version":"0.2.0","route":"DEVICE_ACTION","action":{"id":"memory_save","requires_confirmation":true,"parameters":{"key":"x","value":"y","sql":"DROP"}}}}""")
        assertTrue(MicroPythonPlanValidator.validate(extra) == MicroPythonRoute.AiFallback)
    }

    @Test fun validatesMemoryRecallWithExactKeyOnly() {
        val valid = JSONObject("""{"ok":true,"plan":{"version":"0.2.0","route":"MEMORY_RECALL","memory":{"key":"favorite color"}}}""")
        val route = MicroPythonPlanValidator.validate(valid)
        assertTrue(route is MicroPythonRoute.MemoryRecall)
        assertTrue((route as MicroPythonRoute.MemoryRecall).key == "favorite color")
        val invalid = JSONObject("""{"ok":true,"plan":{"version":"0.2.0","route":"MEMORY_RECALL","memory":{"key":"x","sql":"DROP"}}}""")
        assertTrue(MicroPythonPlanValidator.validate(invalid) == MicroPythonRoute.AiFallback)
        val wrongType = JSONObject("""{"ok":true,"plan":{"version":"0.2.0","route":"MEMORY_RECALL","memory":{"key":123}}}""")
        assertTrue(MicroPythonPlanValidator.validate(wrongType) == MicroPythonRoute.AiFallback)
    }

    @Test fun acceptsConfirmedReminderPlanWithBoundedSlots() {
        val response = JSONObject("""{"ok":true,"plan":{"version":"0.2.0","route":"DEVICE_ACTION","action":{"id":"reminder_create","requires_confirmation":true,"parameters":{"title":"Call mom","when":"tomorrow at 7 pm"}}}}""")
        val route = MicroPythonPlanValidator.validate(response)
        assertTrue(route is MicroPythonRoute.DeviceAction)
        route as MicroPythonRoute.DeviceAction
        assertTrue(route.toolName == "set_reminder")
        assertTrue(route.arguments.getString("title") == "Call mom")
        assertTrue(route.arguments.getString("when") == "tomorrow at 7 pm")
    }

    @Test fun acceptsTimerOnlyWithinAllowedRange() {
        val valid = JSONObject("""{"ok":true,"plan":{"version":"0.2.0","route":"DEVICE_ACTION","action":{"id":"timer_create","requires_confirmation":true,"parameters":{"minutes":15,"label":"Tea"}}}}""")
        assertTrue(MicroPythonPlanValidator.validate(valid) is MicroPythonRoute.DeviceAction)
        val invalid = JSONObject("""{"ok":true,"plan":{"version":"0.2.0","route":"DEVICE_ACTION","action":{"id":"timer_create","requires_confirmation":true,"parameters":{"minutes":10081}}}}""")
        assertTrue(MicroPythonPlanValidator.validate(invalid) == MicroPythonRoute.AiFallback)
    }

    @Test fun rejectsActionWithoutConfirmationOrWithExtraFields() {
        val unconfirmed = JSONObject("""{"ok":true,"plan":{"version":"0.2.0","route":"DEVICE_ACTION","action":{"id":"alarm_create","requires_confirmation":false,"parameters":{"label":"Wake","when":"7 am"}}}}""")
        assertTrue(MicroPythonPlanValidator.validate(unconfirmed) == MicroPythonRoute.AiFallback)
        val extra = JSONObject("""{"ok":true,"plan":{"version":"0.2.0","route":"DEVICE_ACTION","action":{"id":"alarm_create","requires_confirmation":true,"parameters":{"label":"Wake","when":"7 am","sql":"DROP TABLE"}}}}""")
        assertTrue(MicroPythonPlanValidator.validate(extra) == MicroPythonRoute.AiFallback)
    }

    @Test fun rejectsStringInsteadOfNumericTimerMinutes() {
        val response = JSONObject("""{"ok":true,"plan":{"version":"0.2.0","route":"DEVICE_ACTION","action":{"id":"timer_create","requires_confirmation":true,"parameters":{"minutes":"15"}}}}""")
        assertTrue(MicroPythonPlanValidator.validate(response) == MicroPythonRoute.AiFallback)
    }
}
