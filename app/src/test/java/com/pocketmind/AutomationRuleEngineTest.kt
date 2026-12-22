package com.pocketmind

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutomationRuleEngineTest {
    @Test fun noBatteryThresholdAlwaysPasses() {
        assertTrue(AutomationAlarmScheduler.batteryConditionMet(null, 0))
        assertTrue(AutomationAlarmScheduler.batteryConditionMet(87, 0))
    }

    @Test fun onMatchAndOnceSchedulesDoNotRepeat() {
        assertFalse(AutomationAlarmScheduler.shouldReschedule("On match"))
        assertFalse(AutomationAlarmScheduler.shouldReschedule("Once"))
        assertTrue(AutomationAlarmScheduler.shouldReschedule("Daily"))
        assertTrue(AutomationAlarmScheduler.shouldReschedule("Weekdays"))
        assertTrue(AutomationAlarmScheduler.shouldReschedule("Custom"))
    }

    @Test fun batteryThresholdRequiresKnownLevelBelowLimit() {
        assertFalse(AutomationAlarmScheduler.batteryConditionMet(null, 20))
        assertFalse(AutomationAlarmScheduler.batteryConditionMet(20, 20))
        assertFalse(AutomationAlarmScheduler.batteryConditionMet(45, 20))
        assertTrue(AutomationAlarmScheduler.batteryConditionMet(19, 20))
    }
}
