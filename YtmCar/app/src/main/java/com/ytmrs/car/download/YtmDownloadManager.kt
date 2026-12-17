package com.ytmrs.car.download

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaMuxer
import android.os.Environment
import android.os.Handler
import android.os.Looper
import com.ytmrs.car.api.YtmInnerTubeClient
import com.ytmrs.car.data.YtmImageCache
import com.ytmrs.car.lyrics.YtmLyricsEngine
import com.ytmrs.car.model.DownloadedEntry
import com.ytmrs.car.model.LyricSyncKind
import com.ytmrs.car.model.YtmTrack
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Complete Offline Download Engine ported from ytm-rs/src/downloads.rs + m4a.rs:
 * For EVERY downloaded song (single track, full album, or full playlist), downloads and persists:
 * 1. Original AAC audio stream (`.m4a`, losslessly unfragmented from DASH fMP4 via MediaExtractor+MediaMuxer
 *    AND tagged with iTunes `udta/meta/ilst` atoms: Title, Artist, Album, JPEG Cover Art `covr`, and LRC Lyrics `©lyr`).
 * 2. High-Resolution Square Cover Art (`.jpg`, 600x600 HD) for instant offline UI, spinning vinyl & Kawarp background.
 * 3. Synced Lyrics: BOTH standard `.lrc` sidecar file alongside the `.m4a` AND rich word-by-word karaoke `.json`!
 */
