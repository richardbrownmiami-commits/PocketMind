package com.pocketmind

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.support.v4.media.MediaBrowserCompat
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaControllerCompat
import android.support.v4.media.session.PlaybackStateCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.TimeoutCancellationException
import kotlin.coroutines.resume

/**
 * Connects to YMusic through its exported MediaLibraryService and controls its MediaSession.
 * No screen scraping or AccessibilityService is involved.
 */
object YMusicIntegration {
    private const val PACKAGE_NAME = "io.ymusic.android"
    private const val SERVICE_NAME = "io.ymusic.android.PlaybackService"

    // Activation is intentionally process-local: after PocketMind restarts, the user must reconnect.
    @Volatile private var activated = false

    suspend fun handle(context: Context, rawCommand: String): String? {
        val command = rawCommand.trim().lowercase()
        val action = when {
            Regex("^(connect|connect ymusic|check ymusic connection|test ymusic connection)$").matches(command) -> "connect"
            Regex("^(play|resume|start)( music)?$").matches(command) -> "play"
            Regex("^(pause|pause music|stop music)$").matches(command) -> "pause"
            Regex("^(next|next song|skip song)$").matches(command) -> "next"
            Regex("^(previous|previous song|back song)$").matches(command) -> "previous"
            Regex("^(now playing|what('s| is) playing|current song)$").matches(command) -> "status"
            else -> return null
        }

        if (action != "connect" && !activated) {
            return "YMusic is not activated in this PocketMind session. Run `connect ymusic` first; playback commands are blocked until that connection succeeds."
        }

        val appContext = context.applicationContext
        val serviceCheck = checkService(appContext)
        if (serviceCheck != null) {
            if (action != "connect") activated = false
            return serviceCheck
        }

        return try {
            withTimeout(10_000L) {
                connectAndRun(appContext, action)
            }
        } catch (_: TimeoutCancellationException) {
            activated = false
            "YMusic connection timed out. The package and service are present, but YMusic did not complete the MediaBrowser connection within 10 seconds. Open YMusic, start it once, and retry. If it still fails, its service may be unavailable or may reject external controllers."
        }
    }

    private fun checkService(context: Context): String? {
        val component = ComponentName(PACKAGE_NAME, SERVICE_NAME)
        val info = try {
            context.packageManager.getServiceInfo(component, 0)
        } catch (_: PackageManager.NameNotFoundException) {
            val packageInstalled = try {
                context.packageManager.getPackageInfo(PACKAGE_NAME, 0)
                true
            } catch (_: PackageManager.NameNotFoundException) {
                false
            }
            return if (!packageInstalled) {
                "YMusic connection failed: package io.ymusic.android is not installed or is not visible to PocketMind. Install/enable YMusic V4 and retry."
            } else {
                "YMusic connection failed: the installed app does not expose the expected service $SERVICE_NAME. This YMusic build may use a different service component."
            }
        } catch (error: Exception) {
            return "YMusic service check failed: ${error.javaClass.simpleName}: ${error.message ?: "no further details"}."
        }

        if (!info.enabled) return "YMusic connection failed: $SERVICE_NAME exists but is disabled."
        if (!info.exported) return "YMusic connection failed: $SERVICE_NAME is not exported, so PocketMind cannot connect to it."
        return null
    }

