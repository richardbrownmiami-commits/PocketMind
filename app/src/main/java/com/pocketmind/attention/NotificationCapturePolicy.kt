package com.pocketmind.attention

/**
 * Keeps transient communication and media controls out of the durable notification inbox.
 * Message and call content remains available through the app's dedicated SMS/call capture paths.
 */
object NotificationCapturePolicy {
    fun shouldCapture(
        category: String?,
        isMessagingStyle: Boolean,
        hasMediaSession: Boolean
    ): Boolean {
        if (isMessagingStyle || hasMediaSession) return false
        return when (category) {
            "msg", "call", "transport" -> false
            else -> true
        }
    }
}
