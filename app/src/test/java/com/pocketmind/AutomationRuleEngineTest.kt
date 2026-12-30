package com.pocketmind

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutomationRuleEngineTest {
    @Test fun noBatteryThresholdAlwaysPasses() {
        assertTrue(AutomationAlarmScheduler.batteryConditionMet(null, 0))
        assertTrue(AutomationAlarmScheduler.batteryConditionMet(87, 0))
    }

    @Test fun onceSchedulesAreRestoredAfterRebootButOnMatchRulesAreNotScheduled() {
        assertFalse(AutomationAlarmScheduler.shouldSchedule("On match"))
        assertTrue(AutomationAlarmScheduler.shouldSchedule("Once"))
        assertTrue(AutomationAlarmScheduler.shouldSchedule("Daily"))
        assertTrue(AutomationAlarmScheduler.shouldSchedule("Weekdays"))
        assertTrue(AutomationAlarmScheduler.shouldSchedule("Custom"))
    }

    @Test fun batteryThresholdRequiresKnownLevelBelowLimit() {
        assertFalse(AutomationAlarmScheduler.batteryConditionMet(null, 20))
        assertFalse(AutomationAlarmScheduler.batteryConditionMet(20, 20))
        assertFalse(AutomationAlarmScheduler.batteryConditionMet(45, 20))
        assertTrue(AutomationAlarmScheduler.batteryConditionMet(19, 20))
    }
}