    private suspend fun connectAndRun(context: Context, action: String): String =
        suspendCancellableCoroutine { continuation ->
            lateinit var browser: MediaBrowserCompat
            var finished = false

            fun finish(value: String) {
                if (finished) return
                finished = true
                runCatching { browser.disconnect() }
                if (continuation.isActive) continuation.resume(value)
            }

            val callback = object : MediaBrowserCompat.ConnectionCallback() {
                override fun onConnected() {
                    activated = true
                    try {
                        val controller = MediaControllerCompat(context, browser.sessionToken)
                        val state = controller.playbackState
                        val metadata = controller.metadata
                        if (action == "connect") {
                            val available = mutableListOf<String>()
                            val actions = state?.actions ?: 0L
                            if ((actions and PlaybackStateCompat.ACTION_PLAY) != 0L ||
                                (actions and PlaybackStateCompat.ACTION_PLAY_PAUSE) != 0L) available += "play"
                            if ((actions and PlaybackStateCompat.ACTION_PAUSE) != 0L ||
                                (actions and PlaybackStateCompat.ACTION_PLAY_PAUSE) != 0L) available += "pause"
                            if ((actions and PlaybackStateCompat.ACTION_SKIP_TO_NEXT) != 0L) available += "next"
                            if ((actions and PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS) != 0L) available += "previous"

                            val title = metadata?.getString(MediaMetadataCompat.METADATA_KEY_TITLE)
                            val artist = metadata?.getString(MediaMetadataCompat.METADATA_KEY_ARTIST)
                            val playback = when (state?.state) {
                                PlaybackStateCompat.STATE_PLAYING -> "playing"
                                PlaybackStateCompat.STATE_BUFFERING -> "buffering"
                                PlaybackStateCompat.STATE_PAUSED -> "paused"
                                PlaybackStateCompat.STATE_STOPPED -> "stopped"
                                else -> "idle or unknown"
                            }
                            val track = if (title.isNullOrBlank()) "No track metadata was supplied" else
                                "Current track: $title" + if (artist.isNullOrBlank()) "" else " by $artist"
                            val controls = if (available.isEmpty()) "No transport actions are currently advertised by the session" else
                                "Advertised controls: ${available.joinToString(", ")}"
                            finish(
                                "YMusic connection successful.\n" +
                                    "Package: $PACKAGE_NAME\n" +
                                    "Service: $SERVICE_NAME (enabled and exported)\n" +
                                    "MediaSession: connected; session token obtained\n" +
                                    "Playback state: $playback\n" +
                                    "$track\n" +
                                    "$controls\n" +
                                    "PocketMind verified service access, session connection, and the metadata/state currently exposed. It has not tested playback commands."
                            )
                            return
                        }

                        val controls = controller.transportControls
                        when (action) {
                            "play" -> controls.play()
                            "pause" -> controls.pause()
                            "next" -> controls.skipToNext()
                            "previous" -> controls.skipToPrevious()
                            "status" -> {
                                val title = metadata?.getString(MediaMetadataCompat.METADATA_KEY_TITLE)
                                val artist = metadata?.getString(MediaMetadataCompat.METADATA_KEY_ARTIST)
                                val playback = when (state?.state) {
                                    PlaybackStateCompat.STATE_PLAYING, PlaybackStateCompat.STATE_BUFFERING -> "playing"
                                    PlaybackStateCompat.STATE_PAUSED -> "paused"
                                    else -> "not currently playing"
                                }
                                finish(if (title.isNullOrBlank()) "YMusic is $playback." else
                                    "YMusic is $playback: $title" + if (artist.isNullOrBlank()) "." else " by $artist.")
                                return
                            }
                        }
                        finish(when (action) {
                            "play" -> "Sent play command to YMusic."
                            "pause" -> "Sent pause command to YMusic."
                            "next" -> "Skipped to the next YMusic track."
                            else -> "Skipped to the previous YMusic track."
                        })
                    } catch (error: Exception) {
                        finish("YMusic service connected, but PocketMind could not read the session or complete the request: ${error.javaClass.simpleName}: ${error.message ?: "no further details"}.")
                    }
                }

                override fun onConnectionFailed() {
                    activated = false
                    finish(
                        "YMusic package and exported service were found, but MediaBrowser connection was rejected or failed. " +
                            "Possible causes: this YMusic build does not expose the legacy MediaBrowserCompat bridge, " +
                            "the service rejects external controllers, or the service failed during startup."
                    )
                }

                override fun onConnectionSuspended() {
                    activated = false
                    finish("YMusic MediaBrowser connection was suspended by the service or Android. The service was discovered, but the session connection was interrupted.")
                }
            }

            browser = MediaBrowserCompat(
                context,
                ComponentName(PACKAGE_NAME, SERVICE_NAME),
                callback,
                null
            )
            continuation.invokeOnCancellation { runCatching { browser.disconnect() } }
            try {
                browser.connect()
            } catch (error: Exception) {
                activated = false
                finish("YMusic MediaBrowser connection could not start: ${error.javaClass.simpleName}: ${error.message ?: "no further details"}.")
            }
        }
}
