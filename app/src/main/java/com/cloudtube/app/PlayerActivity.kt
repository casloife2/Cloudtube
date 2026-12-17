package com.cloudtube.app

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.cloudtube.app.download.DlKind
import com.cloudtube.app.download.Downloads
import com.cloudtube.app.music.MusicPlayer
import com.cloudtube.app.music.Track
import com.cloudtube.app.player.StreamResolver
import com.google.android.exoplayer2.ExoPlayer
import com.google.android.exoplayer2.PlaybackException
import com.google.android.exoplayer2.Player
import com.google.android.exoplayer2.ui.StyledPlayerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.CircularProgressIndicator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.schabi.newpipe.extractor.stream.StreamInfo
import java.io.File

class PlayerActivity : AppCompatActivity() {

    private lateinit var root: View
    private lateinit var playerBox: View
    private lateinit var playerView: StyledPlayerView
    private lateinit var progress: CircularProgressIndicator
    private lateinit var error: TextView
    private lateinit var topBar: View
    private lateinit var overlayTitle: TextView
    private lateinit var overlayQuality: Button
    private lateinit var details: View
    private lateinit var title: TextView
    private lateinit var channel: TextView
    private lateinit var btnQuality: MaterialButton
    private lateinit var relatedAdapter: VideoAdapter

