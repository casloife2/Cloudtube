package com.cloudtube.app.player

import android.content.Context
import android.net.Uri
import com.cloudtube.app.DownloaderImpl
import com.google.android.exoplayer2.MediaItem
import com.google.android.exoplayer2.source.MediaSource
import com.google.android.exoplayer2.source.MergingMediaSource
import com.google.android.exoplayer2.source.ProgressiveMediaSource
import com.google.android.exoplayer2.source.dash.DashMediaSource
import com.google.android.exoplayer2.source.dash.DefaultDashChunkSource
import com.google.android.exoplayer2.source.dash.manifest.DashManifestParser
import com.google.android.exoplayer2.source.hls.HlsMediaSource
import com.google.android.exoplayer2.upstream.DefaultDataSource
import com.google.android.exoplayer2.upstream.DefaultHttpDataSource
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.services.youtube.dashmanifestcreators.YoutubeOtfDashManifestCreator
import org.schabi.newpipe.extractor.services.youtube.dashmanifestcreators.YoutubeProgressiveDashManifestCreator
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.Stream
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.stream.VideoStream
import java.io.ByteArrayInputStream

/**
 * Transforma o StreamInfo do YouTube numa fonte de mídia do ExoPlayer.
 * Mesma estratégia do NewPipe: gera manifestos DASH a partir dos links do YouTube.
 */
class StreamResolver(context: Context) {

    private val ytDash = YoutubeHttpDataSource.Factory()
        .setRangeParameterEnabled(true)
        .setRnParameterEnabled(true)
    private val ytProgressive = YoutubeHttpDataSource.Factory()
        .setRangeParameterEnabled(false)
        .setRnParameterEnabled(true)
    private val ytHls = YoutubeHttpDataSource.Factory()
        .setRangeParameterEnabled(false)
        .setRnParameterEnabled(false)
    private val generic = DefaultDataSource.Factory(
        context,
        DefaultHttpDataSource.Factory().setUserAgent(DownloaderImpl.USER_AGENT)
    )

    fun isLive(info: StreamInfo) =
        info.streamType == StreamType.LIVE_STREAM || info.streamType == StreamType.AUDIO_LIVE_STREAM

    /** Alturas de vídeo disponíveis (ex.: 1080, 720, 480...). */
    fun availableHeights(info: StreamInfo): List<Int> =
        usableVideoOnly(info).map { it.height }.filter { it > 0 }.distinct().sortedDescending()

    /** Monta a fonte de mídia, escolhendo a melhor qualidade até [maxHeight]. */
    fun build(info: StreamInfo, maxHeight: Int): Pair<MediaSource, String> {
        if (isLive(info)) {
            val hls = info.hlsUrl
            if (!hls.isNullOrEmpty()) {
                val src = HlsMediaSource.Factory(generic)
                    .createMediaSource(MediaItem.fromUri(Uri.parse(hls)))
                return src to "Ao vivo"
            }
        }

        val video = pickVideo(info, maxHeight)
        val audio = pickAudio(info)
        if (video != null && audio != null) {
            val merged = MergingMediaSource(
                true,
                youtubeSource(video, info),
                youtubeSource(audio, info)
            )
            return merged to "${video.height}p"
        }

        // Fallback: vídeo com áudio junto (geralmente 360p)
        val muxed = info.videoStreams
            .filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && it.isUrl }
            .maxByOrNull { it.height }
        if (muxed != null) {
            val src = ProgressiveMediaSource.Factory(ytProgressive)
                .createMediaSource(MediaItem.fromUri(Uri.parse(muxed.content)))
            return src to "${muxed.height}p"
        }