class YtmDownloadManager(
    context: Context,
    private val innerTube: YtmInnerTubeClient,
    private val lyricsEngine: YtmLyricsEngine,
    private val imageCache: YtmImageCache
) {

    interface Listener {
        fun onDownloadStateChanged()
        fun onTrackDownloaded(entry: DownloadedEntry)
        fun onDownloadError(track: YtmTrack, message: String)
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val worker = Executors.newFixedThreadPool(2)

    val rootDownloadDir: File = (context.getExternalFilesDir(Environment.DIRECTORY_MUSIC)
        ?.let { File(it, "ytm-rs") }
        ?: File(context.filesDir, "downloads")).apply { mkdirs() }

    private val coversDir = File(context.filesDir, "offline_covers").apply { mkdirs() }
    private val lyricsDir = File(context.filesDir, "offline_lyrics").apply { mkdirs() }
    private val indexFile = File(context.filesDir, "downloads_index.json")

    private val entries = LinkedHashMap<String, DownloadedEntry>()
    private val activeProgress = ConcurrentHashMap<String, Int>() // videoId -> 0..100
    private val listeners = mutableListOf<Listener>()

    init {
        loadIndex()
    }

    fun addListener(l: Listener) {
        if (!listeners.contains(l)) listeners.add(l)
    }

    fun removeListener(l: Listener) {
        listeners.remove(l)
    }

    @Synchronized
    private fun loadIndex() {
        runCatching {
            if (indexFile.isFile) {
                val arr = JSONArray(indexFile.readText())
                for (i in 0 until arr.length()) {
                    val entry = DownloadedEntry.fromJson(arr.getJSONObject(i))
                    if (File(entry.audioPath).isFile) {
                        entries[entry.track.id] = entry
                    }
                }
            }
        }
    }

    @Synchronized
    private fun saveIndex() {
        runCatching {
            val arr = JSONArray()
            entries.values.forEach { arr.put(it.toJson()) }
            val tmp = File(indexFile.parentFile, "downloads_index.json.tmp")
            tmp.writeText(arr.toString())
            tmp.renameTo(indexFile)
        }
    }

    @Synchronized
    fun isDownloaded(videoId: String): Boolean {
        val e = entries[videoId] ?: return false
        return File(e.audioPath).isFile
    }

    fun isDownloading(videoId: String): Boolean = activeProgress.containsKey(videoId)

    fun getProgress(videoId: String): Int? = activeProgress[videoId]

    fun activeDownloadCount(): Int = activeProgress.size

    @Synchronized
    fun getEntry(videoId: String): DownloadedEntry? =
        entries[videoId]?.takeIf { File(it.audioPath).isFile }

    @Synchronized
    fun getAllDownloads(): List<DownloadedEntry> =
        entries.values.filter { File(it.audioPath).isFile }.sortedByDescending { it.savedAtMs }

    @Synchronized
    fun totalBytesUsed(): Long =
        getAllDownloads().sumOf { it.sizeBytes }

    @Synchronized
    fun deleteDownload(videoId: String) {
        val entry = entries.remove(videoId) ?: return
        deleteEntryFiles(entry)
        saveIndex()
        notifyStateChanged()
    }

    @Synchronized
    fun deleteDownloads(videoIds: Collection<String>): Int {
        var removed = 0
        for (videoId in videoIds) {
            val entry = entries.remove(videoId) ?: continue
            deleteEntryFiles(entry)
            removed++
        }
        if (removed > 0) {
            saveIndex()
            notifyStateChanged()
        }
        return removed
    }

    private fun deleteEntryFiles(entry: DownloadedEntry) {
        val audioFile = File(entry.audioPath)
        val parentDir = audioFile.parentFile
        runCatching { audioFile.delete() }
        runCatching { if (entry.lrcPath.isNotBlank()) File(entry.lrcPath).delete() }
        runCatching { if (entry.coverPath.isNotBlank()) File(entry.coverPath).delete() }
        runCatching { if (entry.lyricsJsonPath.isNotBlank()) File(entry.lyricsJsonPath).delete() }
        // Clean up empty album subfolder inside rootDownloadDir
        if (parentDir != null && parentDir != rootDownloadDir && parentDir.isDirectory) {
            runCatching {
                val remaining = parentDir.listFiles()
                if (remaining != null && remaining.isEmpty()) {
                    parentDir.delete()
                }
            }
        }
    }

    fun enqueueCollection(tracks: List<YtmTrack>, listId: String?, listTitle: String?) {
        for (track in tracks) {
            if (!isDownloaded(track.id) && !isDownloading(track.id)) {
                enqueueTrack(track, listId, listTitle)
            }
        }
    }

    fun enqueueTrack(track: YtmTrack, listId: String? = null, listTitle: String? = null) {
        if (isDownloaded(track.id) || activeProgress.putIfAbsent(track.id, 1) != null) {
            return
        }
        notifyStateChanged()

        worker.execute {
            try {
                val targetFolder = if (!listTitle.isNullOrBlank()) {
                    File(rootDownloadDir, sanitizeFileName(listTitle)).apply { mkdirs() }
                } else {
                    rootDownloadDir.apply { mkdirs() }
                }
                val baseName = sanitizeFileName("${track.artist} - ${track.title}")

                // Step 1 & 2: Resolve & download audio with 3-tier client fallback (VISIONOS -> ANDROID_VR -> IOS_PRODUCER)
                updateProgress(track.id, 5)
                val rawTemp = File(targetFolder, ".${track.id}.raw.aac")
                var streamInfo: com.ytmrs.car.model.AudioStreamInfo? = null
                var usedHls = false
                var lastErr: Throwable? = null
                for (tier in 0..2) {
                    val candidate = innerTube.resolveAudioStreamWithClient(track.id, preferM4a = true, clientTier = tier) ?: continue
                    val ok = runCatching {
                        if (candidate.preferHls && !candidate.hlsAudioPlaylistUrl.isNullOrBlank()) {
                            downloadHlsSegments(candidate.hlsAudioPlaylistUrl, candidate.userAgent, rawTemp) { pct ->
                                updateProgress(track.id, 5 + (pct * 67) / 100)
                            }
                            usedHls = true
                        } else {
                            try {
                                downloadRangedStream(
                                    url = candidate.url,
                                    ua = candidate.userAgent,
                                    expectedBytes = candidate.sizeBytes,
                                    dest = rawTemp
                                ) { pct ->
                                    updateProgress(track.id, 5 + (pct * 67) / 100)
                                }
                                usedHls = false
                            } catch (e: Exception) {
                                val hlsUrl = candidate.hlsAudioPlaylistUrl
                                if (!hlsUrl.isNullOrBlank()) {
                                    downloadHlsSegments(hlsUrl, candidate.userAgent, rawTemp) { pct ->
                                        updateProgress(track.id, 5 + (pct * 67) / 100)
                                    }
                                    usedHls = true
                                } else {
                                    throw e
                                }
                            }
                        }
                        streamInfo = candidate
                    }
                    if (ok.isSuccess && streamInfo != null) break
                    lastErr = ok.exceptionOrNull()
                    rawTemp.delete()
                }
                val resolvedStream = streamInfo ?: throw (lastErr ?: IllegalStateException("No se pudo descargar el audio"))

                // Step 3: Download High-Res Square Cover Art (600x600 JPEG)
                updateProgress(track.id, 76)
                val coverJpegBytes = imageCache.downloadSquareCoverJpeg(track.highResThumbUrl, 600)
                val coverFile = File(coversDir, "${safeId(track.id)}.jpg")
                val sidecarCover = File(targetFolder, "$baseName.jpg")
                if (coverJpegBytes != null && coverJpegBytes.isNotEmpty()) {
                    runCatching { coverFile.writeBytes(coverJpegBytes) }
                    runCatching { sidecarCover.writeBytes(coverJpegBytes) }
                }

                // Step 4: Download Synced Lyrics (Word-by-Word TTML / LRC / Plain)
                updateProgress(track.id, 84)
                val durSec = if (track.durationSec > 0) track.durationSec else (resolvedStream.durationMs / 1000L).toInt()
                val enrichedTrack = track.copy(durationSec = durSec)
                val lyrics = runCatching { lyricsEngine.fetchLyrics(enrichedTrack) }.getOrNull()

                val lrcFile = File(targetFolder, "$baseName.lrc")
                val lyricsJsonFile = File(lyricsDir, "${safeId(track.id)}.json")
                var lrcText = ""
                if (lyrics != null && lyrics.lines.isNotEmpty()) {
                    lrcText = lyrics.lrcText.ifBlank {
                        lyricsEngine.buildLrcFromLines(enrichedTrack, lyrics.lines)
                    }
                    runCatching { lrcFile.writeText(lrcText, Charsets.UTF_8) }
                    runCatching { lyricsJsonFile.writeText(lyrics.toJson().toString(), Charsets.UTF_8) }
                }

                // Step 5: Losslessly unfragment fMP4/HLS-TS -> standard seekable .m4a AND embed cover + lyrics + tags!
                updateProgress(track.id, 92)
                val ext = if (!usedHls && resolvedStream.isOpus) "webm" else "m4a"
                val finalAudioFile = File(targetFolder, "$baseName.$ext")
                if (usedHls || !resolvedStream.isOpus) {
                    val remuxTemp = File(targetFolder, ".${track.id}.mux.m4a")
                    val muxOk = remuxToStandardM4a(rawTemp, remuxTemp)
                    val sourceM4a = if (muxOk && remuxTemp.isFile && remuxTemp.length() > 1024) {
                        rawTemp.delete()
                        remuxTemp
                    } else {
                        remuxTemp.delete()
                        rawTemp
                    }
                    // Inject iTunes `udta/meta/ilst` tags (Title, Artist, Album, Lyrics `©lyr`, JPEG Cover `covr`)
                    val taggedOk = runCatching {
                        Mp4MetadataInjector.injectTags(
                            sourceFile = sourceM4a,
                            destFile = finalAudioFile,
                            title = enrichedTrack.title,
                            artist = enrichedTrack.artist,
                            album = enrichedTrack.album ?: listTitle ?: "YouTube Music",
                            lyricsLrc = lrcText.takeIf { it.isNotBlank() },
                            coverJpeg = coverJpegBytes
                        )
                    }.getOrDefault(false)

                    if (taggedOk && finalAudioFile.isFile && finalAudioFile.length() >= sourceM4a.length()) {
                        sourceM4a.delete()
                    } else {
                        if (finalAudioFile.exists()) finalAudioFile.delete()
                        sourceM4a.renameTo(finalAudioFile)
                    }
                } else {
                    if (finalAudioFile.exists()) finalAudioFile.delete()
                    rawTemp.renameTo(finalAudioFile)
                }

                val entry = DownloadedEntry(
                    track = enrichedTrack,
                    audioPath = finalAudioFile.absolutePath,
                    coverPath = if (coverFile.isFile) coverFile.absolutePath else "",
                    lrcPath = if (lrcFile.isFile) lrcFile.absolutePath else "",
                    lyricsJsonPath = if (lyricsJsonFile.isFile) lyricsJsonFile.absolutePath else "",
                    listId = listId,
                    listTitle = listTitle,
                    savedAtMs = System.currentTimeMillis(),
                    sizeBytes = finalAudioFile.length(),
                    hasLyrics = lyrics != null && lyrics.lines.isNotEmpty(),
                    lyricsSynced = lyrics != null && lyrics.syncKind != LyricSyncKind.PLAIN
                )

                synchronized(this) {
                    entries[track.id] = entry
                    saveIndex()
                }
                activeProgress.remove(track.id)
                mainHandler.post {
                    listeners.forEach {
                        it.onTrackDownloaded(entry)
                        it.onDownloadStateChanged()
                    }
                }
            } catch (e: Exception) {
                activeProgress.remove(track.id)
                mainHandler.post {
                    listeners.forEach {
                        it.onDownloadError(track, e.message ?: "Error al descargar")
                        it.onDownloadStateChanged()
                    }
                }
            }
        }
    }

    data class PlayableLocalAudio(
        val file: File,
        val isOpus: Boolean,
        val bitrateKbps: Int
    )

    /**
     * Fetches a track's audio stream in Hi-Fi Opus 48kHz (`itag 251` -> `.webm`) when available,
     * seamlessly falling back to 4-thread HLS AAC-LC (`itag 234`) -> standard remuxed `.m4a`
     * if YouTube caps progressive streams at 1 MiB!
     */
    fun fetchPlayableLocalAudio(
        videoId: String,
        streamInfo: com.ytmrs.car.model.AudioStreamInfo,
        cacheDir: File,
        onProgress: (Int) -> Unit = {}
    ): PlayableLocalAudio {
        cacheDir.mkdirs()
        val safe = safeId(videoId)
        val hlsUrl = streamInfo.hlsAudioPlaylistUrl

        // 1. Try Hi-Fi Opus 48 kHz (~140-165 kbps, itag 251) first when requested!
        if (streamInfo.isOpus && !streamInfo.preferHls) {
            val opusTmp = File(cacheDir, ".$safe.opus.part")
            val opusDest = File(cacheDir, "$safe.webm")
            val opusOk = runCatching {
                downloadRangedStream(streamInfo.url, streamInfo.userAgent, streamInfo.sizeBytes, opusTmp, onProgress)
                if (opusTmp.isFile && opusTmp.length() > 16_384L) {
                    if (opusDest.exists()) opusDest.delete()
                    opusTmp.renameTo(opusDest)
                } else false
            }.getOrDefault(false)
            if (opusOk && opusDest.isFile) {
                val kbps = (streamInfo.bitrateBps / 1000L).toInt().takeIf { it > 40 } ?: 160
                return PlayableLocalAudio(opusDest, isOpus = true, bitrateKbps = kbps)
            }
            opusTmp.delete()
        }

        // 2. Fallback (or AAC mode): 4-thread HLS AAC-LC -> standard seekable `.m4a`
        val m4aDest = File(cacheDir, "$safe.m4a")
        val rawTemp = File(cacheDir, ".$safe.stream.aac")
        val remuxTemp = File(cacheDir, ".$safe.stream.m4a")
        try {
            var downloadedViaHls = false
            if (!hlsUrl.isNullOrBlank()) {
                runCatching {
                    downloadHlsSegments(hlsUrl, streamInfo.userAgent, rawTemp, onProgress)
                    downloadedViaHls = true
                }
            }
            if (!downloadedViaHls) {
                downloadRangedStream(streamInfo.url, streamInfo.userAgent, streamInfo.sizeBytes, rawTemp, onProgress)
            }

            if (!rawTemp.isFile || rawTemp.length() < 4096L) {
                throw IllegalStateException("Archivo de audio descargado incompleto (${rawTemp.length()} bytes)")
            }

            val muxOk = remuxToStandardM4a(rawTemp, remuxTemp)
            if (m4aDest.exists()) m4aDest.delete()
            if (muxOk && remuxTemp.isFile && remuxTemp.length() > 4096L) {
                rawTemp.delete()
                remuxTemp.renameTo(m4aDest)
            } else {
                remuxTemp.delete()
                rawTemp.renameTo(m4aDest)
            }
            return PlayableLocalAudio(m4aDest, isOpus = false, bitrateKbps = 128)
        } catch (e: Exception) {
            rawTemp.delete()
            remuxTemp.delete()
            throw e
        }
    }

    /**
     * Downloads Apple Packed Audio HLS segments (ID3 timestamp header + raw ADTS AAC frames)
     * in parallel across 4 threads, strips the per-segment ID3 header so all ADTS frames form
     * one continuous `.aac` stream that Android MediaPlayer & MediaExtractor play/remux cleanly!
     */
    fun downloadHlsSegments(
        mediaPlaylistUrl: String,
        ua: String,
        dest: File,
        onProgress: (Int) -> Unit
    ) {
        if (dest.exists()) dest.delete()
        val segments = innerTube.fetchHlsSegmentUrls(mediaPlaylistUrl, ua)
        if (segments.isEmpty()) throw IllegalStateException("Playlist HLS vacía")

        val results = arrayOfNulls<ByteArray>(segments.size)
        val completed = java.util.concurrent.atomic.AtomicInteger(0)
        val firstError = java.util.concurrent.atomic.AtomicReference<Throwable?>(null)
        val segPool = Executors.newFixedThreadPool(4)
        val latch = java.util.concurrent.CountDownLatch(segments.size)

        for ((idx, segUrl) in segments.withIndex()) {
            segPool.execute {
                try {
                    if (firstError.get() != null) return@execute
                    val conn = (URL(segUrl).openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"
                        connectTimeout = 8000
                        readTimeout = 15000
                        setRequestProperty("User-Agent", ua)
                    }
                    if (conn.responseCode !in 200..299) {
                        throw IllegalStateException("HTTP ${conn.responseCode} en segmento HLS #$idx")
                    }
                    val raw = conn.inputStream.use { it.readBytes() }
                    results[idx] = stripLeadingId3AndSyncAdts(raw)
                    val done = completed.incrementAndGet()
                    onProgress(((done * 100) / segments.size).coerceIn(1, 100))
                } catch (t: Throwable) {
                    firstError.compareAndSet(null, t)
                } finally {
                    latch.countDown()
                }
            }
        }
        latch.await()
        segPool.shutdown()

        firstError.get()?.let { throw it }

        FileOutputStream(dest).use { out ->
            for (chunk in results) {
                if (chunk != null && chunk.isNotEmpty()) {
                    out.write(chunk)
                }
            }
        }
    }

    private fun stripLeadingId3AndSyncAdts(data: ByteArray): ByteArray {
        var offset = 0
        // Skip one or more leading ID3v2 tags (Apple Packed Audio puts an ID3 timestamp before ADTS frames)
        while (offset + 10 <= data.size &&
            data[offset] == 'I'.code.toByte() &&
            data[offset + 1] == 'D'.code.toByte() &&
            data[offset + 2] == '3'.code.toByte()
        ) {
            val size = ((data[offset + 6].toInt() and 0x7F) shl 21) or
                ((data[offset + 7].toInt() and 0x7F) shl 14) or
                ((data[offset + 8].toInt() and 0x7F) shl 7) or
                (data[offset + 9].toInt() and 0x7F)
            val hasFooter = (data[offset + 5].toInt() and 0x10) != 0
            offset += 10 + size + if (hasFooter) 10 else 0
        }
        if (offset == 0) return data
        if (offset >= data.size) return ByteArray(0)
        return data.copyOfRange(offset, data.size)
    }

    private fun downloadRangedStream(
        url: String,
        ua: String,
        expectedBytes: Long,
        dest: File,
        onProgress: (Int) -> Unit
    ) {
        if (dest.exists()) dest.delete()
        val chunkSize = 512 * 1024L // 512 KiB chunks bypass googlevideo throttling cleanly
        if (expectedBytes <= 0L) {
            // Single stream download when contentLength is unknown
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10000
                readTimeout = 20000
                setRequestProperty("User-Agent", ua)
            }
            if (conn.responseCode !in 200..299) {
                throw IllegalStateException("HTTP ${conn.responseCode} descargando audio")
            }
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: (4 * 1024 * 1024L)
            var downloaded = 0L
            FileOutputStream(dest).use { out ->
                val buf = ByteArray(32 * 1024)
                conn.inputStream.use { input ->
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        downloaded += n
                        onProgress(((downloaded * 100L) / total).toInt().coerceIn(0, 100))
                    }
                }
            }
            return
        }

        FileOutputStream(dest).use { out ->
            var start = 0L
            val buf = ByteArray(32 * 1024)
            while (start < expectedBytes) {
                val end = minOf(start + chunkSize - 1, expectedBytes - 1)
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 10000
                    readTimeout = 15000
                    setRequestProperty("User-Agent", ua)
                    setRequestProperty("Range", "bytes=$start-$end")
                }
                val code = conn.responseCode
                if (code != 206 && code != 200) {
                    throw IllegalStateException("HTTP $code en bloque de descarga")
                }
                var readThisChunk = 0L
                conn.inputStream.use { input ->
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        readThisChunk += n
                        val totalNow = start + readThisChunk
                        onProgress(((totalNow * 100L) / expectedBytes).toInt().coerceIn(0, 100))
                    }
                }
                if (code == 200) {
                    // Server sent the entire file in one 200 OK response
                    break
                }
                if (readThisChunk <= 0L) break
                start += readThisChunk
            }
        }
    }

    /**
     * Losslessly converts YouTube's fragmented DASH MP4 (`moof`+`mdat`) into a clean standard `.m4a`
     * (`moov` sample table + single `mdat`) using Android's native `MediaExtractor` + `MediaMuxer`.
     */
    private fun remuxToStandardM4a(inputFile: File, outputFile: File): Boolean {
        var extractor: MediaExtractor? = null
        var muxer: MediaMuxer? = null
        return try {
            if (outputFile.exists()) outputFile.delete()
            extractor = MediaExtractor()
            extractor.setDataSource(inputFile.absolutePath)
            var audioTrackIdx = -1
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(android.media.MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("audio/")) {
                    audioTrackIdx = i
                    break
                }
            }
            if (audioTrackIdx < 0) return false
            extractor.selectTrack(audioTrackIdx)
            val format = extractor.getTrackFormat(audioTrackIdx)

            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val muxTrack = muxer.addTrack(format)
            muxer.start()

            val buffer = ByteBuffer.allocate(256 * 1024)
            val info = MediaCodec.BufferInfo()
            while (true) {
                info.offset = 0
                info.size = extractor.readSampleData(buffer, 0)
                if (info.size < 0) break
                info.presentationTimeUs = extractor.sampleTime
                info.flags = extractor.sampleFlags
                muxer.writeSampleData(muxTrack, buffer, info)
                extractor.advance()
            }
            muxer.stop()
            true
        } catch (_: Exception) {
            false
        } finally {
            runCatching { extractor?.release() }
            runCatching { muxer?.release() }
        }
    }

    private fun updateProgress(videoId: String, pct: Int) {
        activeProgress[videoId] = pct.coerceIn(1, 99)
        notifyStateChanged()
    }

    private fun notifyStateChanged() {
        mainHandler.post {
            listeners.forEach { it.onDownloadStateChanged() }
        }
    }

    private fun sanitizeFileName(raw: String): String =
        raw.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(90)
            .ifBlank { "track" }

    private fun safeId(id: String): String =
        id.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.ifBlank { "unknown" }
}

