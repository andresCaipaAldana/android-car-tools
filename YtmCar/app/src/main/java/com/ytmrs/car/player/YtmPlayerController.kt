package com.ytmrs.car.player

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import com.ytmrs.car.api.YtmInnerTubeClient
import com.ytmrs.car.data.YtmImageCache
import com.ytmrs.car.data.YtmLibraryStore
import com.ytmrs.car.download.YtmDownloadManager
import com.ytmrs.car.lyrics.YtmLyricsEngine
import com.ytmrs.car.model.YtmLyrics
import com.ytmrs.car.model.YtmShelf
import com.ytmrs.car.model.YtmTrack
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlin.random.Random

/**
 * Singleton car playback engine:
 * - Offline-first: immediately plays local `.m4a` when downloaded (zero internet required!).
 * - Online streaming: resolves unciphered `VISIONOS` / `IOS_PRODUCER` stream URLs via InnerTube.
 * - Parallel cover art + Kawarp palette + synced karaoke lyrics + Up Next radio loader.
 * - Syncs with YtmPlaybackService (`MediaSessionCompat` + `com.android.music.metachanged` for NeonDrive!).
 */
class YtmPlayerController private constructor(context: Context) {

    enum class RepeatMode { OFF, ALL, ONE }

    interface Listener {
        fun onTrackChanged(track: YtmTrack?, cover: Bitmap?, palette: YtmImageCache.CoverPalette?, isOfflineFile: Boolean)
        fun onPlaybackStateChanged(isPlaying: Boolean, isBuffering: Boolean)
        fun onQueueChanged(queue: List<YtmTrack>, currentIndex: Int)
        fun onLyricsLoaded(videoId: String, lyrics: YtmLyrics?)
        fun onRelatedLoaded(videoId: String, shelves: List<YtmShelf>)
        fun onPlayerError(message: String)
    }

    companion object {
        @Volatile private var instance: YtmPlayerController? = null

        fun get(context: Context): YtmPlayerController =
            instance ?: synchronized(this) {
                instance ?: YtmPlayerController(context.applicationContext).also { instance = it }
            }
    }

    private val appContext = context.applicationContext
    val innerTube = YtmInnerTubeClient(appContext)
    val imageCache = YtmImageCache(appContext)
    val lyricsEngine = YtmLyricsEngine(appContext, innerTube)
    val libraryStore = YtmLibraryStore(appContext)
    val audioFx = CarAudioFxManager(libraryStore)
    val downloadManager = YtmDownloadManager(appContext, innerTube, lyricsEngine, imageCache)

    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioPool = Executors.newCachedThreadPool()
    private val listeners = CopyOnWriteArrayList<Listener>()

    private var mediaPlayer: MediaPlayer? = null
    private var focusRequest: AudioFocusRequest? = null

    val queue = ArrayList<YtmTrack>()
    var currentIndex: Int = -1
        private set
    var shuffleEnabled: Boolean = false
        private set
    var repeatMode: RepeatMode = RepeatMode.OFF
        private set

    var isPlaying: Boolean = false
        private set
    var isBuffering: Boolean = false
        private set
    var isPlayingOfflineFile: Boolean = false
        private set
    var currentCodecBadge: String = "Hi-Fi • OPUS 48kHz"
        private set

    var currentCover: Bitmap? = null
        private set
    var currentPalette: YtmImageCache.CoverPalette? = null
        private set
    var currentLyrics: YtmLyrics? = null
        private set
    var currentRelated: List<YtmShelf> = emptyList()
        private set

    @Volatile private var activeLoadToken = 0L
    @Volatile private var cachedDurationMs = 0

    val currentTrack: YtmTrack?
        get() = queue.getOrNull(currentIndex)

    fun addListener(l: Listener) {
        if (!listeners.contains(l)) listeners.add(l)
    }

    fun removeListener(l: Listener) {
        listeners.remove(l)
    }

    fun currentPositionMs(): Int {
        val mp = mediaPlayer ?: return 0
        return runCatching {
            if (isPlaying || cachedDurationMs > 0) mp.currentPosition.coerceAtLeast(0) else 0
        }.getOrDefault(0)
    }