        val hls = info.hlsUrl
        if (!hls.isNullOrEmpty()) {
            return HlsMediaSource.Factory(ytHls)
                .createMediaSource(MediaItem.fromUri(Uri.parse(hls))) to "Auto"
        }
        throw IllegalStateException("Nenhum formato de vídeo compatível")
    }

    /** Só o áudio (para o player de música). */
    fun buildAudio(info: StreamInfo): MediaSource {
        if (isLive(info) && !info.hlsUrl.isNullOrEmpty()) {
            return HlsMediaSource.Factory(generic)
                .createMediaSource(MediaItem.fromUri(Uri.parse(info.hlsUrl)))
        }
        val audio = pickAudio(info)
        if (audio != null) return youtubeSource(audio, info)
        return build(info, 144).first
    }

    /** Arquivos baixados: vídeo + áudio separados, tocados juntos. */
    fun buildLocal(videoFile: java.io.File?, audioFile: java.io.File?): MediaSource {
        val sources = listOfNotNull(videoFile, audioFile)
            .filter { it.exists() }
            .map {
                ProgressiveMediaSource.Factory(generic)
                    .createMediaSource(MediaItem.fromUri(Uri.fromFile(it)))
            }
        require(sources.isNotEmpty()) { "Arquivo baixado não encontrado" }
        return if (sources.size == 1) sources[0] else MergingMediaSource(*sources.toTypedArray())
    }

    private fun usableVideoOnly(info: StreamInfo, progressiveOnly: Boolean = false): List<VideoStream> =
        info.videoOnlyStreams.filter {
            it.itagItem != null &&
                (it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP ||
                    (!progressiveOnly && it.deliveryMethod == DeliveryMethod.DASH))
        }

    /** Alturas que podem ser baixadas (arquivo único por qualidade). */
    fun downloadableHeights(info: StreamInfo): List<Int> =
        usableVideoOnly(info, true).map { it.height }.filter { it > 0 }.distinct().sortedDescending()

    fun pickVideo(info: StreamInfo, maxHeight: Int, progressiveOnly: Boolean = false): VideoStream? {
        val all = usableVideoOnly(info, progressiveOnly)
        val candidates = all.filter { it.height in 1..maxHeight }.ifEmpty { all }
        // Prefere MP4 (H.264): funciona em praticamente qualquer TV box
        val mp4 = candidates.filter { it.format == MediaFormat.MPEG_4 && !it.codec.isNullOrEmpty() && it.codec.startsWith("avc") }
        val pool = mp4.ifEmpty { candidates.filter { it.format == MediaFormat.MPEG_4 } }
            .ifEmpty { candidates }
        return pool.maxWithOrNull(compareBy<VideoStream> { it.height }.thenBy { it.fps })
    }

    fun pickAudio(info: StreamInfo, progressiveOnly: Boolean = false): AudioStream? {
        val usable = info.audioStreams.filter {
            it.itagItem != null &&
                (it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP ||
                    (!progressiveOnly && it.deliveryMethod == DeliveryMethod.DASH))
        }
        // Prefere a faixa de áudio original (não dublada automaticamente)
        val original = usable.filter {
            it.audioTrackType == null || it.audioTrackType == AudioTrackType.ORIGINAL
        }.ifEmpty { usable }
        val m4a = original.filter { it.format == MediaFormat.M4A }.ifEmpty { original }
        return m4a.maxByOrNull { it.averageBitrate }
    }

    private fun youtubeSource(stream: Stream, info: StreamInfo): MediaSource {
        val itag = stream.itagItem!!
        return when (stream.deliveryMethod) {
            DeliveryMethod.DASH -> {
                val manifest = YoutubeOtfDashManifestCreator
                    .fromOtfStreamingUrl(stream.content, itag, info.duration)
                dashFromString(manifest, stream)
            }
            else -> try {
                val manifest = YoutubeProgressiveDashManifestCreator
                    .fromProgressiveStreamingUrl(stream.content, itag, info.duration)
                dashFromString(manifest, stream)
            } catch (e: Exception) {
                ProgressiveMediaSource.Factory(ytProgressive)
                    .createMediaSource(MediaItem.fromUri(Uri.parse(stream.content)))
            }
        }
    }

    private fun dashFromString(manifestText: String, stream: Stream): MediaSource {
        val manifest = DashManifestParser().parse(
            Uri.parse(stream.manifestUrl ?: ""),
            ByteArrayInputStream(manifestText.toByteArray(Charsets.UTF_8))
        )
        return DashMediaSource.Factory(DefaultDashChunkSource.Factory(ytDash), ytDash)
            .createMediaSource(
                manifest,
                MediaItem.Builder().setUri(Uri.parse(stream.content)).build()
            )
    }
}