/**
 * Pure-Kotlin MP4 iTunes (`moov/udta/meta/ilst`) tagger so every downloaded `.m4a` file embeds:
 * - `©nam` (Title), `©ART` (Artist), `©alb` (Album)
 * - `©lyr` (Synced LRC Lyrics inside the audio file itself!)
 * - `covr` (High-Res JPEG Cover Art inside the audio file itself!)
 * Safely updates `stco`/`co64` chunk offsets whenever `moov` precedes `mdat`.
 */
object Mp4MetadataInjector {

    fun injectTags(
        sourceFile: File,
        destFile: File,
        title: String,
        artist: String,
        album: String,
        lyricsLrc: String?,
        coverJpeg: ByteArray?
    ): Boolean {
        val data = sourceFile.readBytes()
        if (data.size < 32) return false

        // Parse top-level MP4 atoms
        val topBoxes = parseBoxes(data, 0, data.size) ?: return false
        val moovIdx = topBoxes.indexOfFirst { it.type == "moov" }
        val mdatIdx = topBoxes.indexOfFirst { it.type == "mdat" }
        if (moovIdx < 0 || mdatIdx < 0) return false

        val moovBox = topBoxes[moovIdx]
        val udtaAtom = buildUdtaAtom(title, artist, album, lyricsLrc, coverJpeg)

        // Rebuild moov body removing any existing udta and appending our new udta
        val moovChildren = parseBoxes(data, moovBox.bodyStart, moovBox.end) ?: return false
        val newMoovBody = ByteArrayOutputStream()
        for (child in moovChildren) {
            if (child.type == "udta") continue
            newMoovBody.write(data, child.start, child.size)
        }
        newMoovBody.write(udtaAtom)
        var newMoovAtom = wrapBox("moov", newMoovBody.toByteArray())

        // If `moov` sits before `mdat`, growing `moov` shifts `mdat` forward by `delta` bytes:
        // update every `stco` / `co64` offset inside `newMoovAtom` so audio playback stays frame-exact!
        val delta = newMoovAtom.size - moovBox.size
        if (moovBox.start < topBoxes[mdatIdx].start && delta != 0) {
            if (!shiftChunkOffsetsInPlace(newMoovAtom, 8, newMoovAtom.size, delta)) {
                return false
            }
        }

        FileOutputStream(destFile).use { out ->
            for (i in topBoxes.indices) {
                if (i == moovIdx) {
                    out.write(newMoovAtom)
                } else {
                    val b = topBoxes[i]
                    out.write(data, b.start, b.size)
                }
            }
        }
        return true
    }

