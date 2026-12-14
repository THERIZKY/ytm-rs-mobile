package com.ytm.mobile.data

import android.content.Context
import android.util.Log
import coil.imageLoader
import coil.request.ImageRequest
import com.ytm.mobile.ffi.FfiStreamKind
import com.ytm.mobile.ffi.FfiTrack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Persistent offline audio downloader backed by OkHttp streaming into `filesDir/downloads/<videoId>.audio`
 * with metadata persisted via [LocalStorage].
 *
 * Features:
 * - Immune to YouTube stream URL expiration (full audio bytes persisted locally).
 * - Live per-track download progress `Flow<Map<String, Float>>` (`0f..1f`).
 * - Concurrency capped at 2 parallel downloads for stable batch "Download All" queues.
 * - Pre-caches album artwork (Coil disk cache) and 3-layer karaoke lyrics ([OfflineLyricsCache] +
 *   [LyricsTranslator]) so Airplane Mode playback looks and feels identical to online mode.
 */
object OfflineDownloadManager {
    private const val TAG = "OfflineDownloadManager"
    private const val DOWNLOADS_DIR_NAME = "downloads"
    private const val MAX_CONCURRENT_DOWNLOADS = 2

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val concurrencySemaphore = Semaphore(permits = MAX_CONCURRENT_DOWNLOADS)
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val initialized = AtomicBoolean(false)

    private val okHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    private val _progress = MutableStateFlow<Map<String, Float>>(emptyMap())
    val progress: StateFlow<Map<String, Float>> = _progress.asStateFlow()

    private val _downloadedById = MutableStateFlow<Map<String, DownloadedTrack>>(emptyMap())
    val downloadedById: StateFlow<Map<String, DownloadedTrack>> = _downloadedById.asStateFlow()

    @Volatile
    private var currentQuality: AudioQualityPref = AudioQualityPref.NORMAL

    fun initialize(context: Context) {
        if (!initialized.compareAndSet(false, true)) return
        val appContext = context.applicationContext
        val storage = LocalStorage(appContext)

        scope.launch {
            // Remove leftover temporary .part files from interrupted sessions
            downloadsDir(appContext).listFiles()?.forEach { file ->
                if (file.name.endsWith(".part")) {
                    runCatching { file.delete() }
                }
            }
        }

        scope.launch {
            storage.downloadedTracks.collect { list ->
                _downloadedById.value = list.associateBy { it.track.id }
            }
        }

        scope.launch {
            storage.appSettings.collect { settings ->
                currentQuality = settings.audioQuality
            }
        }
    }

    fun downloadsDir(context: Context): File =
        File(context.applicationContext.filesDir, DOWNLOADS_DIR_NAME).apply { mkdirs() }

    /**
     * Fast synchronous lookup used by [com.ytm.mobile.playback.PlaybackService] before touching
     * Rust / network. Returns the [DownloadedTrack] only if its local audio file exists and is non-empty.
     */
    fun getValidOfflineTrack(context: Context, videoId: String): DownloadedTrack? {
        initialize(context)
        val entry = _downloadedById.value[videoId]
        if (entry != null) {
            val file = File(entry.filePath)
            if (file.exists() && file.length() > 0L) {
                return entry
            }
        }
        // Fallback disk check if DataStore hasn't emitted yet right after cold service start
        val directFile = finalAudioFile(context, videoId)
        if (directFile.exists() && directFile.length() > 0L) {
            return DownloadedTrack(
                track = FfiTrack(
                    id = videoId,
                    title = "",
                    artists = emptyList(),
                    artistLine = "",
                    artistBrowseId = null,
                    album = null,
                    durationSecs = null,
                    thumbnailUrl = null,
                    explicit = false,
                ),
                filePath = directFile.absolutePath,
                mimeType = "audio/mp4",
                fileSizeBytes = directFile.length(),
                durationMs = 0L,
                downloadedAtMs = directFile.lastModified(),
            )
        }
        return null
    }

    suspend fun getValidOfflineTrackSuspend(context: Context, videoId: String): DownloadedTrack? {
        initialize(context)
        getValidOfflineTrack(context, videoId)?.let { return it }
        val storage = LocalStorage(context.applicationContext)
        val entry = runCatching { storage.downloadedTracks.first().firstOrNull { it.track.id == videoId } }
            .getOrNull() ?: return null
        val file = File(entry.filePath)
        return if (file.exists() && file.length() > 0L) entry else null
    }

