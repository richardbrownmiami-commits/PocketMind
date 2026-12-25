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
 * Owns one persistent YMusic MediaBrowser/MediaController connection for the active
 * command group. Playback commands use that cached session; they do not reconnect.
 */
object YMusicIntegration {
    private const val PACKAGE_NAME = "io.ymusic.android"
    private const val SERVICE_NAME = "io.ymusic.android.PlaybackService"

    @Volatile private var activated = false
    @Volatile private var browser: MediaBrowserCompat? = null
    @Volatile private var controller: MediaControllerCompat? = null

    suspend fun handle(context: Context, rawCommand: String): String? {
        val command = rawCommand.trim().lowercase()
        val action = when {
            command in setOf("connect", "connect ymusic", "connect music", "connect y music", "activate ymusic") -> "connect"
            command in setOf("disconnect", "disconnect ymusic", "disconnect music", "disconnect y music") -> "disconnect"
            command in setOf("stop ymusic", "stop y music", "end ymusic") -> "stop_group"
            Regex("^(play|resume|start)( music)?$").matches(command) -> "play"
            Regex("^(pause|pause music)$").matches(command) -> "pause"
            Regex("^(stop music|stop playback)$").matches(command) -> "stop_playback"
            Regex("^(next|next song|skip song|skip to next)$").matches(command) -> "next"
            Regex("^(previous|previous song|back song|skip to previous)$").matches(command) -> "previous"
            Regex("^(now playing|what('s| is) playing|current song)$").matches(command) -> "status"
            else -> return null
        }

        val appContext = context.applicationContext
        if (action == "connect") return connectGroup(appContext)
        if (action == "disconnect") {
            deactivate(stopPlayback = false)
            return "YMusic command group disconnected. Music messages will now use normal chat handling."
        }
        if (action == "stop_group") {
            deactivate(stopPlayback = true)
            return "YMusic stopped and its command group deactivated. Music messages will now use normal chat handling."
        }

        // Inactive music-like messages are deliberately not claimed by this integration.
        // ChatViewModel will continue its normal local/AI routing.
        if (!activated) return null

        val activeController = controller ?: run {
            deactivate(stopPlayback = false)
            return null
        }

        return try {
            when (action) {
                "play" -> {
                    activeController.transportControls.play()
                    "Sent play command to YMusic."
                }
                "pause" -> {
                    activeController.transportControls.pause()
                    "Sent pause command to YMusic."
                }
                "stop_playback" -> {
                    activeController.transportControls.stop()
                    "Sent stop command to YMusic."
                }
                "next" -> {
                    activeController.transportControls.skipToNext()
                    "Skipped to the next YMusic track."
                }
                "previous" -> {
                    activeController.transportControls.skipToPrevious()
                    "Skipped to the previous YMusic track."
                }
                else -> currentStatus(activeController)
            }
        } catch (_: Exception) {
            // A dead cached session is dropped. This message is not consumed; normal chat handles it.
            deactivate(stopPlayback = false)
            null
        }
    }

    private fun deactivate(stopPlayback: Boolean) {
        val oldController = controller
        val oldBrowser = browser
        activated = false
        controller = null
        browser = null
        if (stopPlayback) runCatching { oldController?.transportControls?.stop() }
        runCatching { oldBrowser?.disconnect() }
    }

    private suspend fun connectGroup(context: Context): String {
        val serviceError = checkService(context)
        if (serviceError != null) return serviceError

        // Replace any stale session before creating the new persistent group connection.
        deactivate(stopPlayback = false)
        return try {
            withTimeout(10_000L) { connectAndKeep(context) }
        } catch (_: TimeoutCancellationException) {
            deactivate(stopPlayback = false)
            "YMusic connection timed out. Open YMusic once and retry."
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
                "YMusic is not installed or is not visible to PocketMind."
            } else {
                "This YMusic build does not expose the expected service $SERVICE_NAME."
            }
        } catch (error: Exception) {
            return "YMusic service check failed: ${error.javaClass.simpleName}: ${error.message ?: "no further details"}."
        }