    private data class BoxSlice(val type: String, val start: Int, val bodyStart: Int, val end: Int) {
        val size: Int get() = end - start
    }

    private fun parseBoxes(buf: ByteArray, from: Int, to: Int): List<BoxSlice>? {
        val list = mutableListOf<BoxSlice>()
        var pos = from
        while (pos + 8 <= to) {
            val sz = readU32Be(buf, pos)
            val type = String(buf, pos + 4, 4, Charsets.ISO_8859_1)
            val (hdr, boxSize) = when (sz) {
                0L -> 8 to (to - pos)
                1L -> {
                    if (pos + 16 > to) return null
                    val sz64 = readU64Be(buf, pos + 8)
                    if (sz64 > Int.MAX_VALUE) return null
                    16 to sz64.toInt()
                }
                else -> 8 to sz.toInt()
            }
            if (boxSize < hdr || pos + boxSize > to) return null
            list.add(BoxSlice(type, pos, pos + hdr, pos + boxSize))
            pos += boxSize
        }
        return if (pos == to) list else null
    }

    private fun shiftChunkOffsetsInPlace(buf: ByteArray, from: Int, to: Int, delta: Int): Boolean {
        val children = parseBoxes(buf, from, to) ?: return false
        for (b in children) {
            when (b.type) {
                "trak", "mdia", "minf", "stbl" -> {
                    if (!shiftChunkOffsetsInPlace(buf, b.bodyStart, b.end, delta)) return false
                }
                "stco" -> {
                    if (b.bodyStart + 8 > b.end) return false
                    val count = readU32Be(buf, b.bodyStart + 4).toInt()
                    var off = b.bodyStart + 8
                    for (i in 0 until count) {
                        if (off + 4 > b.end) return false
                        val cur = readU32Be(buf, off)
                        val updated = cur + delta
                        if (updated < 0 || updated > 0xFFFF_FFFFL) return false
                        writeU32Be(buf, off, updated)
                        off += 4
                    }
                }
                "co64" -> {
                    if (b.bodyStart + 8 > b.end) return false
                    val count = readU32Be(buf, b.bodyStart + 4).toInt()
                    var off = b.bodyStart + 8
                    for (i in 0 until count) {
                        if (off + 8 > b.end) return false
                        val cur = readU64Be(buf, off)
                        writeU64Be(buf, off, cur + delta)
                        off += 8
                    }
                }
            }
        }
        return true
    }

