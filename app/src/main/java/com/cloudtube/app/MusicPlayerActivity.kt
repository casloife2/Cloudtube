package com.cloudtube.app

import android.os.Bundle
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import coil.load
import com.cloudtube.app.download.DlKind
import com.cloudtube.app.download.Downloads
import com.cloudtube.app.music.MusicPlayer
import com.google.android.material.progressindicator.CircularProgressIndicator
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MusicPlayerActivity : AppCompatActivity() {

    private var userSeeking = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_music_player)

        val root = findViewById<View>(R.id.root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            v.setPadding(bars.left + dp(24), bars.top, bars.right + dp(24), bars.bottom)
            WindowInsetsCompat.CONSUMED
        }

        val art = findViewById<ImageView>(R.id.art)
        val title = findViewById<TextView>(R.id.title)
        val artist = findViewById<TextView>(R.id.artist)
        val seek = findViewById<SeekBar>(R.id.seek)
        val position = findViewById<TextView>(R.id.position)
        val duration = findViewById<TextView>(R.id.duration)
        val play = findViewById<ImageButton>(R.id.play)
        val loading = findViewById<CircularProgressIndicator>(R.id.loading)
        val download = findViewById<ImageButton>(R.id.download)

        findViewById<View>(R.id.close).setOnClickListener { finish() }
        findViewById<View>(R.id.prev).setOnClickListener { MusicPlayer.previous() }
        findViewById<View>(R.id.next).setOnClickListener { MusicPlayer.next() }
        play.setOnClickListener { MusicPlayer.toggle() }
        play.requestFocus()

        download.setOnClickListener {
            val t = MusicPlayer.current.value ?: return@setOnClickListener
            if (t.localAudio != null) {
                Toast.makeText(this, "Esta música já está baixada", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val video = Video(t.url, t.title, t.artist, t.artwork, t.durationSec, false)
            val ok = Downloads.enqueue(this, video, DlKind.AUDIO)
            Toast.makeText(
                this,
                if (ok) "Baixando para ouvir offline" else "Já está nos Downloads",
                Toast.LENGTH_SHORT
            ).show()
        }

        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, value: Int, fromUser: Boolean) {
                if (fromUser) {
                    val d = MusicPlayer.duration
                    position.text = Util.formatMs(d * value / 1000)
                    // Controle remoto da TV: aplica direto
                    if (!userSeeking) MusicPlayer.seekTo(d * value / 1000)
                }
            }

            override fun onStartTrackingTouch(sb: SeekBar) {
                userSeeking = true
            }

            override fun onStopTrackingTouch(sb: SeekBar) {
                userSeeking = false
                MusicPlayer.seekTo(MusicPlayer.duration * sb.progress / 1000)
            }
        })

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    MusicPlayer.current.collect { t ->
                        if (t == null) {
                            finish()
                        } else {
                            title.text = t.title
                            artist.text = t.artist
                            art.load(t.artwork) { crossfade(true) }
                            val downloaded = t.localAudio != null ||
                                Downloads.has(Video(t.url, t.title, t.artist, null, 0, false), DlKind.AUDIO)
                            download.setImageResource(if (downloaded) R.drawable.ic_done else R.drawable.ic_download)
                        }
                    }
                }
                launch {
                    MusicPlayer.playing.collect { p ->
                        play.setImageResource(if (p) R.drawable.ic_pause else R.drawable.ic_play)
                    }
                }
                launch {
                    MusicPlayer.loading.collect { l ->
                        loading.visibility = if (l) View.VISIBLE else View.GONE
                    }
                }
                launch {
                    while (true) {
                        val d = MusicPlayer.duration
                        val p = MusicPlayer.position
                        if (!userSeeking) {
                            seek.progress = if (d > 0) ((p * 1000) / d).toInt() else 0
                            position.text = Util.formatMs(p)
                        }
                        duration.text = Util.formatMs(d)
                        delay(500)
                    }
                }
            }
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
