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
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * The single serialized entry point to Chaquopy. Python starts lazily and every
 * invocation is bounded. Workbook operations share this executor so concurrent
 * captures and reads cannot race the XLSX file.
 */
internal object ChaquopyRuntime {
    private val executor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "PocketMind-Python").apply { isDaemon = true }
    }

    private suspend fun <T> invoke(context: Context, action: (Python) -> T): T =
        withTimeout(15_000L) {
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
                continuation.invokeOnCancellation { task.cancel(true) }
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

    /**
     * Invoke a workbook_store operation on the same serialized Python executor used by
     * the planner. Initialization is guaranteed before every operation, so capture,
     * queries, and chat persistence all address the same app-private XLSX file.
     */
    suspend fun workbookCall(context: Context, operation: String, vararg arguments: Any): String =
        invoke(context) { python ->
            val workbook = File(context.applicationContext.filesDir, "pocketmind.xlsx")
            val store = python.getModule("workbook_store")
            val initialized = JSONObject(store.callAttr("initialize", workbook.absolutePath).toString())
            check(initialized.optBoolean("ok")) { "Workbook initialization failed" }
            store.callAttr(operation, workbook.absolutePath, *arguments).toString()
        }

    /** Inspect the live XLSX event store; diagnostics return counts, never event content. */
    suspend fun doctorRun(context: Context): JSONObject = invoke(context) { python ->
        val app = context.applicationContext
        val workbook = File(app.filesDir, "pocketmind.xlsx")
        val store = python.getModule("workbook_store")
        val initialized = JSONObject(store.callAttr("initialize", workbook.absolutePath).toString())
        check(initialized.optBoolean("ok")) { "Workbook initialization failed" }
        val raw = python.getModule("chaquopy_probe")
            .callAttr("doctor", workbook.absolutePath).toString()
        JSONObject(raw)
    }

    /**
     * On-device first-gate test for the Python SQLite runtime used by the separate
     * reasoning/brain database. This temporary probe is not the event store.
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