    private fun buildUdtaAtom(
        title: String,
        artist: String,
        album: String,
        lyricsLrc: String?,
        coverJpeg: ByteArray?
    ): ByteArray {
        val ilstBody = ByteArrayOutputStream()
        ilstBody.write(buildTextMetaItem("\u00A9nam", title))
        ilstBody.write(buildTextMetaItem("\u00A9ART", artist))
        ilstBody.write(buildTextMetaItem("\u00A9alb", album))
        if (!lyricsLrc.isNullOrBlank()) {
            ilstBody.write(buildTextMetaItem("\u00A9lyr", lyricsLrc))
        }
        if (coverJpeg != null && coverJpeg.isNotEmpty()) {
            // type 13 = JPEG cover art
            ilstBody.write(buildBinaryMetaItem("covr", 13, coverJpeg))
        }
        val ilst = wrapBox("ilst", ilstBody.toByteArray())

        // hdlr for iTunes `mdir` metadata
        val hdlrPayload = ByteArrayOutputStream().apply {
            write(ByteArray(8)) // version/flags + pre_defined
            write("mdir".toByteArray(Charsets.ISO_8859_1))
            write("appl".toByteArray(Charsets.ISO_8859_1))
            write(ByteArray(9)) // reserved + empty null-terminated name
        }.toByteArray()
        val hdlr = wrapBox("hdlr", hdlrPayload)

        val metaBody = ByteArrayOutputStream().apply {
            write(ByteArray(4)) // FullBox 4-byte version+flags = 0
            write(hdlr)
            write(ilst)
        }.toByteArray()
        val meta = wrapBox("meta", metaBody)
        return wrapBox("udta", meta)
    }

