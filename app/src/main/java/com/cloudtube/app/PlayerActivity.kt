package com.cloudtube.app

import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.cloudtube.app.player.StreamResolver
import com.google.android.exoplayer2.ExoPlayer
import com.google.android.exoplayer2.PlaybackException
import com.google.android.exoplayer2.Player
import com.google.android.exoplayer2.ui.StyledPlayerView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.schabi.newpipe.extractor.stream.StreamInfo

class PlayerActivity : AppCompatActivity() {

    private lateinit var playerView: StyledPlayerView
    private lateinit var progress: ProgressBar
    private lateinit var title: TextView
    private lateinit var info: TextView
    private lateinit var error: TextView
    private lateinit var topBar: View
    private lateinit var qualityButton: Button

    private var player: ExoPlayer? = null
    private lateinit var resolver: StreamResolver
    private var streamInfo: StreamInfo? = null
    private var related: List<Video> = emptyList()
    private var maxHeight = 1080
    private var job: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemBars()

        playerView = findViewById(R.id.playerView)
        progress = findViewById(R.id.progress)
        title = findViewById(R.id.title)
        info = findViewById(R.id.info)
        error = findViewById(R.id.error)
        topBar = findViewById(R.id.topBar)
        qualityButton = findViewById(R.id.quality)
        resolver = StreamResolver(this)

        playerView.setShowNextButton(false)
        playerView.setShowPreviousButton(false)
        playerView.setControllerVisibilityListener(
            object : StyledPlayerView.ControllerVisibilityListener {
                override fun onVisibilityChanged(visibility: Int) {
                    topBar.visibility = visibility
                }
            }
        )
        qualityButton.setOnClickListener { chooseQuality() }

        val url = intent.getStringExtra(EXTRA_URL) ?: return finish()
        title.text = intent.getStringExtra(EXTRA_TITLE) ?: ""
        playUrl(url)
    }

    private fun createPlayer(): ExoPlayer {
        player?.release()
        val p = ExoPlayer.Builder(this)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .build()
        p.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                progress.visibility = if (state == Player.STATE_BUFFERING) View.VISIBLE else View.GONE
                if (state == Player.STATE_ENDED) playNextRelated()
            }

            override fun onPlayerError(e: PlaybackException) {
                showError("Erro ao reproduzir (${e.errorCodeName}).\nPressione Voltar e tente outro vídeo.")
            }
        })
        playerView.player = p
        player = p
        return p
    }

    private fun playUrl(url: String) {
        job?.cancel()
        error.visibility = View.GONE
        progress.visibility = View.VISIBLE
        job = lifecycleScope.launch {
            try {
                val si = YouTubeRepo.stream(url)
                streamInfo = si
                related = YouTubeRepo.toVideos(si.relatedItems ?: emptyList())
                title.text = si.name
                info.text = si.uploaderName ?: ""
                start(si, 0L)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                progress.visibility = View.GONE
                showError("Não foi possível abrir este vídeo.\n${e.javaClass.simpleName}: ${e.message ?: ""}")
            }
        }
    }

    private fun start(si: StreamInfo, positionMs: Long) {
        val (source, label) = resolver.build(si, maxHeight)
        qualityButton.text = label
        val p = createPlayer()
        p.setMediaSource(source)
        p.prepare()
        if (positionMs > 0) p.seekTo(positionMs)
        p.playWhenReady = true
        playerView.requestFocus()
    }

    private fun chooseQuality() {
        val si = streamInfo ?: return
        val heights = resolver.availableHeights(si)
        if (heights.isEmpty()) return
        val labels = heights.map { "${it}p" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Qualidade")
            .setItems(labels) { _, which ->
                maxHeight = heights[which]
                val pos = player?.currentPosition ?: 0L
                try {
                    start(si, pos)
                } catch (e: Exception) {
                    showError("Não foi possível trocar a qualidade.")
                }
            }
            .show()
    }

    private fun playNextRelated() {
        val next = related.firstOrNull { !it.isLive } ?: return
        title.text = next.title
        playUrl(next.url)
    }

    private fun showError(text: String) {
        error.text = text
        error.visibility = View.VISIBLE
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // Botão "próximo" do controle remoto / fone
        if (event.action == KeyEvent.ACTION_DOWN && event.keyCode == KeyEvent.KEYCODE_MEDIA_NEXT) {
            playNextRelated()
            return true
        }
        // Qualquer tecla mostra os controles na TV
        if (event.action == KeyEvent.ACTION_DOWN && !playerView.isControllerFullyVisible &&
            event.keyCode in listOf(
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN
            )
        ) {
            playerView.showController()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onStop() {
        super.onStop()
        player?.pause()
    }

    override fun onDestroy() {
        super.onDestroy()
        job?.cancel()
        player?.release()
        player = null
    }

    companion object {
        const val EXTRA_URL = "url"
        const val EXTRA_TITLE = "title"
    }
}