    fun durationMs(): Int {
        if (cachedDurationMs > 0) return cachedDurationMs
        val t = currentTrack
        return (t?.durationSec ?: 0) * 1000
    }

    fun playTrackList(tracks: List<YtmTrack>, startIndex: Int = 0, shuffleStart: Boolean = false) {
        if (tracks.isEmpty()) return
        queue.clear()
        if (shuffleStart) {
            shuffleEnabled = true
            val copy = tracks.toMutableList()
            val first = copy.removeAt(startIndex.coerceIn(0, copy.lastIndex))
            copy.shuffle()
            queue.add(first)
            queue.addAll(copy)
            currentIndex = 0
        } else {
            queue.addAll(tracks)
            currentIndex = startIndex.coerceIn(0, queue.lastIndex)
        }
        notifyQueueChanged()
        startCurrentTrack(autoFetchRadioIfSingle = tracks.size == 1)
    }

    fun playSingleWithRadio(track: YtmTrack) {
        playTrackList(listOf(track), 0, false)
    }

    fun playNextInQueue(track: YtmTrack) {
        if (queue.isEmpty()) {
            playSingleWithRadio(track)
            return
        }
        val insertAt = (currentIndex + 1).coerceIn(0, queue.size)
        queue.add(insertAt, track)
        notifyQueueChanged()
    }

    fun addToQueue(track: YtmTrack) {
        if (queue.isEmpty()) {
            playSingleWithRadio(track)
            return
        }
        queue.add(track)
        notifyQueueChanged()
    }

    fun jumpToQueueIndex(index: Int) {
        if (index !in queue.indices) return
        currentIndex = index
        notifyQueueChanged()
        startCurrentTrack(autoFetchRadioIfSingle = false)
    }

    fun removeFromQueue(index: Int) {
        if (index !in queue.indices || index == currentIndex) return
        queue.removeAt(index)
        if (index < currentIndex) currentIndex--
        notifyQueueChanged()
    }

    fun togglePlayPause() {
        val mp = mediaPlayer
        if (mp == null) {
            if (currentTrack != null) startCurrentTrack(false)
            return
        }
        if (isBuffering) return
        runCatching {
            if (mp.isPlaying) {
                mp.pause()
                isPlaying = false
            } else {
                requestAudioFocus()
                mp.start()
                isPlaying = true
            }
            notifyPlaybackState()
            syncServiceAndBroadcast()
        }
    }

    fun pause() {
        val mp = mediaPlayer ?: return
        runCatching {
            if (mp.isPlaying) {
                mp.pause()
                isPlaying = false
                notifyPlaybackState()
                syncServiceAndBroadcast()
            }
        }
    }

    fun skipNext(fromAutoCompletion: Boolean = false) {
        if (queue.isEmpty()) return
        if (fromAutoCompletion && repeatMode == RepeatMode.ONE) {
            seekToMs(0)
            mediaPlayer?.start()
            isPlaying = true
            notifyPlaybackState()
            return
        }
        val nextIdx = if (shuffleEnabled && queue.size > 2) {
            var pick = Random.nextInt(queue.size)
            if (pick == currentIndex) pick = (pick + 1) % queue.size
            pick
        } else {
            currentIndex + 1
        }

        if (nextIdx in queue.indices) {
            currentIndex = nextIdx
            notifyQueueChanged()
            startCurrentTrack(autoFetchRadioIfSingle = false)
        } else if (repeatMode == RepeatMode.ALL) {
            currentIndex = 0
            notifyQueueChanged()
            startCurrentTrack(autoFetchRadioIfSingle = false)
        } else {
            isPlaying = false
            notifyPlaybackState()
            syncServiceAndBroadcast()
        }
    }

