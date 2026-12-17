package com.cloudtube.app.music

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.cloudtube.app.Video
import com.cloudtube.app.data.Taste
import com.cloudtube.app.YouTubeRepo
import com.cloudtube.app.player.StreamResolver
import com.google.android.exoplayer2.C
import com.google.android.exoplayer2.ExoPlayer
import com.google.android.exoplayer2.ForwardingPlayer
import com.google.android.exoplayer2.PlaybackException
import com.google.android.exoplayer2.Player
import com.google.android.exoplayer2.audio.AudioAttributes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File

/** Uma faixa da fila de música (online ou baixada). */
data class Track(
    val id: String,
    val url: String,
    val title: String,
    val artist: String,
    val artwork: String?,
    val durationSec: Long,
    val localAudio: String? = null
) {
    companion object {
        fun from(v: Video) = Track(v.id, v.url, v.title, v.channel, v.thumbnail, v.durationSec)
    }
}

/**
 * Player de música único do app. Continua tocando com a tela desligada
 * (o MusicService mantém a notificação e o app vivo).
 */
object MusicPlayer {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var exo: ExoPlayer? = null
    private lateinit var resolver: StreamResolver
    private lateinit var appContext: Context
    private var loadJob: Job? = null

    private var queue: List<Track> = emptyList()
    private var index = 0

    private val _current = MutableStateFlow<Track?>(null)
    val current: StateFlow<Track?> = _current
    private val _playing = MutableStateFlow(false)
    val playing: StateFlow<Boolean> = _playing
    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading

    /** Player com "próxima/anterior" ligados à nossa fila (usado pela notificação). */
    lateinit var player: Player
        private set

    fun init(context: Context) {
        if (exo != null) return
        appContext = context.applicationContext
        resolver = StreamResolver(appContext)
        val p = ExoPlayer.Builder(appContext)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        p.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _playing.value = isPlaying
            }

            override fun onPlaybackStateChanged(state: Int) {
                _loading.value = state == Player.STATE_BUFFERING
                if (state == Player.STATE_ENDED) next()
            }

            override fun onPlayerError(error: PlaybackException) {
                // Pula para a próxima faixa se esta não tocar
                if (index < queue.size - 1) next()
            }
        })
        exo = p
        player = object : ForwardingPlayer(p) {
            override fun getAvailableCommands(): Player.Commands =
                super.getAvailableCommands().buildUpon()
                    .add(Player.COMMAND_SEEK_TO_NEXT)
                    .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                    .add(Player.COMMAND_SEEK_TO_PREVIOUS)
                    .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                    .build()

            override fun isCommandAvailable(command: Int): Boolean =
                command == Player.COMMAND_SEEK_TO_NEXT ||
                    command == Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM ||
                    command == Player.COMMAND_SEEK_TO_PREVIOUS ||
                    command == Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM ||
                    super.isCommandAvailable(command)

            override fun hasNextMediaItem() = index < queue.size - 1
            override fun hasPreviousMediaItem() = true
            override fun seekToNext() = next()
            override fun seekToNextMediaItem() = next()
            override fun seekToPrevious() = previous()
            override fun seekToPreviousMediaItem() = previous()
        }
    }

    fun play(context: Context, tracks: List<Track>, start: Int, shuffle: Boolean = false) {
        if (tracks.isEmpty()) return
        init(context)
        if (shuffle) {
            queue = tracks.shuffled()
            index = 0
        } else {
            queue = tracks
            index = start.coerceIn(0, tracks.size - 1)
        }
        ContextCompat.startForegroundService(
            appContext, Intent(appContext, MusicService::class.java)
        )
        loadCurrent()
    }

    /** Coloca a faixa para tocar logo depois da atual. */
    fun playNext(context: Context, track: Track) {
        if (queue.isEmpty() || _current.value == null) {
            play(context, listOf(track), 0)
            return
        }
        val list = queue.toMutableList()
        list.removeAll { it.id == track.id && it != queue[index] }
        val cur = list.indexOfFirst { it.id == queue[index].id }.coerceAtLeast(0)
        list.add(cur + 1, track)
        queue = list
        index = cur
    }

    fun toggle() {
        val p = exo ?: return
        if (p.isPlaying) p.pause() else {
            if (p.playbackState == Player.STATE_IDLE) loadCurrent() else p.play()
        }
    }

    fun pause() {
        exo?.pause()
    }

    fun next() {
        if (queue.isEmpty()) return
        if (index >= queue.size - 1) {
            // Fim da fila: continua com músicas parecidas (rádio automática)
            val ids = queue.map { it.id }.toSet()
            val more = Taste.musicSuggestions().map { Track.from(it) }.filter { it.id !in ids }.take(15)
            if (more.isNotEmpty()) queue = queue + more
        }
        if (index < queue.size - 1) {
            index++
            loadCurrent()
        } else {
            exo?.pause()
            exo?.seekTo(0)
        }
    }

    fun previous() {
        val p = exo ?: return
        if (p.currentPosition > 4000 || index == 0) {
            p.seekTo(0)
        } else {
            index--
            loadCurrent()
        }
    }

    fun seekTo(ms: Long) {
        exo?.seekTo(ms)
    }

    val position: Long get() = exo?.currentPosition ?: 0
    val duration: Long get() = exo?.duration?.takeIf { it > 0 } ?: 0

    fun stop() {
        loadJob?.cancel()
        exo?.stop()
        exo?.clearMediaItems()
        _current.value = null
        queue = emptyList()
    }

    private fun loadCurrent() {
        val track = queue.getOrNull(index) ?: return
        val p = exo ?: return
        _current.value = track
        loadJob?.cancel()
        p.stop()
        _loading.value = true
        loadJob = scope.launch {
            try {
                val source = if (track.localAudio != null && File(track.localAudio).exists()) {
                    resolver.buildLocal(null, File(track.localAudio))
                } else {
                    val info = YouTubeRepo.stream(track.url)
                    if (track.artwork == null) {
                        _current.value = track.copy(artwork = YouTubeRepo.bestImage(info.thumbnails))
                    }
                    Taste.onSongPlayed(track, YouTubeRepo.toVideos(info.relatedItems))
                    resolver.buildAudio(info)
                }
                p.setMediaSource(source)
                p.prepare()
                p.play()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _loading.value = false
                if (index < queue.size - 1) next()
            }
        }
    }
}
