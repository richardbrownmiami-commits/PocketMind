package com.pocketmind

import android.content.Context
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.Future
import com.pocketmind.data.PocketMindDatabase
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * The single serialized entry point to Chaquopy. Python starts lazily and every
 * invocation is bounded by the three-second API deadline.
 */
internal object ChaquopyRuntime {
    private val executor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "PocketMind-Python").apply { isDaemon = true }
    }

    private suspend fun <T> invoke(context: Context, action: (Python) -> T): T =
        withTimeout(3_000L) {
            suspendCancellableCoroutine { continuation ->
                val task: Future<*> = executor.submit {
                    try {
                        if (!Python.isStarted()) {
                            Python.start(AndroidPlatform(context.applicationContext))
                        }
                        val result = action(Python.getInstance())
                        if (continuation.isActive) continuation.resume(result)
                    } catch (error: Throwable) {
                        if (continuation.isActive) continuation.resumeWithException(error)
                    }
                }
                // withTimeout cancels this continuation at the deadline. Interrupt
                // queued/running work so an expired request does not execute later.
                continuation.invokeOnCancellation {
                    task.cancel(true)
                }
            }
        }

    suspend fun plan(context: Context, text: String, previous: JSONObject?): JSONObject =
        invoke(context) { python ->
            val request = JSONObject()
                .put("text", text)
                .put("context", previous ?: JSONObject.NULL)
            val raw = python.getModule("pocketmind_engine")
                .callAttr("process_line", request.toString()).toString()
            val response = JSONObject(raw)
            check(response.optBoolean("ok")) {
                response.optString("error", "Python planner returned an invalid response")
            }
            response
        }

    /** Run live data diagnostics; Python returns counts and never message content. */
    suspend fun doctorRun(context: Context): JSONObject = invoke(context) { python ->
        val app = context.applicationContext
        PocketMindDatabase.get(app).openHelper.writableDatabase
        val brainDirectory = File(app.filesDir, "pocketmind-brain")
        check(brainDirectory.exists() || brainDirectory.mkdirs()) { "Cannot create private brain database directory" }
        val capture = app.getDatabasePath("pocketmind.db")
        check(capture.isFile) { "Room capture database is not available yet" }
        val brain = File(brainDirectory, "brain.db")
        val raw = python.getModule("chaquopy_probe")
            .callAttr("doctor", capture.absolutePath, brain.absolutePath).toString()
        JSONObject(raw)
    }

    /**
     * On-device first-gate test: import the required standard modules, ATTACH a
     * read-only capture database to brain.db, and verify query_only semantics.
     */
    suspend fun sqliteProbe(context: Context): JSONObject {
        val directory = File(context.cacheDir, "pocketmind-chaquopy-probe")
        check(directory.exists() || directory.mkdirs()) { "Cannot create private self-test directory" }
        val capture = File(directory, "capture.db")
        val brain = File(directory, "brain.db")
        capture.delete()
        brain.delete()
        return try {
            invoke(context) { python ->
                val raw = python.getModule("chaquopy_probe")
                    .callAttr("run", capture.absolutePath, brain.absolutePath).toString()
                JSONObject(raw)
            }
        } finally {
            capture.delete()
            brain.delete()
            directory.delete()
        }
    }
}
