package com.neondrive.car.media

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.util.concurrent.CopyOnWriteArrayList

data class NowPlayingInfo(
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val isPlaying: Boolean = false,
    val sourcePackage: String = ""
) {
    val hasTrackInfo: Boolean get() = title.isNotBlank()

    val sourceLabel: String
        get() {
            val p = sourcePackage.lowercase()
            return when {
                p.contains("spotify") -> "Spotify"
                p.contains("youtube") -> "YouTube Music"
                p.contains("apple") -> "Apple Music"
                p.contains("deezer") -> "Deezer"
                p.contains("tidal") -> "TIDAL"
                p.contains("bt") || p.contains("bluetooth") -> "Bluetooth"
                p.contains("radio") -> "Radio FM"
                p.isNotBlank() -> "Audio conectado"
                else -> "Bluetooth"
            }
        }
}

object MediaStateBus {

    private val listeners = CopyOnWriteArrayList<(NowPlayingInfo) -> Unit>()

    @Volatile
    var currentInfo: NowPlayingInfo = NowPlayingInfo()
        private set

    @Volatile
    private var activeController: MediaController? = null

    fun addListener(listener: (NowPlayingInfo) -> Unit) {
        listeners.add(listener)
        listener(currentInfo)
    }

    fun removeListener(listener: (NowPlayingInfo) -> Unit) {
        listeners.remove(listener)
    }

    fun update(info: NowPlayingInfo, controller: MediaController?) {
        activeController = controller
        currentInfo = info
        for (l in listeners) {
            l(info)
        }
    }

    fun updateFromBroadcast(
        title: String,
        artist: String,
        album: String,
        playing: Boolean,
        sourcePkg: String
    ) {
        if (title.isBlank()) return
        currentInfo = NowPlayingInfo(
            title = title.trim(),
            artist = artist.trim(),
            album = album.trim(),
            isPlaying = playing,
            sourcePackage = sourcePkg
        )
        for (l in listeners) {
            l(currentInfo)
        }
    }

    fun hasActiveSession(): Boolean = activeController != null

    fun dispatchViaActiveSession(command: MediaCommand): Boolean {
        val controller = activeController ?: return false
        return try {
            val controls = controller.transportControls
            when (command) {
                MediaCommand.PREVIOUS -> controls.skipToPrevious()
                MediaCommand.NEXT -> controls.skipToNext()
                MediaCommand.PLAY_PAUSE -> {
                    val state = controller.playbackState?.state
                    if (state == PlaybackState.STATE_PLAYING) {
                        controls.pause()
                    } else {
                        controls.play()
                    }
                }
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun isNotificationAccessEnabled(context: Context): Boolean {
        val flat = Settings.Secure.getString(
            context.contentResolver,
            "enabled_notification_listeners"
        ) ?: return false
        return flat.contains(context.packageName)
    }
}

class CarMediaNotificationService : NotificationListenerService() {

    private var sessionManager: MediaSessionManager? = null
    private var observedController: MediaController? = null

    private val sessionsChangedListener =
        MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
            attachBestController(controllers)
        }

    private val controllerCallback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) {
            publishFrom(observedController)
        }

        override fun onPlaybackStateChanged(state: PlaybackState?) {
            publishFrom(observedController)
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        try {
            val mgr = getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return
            sessionManager = mgr
            val component = ComponentName(this, CarMediaNotificationService::class.java)
            mgr.addOnActiveSessionsChangedListener(sessionsChangedListener, component)
            attachBestController(mgr.getActiveSessions(component))
        } catch (_: Throwable) {
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        // Refresh active sessions in case a media app just appeared
        refreshSessions()
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        cleanup()
    }

    override fun onDestroy() {
        super.onDestroy()
        cleanup()
    }

    private fun refreshSessions() {
        try {
            val mgr = sessionManager ?: return
            val component = ComponentName(this, CarMediaNotificationService::class.java)
            attachBestController(mgr.getActiveSessions(component))
        } catch (_: Throwable) {
        }
    }

    private fun attachBestController(controllers: List<MediaController>?) {
        val best = controllers
            ?.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: controllers?.firstOrNull()

        if (observedController?.sessionToken != best?.sessionToken) {
            try {
                observedController?.unregisterCallback(controllerCallback)
            } catch (_: Throwable) {
            }
            observedController = best
            try {
                observedController?.registerCallback(controllerCallback)
            } catch (_: Throwable) {
            }
        }
        publishFrom(best)
    }

    private fun publishFrom(controller: MediaController?) {
        if (controller == null) {
            MediaStateBus.update(NowPlayingInfo(), null)
            return
        }
        val meta = controller.metadata
        val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            ?: ""
        val artist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: ""
        val album = meta?.getString(MediaMetadata.METADATA_KEY_ALBUM) ?: ""
        val playing = controller.playbackState?.state == PlaybackState.STATE_PLAYING
        MediaStateBus.update(
            NowPlayingInfo(
                title = title,
                artist = artist,
                album = album,
                isPlaying = playing,
                sourcePackage = controller.packageName ?: ""
            ),
            controller
        )
    }

    private fun cleanup() {
        try {
            observedController?.unregisterCallback(controllerCallback)
        } catch (_: Throwable) {
        }
        try {
            sessionManager?.removeOnActiveSessionsChangedListener(sessionsChangedListener)
        } catch (_: Throwable) {
        }
        observedController = null
        MediaStateBus.update(NowPlayingInfo(), null)
    }
}
