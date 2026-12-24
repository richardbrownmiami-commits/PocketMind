package com.pocketmind

import com.pocketmind.attention.NotificationCapturePolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationCapturePolicyTest {
    @Test fun excludesMessageAndCallNotifications() {
        assertFalse(NotificationCapturePolicy.shouldCapture("msg", false, false, false))
        assertFalse(NotificationCapturePolicy.shouldCapture("call", false, false, true))
        assertFalse(NotificationCapturePolicy.shouldCapture(null, true, false, false))
    }

    @Test fun excludesMediaControlsAndOngoingMediaPlayback() {
        assertFalse(NotificationCapturePolicy.shouldCapture("transport", false, true, true))
        assertFalse(NotificationCapturePolicy.shouldCapture("service", false, true, true))
    }

    @Test fun retainsOrdinaryUsefulNotificationsIncludingNonMediaOngoingOnes() {
        assertTrue(NotificationCapturePolicy.shouldCapture("email", false, false, false))
        assertTrue(NotificationCapturePolicy.shouldCapture("service", false, false, true))
        assertTrue(NotificationCapturePolicy.shouldCapture(null, false, false, false))
    }

    @Test fun mediaSessionAloneDoesNotSuppressNonOngoingNotification() {
        assertTrue(NotificationCapturePolicy.shouldCapture("service", false, true, false))
    }
}
