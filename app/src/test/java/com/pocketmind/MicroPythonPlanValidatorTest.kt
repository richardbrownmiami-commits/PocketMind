package com.pocketmind

import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test

class MicroPythonPlanValidatorTest {
    @Test fun acceptsCanonicalSmsPlan() {
        val response = JSONObject("""{"ok":true,"plan":{"version":"0.2.0","route":"DEVICE_DATA","query":{"event_types":["sms"],"aggregation":"COUNT","limit":20,"time_hint":"today","actor":null,"source":null,"status":null}}}""")
        val route = MicroPythonPlanValidator.validate(response)
        assertTrue(route is MicroPythonRoute.DeviceData)
        assertTrue((route as MicroPythonRoute.DeviceData).intent.kind == LocalIntentKind.SMS)
        assertTrue(route.intent.action == LocalQueryAction.COUNT)
    }
    @Test fun rejectsUnknownEventType() {
        val response = JSONObject("""{"ok":true,"plan":{"version":"0.2.0","route":"DEVICE_DATA","query":{"event_types":["raw_sql"],"aggregation":"LIST","limit":20}}}""")
        assertTrue(MicroPythonPlanValidator.validate(response) == MicroPythonRoute.AiFallback)
    }
    @Test fun rejectsUnsupportedAggregation() {
        val response = JSONObject("""{"ok":true,"plan":{"version":"0.2.0","route":"DEVICE_DATA","query":{"event_types":["sms"],"aggregation":"DROP TABLE","limit":20}}}""")
        assertTrue(MicroPythonPlanValidator.validate(response) == MicroPythonRoute.AiFallback)
    }
}