        if (!info.enabled) return "YMusic service exists but is disabled."
        if (!info.exported) return "YMusic service is not exported, so PocketMind cannot connect."
        return null
    }

    private suspend fun connectAndKeep(context: Context): String =
        suspendCancellableCoroutine { continuation ->
            lateinit var newBrowser: MediaBrowserCompat
            var finished = false

            fun finish(value: String) {
                if (finished) return
                finished = true
                if (continuation.isActive) continuation.resume(value)
            }

            val callback = object : MediaBrowserCompat.ConnectionCallback() {
                override fun onConnected() {
                    try {
                        val newController = MediaControllerCompat(context, newBrowser.sessionToken)
                        val state = newController.playbackState
                        val metadata = newController.metadata
                        controller = newController
                        browser = newBrowser
                        activated = true

                        val actions = state?.actions ?: 0L
                        val available = mutableListOf<String>()
                        if ((actions and PlaybackStateCompat.ACTION_PLAY) != 0L ||
                            (actions and PlaybackStateCompat.ACTION_PLAY_PAUSE) != 0L) available += "play"
                        if ((actions and PlaybackStateCompat.ACTION_PAUSE) != 0L ||
                            (actions and PlaybackStateCompat.ACTION_PLAY_PAUSE) != 0L) available += "pause"
                        if ((actions and PlaybackStateCompat.ACTION_SKIP_TO_NEXT) != 0L) available += "next"
                        if ((actions and PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS) != 0L) available += "previous"

                        val title = metadata?.getString(MediaMetadataCompat.METADATA_KEY_TITLE)
                        val artist = metadata?.getString(MediaMetadataCompat.METADATA_KEY_ARTIST)
                        val track = if (title.isNullOrBlank()) "No track metadata currently supplied" else
                            "Current track: $title" + if (artist.isNullOrBlank()) "" else " by $artist"
                        val controls = if (available.isEmpty()) "No transport actions currently advertised" else
                            "Available controls: ${available.joinToString(", ")}"
                        finish(
                            "YMusic connected — command group active.\n" +
                                "$track\n$controls\n" +
                                "Playback commands will use this session without reconnecting each time. " +
                                "Use 'stop ymusic' or 'disconnect ymusic' to end the group."
                        )
                    } catch (error: Exception) {
                        activated = false
                        controller = null
                        browser = null
                        runCatching { newBrowser.disconnect() }
                        finish("YMusic session setup failed: ${error.javaClass.simpleName}: ${error.message ?: "no further details"}.")
                    }
                }

                override fun onConnectionFailed() {
                    if (browser === newBrowser) deactivate(stopPlayback = false)
                    runCatching { newBrowser.disconnect() }
                    finish("YMusic MediaSession connection failed. The command group was not activated.")
                }

                override fun onConnectionSuspended() {
                    if (browser === newBrowser) deactivate(stopPlayback = false)
                    finish("YMusic MediaSession connection was lost. The command group is now inactive.")
                }
            }

            newBrowser = MediaBrowserCompat(
                context,
                ComponentName(PACKAGE_NAME, SERVICE_NAME),
                callback,
                null
            )
            continuation.invokeOnCancellation {
                if (browser !== newBrowser) runCatching { newBrowser.disconnect() }
            }
            try {
                newBrowser.connect()
            } catch (error: Exception) {
                runCatching { newBrowser.disconnect() }
                finish("YMusic connection could not start: ${error.javaClass.simpleName}: ${error.message ?: "no further details"}.")
            }
        }

    private fun currentStatus(activeController: MediaControllerCompat): String {
        val metadata = activeController.metadata
        val state = activeController.playbackState
        val title = metadata?.getString(MediaMetadataCompat.METADATA_KEY_TITLE)
        val artist = metadata?.getString(MediaMetadataCompat.METADATA_KEY_ARTIST)
        val playback = when (state?.state) {
            PlaybackStateCompat.STATE_PLAYING, PlaybackStateCompat.STATE_BUFFERING -> "playing"
            PlaybackStateCompat.STATE_PAUSED -> "paused"
            else -> "not currently playing"
        }
        return if (title.isNullOrBlank()) "YMusic is $playback." else
            "YMusic is $playback: $title" + if (artist.isNullOrBlank()) "." else " by $artist."
    }
}
