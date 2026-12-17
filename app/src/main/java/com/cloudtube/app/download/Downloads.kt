package com.cloudtube.app.download

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.ContextCompat
import com.cloudtube.app.DownloaderImpl
import com.cloudtube.app.Video
import com.cloudtube.app.YouTubeRepo
import com.cloudtube.app.player.StreamResolver
import com.cloudtube.app.player.YoutubeHttpDataSource
import com.google.android.exoplayer2.C
import com.google.android.exoplayer2.upstream.DataSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.ensureActive
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

enum class DlKind { VIDEO, AUDIO }
enum class DlStatus { QUEUED, DOWNLOADING, DONE, FAILED }

data class DownloadItem(
    val key: String,
    val url: String,
    val title: String,
    val channel: String,
    val kind: DlKind,
    val quality: String,
    val durationSec: Long,
    val status: DlStatus,
    val progress: Int,
    val bytes: Long,
    val dir: File,
    val error: String? = null
) {
    val videoFile get() = File(dir, "video.mp4")
    val audioFile get() = File(dir, "audio.m4a")
    val thumbFile get() = File(dir, "thumb.jpg")
    val isActive get() = status == DlStatus.QUEUED || status == DlStatus.DOWNLOADING
}

/** Gerencia os downloads para assistir/ouvir sem internet. */
object Downloads {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val semaphore = Semaphore(2)
    private val jobs = ConcurrentHashMap<String, Job>()
    private lateinit var root: File
    private lateinit var appContext: Context

    private val _items = MutableStateFlow<List<DownloadItem>>(emptyList())
    val items: StateFlow<List<DownloadItem>> = _items

    fun init(context: Context) {
        appContext = context.applicationContext
        root = File(context.getExternalFilesDir(null) ?: context.filesDir, "downloads")
        root.mkdirs()
        val loaded = root.listFiles()?.mapNotNull { dir ->
            val meta = File(dir, "meta.json")
            if (!meta.exists()) {
                dir.deleteRecursively() // download interrompido
                null
            } else runCatching {
                val j = JSONObject(meta.readText())
                DownloadItem(
                    key = dir.name,
                    url = j.getString("url"),
                    title = j.getString("title"),
                    channel = j.optString("channel"),
                    kind = DlKind.valueOf(j.getString("kind")),
                    quality = j.optString("quality"),
                    durationSec = j.optLong("duration"),
                    status = DlStatus.DONE,
                    progress = 100,
                    bytes = j.optLong("bytes"),
                    dir = dir
                )
            }.getOrNull()
        }?.sortedByDescending { it.dir.lastModified() } ?: emptyList()
        _items.value = loaded
    }

    fun find(key: String) = _items.value.firstOrNull { it.key == key }

    fun keyOf(video: Video, kind: DlKind) = video.id + "_" + kind.name.lowercase()

    fun has(video: Video, kind: DlKind) = find(keyOf(video, kind)) != null

    val doneAudios: List<DownloadItem>
        get() = _items.value.filter { it.status == DlStatus.DONE && it.kind == DlKind.AUDIO }

    /** Começa a baixar. [maxHeight] só vale para vídeo. Retorna false se já existe. */
    fun enqueue(context: Context, video: Video, kind: DlKind, maxHeight: Int = 720): Boolean {
        val key = keyOf(video, kind)
        val existing = find(key)
        if (existing != null && existing.status != DlStatus.FAILED) return false
        existing?.let { remove(it) }

        val item = DownloadItem(
            key = key, url = video.url, title = video.title, channel = video.channel,
            kind = kind, quality = if (kind == DlKind.AUDIO) "Áudio" else "${maxHeight}p",
            durationSec = video.durationSec, status = DlStatus.QUEUED, progress = 0,
            bytes = 0, dir = File(root, key)
        )
        _items.update { listOf(item) + it }
        ContextCompat.startForegroundService(
            appContext, Intent(appContext, DownloadService::class.java)
        )
        jobs[key] = scope.launch {
            semaphore.withPermit { run(item, video.thumbnail, maxHeight) }
        }
        return true
    }

    fun delete(item: DownloadItem) {
        jobs.remove(item.key)?.cancel()
        remove(item)
    }

    private fun remove(item: DownloadItem) {
        item.dir.deleteRecursively()
        _items.update { list -> list.filterNot { it.key == item.key } }
    }

