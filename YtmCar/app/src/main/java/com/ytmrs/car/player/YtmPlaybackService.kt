package com.ytmrs.car.player

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.app.NotificationCompat
import androidx.media.app.NotificationCompat.MediaStyle
import androidx.media.session.MediaButtonReceiver
import com.ytmrs.car.R
import com.ytmrs.car.ui.YtmMainActivity

/**
 * Foreground MediaSession service so ytm-rs keeps playing smoothly while NeonDrive 3D GPS
 * is in front, responds to car steering-wheel / floating CarPlay dock controls, and exposes
 * album cover + song metadata system-wide.
 */
class YtmPlaybackService : Service() {

    companion object {
        const val CHANNEL_ID = "ytmrs_car_playback"
        const val NOTIF_ID = 4201
        const val ACTION_SYNC = "com.ytmrs.car.ACTION_SYNC"
        const val ACTION_PREV = "com.ytmrs.car.ACTION_PREV"
        const val ACTION_TOGGLE = "com.ytmrs.car.ACTION_TOGGLE"
        const val ACTION_NEXT = "com.ytmrs.car.ACTION_NEXT"
    }

    private lateinit var mediaSession: MediaSessionCompat
    private lateinit var playerController: YtmPlayerController

    override fun onCreate() {
        super.onCreate()
        createChannel()
        playerController = YtmPlayerController.get(this)
        mediaSession = MediaSessionCompat(this, "YtmRsCarSession").apply {
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() = playerController.togglePlayPause()
                override fun onPause() = playerController.pause()
                override fun onSkipToNext() = playerController.skipNext()
                override fun onSkipToPrevious() = playerController.skipPrevious()
                override fun onSeekTo(pos: Long) = playerController.seekToMs(pos.toInt())
            })
            isActive = true
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        MediaButtonReceiver.handleIntent(mediaSession, intent)
        when (intent?.action) {
            ACTION_PREV -> playerController.skipPrevious()
            ACTION_TOGGLE -> playerController.togglePlayPause()
            ACTION_NEXT -> playerController.skipNext()
        }
        updateSessionAndNotification()
        return START_STICKY
    }

    private fun updateSessionAndNotification() {
        val track = playerController.currentTrack
        val playing = playerController.isPlaying
        val stateCode = when {
            playerController.isBuffering -> PlaybackStateCompat.STATE_BUFFERING
            playing -> PlaybackStateCompat.STATE_PLAYING
            else -> PlaybackStateCompat.STATE_PAUSED
        }

        val pbState = PlaybackStateCompat.Builder()
            .setActions(
                PlaybackStateCompat.ACTION_PLAY or
                    PlaybackStateCompat.ACTION_PAUSE or
                    PlaybackStateCompat.ACTION_PLAY_PAUSE or
                    PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
                    PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
                    PlaybackStateCompat.ACTION_SEEK_TO
            )
            .setState(stateCode, playerController.currentPositionMs().toLong(), if (playing) 1f else 0f)
            .build()
        mediaSession.setPlaybackState(pbState)

        val metaBuilder = MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, track?.title ?: "ytm-rs")
            .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, track?.artist ?: "YouTube Music")
            .putString(MediaMetadataCompat.METADATA_KEY_ALBUM, track?.album ?: "ytm-rs")
            .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, playerController.durationMs().toLong())
        playerController.currentCover?.let { bmp ->
            metaBuilder.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, bmp)
        }
        mediaSession.setMetadata(metaBuilder.build())

        val notif = buildNotification(track?.title ?: "ytm-rs", track?.artist ?: "Listo para reproducir", playing)
        startForeground(NOTIF_ID, notif)
    }

    private fun buildNotification(title: String, subtitle: String, playing: Boolean): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, YtmMainActivity::class.java),
            pendingFlags()
        )
        val prevPi = serviceAction(ACTION_PREV, 1)
        val togglePi = serviceAction(ACTION_TOGGLE, 2)
        val nextPi = serviceAction(ACTION_NEXT, 3)

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_ytm_logo)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setContentIntent(openAppIntent)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .setOngoing(playing)
            .addAction(android.R.drawable.ic_media_previous, "Anterior", prevPi)
            .addAction(
                if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                if (playing) "Pausa" else "Reproducir",
                togglePi
            )
            .addAction(android.R.drawable.ic_media_next, "Siguiente", nextPi)
            .setStyle(
                MediaStyle()
                    .setMediaSession(mediaSession.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )
        playerController.currentCover?.let { builder.setLargeIcon(it) }
        return builder.build()
    }

    private fun serviceAction(action: String, reqCode: Int): PendingIntent {
        val i = Intent(this, YtmPlaybackService::class.java).apply { this.action = action }
        return PendingIntent.getService(this, reqCode, i, pendingFlags())
    }

    private fun pendingFlags(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(CHANNEL_ID, "ytm-rs Reproducción", NotificationManager.IMPORTANCE_LOW)
            nm.createNotificationChannel(ch)
        }
    }

    override fun onDestroy() {
        mediaSession.release()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
