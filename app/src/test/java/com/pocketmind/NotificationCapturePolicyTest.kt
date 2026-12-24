package com.pocketmind

import com.pocketmind.attention.NotificationCapturePolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationCapturePolicyTest {
    @Test fun excludesMessageAndCallNotifications() {
        assertFalse(NotificationCapturePolicy.shouldCapture("msg", false, false))
        assertFalse(NotificationCapturePolicy.shouldCapture("call", false, false))
        assertFalse(NotificationCapturePolicy.shouldCapture(null, true, false))
    }

    @Test fun excludesMediaControlsAndOngoingMediaPlayback() {
        assertFalse(NotificationCapturePolicy.shouldCapture("transport", false, true))
        assertFalse(NotificationCapturePolicy.shouldCapture("service", false, true, true))
    }

    @Test fun retainsOrdinaryUsefulNotificationsIncludingNonMediaOngoingOnes() {
        assertTrue(NotificationCapturePolicy.shouldCapture("email", false, false, false))
        assertTrue(NotificationCapturePolicy.shouldCapture("service", false, false))
        assertTrue(NotificationCapturePolicy.shouldCapture(null, false, false, false))
    }

    @Test fun mediaSessionAloneDoesNotSuppressNonOngoingNotification() {
        assertTrue(NotificationCapturePolicy.shouldCapture("service", false, true))
    }
}