    private fun update(key: String, change: (DownloadItem) -> DownloadItem) {
        _items.update { list -> list.map { if (it.key == key) change(it) else it } }
    }

    private suspend fun run(start: DownloadItem, thumbUrl: String?, maxHeight: Int) {
        val key = start.key
        try {
            update(key) { it.copy(status = DlStatus.DOWNLOADING) }
            start.dir.deleteRecursively()
            start.dir.mkdirs()

            val info = YouTubeRepo.stream(start.url)
            val resolver = StreamResolver(appContext)
            val audio = resolver.pickAudio(info, progressiveOnly = true)
                ?: error("Áudio indisponível para download")
            val video = if (start.kind == DlKind.VIDEO) {
                resolver.pickVideo(info, maxHeight, progressiveOnly = true)
                    ?: error("Vídeo indisponível para download")
            } else null

            // Miniatura
            runCatching {
                val thumb = thumbUrl ?: YouTubeRepo.bestImage(info.thumbnails)
                if (thumb != null) {
                    val req = okhttp3.Request.Builder().url(thumb).build()
                    DownloaderImpl.getInstance().client.newCall(req).execute().use { r ->
                        r.body?.byteStream()?.use { input ->
                            start.thumbFile.outputStream().use { input.copyTo(it) }
                        }
                    }
                }
            }

            val audioLen = audio.itagItem?.contentLength ?: -1L
            val videoLen = video?.itagItem?.contentLength ?: 0L
            val total = (if (audioLen > 0) audioLen else 0L) + (if (videoLen > 0) videoLen else 0L)
            var done = 0L
            var lastPct = -1
            val progress: (Long) -> Unit = { n ->
                done += n
                val pct = if (total > 0) ((done * 100) / total).toInt().coerceIn(0, 99) else 0
                if (pct != lastPct) {
                    lastPct = pct
                    val bytesNow = done
                    update(key) { it.copy(progress = pct, bytes = bytesNow) }
                }
            }

            if (video != null) {
                fetch(video.content, video.itagItem?.contentLength ?: -1L, start.videoFile, progress)
            }
            fetch(audio.content, audioLen, start.audioFile, progress)

            val quality = if (video != null) "${video.height}p" else "Áudio"
            val size = start.dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            File(start.dir, "meta.json").writeText(
                JSONObject()
                    .put("url", start.url)
                    .put("title", start.title)
                    .put("channel", start.channel)
                    .put("kind", start.kind.name)
                    .put("quality", quality)
                    .put("duration", if (start.durationSec > 0) start.durationSec else info.duration)
                    .put("bytes", size)
                    .toString()
            )
            update(key) {
                it.copy(status = DlStatus.DONE, progress = 100, bytes = size, quality = quality)
            }
        } catch (e: CancellationException) {
            start.dir.deleteRecursively()
            throw e
        } catch (e: Exception) {
            start.dir.deleteRecursively()
            update(key) { it.copy(status = DlStatus.FAILED, error = e.message ?: e.javaClass.simpleName) }
        } finally {
            jobs.remove(key)
        }
    }

    /** Baixa em pedaços de 4 MB (o YouTube limita downloads contínuos). */
    private suspend fun fetch(url: String, length: Long, file: File, onBytes: (Long) -> Unit) {
        val dataSource = YoutubeHttpDataSource.Factory()
            .setRangeParameterEnabled(true)
            .setRnParameterEnabled(true)
            .createDataSource()
        val chunk = 4L * 1024 * 1024
        val buffer = ByteArray(64 * 1024)
        FileOutputStream(file).use { out ->
            var pos = 0L
            while (length <= 0 || pos < length) {
                val len = if (length > 0) minOf(chunk, length - pos) else C.LENGTH_UNSET.toLong()
                val spec = DataSpec.Builder()
                    .setUri(Uri.parse(url))
                    .setPosition(pos)
                    .setLength(len)
                    .build()
                dataSource.open(spec)
                var readInChunk = 0L
                try {
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = dataSource.read(buffer, 0, buffer.size)
                        if (n == C.RESULT_END_OF_INPUT) break
                        out.write(buffer, 0, n)
                        pos += n
                        readInChunk += n
                        onBytes(n.toLong())
                    }
                } finally {
                    dataSource.close()
                }
                if (length <= 0 || readInChunk == 0L) break
            }
        }
    }
}