    fun skipPrevious() {
        if (queue.isEmpty()) return
        if (currentPositionMs() > 3500) {
            seekToMs(0)
            return
        }
        val prevIdx = if (currentIndex > 0) currentIndex - 1 else if (repeatMode == RepeatMode.ALL) queue.lastIndex else 0
        currentIndex = prevIdx
        notifyQueueChanged()
        startCurrentTrack(autoFetchRadioIfSingle = false)
    }

    fun seekToMs(ms: Int) {
        val mp = mediaPlayer ?: return
        if (isBuffering) return
        runCatching {
            mp.seekTo(ms.coerceIn(0, durationMs().coerceAtLeast(1)))
            syncServiceAndBroadcast()
        }
    }

    fun toggleShuffle(): Boolean {
        shuffleEnabled = !shuffleEnabled
        return shuffleEnabled
    }

    fun cycleRepeatMode(): RepeatMode {
        repeatMode = when (repeatMode) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        }
        return repeatMode
    }

    fun adjustVolume(delta: Int) {
        val flag = AudioManager.FLAG_SHOW_UI
        val dir = if (delta > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
        audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, flag)
    }

    private fun startCurrentTrack(autoFetchRadioIfSingle: Boolean) {
        val track = currentTrack ?: return
        val token = ++activeLoadToken
        releaseMediaPlayer()

        val offlineEntry = downloadManager.getEntry(track.id)
        isPlayingOfflineFile = offlineEntry != null
        isBuffering = true
        isPlaying = false
        cachedDurationMs = track.durationSec * 1000
        currentLyrics = null
        currentRelated = emptyList()

        libraryStore.recordHistory(track)
        notifyTrackChanged(track)
        notifyPlaybackState()
        ensurePlaybackServiceStarted()

        // 1. Load HD Cover Art & Kawarp 64x64 Animated Backdrop Palette (offline cover file preferred!)
        imageCache.loadBitmapAsync(
            urlOrPath = track.highResThumbUrl,
            localFallbackPath = offlineEntry?.coverPath,
            targetPx = 544
        ) { bmp ->
            if (token != activeLoadToken) return@loadBitmapAsync
            currentCover = bmp
            if (bmp != null) {
                ioPool.execute {
                    val pal = imageCache.extractKawarpPalette(bmp)
                    mainHandler.post {
                        if (token == activeLoadToken) {
                            currentPalette = pal
                            notifyTrackChanged(track)
                            syncServiceAndBroadcast()
                        }
                    }
                }
            }
        }

        // 2. Load Synced Karaoke Lyrics + WatchNext Radio Queue & Related
        ioPool.execute {
            var lyricsBrowseId: String? = null
            if (offlineEntry == null || autoFetchRadioIfSingle) {
                runCatching {
                    val nextInfo = innerTube.fetchWatchNext(track.id)
                    lyricsBrowseId = nextInfo.lyricsBrowseId
                    if (token == activeLoadToken && autoFetchRadioIfSingle && nextInfo.radioQueue.isNotEmpty()) {
                        val extra = nextInfo.radioQueue.filter { it.id != track.id }.take(25)
                        if (extra.isNotEmpty()) {
                            mainHandler.post {
                                if (token == activeLoadToken && queue.size == 1) {
                                    queue.addAll(extra)
                                    notifyQueueChanged()
                                }
                            }
                        }
                    }
                    if (token == activeLoadToken && !nextInfo.relatedBrowseId.isNullOrBlank()) {
                        val rel = runCatching { innerTube.fetchRelatedShelves(nextInfo.relatedBrowseId) }.getOrDefault(emptyList())
                        mainHandler.post {
                            if (token == activeLoadToken) {
                                currentRelated = rel
                                listeners.forEach { it.onRelatedLoaded(track.id, rel) }
                            }
                        }
                    }
                }
            }

            // Offline JSON lyrics load immediately without internet!
            val lyrics = runCatching {
                lyricsEngine.fetchLyrics(track, lyricsBrowseId, offlineEntry?.lyricsJsonPath)
            }.getOrNull()

            mainHandler.post {
                if (token == activeLoadToken) {
                    currentLyrics = lyrics
                    listeners.forEach { it.onLyricsLoaded(track.id, lyrics) }
                }
            }
        }

        // 3. Prepare & Start Audio (Always plays from clean local file: Offline OR Hi-Fi Opus 48kHz / AAC-LC cache!)
        ioPool.execute {
            try {
                var localPath = offlineEntry?.audioPath?.takeIf { File(it).isFile }
                if (localPath != null) {
                    val isOpusFile = localPath.endsWith(".webm", true) || localPath.endsWith(".opus", true)
                    currentCodecBadge = if (isOpusFile) "✓ OFFLINE • OPUS Hi-Fi" else "✓ OFFLINE • M4A + LRC"
                } else {
                    val streamCacheDir = File(appContext.cacheDir, "stream_cache").apply { mkdirs() }
                    val safeTrackId = track.id.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.ifBlank { "track" }
                    val cachedWebm = File(streamCacheDir, "$safeTrackId.webm")
                    val cachedM4a = File(streamCacheDir, "$safeTrackId.m4a")

                    if (libraryStore.hifiOpusEnabled && cachedWebm.isFile && cachedWebm.length() > 32_768L) {
                        localPath = cachedWebm.absolutePath
                        currentCodecBadge = "Hi-Fi • OPUS 48kHz"
                    } else if (!libraryStore.hifiOpusEnabled && cachedM4a.isFile && cachedM4a.length() > 32_768L) {
                        localPath = cachedM4a.absolutePath
                        currentCodecBadge = "AAC-LC • 128 kbps"
                    } else {
                        val preferM4a = !libraryStore.hifiOpusEnabled
                        var local: YtmDownloadManager.PlayableLocalAudio? = null
                        var lastErr: Throwable? = null
                        for (tier in 0..2) {
                            if (token != activeLoadToken) return@execute
                            val streamInfo = innerTube.resolveAudioStreamWithClient(track.id, preferM4a = preferM4a, clientTier = tier) ?: continue
                            val attempt = runCatching {
                                downloadManager.fetchPlayableLocalAudio(track.id, streamInfo, streamCacheDir)
                            }
                            if (attempt.isSuccess) {
                                local = attempt.getOrThrow()
                                break
                            } else {
                                lastErr = attempt.exceptionOrNull()
                            }
                        }
                        if (local == null) {
                            throw (lastErr ?: IllegalStateException("No se pudo obtener audio en ningún cliente"))
                        }
                        if (token != activeLoadToken) return@execute
                        trimStreamCache(streamCacheDir, 70L * 1024L * 1024L)
                        localPath = local.file.absolutePath
                        currentCodecBadge = if (local.isOpus) {
                            "Hi-Fi • OPUS 48kHz (~${local.bitrateKbps}k)"
                        } else {
                            "AAC-LC • ${local.bitrateKbps} kbps"
                        }
                    }
                }

                if (token != activeLoadToken) return@execute

                mainHandler.post {
                    if (token != activeLoadToken) return@post
                    notifyTrackChanged(track)
                    prepareMediaPlayer(track, token, localPath, null, null)
                }
            } catch (e: Exception) {
                if (token != activeLoadToken) return@execute
                mainHandler.post {
                    isBuffering = false
                    isPlaying = false
                    notifyPlaybackState()
                    listeners.forEach { it.onPlayerError("No se pudo reproducir '${track.title}': ${e.message}") }
                }
            }
        }
    }

    private fun prepareMediaPlayer(
        track: YtmTrack,
        token: Long,
        localPath: String?,
        remoteUrl: String?,
        userAgent: String?
    ) {
        try {
            releaseMediaPlayer()
            val mp = MediaPlayer()
            mp.setWakeMode(appContext, PowerManager.PARTIAL_WAKE_LOCK)
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            if (localPath != null) {
                mp.setDataSource(localPath)
            } else if (remoteUrl != null) {
                val headers = if (!userAgent.isNullOrBlank()) mapOf("User-Agent" to userAgent) else emptyMap()
                mp.setDataSource(appContext, Uri.parse(remoteUrl), headers)
            } else {
                throw IllegalStateException("Sin fuente de audio")
            }

            mp.setOnPreparedListener { player ->
                if (token != activeLoadToken) {
                    runCatching { player.release() }
                    return@setOnPreparedListener
                }
                cachedDurationMs = player.duration.takeIf { it > 0 } ?: (track.durationSec * 1000)
                requestAudioFocus()
                audioFx.attachToSession(player.audioSessionId)
                player.start()
                isBuffering = false
                isPlaying = true
                notifyPlaybackState()
                syncServiceAndBroadcast()
            }
            mp.setOnCompletionListener {
                if (token == activeLoadToken) {
                    skipNext(fromAutoCompletion = true)
                }
            }
            mp.setOnErrorListener { _, what, extra ->
                if (token == activeLoadToken) {
                    isBuffering = false
                    isPlaying = false
                    notifyPlaybackState()
                    listeners.forEach { it.onPlayerError("Error de decodificación ($what/$extra)") }
                }
                true
            }
            mediaPlayer = mp
            mp.prepareAsync()
        } catch (e: Exception) {
            isBuffering = false
            isPlaying = false
            notifyPlaybackState()
            listeners.forEach { it.onPlayerError(e.message ?: "Error al iniciar reproductor") }
        }
    }

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> pause()
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> pause()
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> mediaPlayer?.setVolume(0.28f, 0.28f)
            AudioManager.AUDIOFOCUS_GAIN -> mediaPlayer?.setVolume(1.0f, 1.0f)
        }
    }

    private fun requestAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = focusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setOnAudioFocusChangeListener(focusChangeListener)
                .build().also { focusRequest = it }
            audioManager.requestAudioFocus(req)
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(focusChangeListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
        }
    }

    private fun trimStreamCache(dir: File, maxBytes: Long) {
        val files = dir.listFiles()?.filter { it.isFile }?.sortedBy { it.lastModified() } ?: return
        var total = files.sumOf { it.length() }
        for (f in files) {
            if (total <= maxBytes) break
            total -= f.length()
            runCatching { f.delete() }
        }
    }

    private fun releaseMediaPlayer() {
        val old = mediaPlayer
        mediaPlayer = null
        if (old != null) {
            runCatching { old.setOnPreparedListener(null) }
            runCatching { old.setOnCompletionListener(null) }
            runCatching { old.setOnErrorListener(null) }
            runCatching { if (old.isPlaying) old.stop() }
            runCatching { old.release() }
        }
    }

    private fun ensurePlaybackServiceStarted() {
        runCatching {
            val intent = Intent(appContext, YtmPlaybackService::class.java).apply {
                action = YtmPlaybackService.ACTION_SYNC
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                appContext.startForegroundService(intent)
            } else {
                appContext.startService(intent)
            }
        }
    }

    private fun syncServiceAndBroadcast() {
        ensurePlaybackServiceStarted()
        val track = currentTrack ?: return
        // Broadcast standard Android music intent so NeonDrive & head-unit widgets see metadata immediately!
        runCatching {
            val b = Intent("com.android.music.metachanged").apply {
                putExtra("id", track.id)
                putExtra("track", track.title)
                putExtra("artist", track.artist)
                putExtra("album", track.album ?: "ytm-rs")
                putExtra("playing", isPlaying)
                putExtra("duration", durationMs().toLong())
                putExtra("position", currentPositionMs().toLong())
            }
            appContext.sendBroadcast(b)
        }
    }

    private fun notifyTrackChanged(track: YtmTrack?) {
        mainHandler.post {
            listeners.forEach { it.onTrackChanged(track, currentCover, currentPalette, isPlayingOfflineFile) }
        }
    }

    private fun notifyPlaybackState() {
        mainHandler.post {
            listeners.forEach { it.onPlaybackStateChanged(isPlaying, isBuffering) }
        }
    }

    private fun notifyQueueChanged() {
        val snapshot = queue.toList()
        val idx = currentIndex
        mainHandler.post {
            listeners.forEach { it.onQueueChanged(snapshot, idx) }
        }
    }
}
