package com.cloudtube.app.data

import android.content.Context
import android.content.SharedPreferences
import com.cloudtube.app.Video
import com.cloudtube.app.music.Track
import org.json.JSONArray
import org.json.JSONObject

/**
 * Aprende com o que a pessoa assiste e escuta (tudo fica só no aparelho)
 * para montar o "Para você" de vídeos, músicas e shorts.
 */
object Taste {
    private const val MAX_HISTORY = 200
    private const val MAX_POOL = 200

    private lateinit var prefs: SharedPreferences

    private var videoHistory = mutableListOf<Video>()
    private var musicHistory = mutableListOf<Track>()
    private var videoPool = mutableListOf<Video>()
    private var musicPool = mutableListOf<Video>()
    private var channels = mutableMapOf<String, Int>()
    private var artists = mutableMapOf<String, Int>()
    private var searches = mutableListOf<String>()

    fun init(context: Context) {
        prefs = context.getSharedPreferences("taste", Context.MODE_PRIVATE)
        runCatching {
            videoHistory = videos(prefs.getString("vh", null)).toMutableList()
            videoPool = videos(prefs.getString("vp", null)).toMutableList()
            musicPool = videos(prefs.getString("mp", null)).toMutableList()
            musicHistory = tracksFromJson(prefs.getString("mh", null)?.let { JSONArray(it) }).toMutableList()
            channels = counts(prefs.getString("ch", null))
            artists = counts(prefs.getString("ar", null))
            searches = prefs.getString("sq", null)?.let { s ->
                JSONArray(s).let { a -> (0 until a.length()).map { a.getString(it) } }
            }?.toMutableList() ?: mutableListOf()
        }
    }

    val hasVideoTaste get() = videoHistory.isNotEmpty() || videoPool.isNotEmpty()
    val hasMusicTaste get() = musicHistory.isNotEmpty() || musicPool.isNotEmpty()
    val recentSongs: List<Track> get() = musicHistory.toList()
    val recentVideos: List<Video> get() = videoHistory.toList()

    @Synchronized
    fun onVideoWatched(v: Video, related: List<Video>) {
        videoHistory.removeAll { it.url == v.url }
        videoHistory.add(0, v)
        trim(videoHistory, MAX_HISTORY)
        bump(channels, v.channel, 3)
        addToPool(videoPool, related.filter { !it.isLive }.take(15))
        videoPool.removeAll { it.url == v.url }
        save()
    }

    @Synchronized
    fun onShortWatched(v: Video) {
        bump(channels, v.channel, 1)
        save()
    }

    @Synchronized
    fun onSongPlayed(t: Track, related: List<Video>) {
        musicHistory.removeAll { it.id == t.id }
        musicHistory.add(0, t.copy(localAudio = null))
        trim(musicHistory, MAX_HISTORY)
        bump(artists, t.artist, 2)
        addToPool(musicPool, related.filter { !it.isLive && it.durationSec in 60..900 }.take(15))
        musicPool.removeAll { it.id == t.id }
        save()
    }

    @Synchronized
    fun onLiked(t: Track) {
        bump(artists, t.artist, 5)
        save()
    }

    @Synchronized
    fun onSearch(text: String) {
        val q = text.trim().lowercase()
        if (q.length < 2) return
        searches.remove(q)
        searches.add(0, q)
        trim(searches, 30)
        save()
    }

    /** Vídeos sugeridos: relacionados ao que foi assistido, sem repetir. */
    fun videoSuggestions(): List<Video> {
        val seen = videoHistory.map { it.url }.toSet()
        return mix(videoPool.filter { it.url !in seen })
    }

    fun musicSuggestions(): List<Video> {
        val heard = musicHistory.map { it.id }.toSet()
        return mix(musicPool.filter { it.id !in heard })
    }

    fun topChannels(n: Int) = channels.entries.sortedByDescending { it.value }.take(n).map { it.key }
    fun topArtists(n: Int) = artists.entries.sortedByDescending { it.value }.take(n).map { it.key }
    fun recentSearches(n: Int) = searches.take(n)

    /** Assuntos para os Shorts com base no gosto. */
    fun shortsTopics(): List<String> {
        val base = listOf("engraçado", "brasil", "futebol", "curiosidades", "receita", "música", "games", "animais")
        val mine = (topChannels(4) + recentSearches(4) + topArtists(2)).filter { it.isNotBlank() }
        return (mine + base).distinct()
    }

    // ---- interno ----

    private fun mix(list: List<Video>): List<Video> {
        // Mantém os mais recentes na frente, mas embaralha em blocos para variar
        return list.take(120).chunked(10).flatMap { it.shuffled() }
    }

    private fun addToPool(pool: MutableList<Video>, items: List<Video>) {
        val urls = items.map { it.url }.toSet()
        pool.removeAll { it.url in urls }
        pool.addAll(0, items)
        trim(pool, MAX_POOL)
    }

    private fun bump(map: MutableMap<String, Int>, key: String, by: Int) {
        if (key.isBlank()) return
        map[key] = (map[key] ?: 0) + by
        if (map.size > 300) {
            val keep = map.entries.sortedByDescending { it.value }.take(200)
            map.clear()
            keep.forEach { map[it.key] = it.value }
        }
    }

    private fun <T> trim(list: MutableList<T>, max: Int) {
        while (list.size > max) list.removeAt(list.size - 1)
    }

    private fun save() {
        prefs.edit()
            .putString("vh", videosJson(videoHistory))
            .putString("vp", videosJson(videoPool))
            .putString("mp", videosJson(musicPool))
            .putString("mh", tracksToJson(musicHistory).toString())
            .putString("ch", JSONObject(channels as Map<*, *>).toString())
            .putString("ar", JSONObject(artists as Map<*, *>).toString())
            .putString("sq", JSONArray(searches).toString())
            .apply()
    }

    private fun videosJson(list: List<Video>) = JSONArray().apply {
        list.forEach {
            put(
                JSONObject().put("u", it.url).put("t", it.title).put("c", it.channel)
                    .put("i", it.thumbnail ?: "").put("d", it.durationSec)
            )
        }
    }.toString()

    private fun videos(s: String?): List<Video> {
        if (s == null) return emptyList()
        val a = JSONArray(s)
        return (0 until a.length()).map {
            val j = a.getJSONObject(it)
            Video(j.getString("u"), j.optString("t"), j.optString("c"), j.optString("i").ifEmpty { null }, j.optLong("d"), false)
        }
    }

    private fun counts(s: String?): MutableMap<String, Int> {
        if (s == null) return mutableMapOf()
        val j = JSONObject(s)
        return j.keys().asSequence().associateWith { j.optInt(it) }.toMutableMap()
    }
}
