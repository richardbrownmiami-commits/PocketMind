package com.pocketmind

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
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
 * command group. Local tracks are discovered through YMusic's own lib_songs browse node;
 * online search is used only when no local item matches.
 */
object YMusicIntegration {
    private const val PACKAGE_NAME = "io.ymusic.android"
    private const val SERVICE_NAME = "io.ymusic.android.PlaybackService"
    private const val LOCAL_SONGS_ID = "lib_songs"

    @Volatile private var activated = false
    @Volatile private var browser: MediaBrowserCompat? = null
    @Volatile private var controller: MediaControllerCompat? = null

    suspend fun handle(context: Context, rawCommand: String): String? {
        val command = rawCommand.trim()
        val normalized = command.lowercase()
        val playMatch = Regex("^(?:play|play music)\\s+(.+)$", RegexOption.IGNORE_CASE).matchEntire(command)
        val localPlayMatch = Regex("^(?:play|play music)\\s+(?:saved|local|downloaded)\\s+(.+)$", RegexOption.IGNORE_CASE).matchEntire(command)
        val action = when {
            normalized in setOf("connect", "connect ymusic", "connect music", "connect y music", "activate ymusic") -> "connect"
            normalized in setOf("disconnect", "disconnect ymusic", "disconnect music", "disconnect y music") -> "disconnect"
            normalized in setOf("stop ymusic", "stop y music", "end ymusic") -> "stop_group"
            localPlayMatch != null -> "play_local"
            playMatch != null -> "play_query"
            Regex("^(play|resume|start)( music)?$", RegexOption.IGNORE_CASE).matches(command) -> "play"
            Regex("^(pause|pause music)$", RegexOption.IGNORE_CASE).matches(command) -> "pause"
            Regex("^(stop music|stop playback)$", RegexOption.IGNORE_CASE).matches(command) -> "stop_playback"
            Regex("^(next|next song|skip song|skip to next)$", RegexOption.IGNORE_CASE).matches(command) -> "next"
            Regex("^(previous|previous song|back song|skip to previous)$", RegexOption.IGNORE_CASE).matches(command) -> "previous"
            Regex("^(now playing|what('s| is) playing|current song)$", RegexOption.IGNORE_CASE).matches(command) -> "status"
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
        if (!activated) return null

        val activeController = controller ?: run {
            deactivate(stopPlayback = false)
            return null
        }
        val activeBrowser = browser ?: run {
            deactivate(stopPlayback = false)
            return null
        }

        return try {
            when (action) {
                "play_query" -> playNamedMedia(activeBrowser, activeController, playMatch!!.groupValues[1], localOnly = false)
                "play_local" -> playNamedMedia(activeBrowser, activeController, localPlayMatch!!.groupValues[1], localOnly = true)
                "play" -> {
                    activeController.transportControls.play()
                    "Resumed YMusic playback."
                }
                "pause" -> {
                    activeController.transportControls.pause()
                    "Paused YMusic playback."
                }
                "stop_playback" -> {
                    activeController.transportControls.stop()
                    "Stopped YMusic playback."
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
        } catch (error: Exception) {
            "YMusic command failed: ${error.message ?: error.javaClass.simpleName}."
        }
    }

    private suspend fun playNamedMedia(
        activeBrowser: MediaBrowserCompat,
        activeController: MediaControllerCompat,
        query: String,
        localOnly: Boolean
    ): String {
        val requested = query.trim()
        if (requested.isBlank()) return "Please specify a song or video title."
        val oldTitle = activeController.metadata?.getString(MediaMetadataCompat.METADATA_KEY_TITLE).orEmpty()
        val localItem = findLocalItem(activeBrowser, requested)
        if (localItem != null) {
            activeController.transportControls.playFromMediaId(localItem.mediaId!!, Bundle())
            val title = awaitTrackTitle(activeController, requested, oldTitle)
            return if (title != null) "Playing $title from your saved downloads."
            else "YMusic accepted the saved item, but playback could not be confirmed."
        }
        if (localOnly) return "No matching media found in your saved downloads."

        activeController.transportControls.playFromSearch(requested, Bundle())
        val title = awaitTrackTitle(activeController, requested, oldTitle)
        return if (title != null) "Playing $title online from YMusic."
        else "YMusic couldn't find or start a matching online result. Check your connection and try again."
    }

    private suspend fun findLocalItem(activeBrowser: MediaBrowserCompat, query: String): MediaBrowserCompat.MediaItem? =
        try {
            withTimeout(8_000L) {
            suspendCancellableCoroutine { continuation ->
                lateinit var callback: MediaBrowserCompat.SubscriptionCallback
                var completed = false
                fun finish(item: MediaBrowserCompat.MediaItem?) {
                    if (completed) return
                    completed = true
                    runCatching { activeBrowser.unsubscribe(LOCAL_SONGS_ID, callback) }
                    if (continuation.isActive) continuation.resume(item)
                }
                callback = object : MediaBrowserCompat.SubscriptionCallback() {
                    override fun onChildrenLoaded(parentId: String, children: List<MediaBrowserCompat.MediaItem>) {
                        val terms = query.normalizedTerms()
                        val match = children.firstOrNull { item ->
                            val title = item.description.title?.toString().orEmpty()
                            val subtitle = item.description.subtitle?.toString().orEmpty()
                            val searchable = "$title $subtitle".lowercase()
                            terms.isNotEmpty() && terms.all { it in searchable }
                        }
                        finish(match)
                    }

                    override fun onError(parentId: String) = finish(null)
                }
                continuation.invokeOnCancellation {
                    runCatching { activeBrowser.unsubscribe(LOCAL_SONGS_ID, callback) }
                }
                try {
                    activeBrowser.subscribe(LOCAL_SONGS_ID, callback)
                } catch (_: Exception) {
                    finish(null)
                }
            }
        }
        } catch (_: TimeoutCancellationException) {
            null
        }

    private suspend fun awaitTrackTitle(
        activeController: MediaControllerCompat,
        query: String,
        oldTitle: String
    ): String? = try {
        withTimeout(20_000L) {
            suspendCancellableCoroutine { continuation ->
                lateinit var callback: MediaControllerCompat.Callback
                var completed = false
                fun inspect() {
                    if (completed) return
                    val title = activeController.metadata
                        ?.getString(MediaMetadataCompat.METADATA_KEY_TITLE)
                        ?.takeIf(String::isNotBlank)
                    val state = activeController.playbackState?.state
                    val matches = title != null && query.normalizedTerms().any { it in title.lowercase() }
                    val changed = title != null && !title.equals(oldTitle, ignoreCase = true)
                    if (title != null && (matches || changed) &&
                        (state == PlaybackStateCompat.STATE_PLAYING || state == PlaybackStateCompat.STATE_BUFFERING)) {
                        completed = true
                        activeController.unregisterCallback(callback)
                        if (continuation.isActive) continuation.resume(title)
                    }
                }
                callback = object : MediaControllerCompat.Callback() {
                    override fun onMetadataChanged(metadata: MediaMetadataCompat?) = inspect()
                    override fun onPlaybackStateChanged(state: PlaybackStateCompat?) = inspect()
                }
                continuation.invokeOnCancellation { activeController.unregisterCallback(callback) }
                activeController.registerCallback(callback)
                inspect()
            }
        }
    } catch (_: TimeoutCancellationException) {
        null
    }

    private fun String.normalizedTerms(): List<String> =
        lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
            .split(Regex("\\s+")).filter { it.length > 1 }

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
            } catch (_: PackageManager.NameNotFoundException) { false }
            return if (!packageInstalled) "YMusic is not installed or is not visible to PocketMind."
            else "This YMusic build does not expose the expected service $SERVICE_NAME."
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
                        controller = newController
                        browser = newBrowser
                        activated = true
                        val actions = newController.playbackState?.actions ?: 0L
                        val available = mutableListOf<String>()
                        if ((actions and PlaybackStateCompat.ACTION_PLAY) != 0L ||
                            (actions and PlaybackStateCompat.ACTION_PLAY_PAUSE) != 0L) available += "play"
                        if ((actions and PlaybackStateCompat.ACTION_PAUSE) != 0L ||
                            (actions and PlaybackStateCompat.ACTION_PLAY_PAUSE) != 0L) available += "pause"
                        if ((actions and PlaybackStateCompat.ACTION_SKIP_TO_NEXT) != 0L) available += "next"
                        if ((actions and PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS) != 0L) available += "previous"
                        val controls = if (available.isEmpty()) "No transport actions currently advertised"
                            else "Available controls: ${available.joinToString(", ")}"
                        finish("YMusic connected — command group active. $controls")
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
            newBrowser = MediaBrowserCompat(context, ComponentName(PACKAGE_NAME, SERVICE_NAME), callback, null)
            continuation.invokeOnCancellation {
                if (browser !== newBrowser) runCatching { newBrowser.disconnect() }
            }
            try { newBrowser.connect() }
            catch (error: Exception) {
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
