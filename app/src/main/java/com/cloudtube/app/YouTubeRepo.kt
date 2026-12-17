package com.cloudtube.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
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
    val query: SearchQueryHandler?,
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

    /** Mistura sugestões do histórico com buscas dos canais favoritos. */
    suspend fun forYouVideos(): SearchResult = coroutineScope {
        val pool = com.cloudtube.app.data.Taste.videoSuggestions()
        val extra = com.cloudtube.app.data.Taste.topChannels(2).map { ch ->
            async { runCatching { searchVideos(ch).videos.take(8) }.getOrDefault(emptyList()) }
        }.awaitAll().flatten()
        val all = interleave(pool, extra)
        if (all.size < 6) searchVideos("vídeos em alta Brasil") else SearchResult(all, null, null)
    }

    suspend fun forYouMusic(): SearchResult = coroutineScope {
        val pool = com.cloudtube.app.data.Taste.musicSuggestions()
        val extra = com.cloudtube.app.data.Taste.topArtists(3).map { a ->
            async { runCatching { searchMusic(a).videos.take(6) }.getOrDefault(emptyList()) }
        }.awaitAll().flatten()
        val all = interleave(pool, extra)
        if (all.size < 6) searchMusic("top hits brasil") else SearchResult(all, null, null)
    }

    /** Shorts: vídeos curtos verticais sobre um assunto. */
    suspend fun shorts(topic: String): List<Video> = withContext(Dispatchers.IO) {
        val qh = yt.searchQHFactory.fromQuery("#shorts $topic", listOf(YoutubeSearchQueryHandlerFactory.VIDEOS), "")
        val info = SearchInfo.getInfo(yt, qh)
        val items = info.relatedItems.filterIsInstance<StreamInfoItem>()
            .filter { it.isShortFormContent || it.url.contains("/shorts/") || it.duration in 1..75 }
        toVideos(items)
    }

    private fun interleave(a: List<Video>, b: List<Video>): List<Video> {
        val out = mutableListOf<Video>()
        val seen = mutableSetOf<String>()
        var i = 0
        var j = 0
        while (i < a.size || j < b.size) {
            repeat(2) { if (i < a.size) { val v = a[i++]; if (seen.add(v.url)) out.add(v) } }
            if (j < b.size) { val v = b[j++]; if (seen.add(v.url)) out.add(v) }
        }
        return out
    }

    private suspend fun search(text: String, filter: String): SearchResult =
        withContext(Dispatchers.IO) {
            val qh = yt.searchQHFactory.fromQuery(text, listOf(filter), "")
            val info = SearchInfo.getInfo(yt, qh)
            SearchResult(toVideos(info.relatedItems), qh, info.nextPage)
        }

    suspend fun more(prev: SearchResult): SearchResult = withContext(Dispatchers.IO) {
        val page = prev.nextPage ?: return@withContext SearchResult(emptyList(), prev.query, null)
        val query = prev.query ?: return@withContext SearchResult(emptyList(), null, null)
        val result = SearchInfo.getMoreItems(yt, query, page)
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