    private fun buildTextMetaItem(fourCc: String, value: String): ByteArray =
        buildBinaryMetaItem(fourCc, 1, value.toByteArray(Charsets.UTF_8)) // type 1 = UTF-8 text

    private fun buildBinaryMetaItem(fourCc: String, dataType: Int, payload: ByteArray): ByteArray {
        val dataBody = ByteArrayOutputStream(8 + payload.size).apply {
            write(0)
            write(0)
            write(0)
            write(dataType and 0xFF)
            write(ByteArray(4)) // locale = 0
            write(payload)
        }.toByteArray()
        val dataBox = wrapBox("data", dataBody)
        return wrapBox(fourCc, dataBox)
    }

    private fun wrapBox(fourCc: String, body: ByteArray): ByteArray {
        val total = 8 + body.size
        val out = ByteArray(total)
        writeU32Be(out, 0, total.toLong())
        val typeBytes = fourCc.toByteArray(Charsets.ISO_8859_1)
        System.arraycopy(typeBytes, 0, out, 4, 4)
        System.arraycopy(body, 0, out, 8, body.size)
        return out
    }

    private fun readU32Be(b: ByteArray, off: Int): Long =
        ((b[off].toLong() and 0xFF) shl 24) or
            ((b[off + 1].toLong() and 0xFF) shl 16) or
            ((b[off + 2].toLong() and 0xFF) shl 8) or
            (b[off + 3].toLong() and 0xFF)

    private fun readU64Be(b: ByteArray, off: Int): Long =
        (readU32Be(b, off) shl 32) or (readU32Be(b, off + 4) and 0xFFFF_FFFFL)

    private fun writeU32Be(b: ByteArray, off: Int, v: Long) {
        b[off] = ((v ushr 24) and 0xFF).toByte()
        b[off + 1] = ((v ushr 16) and 0xFF).toByte()
        b[off + 2] = ((v ushr 8) and 0xFF).toByte()
        b[off + 3] = (v and 0xFF).toByte()
    }

    private fun writeU64Be(b: ByteArray, off: Int, v: Long) {
        writeU32Be(b, off, v ushr 32)
        writeU32Be(b, off + 4, v and 0xFFFF_FFFFL)
    }
}
