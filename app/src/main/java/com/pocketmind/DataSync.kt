package com.pocketmind

import android.Manifest
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.provider.CallLog
import android.provider.ContactsContract
import android.provider.Telephony
import com.pocketmind.data.CallEntity
import com.pocketmind.attention.AttentionCandidateRecorder
import com.pocketmind.data.PocketMindDao
import com.pocketmind.data.SmsEntity
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.time.Clock
import java.util.HashMap

data class SyncPermissionState(
    val readSms: Boolean,
    val receiveSms: Boolean,
    val readCalls: Boolean,
    val readContacts: Boolean
)

data class SyncResult(
    val smsImported: Int,
    val callsImported: Int,
    val smsTotal: Int,
    val callsTotal: Int,
    val contactsResolved: Int,
    val errors: List<String>,
    val startedAt: Long,
    val finishedAt: Long,
    val permissionState: SyncPermissionState
) {
    fun toJson(): String = JSONObject()
        .put("smsImported", smsImported).put("callsImported", callsImported)
        .put("smsTotal", smsTotal).put("callsTotal", callsTotal)
        .put("contactsResolved", contactsResolved).put("errors", JSONArray(errors))
        .put("startedAt", startedAt).put("finishedAt", finishedAt)
        .put("permissionState", JSONObject()
            .put("readSms", permissionState.readSms).put("receiveSms", permissionState.receiveSms)
            .put("readCalls", permissionState.readCalls).put("readContacts", permissionState.readContacts))
        .toString()

    companion object {
        fun fromJson(value: String?): SyncResult? = runCatching {
            val json = JSONObject(value ?: return null)
            val permissions = json.getJSONObject("permissionState")
            val errors = json.getJSONArray("errors")
            SyncResult(json.optInt("smsImported"), json.optInt("callsImported"),
                json.optInt("smsTotal"), json.optInt("callsTotal"), json.optInt("contactsResolved"),
                (0 until errors.length()).map { errors.optString(it) },
                json.optLong("startedAt"), json.optLong("finishedAt"),
                SyncPermissionState(permissions.optBoolean("readSms"), permissions.optBoolean("receiveSms"),
                    permissions.optBoolean("readCalls"), permissions.optBoolean("readContacts")))
        }.getOrNull()
    }
}

/** Injectable provider boundary: tests can return MatrixCursor instances without a device. */
interface DeviceContentSource {
    fun hasPermission(permission: String): Boolean
    fun query(uri: Uri, projection: Array<String>, args: Bundle): Cursor?
    fun lookupContact(number: String): String?
}

class AndroidDeviceContentSource(private val context: Context) : DeviceContentSource {
    override fun hasPermission(permission: String): Boolean =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    override fun query(uri: Uri, projection: Array<String>, args: Bundle): Cursor? =
        context.contentResolver.query(uri, projection, args, null)

    override fun lookupContact(number: String): String? {
        val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        return context.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null)
            ?.use { cursor ->
                val index = cursor.getColumnIndex(ContactsContract.PhoneLookup.DISPLAY_NAME)
                if (index >= 0 && cursor.moveToFirst() && !cursor.isNull(index)) cursor.getString(index) else null
            }
    }
}

