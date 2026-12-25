package com.pocketmind

import android.content.ComponentName
import android.content.Context
import android.support.v4.media.MediaBrowserCompat
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaControllerCompat
import android.support.v4.media.session.PlaybackStateCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.TimeoutCancellationException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Controls an installed YMusic V4 instance through its exported MediaLibraryService.
 * Uses the legacy MediaBrowserCompat bridge supported by Media3 MediaLibraryService.
 * No screen scraping or AccessibilityService is involved.
 */
object YMusicIntegration {
    private const val PACKAGE_NAME = "io.ymusic.android"
    private const val SERVICE_NAME = "io.ymusic.android.PlaybackService"

    suspend fun handle(context: Context, rawCommand: String): String? {
        val command = rawCommand.trim().lowercase()
        val action = when {
            Regex("^(play|resume|start)( music)?$").matches(command) -> "play"
            Regex("^(pause|pause music|stop music)$").matches(command) -> "pause"
            Regex("^(next|next song|skip song)$").matches(command) -> "next"
            Regex("^(previous|previous song|back song)$").matches(command) -> "previous"
            Regex("^(now playing|what('s| is) playing|current song)$").matches(command) -> "status"
            else -> return null
        }

        return try {
            withTimeout(7_000L) {
                connectAndRun(context.applicationContext, action)
            }
        } catch (_: TimeoutCancellationException) {
            "YMusic did not respond in time. Open YMusic once and try again."
        }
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
                    try {
                        val token = browser.sessionToken
                        val controller = MediaControllerCompat(context, token)
                        val controls = controller.transportControls
                        when (action) {
                            "play" -> controls.play()
                            "pause" -> controls.pause()
                            "next" -> controls.skipToNext()
                            "previous" -> controls.skipToPrevious()
                            "status" -> {
                                val title = controller.metadata?.getString(MediaMetadataCompat.METADATA_KEY_TITLE)
                                val artist = controller.metadata?.getString(MediaMetadataCompat.METADATA_KEY_ARTIST)
                                val state = when (controller.playbackState?.state) {
                                    PlaybackStateCompat.STATE_PLAYING, PlaybackStateCompat.STATE_BUFFERING -> "playing"
                                    PlaybackStateCompat.STATE_PAUSED -> "paused"
                                    else -> "not currently playing"
                                }
                                finish(if (title.isNullOrBlank()) "YMusic is $state." else "YMusic is $state: $title" + (if (artist.isNullOrBlank()) "." else " by $artist."))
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
                        finish("Connected to YMusic, but couldn't issue the command: ${error.message ?: "unknown error"}.")
                    }
                }

                override fun onConnectionFailed() {
                    finish("Couldn't connect to YMusic. Check that YMusic V4 is installed and updated.")
                }

                override fun onConnectionSuspended() {
                    finish("The YMusic connection was interrupted. Please try again.")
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
                finish("Couldn't connect to YMusic: ${error.message ?: "connection error"}.")
            }
        }
}
