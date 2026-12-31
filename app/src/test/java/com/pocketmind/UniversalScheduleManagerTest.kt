package com.pocketmind

import org.junit.Assert.assertEquals
import org.junit.Test

class UniversalScheduleManagerTest {
    @Test fun sameTimeActivitiesUseThirtySecondSlots() {
        assertEquals(0L, UniversalScheduleManager.collisionOffsetMillis(0))
        assertEquals(30_000L, UniversalScheduleManager.collisionOffsetMillis(1))
        assertEquals(60_000L, UniversalScheduleManager.collisionOffsetMillis(2))
        assertEquals(90_000L, UniversalScheduleManager.collisionOffsetMillis(3))
    }

    @Test fun negativeCollisionCountDoesNotMoveAlarmEarlier() {
        assertEquals(0L, UniversalScheduleManager.collisionOffsetMillis(-1))
    }
}
