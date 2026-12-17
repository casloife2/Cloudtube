package com.cloudtube.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.linkhandler.SearchQueryHandler
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType

/** Um vídeo ou música simplificado para mostrar nas listas. */
data class Video(
    val url: String,
    val title: String,
    val channel: String,
    val thumbnail: String?,
    val durationSec: Long,
    val isLive: Boolean
) {
    val id: String get() = Util.videoId(url)
}

/** Resultado paginado de uma busca. */
class SearchResult(
    val videos: List<Video>,
    val query: SearchQueryHandler,
    val nextPage: Page?
)

object YouTubeRepo {
    private val yt get() = ServiceList.YouTube

    suspend fun searchVideos(text: String): SearchResult =
        search(text, YoutubeSearchQueryHandlerFactory.VIDEOS)

    /** Busca no YouTube Music (só músicas). Se falhar, cai para a busca de vídeos. */
    suspend fun searchMusic(text: String): SearchResult = try {
        val r = search(text, YoutubeSearchQueryHandlerFactory.MUSIC_SONGS)
        if (r.videos.isEmpty()) search("$text música", YoutubeSearchQueryHandlerFactory.VIDEOS) else r
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        search("$text música", YoutubeSearchQueryHandlerFactory.VIDEOS)
    }

    private suspend fun search(text: String, filter: String): SearchResult =
        withContext(Dispatchers.IO) {
            val qh = yt.searchQHFactory.fromQuery(text, listOf(filter), "")
            val info = SearchInfo.getInfo(yt, qh)
            SearchResult(toVideos(info.relatedItems), qh, info.nextPage)
        }

    suspend fun more(prev: SearchResult): SearchResult = withContext(Dispatchers.IO) {
        val page = prev.nextPage ?: return@withContext SearchResult(emptyList(), prev.query, null)
        val result = SearchInfo.getMoreItems(yt, prev.query, page)
        SearchResult(
            toVideos(result.items),
            prev.query,
            if (result.hasNextPage()) result.nextPage else null
        )
    }

    suspend fun stream(url: String): StreamInfo = withContext(Dispatchers.IO) {
        StreamInfo.getInfo(yt, url)
    }

    fun toVideos(items: List<InfoItem>?): List<Video> = (items ?: emptyList())
        .filterIsInstance<StreamInfoItem>()
        .map { item ->
            Video(
                url = item.url,
                title = item.name ?: "",
                channel = item.uploaderName ?: "",
                thumbnail = bestImage(item.thumbnails),
                durationSec = item.duration,
                isLive = item.streamType == StreamType.LIVE_STREAM ||
                    item.streamType == StreamType.AUDIO_LIVE_STREAM
            )
        }

    fun fromInfo(info: StreamInfo): Video = Video(
        url = info.url,
        title = info.name ?: "",
        channel = info.uploaderName ?: "",
        thumbnail = bestImage(info.thumbnails),
        durationSec = info.duration,
        isLive = info.streamType == StreamType.LIVE_STREAM
    )

    fun bestImage(images: List<Image>?): String? =
        images?.maxByOrNull { if (it.height > 0) it.height else 0 }?.url
            ?: images?.firstOrNull()?.url
}
