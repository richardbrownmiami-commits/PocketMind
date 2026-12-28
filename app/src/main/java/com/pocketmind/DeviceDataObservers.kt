package com.pocketmind

import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.CallLog
import android.provider.Telephony
import android.content.pm.PackageManager

/** Debounced SMS/call provider observer. */
class DeviceDataObservers(private val context: Context, private val onChanged: () -> Unit) {
    private val handler = Handler(Looper.getMainLooper())
    private val pending = Runnable { onChanged() }
    private val observers = mutableListOf<ContentObserver>()

    fun register() {
        unregister()
        fun registerUri(uri: Uri) {
            val observer = object : ContentObserver(handler) {
                override fun onChange(selfChange: Boolean, changedUri: Uri?) {
                    handler.removeCallbacks(pending)
                    handler.postDelayed(pending, 2_000L)
                }
            }
            runCatching { context.contentResolver.registerContentObserver(uri, true, observer); observers += observer }
        }
        if (context.checkSelfPermission(android.Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED) registerUri(Telephony.Sms.CONTENT_URI)
        if (context.checkSelfPermission(android.Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED) registerUri(CallLog.Calls.CONTENT_URI)
    }

    fun unregister() {
        handler.removeCallbacks(pending)
        observers.forEach { runCatching { context.contentResolver.unregisterContentObserver(it) } }
        observers.clear()
    }
}