/** Bounded, idempotent synchronizer for the Android SMS and call-log providers. */
class DataSync(
    private val context: Context,
    private val dao: PocketMindDao,
    private val clock: Clock = Clock.systemDefaultZone(),
    private val preferences: SharedPreferences = context.getSharedPreferences("device_sync", Context.MODE_PRIVATE),
    private val source: DeviceContentSource = AndroidDeviceContentSource(context)
) {
    suspend fun sync(reason: String, force: Boolean = false, limit: Int = MAX_ROWS): SyncResult = globalMutex.withLock {
        require(limit in 1..MAX_ROWS) { "Sync limit must be between 1 and $MAX_ROWS" }
        val now = clock.millis()
        val previousAt = preferences.getLong("lastSyncAt", 0L)
        val previousLimit = preferences.getInt("lastSyncLimit", MAX_ROWS)
        if (!force && previousAt > 0L && previousLimit == limit && now - previousAt < THROTTLE_MS) {
            SyncResult.fromJson(preferences.getString("last_sync", null))?.let { return@withLock it }
        }
        val started = clock.millis()
        val errors = mutableListOf<String>()
        fun granted(permission: String): Boolean = try { source.hasPermission(permission) }
        catch (_: SecurityException) { errors += "Permission check failed: $permission"; false }
        catch (_: Exception) { errors += "Permission check failed: $permission"; false }
        val permissions = SyncPermissionState(
            granted(Manifest.permission.READ_SMS),
            granted(Manifest.permission.RECEIVE_SMS),
            granted(Manifest.permission.READ_CALL_LOG),
            granted(Manifest.permission.READ_CONTACTS)
        )
        var smsImported = 0
        var callsImported = 0
        val contacts = HashMap<String, String?>()
        fun contact(number: String): String? {
            if (!permissions.readContacts || number.isBlank()) return null
            if (!contacts.containsKey(number)) {
                contacts[number] = try { source.lookupContact(number)?.let { CaptureSanitizer.safeText(it, 120) } }
                catch (e: SecurityException) { errors += "Contacts: permission READ_CONTACTS not granted"; null }
                catch (e: IllegalArgumentException) { errors += "Contacts: provider rejected lookup"; null }
                catch (e: Exception) { errors += "Contacts: lookup failed: ${e.javaClass.simpleName}"; null }
            }
            return contacts[number]
        }

        if (permissions.readSms) {
            try {
                val args = Bundle().apply {
                    putStringArray(android.content.ContentResolver.QUERY_ARG_SORT_COLUMNS, arrayOf(Telephony.Sms.DATE))
                    putInt(android.content.ContentResolver.QUERY_ARG_SORT_DIRECTION, android.content.ContentResolver.QUERY_SORT_DIRECTION_DESCENDING)
                    putInt(android.content.ContentResolver.QUERY_ARG_LIMIT, limit)
                }
                val projection = arrayOf(Telephony.Sms._ID, Telephony.Sms.ADDRESS, Telephony.Sms.BODY,
                    Telephony.Sms.DATE, Telephony.Sms.TYPE, Telephony.Sms.READ)
                val cursor = source.query(Telephony.Sms.CONTENT_URI, projection, args)
                if (cursor == null) errors += "SMS: provider returned no cursor"
                else cursor.use { rows ->
                    val address = rows.getColumnIndex(Telephony.Sms.ADDRESS)
                    val body = rows.getColumnIndex(Telephony.Sms.BODY)
                    val date = rows.getColumnIndex(Telephony.Sms.DATE)
                    val type = rows.getColumnIndex(Telephony.Sms.TYPE)
                    val read = rows.getColumnIndex(Telephony.Sms.READ)
                    if (address < 0 || body < 0 || date < 0) errors += "SMS: provider missing required columns"
                    else while (rows.moveToNext()) {
                        val number = if (rows.isNull(address)) "" else rows.getString(address).orEmpty()
                        val safeBody = CaptureSanitizer.safeText(if (rows.isNull(body)) "" else rows.getString(body), 4000)
                        val received = if (rows.isNull(date)) 0L else rows.getLong(date)
                        val providerRead = if (read >= 0 && !rows.isNull(read)) rows.getInt(read) != 0 else null
                        if (number.isNotBlank() && safeBody.isNotBlank() && !dao.hasSms(number, received, safeBody)) {
                            val sms = SmsEntity(address = number.take(200), contactName = contact(number), body = safeBody, receivedAt = received,
                                messageType = if (type >= 0 && !rows.isNull(type)) rows.getInt(type) else 1,
                                isRead = providerRead ?: false)
                            val insertedId = dao.insertSms(sms)
                            if (insertedId > 0L) {
                                AttentionCandidateRecorder.recordSms(dao, sms.copy(id = insertedId))
                                smsImported++
                            }
                        } else if (number.isNotBlank() && received > 0L) {
                            val stored = dao.findSmsByAddressAndDate(number, received)
                            if (stored != null) {
                                var updated: SmsEntity = stored
                                // Sync Android's read promotion, but never undo a local mark-as-read.
                                if (providerRead == true && !stored.isRead) updated = updated.copy(isRead = true)
                                if (updated.contactName == null) {
                                    contact(number)?.let { resolved ->
                                        updated = updated.copy(contactName = resolved)
                                        contacts[number] = resolved
                                    }
                                }
                                if (updated != stored) dao.updateSms(updated)
                                if (updated.messageType == Telephony.Sms.MESSAGE_TYPE_INBOX &&
                                    !updated.contactName.isNullOrBlank()
                                ) AttentionCandidateRecorder.recordSms(dao, updated)
                            }
                        }
                    }
                }
            } catch (_: SecurityException) { errors += "SMS: permission READ_SMS not granted" }
            catch (_: IllegalArgumentException) { errors += "SMS: provider rejected query" }
            catch (e: Exception) { errors += "SMS: import failed: ${e.javaClass.simpleName}" }
        } else errors += "SMS: permission READ_SMS not granted"

        if (permissions.readCalls) {
            try {
                val args = Bundle().apply {
                    putStringArray(android.content.ContentResolver.QUERY_ARG_SORT_COLUMNS, arrayOf(CallLog.Calls.DATE))
                    putInt(android.content.ContentResolver.QUERY_ARG_SORT_DIRECTION, android.content.ContentResolver.QUERY_SORT_DIRECTION_DESCENDING)
                    putInt(android.content.ContentResolver.QUERY_ARG_LIMIT, limit)
                }
                val projection = arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.CACHED_NAME, CallLog.Calls.DATE,
                    CallLog.Calls.DURATION, CallLog.Calls.TYPE)
                val cursor = source.query(CallLog.Calls.CONTENT_URI, projection, args)
                if (cursor == null) errors += "Calls: provider returned no cursor"
                else cursor.use { rows ->
                    val number = rows.getColumnIndex(CallLog.Calls.NUMBER)
                    val cachedName = rows.getColumnIndex(CallLog.Calls.CACHED_NAME)
                    val date = rows.getColumnIndex(CallLog.Calls.DATE)
                    val duration = rows.getColumnIndex(CallLog.Calls.DURATION)
                    val type = rows.getColumnIndex(CallLog.Calls.TYPE)
                    if (number < 0 || date < 0) errors += "Calls: provider missing required columns"
                    else while (rows.moveToNext()) {
                        val phone = if (rows.isNull(number)) "" else rows.getString(number).orEmpty()
                        val calledAt = if (rows.isNull(date)) 0L else rows.getLong(date)
                        val cached = if (cachedName >= 0 && !rows.isNull(cachedName))
                            CaptureSanitizer.safeText(rows.getString(cachedName), 120).takeIf(String::isNotBlank) else null
                        if (phone.isNotBlank() && !dao.hasCall(phone, calledAt)) {
                            val importedType = if (type >= 0 && !rows.isNull(type)) rows.getInt(type) else 0
                            val importedContact = cached ?: contact(phone)
                            val call = CallEntity(number = phone.take(80), contactName = importedContact, date = calledAt,
                                durationSeconds = if (duration >= 0 && !rows.isNull(duration)) rows.getLong(duration).coerceAtLeast(0) else 0L,
                                callType = importedType)
                            val insertedId = dao.insertCall(call)
                            if (insertedId > 0L) {
                                AttentionCandidateRecorder.recordMissedCall(dao, call.copy(id = insertedId), clock.millis())
                                callsImported++
                            }
                            // Only evaluate newly imported, recent calls; never replay old call-log history.
                            if (calledAt >= clock.millis() - 120_000L && calledAt <= clock.millis() + 60_000L) {
                                val callTypeName = when (importedType) {
                                    CallLog.Calls.INCOMING_TYPE -> "Incoming"
                                    CallLog.Calls.MISSED_TYPE -> "Missed"
                                    CallLog.Calls.OUTGOING_TYPE -> "Outgoing"
                                    else -> "Other"
                                }
                                AutomationEventMatcher.process(context, AutomationMatchEvent(
                                    source = "Calls", senderName = importedContact.orEmpty(), contactName = importedContact.orEmpty(),
                                    number = phone, callType = callTypeName, timestamp = calledAt
                                ))
                            }
                        } else if (phone.isNotBlank() && calledAt > 0L) {
                            val stored = dao.findCallByNumberAndDate(phone, calledAt)
                            if (stored != null && stored.contactName == null) (cached ?: contact(phone))?.let {
                                dao.updateCall(stored.copy(contactName = it))
                            }
                        }
                    }
                }
            } catch (_: SecurityException) { errors += "Calls: permission READ_CALL_LOG not granted" }
            catch (_: IllegalArgumentException) { errors += "Calls: provider rejected query" }
            catch (e: Exception) { errors += "Calls: import failed: ${e.javaClass.simpleName}" }
        } else errors += "Calls: permission READ_CALL_LOG not granted"

        val result = SyncResult(smsImported, callsImported, runCatching { dao.countSms() }.getOrDefault(0),
            runCatching { dao.countCalls() }.getOrDefault(0), contacts.values.count { !it.isNullOrBlank() },
            errors.distinct(), started, clock.millis(), permissions)
        preferences.edit().putString("last_sync", result.toJson()).putLong("lastSyncAt", result.finishedAt)
            .putInt("lastSyncLimit", limit).putString("lastSyncReason", reason.take(80)).apply()
        result
    }

    fun lastResult(): SyncResult? = SyncResult.fromJson(preferences.getString("last_sync", null))
    fun lastSyncAt(): Long = preferences.getLong("lastSyncAt", 0L)

    companion object {
        private val globalMutex = Mutex()
        const val MAX_ROWS = 300
        const val THROTTLE_MS = 60_000L
    }
}