    fun isDownloading(videoId: String): Boolean = activeJobs[videoId]?.isActive == true

    fun enqueueDownload(
        context: Context,
        track: FfiTrack,
        onComplete: ((Result<DownloadedTrack>) -> Unit)? = null,
    ) {
        val appContext = context.applicationContext
        initialize(appContext)

        // Already downloaded and intact on disk
        val existing = _downloadedById.value[track.id]
        if (existing != null && File(existing.filePath).let { it.exists() && it.length() > 0L }) {
            onComplete?.invoke(Result.success(existing))
            return
        }

        // Already queued or in flight
        if (activeJobs[track.id]?.isActive == true) return

        _progress.update { it + (track.id to 0f) }

        val job = scope.launch {
            val result = try {
                concurrencySemaphore.withPermit {
                    performDownload(appContext, track)
                }
            } catch (e: CancellationException) {
                cleanupPartFile(appContext, track.id)
                throw e
            } catch (e: Exception) {
                cleanupPartFile(appContext, track.id)
                Log.w(TAG, "Download failed for ${track.id}", e)
                Result.failure(e)
            } finally {
                activeJobs.remove(track.id)
                _progress.update { it - track.id }
            }

            onComplete?.invoke(result)
        }

        activeJobs[track.id] = job
    }

    fun enqueueBatch(
        context: Context,
        tracks: List<FfiTrack>,
        onAllSettled: ((succeeded: Int, failed: Int) -> Unit)? = null,
    ) {
        val appContext = context.applicationContext
        initialize(appContext)

        val uniquePending = tracks
            .distinctBy { it.id }
            .filter { track ->
                val existing = _downloadedById.value[track.id]
                val alreadyExists = existing != null && File(existing.filePath).let { it.exists() && it.length() > 0L }
                !alreadyExists && activeJobs[track.id]?.isActive != true
            }

        if (uniquePending.isEmpty()) {
            onAllSettled?.invoke(0, 0)
            return
        }

        scope.launch {
            var succeeded = 0
            var failed = 0
            val jobs = uniquePending.map { track ->
                _progress.update { it + (track.id to 0f) }
                val job = scope.launch {
                    val outcome = try {
                        concurrencySemaphore.withPermit {
                            performDownload(appContext, track)
                        }
                    } catch (e: CancellationException) {
                        cleanupPartFile(appContext, track.id)
                        throw e
                    } catch (e: Exception) {
                        cleanupPartFile(appContext, track.id)
                        Log.w(TAG, "Batch download failed for ${track.id}", e)
                        Result.failure(e)
                    } finally {
                        activeJobs.remove(track.id)
                        _progress.update { it - track.id }
                    }
                    if (outcome.isSuccess) {
                        synchronized(this@OfflineDownloadManager) { succeeded++ }
                    } else {
                        synchronized(this@OfflineDownloadManager) { failed++ }
                    }
                }
                activeJobs[track.id] = job
                job
            }
            jobs.forEach { it.join() }
            onAllSettled?.invoke(succeeded, failed)
        }
    }

    fun cancelDownload(context: Context, videoId: String) {
        activeJobs.remove(videoId)?.cancel()
        _progress.update { it - videoId }
        scope.launch {
            cleanupPartFile(context.applicationContext, videoId)
        }
    }