    private var player: ExoPlayer? = null
    private lateinit var resolver: StreamResolver
    private var streamInfo: StreamInfo? = null
    private var currentVideo: Video? = null
    private var maxHeight = 1080
    private var job: Job? = null
    private var isTv = false
    private var offline = false
    private var controlsVisible = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_player)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        isTv = Util.isTv(this)
        if (!isTv) maxHeight = 720

        root = findViewById(R.id.root)
        playerBox = findViewById(R.id.playerBox)
        playerView = findViewById(R.id.playerView)
        progress = findViewById(R.id.progress)
        error = findViewById(R.id.error)
        topBar = findViewById(R.id.topBar)
        overlayTitle = findViewById(R.id.overlayTitle)
        overlayQuality = findViewById(R.id.overlayQuality)
        details = findViewById(R.id.details)
        title = findViewById(R.id.title)
        channel = findViewById(R.id.channel)
        btnQuality = findViewById(R.id.btnQuality)
        resolver = StreamResolver(this)

        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            if (isFullscreen()) v.setPadding(0, 0, 0, 0)
            else v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsetsCompat.CONSUMED
        }

        playerView.setShowNextButton(false)
        playerView.setShowPreviousButton(false)
        playerView.setControllerVisibilityListener(
            object : StyledPlayerView.ControllerVisibilityListener {
                override fun onVisibilityChanged(visibility: Int) {
                    controlsVisible = visibility == View.VISIBLE
                    topBar.visibility = if (isFullscreen()) visibility else View.GONE
                }
            }
        )
        playerView.setFullscreenButtonClickListener { full ->
            requestedOrientation = if (full) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }

        overlayQuality.setOnClickListener { chooseQuality() }
        btnQuality.setOnClickListener { chooseQuality() }
        findViewById<View>(R.id.btnDownload).setOnClickListener { chooseDownload() }
        findViewById<View>(R.id.btnAudio).setOnClickListener { listenAsAudio() }

        relatedAdapter = VideoAdapter(R.layout.item_related, { v, _ -> openVideo(v) })
        findViewById<RecyclerView>(R.id.related).apply {
            layoutManager = LinearLayoutManager(this@PlayerActivity)
            adapter = relatedAdapter
        }

        MusicPlayer.pause()
        applyLayout()

        val downloadKey = intent.getStringExtra(EXTRA_DOWNLOAD)
        val name = intent.getStringExtra(EXTRA_TITLE) ?: ""
        setTitles(name, "")
        if (downloadKey != null) {
            playOffline(downloadKey)
        } else {
            val url = intent.getStringExtra(EXTRA_URL) ?: return finish()
            playUrl(url)
        }
    }

    private fun isFullscreen() =
        isTv || resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    private fun applyLayout() {
        val full = isFullscreen()
        val lp = playerBox.layoutParams
        if (full) {
            lp.height = ViewGroup.LayoutParams.MATCH_PARENT
            (lp as LinearLayout.LayoutParams).weight = 0f
            details.visibility = View.GONE
        } else {
            lp.height = resources.displayMetrics.widthPixels * 9 / 16
            details.visibility = View.VISIBLE
        }
        playerBox.layoutParams = lp
        topBar.visibility = if (full && controlsVisible) View.VISIBLE else View.GONE

        val controller = WindowInsetsControllerCompat(window, window.decorView)
        if (full) {
            controller.hide(WindowInsetsCompat.Type.systemBars())
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
        ViewCompat.requestApplyInsets(root)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyLayout()
    }

    private fun setTitles(t: String, c: String) {
        title.text = t
        overlayTitle.text = t
        channel.text = c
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
                if (state == Player.STATE_ENDED && !offline) playNextRelated()
            }

            override fun onPlayerError(e: PlaybackException) {
                progress.visibility = View.GONE
                showError("Erro ao reproduzir (${e.errorCodeName}).\nVolte e tente outro vídeo.")
            }
        })
        playerView.player = p
        player = p
        return p
    }

    private fun playOffline(key: String) {
        offline = true
        val item = Downloads.find(key)
        if (item == null) {
            showError("Download não encontrado.")
            return
        }
        setTitles(item.title, "${item.channel}  •  Offline  •  ${item.quality}")
        findViewById<View>(R.id.btnDownload).visibility = View.GONE
        btnQuality.visibility = View.GONE
        overlayQuality.visibility = View.GONE
        findViewById<View>(R.id.btnAudio).visibility = View.GONE
        findViewById<View>(R.id.nextLabel).visibility = View.GONE
        try {
            val p = createPlayer()
            p.setMediaSource(resolver.buildLocal(item.videoFile, item.audioFile))
            p.prepare()
            p.playWhenReady = true
            playerView.requestFocus()
        } catch (e: Exception) {
            showError("Não foi possível abrir o arquivo baixado.")
        }
    }

    private fun playUrl(url: String) {
        job?.cancel()
        error.visibility = View.GONE
        progress.visibility = View.VISIBLE
        job = lifecycleScope.launch {
            try {
                val si = YouTubeRepo.stream(url)
                streamInfo = si
                currentVideo = YouTubeRepo.fromInfo(si)
                val views = if (si.viewCount > 0) "  •  ${formatViews(si.viewCount)}" else ""
                setTitles(si.name ?: "", (si.uploaderName ?: "") + views)
                val related = YouTubeRepo.toVideos(si.relatedItems)
                relatedAdapter.setItems(related)
                currentVideo?.let { com.cloudtube.app.data.Taste.onVideoWatched(it, related) }
                start(si, 0L)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                progress.visibility = View.GONE
                showError("Não foi possível abrir este vídeo.\n(${e.javaClass.simpleName})")
            }
        }
    }

    private fun formatViews(n: Long): String = when {
        n >= 1_000_000 -> "%.1f mi de visualizações".format(n / 1_000_000.0)
        n >= 1_000 -> "%.0f mil visualizações".format(n / 1_000.0)
        else -> "$n visualizações"
    }

    private fun start(si: StreamInfo, positionMs: Long) {
        val (source, label) = resolver.build(si, maxHeight)
        overlayQuality.text = label
        btnQuality.text = label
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
        MaterialAlertDialogBuilder(this)
            .setTitle("Qualidade do vídeo")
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

    private fun chooseDownload() {
        val si = streamInfo ?: return
        val video = currentVideo ?: return
        val heights = resolver.downloadableHeights(si).filter { it <= 1080 }
        val options = heights.map { "Vídeo ${it}p" } + "Só o áudio (música)"
        MaterialAlertDialogBuilder(this)
            .setTitle("Baixar para ver offline")
            .setItems(options.toTypedArray()) { _, which ->
                val ok = if (which < heights.size) {
                    Downloads.enqueue(this, video, DlKind.VIDEO, heights[which])
                } else {
                    Downloads.enqueue(this, video, DlKind.AUDIO)
                }
                Toast.makeText(
                    this,
                    if (ok) "Download iniciado. Acompanhe na aba Downloads." else "Já está nos Downloads.",
                    Toast.LENGTH_SHORT
                ).show()
            }
            .show()
    }

    private fun listenAsAudio() {
        val video = currentVideo ?: return
        val related = relatedAdapter.items.filter { !it.isLive }
        player?.pause()
        MusicPlayer.play(this, listOf(Track.from(video)) + related.map { Track.from(it) }, 0)
        startActivity(android.content.Intent(this, MusicPlayerActivity::class.java))
        finish()
    }

    private fun openVideo(v: Video) {
        setTitles(v.title, v.channel)
        playUrl(v.url)
    }

    private fun playNextRelated() {
        val next = relatedAdapter.items.firstOrNull { !it.isLive } ?: return
        openVideo(next)
    }

    private fun showError(text: String) {
        error.text = text
        error.visibility = View.VISIBLE
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.keyCode == KeyEvent.KEYCODE_MEDIA_NEXT) {
            playNextRelated()
            return true
        }
        // Na TV: qualquer tecla de direção/OK mostra os controles
        if (isFullscreen() && event.action == KeyEvent.ACTION_DOWN && !playerView.isControllerFullyVisible &&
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
        const val EXTRA_DOWNLOAD = "download"
    }
}
