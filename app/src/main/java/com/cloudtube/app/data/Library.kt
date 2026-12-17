package com.cloudtube.app.data

import android.content.Context
import com.cloudtube.app.music.Track
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class Folder(val id: String, val name: String)

data class Playlist(
    val id: String,
    val name: String,
    val folderId: String?,
    val tracks: List<Track>,
    val created: Long
)

data class LibraryState(
    val liked: List<Track> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val folders: List<Folder> = emptyList()
)

fun Track.toJson(): JSONObject = JSONObject()
    .put("id", id).put("url", url).put("title", title).put("artist", artist)
    .put("artwork", artwork ?: "").put("dur", durationSec)

fun trackFromJson(j: JSONObject) = Track(
    id = j.getString("id"),
    url = j.getString("url"),
    title = j.optString("title"),
    artist = j.optString("artist"),
    artwork = j.optString("artwork").ifEmpty { null },
    durationSec = j.optLong("dur")
)

fun tracksToJson(list: List<Track>) = JSONArray().apply { list.forEach { put(it.toJson()) } }

fun tracksFromJson(a: JSONArray?): List<Track> =
    if (a == null) emptyList() else (0 until a.length()).mapNotNull {
        runCatching { trackFromJson(a.getJSONObject(it)) }.getOrNull()
    }

/** Biblioteca estilo Spotify: músicas curtidas, playlists e pastas (salvo no aparelho). */
object Library {
    const val MAX_TRACKS = 2000

    private lateinit var file: File
    private val _state = MutableStateFlow(LibraryState())
    val state: StateFlow<LibraryState> = _state

    fun init(context: Context) {
        file = File(context.filesDir, "library.json")
        if (!file.exists()) return
        runCatching {
            val j = JSONObject(file.readText())
            val folders = j.optJSONArray("folders")?.let { a ->
                (0 until a.length()).map { i ->
                    val f = a.getJSONObject(i)
                    Folder(f.getString("id"), f.getString("name"))
                }
            } ?: emptyList()
            val playlists = j.optJSONArray("playlists")?.let { a ->
                (0 until a.length()).map { i ->
                    val p = a.getJSONObject(i)
                    Playlist(
                        id = p.getString("id"),
                        name = p.getString("name"),
                        folderId = p.optString("folder").ifEmpty { null },
                        tracks = tracksFromJson(p.optJSONArray("tracks")),
                        created = p.optLong("created")
                    )
                }
            } ?: emptyList()
            _state.value = LibraryState(tracksFromJson(j.optJSONArray("liked")), playlists, folders)
        }
    }

    private fun save() {
        val s = _state.value
        val j = JSONObject()
            .put("liked", tracksToJson(s.liked))
            .put("folders", JSONArray().apply {
                s.folders.forEach { put(JSONObject().put("id", it.id).put("name", it.name)) }
            })
            .put("playlists", JSONArray().apply {
                s.playlists.forEach { p ->
                    put(
                        JSONObject().put("id", p.id).put("name", p.name)
                            .put("folder", p.folderId ?: "").put("created", p.created)
                            .put("tracks", tracksToJson(p.tracks))
                    )
                }
            })
        runCatching {
            val tmp = File(file.parentFile, "library.tmp")
            tmp.writeText(j.toString())
            tmp.renameTo(file)
        }
    }

    private fun change(block: (LibraryState) -> LibraryState) {
        _state.update(block)
        save()
    }

    // Curtidas
    fun isLiked(id: String) = _state.value.liked.any { it.id == id }

    fun toggleLike(t: Track): Boolean {
        val liked = isLiked(t.id)
        change { s ->
            s.copy(liked = if (liked) s.liked.filterNot { it.id == t.id } else listOf(t.cleaned()) + s.liked)
        }
        if (!liked) Taste.onLiked(t)
        return !liked
    }

    // Playlists
    fun createPlaylist(name: String, folderId: String? = null): Playlist {
        val p = Playlist(UUID.randomUUID().toString(), name.trim().ifEmpty { "Nova playlist" }, folderId, emptyList(), System.currentTimeMillis())
        change { it.copy(playlists = it.playlists + p) }
        return p
    }

    fun playlist(id: String) = _state.value.playlists.firstOrNull { it.id == id }

    fun addToPlaylist(playlistId: String, t: Track): Boolean {
        val p = playlist(playlistId) ?: return false
        if (p.tracks.any { it.id == t.id } || p.tracks.size >= MAX_TRACKS) return false
        updatePlaylist(playlistId) { it.copy(tracks = it.tracks + t.cleaned()) }
        return true
    }

    fun removeFromPlaylist(playlistId: String, trackId: String) =
        updatePlaylist(playlistId) { p -> p.copy(tracks = p.tracks.filterNot { it.id == trackId }) }

    fun renamePlaylist(id: String, name: String) = updatePlaylist(id) { it.copy(name = name.trim()) }

    fun movePlaylist(id: String, folderId: String?) = updatePlaylist(id) { it.copy(folderId = folderId) }

    fun deletePlaylist(id: String) = change { s -> s.copy(playlists = s.playlists.filterNot { it.id == id }) }

    private fun updatePlaylist(id: String, f: (Playlist) -> Playlist) =
        change { s -> s.copy(playlists = s.playlists.map { if (it.id == id) f(it) else it }) }

    // Pastas
    fun createFolder(name: String): Folder {
        val f = Folder(UUID.randomUUID().toString(), name.trim().ifEmpty { "Nova pasta" })
        change { it.copy(folders = it.folders + f) }
        return f
    }

    fun folder(id: String) = _state.value.folders.firstOrNull { it.id == id }

    fun renameFolder(id: String, name: String) =
        change { s -> s.copy(folders = s.folders.map { if (it.id == id) it.copy(name = name.trim()) else it }) }

    /** Apaga a pasta; as playlists de dentro voltam para a raiz. */
    fun deleteFolder(id: String) = change { s ->
        s.copy(
            folders = s.folders.filterNot { it.id == id },
            playlists = s.playlists.map { if (it.folderId == id) it.copy(folderId = null) else it }
        )
    }

    private fun Track.cleaned() = copy(localAudio = null)
}