    suspend fun removeDownload(context: Context, videoId: String) = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        activeJobs.remove(videoId)?.cancel()
        _progress.update { it - videoId }
        val existing = _downloadedById.value[videoId]
        if (existing != null) {
            runCatching { File(existing.filePath).delete() }
        }
        runCatching { finalAudioFile(appContext, videoId).delete() }
        cleanupPartFile(appContext, videoId)
        LocalStorage(appContext).removeDownloadedTrack(videoId)
    }

    suspend fun deleteAllDownloads(context: Context) = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        activeJobs.values.forEach { it.cancel() }
        activeJobs.clear()
        _progress.value = emptyMap()
        val dir = downloadsDir(appContext)
        dir.listFiles()?.forEach { child ->
            runCatching { child.deleteRecursively() }
        }
        LocalStorage(appContext).clearDownloadedTracks()
    }

    suspend fun computeDownloadsSizeBytes(context: Context): Long = withContext(Dispatchers.IO) {
        val dir = downloadsDir(context)
        if (!dir.exists()) return@withContext 0L
        dir.listFiles()
            ?.filter { it.isFile && !it.name.endsWith(".part") }
            ?.sumOf { it.length() }
            ?: 0L
    }

    private suspend fun performDownload(
        appContext: Context,
        track: FfiTrack,
    ): Result<DownloadedTrack> {
        val quality = currentQuality
        val stream = YtmRepository.resolveStream(
            videoId = track.id,
            preferHls = false,
            quality = quality,
        )
        if (stream.kind == FfiStreamKind.HLS) {
            return Result.failure(IllegalStateException("HLS-only streams cannot be saved offline"))
        }

        val partFile = partAudioFile(appContext, track.id)
        val finalFile = finalAudioFile(appContext, track.id)
        if (partFile.exists()) partFile.delete()

        val request = Request.Builder()
            .url(stream.url)
            .header("User-Agent", stream.userAgent)
            .build()

        var bytesWritten = 0L
        okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                error("Download HTTP ${response.code}")
            }
            val body = response.body ?: error("Empty download response")
            val totalBytes = body.contentLength()
                .takeIf { it > 0L }
                ?: stream.contentLength?.toLong()?.takeIf { it > 0L }
                ?: -1L

            body.byteStream().use { input ->
                FileOutputStream(partFile).use { output ->
                    val buffer = ByteArray(32 * 1024)
                    var lastEmitMs = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        bytesWritten += read

                        val now = System.currentTimeMillis()
                        if (now - lastEmitMs >= 100L) {
                            lastEmitMs = now
                            val frac = if (totalBytes > 0L) {
                                (bytesWritten.toFloat() / totalBytes.toFloat()).coerceIn(0.01f, 0.99f)
                            } else {
                                0.5f
                            }
                            _progress.update { it + (track.id to frac) }
                        }
                    }
                    output.flush()
                }
            }
        }

        if (bytesWritten <= 0L || !partFile.exists()) {
            partFile.delete()
            error("Downloaded audio file is empty")
        }

        if (finalFile.exists()) finalFile.delete()
        if (!partFile.renameTo(finalFile)) {
            partFile.copyTo(finalFile, overwrite = true)
            partFile.delete()
        }

        val durationMs = stream.durationMs.toLong()
            .takeIf { it > 0L }
            ?: track.durationSecs?.toLong()?.times(1_000L)
            ?: 0L

        val downloaded = DownloadedTrack(
            track = track,
            filePath = finalFile.absolutePath,
            mimeType = stream.mimeType.ifBlank { "audio/mp4" },
            fileSizeBytes = finalFile.length(),
            durationMs = durationMs,
            downloadedAtMs = System.currentTimeMillis(),
        )

        LocalStorage(appContext).saveDownloadedTrack(downloaded)
        _progress.update { it + (track.id to 1f) }

        // Best-effort prefetch artwork & 3-layer synced lyrics so Airplane Mode looks complete
        prefetchOfflineExtras(appContext, track)

        return Result.success(downloaded)
    }

    private fun prefetchOfflineExtras(appContext: Context, track: FfiTrack) {
        // 1. Pre-cache album cover art into Coil's persistent disk cache
        track.thumbnailUrl?.takeIf { it.isNotBlank() }?.let { thumbUrl ->
            runCatching {
                val request = ImageRequest.Builder(appContext)
                    .data(thumbUrl)
                    .build()
                appContext.imageLoader.enqueue(request)
            }
        }

        // 2. Pre-fetch synced lyrics + 3-layer Romaji/Indonesian translation to durable filesDir
        scope.launch {
            runCatching {
                val lyrics = YtmRepository.fetchLyrics(track)
                OfflineLyricsCache.save(appContext, track.id, lyrics)
                val primary = lyrics.primary ?: lyrics.sources.firstOrNull()
                if (primary != null && primary.lines.isNotEmpty()) {
                    LyricsTranslator.enrich(
                        context = appContext,
                        videoId = track.id,
                        source = primary,
                        persistOffline = true,
                    )
                }
            }
        }
    }

    private fun safeId(videoId: String): String =
        videoId.replace(Regex("[^A-Za-z0-9_-]"), "_")

    private fun finalAudioFile(context: Context, videoId: String): File =
        File(downloadsDir(context), "${safeId(videoId)}.audio")

    private fun partAudioFile(context: Context, videoId: String): File =
        File(downloadsDir(context), "${safeId(videoId)}.audio.part")

    private fun cleanupPartFile(context: Context, videoId: String) {
        runCatching { partAudioFile(context, videoId).delete() }
    }
}
