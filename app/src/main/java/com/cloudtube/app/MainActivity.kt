package com.cloudtube.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import coil.load
import com.cloudtube.app.music.MusicPlayer
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.navigationrail.NavigationRailView
import com.google.android.material.progressindicator.LinearProgressIndicator
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var bottomNav: BottomNavigationView
    private lateinit var rail: NavigationRailView
    private var isTv = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!LoginActivity.isUnlocked(this)) {
            startActivity(Intent(this, LoginActivity::class.java))
            finish()
            return
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_main)
        isTv = Util.isTv(this)

        // Respeita a barra de status e a barra de navegação (gestos/botões)
        val root = findViewById<View>(R.id.root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
            WindowInsetsCompat.CONSUMED
        }

        bottomNav = findViewById(R.id.bottomNav)
        rail = findViewById(R.id.rail)
        if (isTv) {
            bottomNav.visibility = View.GONE
            rail.visibility = View.VISIBLE
            rail.setOnItemSelectedListener { show(it.itemId); true }
        } else {
            bottomNav.setOnItemSelectedListener { show(it.itemId); true }
        }

        if (savedInstanceState == null) {
            val tab = tabFromIntent(intent) ?: R.id.nav_videos
            selectTab(tab)
        }

        setupMiniPlayer()
        askNotificationPermission()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        tabFromIntent(intent)?.let { selectTab(it) }
    }

    private fun tabFromIntent(intent: Intent?): Int? =
        when (intent?.getStringExtra(EXTRA_TAB)) {
            TAB_DOWNLOADS -> R.id.nav_downloads
            TAB_MUSIC -> R.id.nav_music
            else -> null
        }

    private fun selectTab(id: Int) {
        if (isTv) rail.selectedItemId = id else bottomNav.selectedItemId = id
        show(id)
    }

    private var currentTab = R.id.nav_videos

    private fun show(itemId: Int) {
        currentTab = itemId
        val tag = itemId.toString()
        val fm = supportFragmentManager
        val tx = fm.beginTransaction()
        fm.fragments.forEach { if (it.tag != tag) tx.hide(it) }
        var target = fm.findFragmentByTag(tag)
        if (target == null) {
            target = createFragment(itemId)
            tx.add(R.id.content, target, tag)
        } else {
            tx.show(target)
        }
        tx.commitNow()
        findViewById<View>(R.id.miniPlayer)?.visibility =
            if (MusicPlayer.current.value == null || itemId == R.id.nav_shorts) View.GONE else View.VISIBLE
    }

    private fun createFragment(itemId: Int): Fragment = when (itemId) {
        R.id.nav_shorts -> ShortsFragment()
        R.id.nav_library -> LibraryFragment()
        R.id.nav_music -> MusicFragment()
        R.id.nav_downloads -> DownloadsFragment()
        else -> VideosFragment()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // Shorts no controle remoto: cima/baixo troca o vídeo, OK pausa
        if (currentTab == R.id.nav_shorts && event.action == KeyEvent.ACTION_DOWN &&
            currentFocus?.let { isInside(it, rail) || isInside(it, bottomNav) } != true
        ) {
            val shorts = supportFragmentManager.findFragmentByTag(R.id.nav_shorts.toString()) as? ShortsFragment
            if (shorts != null) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_MEDIA_NEXT -> { shorts.next(); return true }
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { shorts.previous(); return true }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { shorts.togglePause(); return true }
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun isInside(view: View, parent: View): Boolean {
        var v: View? = view
        while (v != null) {
            if (v === parent) return true
            v = v.parent as? View
        }
        return false
    }

    private fun setupMiniPlayer() {
        val mini = findViewById<View>(R.id.miniPlayer)
        val art = mini.findViewById<ImageView>(R.id.miniArt)
        val title = mini.findViewById<TextView>(R.id.miniTitle)
        val artist = mini.findViewById<TextView>(R.id.miniArtist)
        val play = mini.findViewById<ImageButton>(R.id.miniPlay)
        val next = mini.findViewById<ImageButton>(R.id.miniNext)
        val bar = mini.findViewById<LinearProgressIndicator>(R.id.miniProgress)

        mini.setOnClickListener { startActivity(Intent(this, MusicPlayerActivity::class.java)) }
        play.setOnClickListener { MusicPlayer.toggle() }
        next.setOnClickListener { MusicPlayer.next() }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    MusicPlayer.current.collect { t ->
                        mini.visibility = if (t == null || currentTab == R.id.nav_shorts) View.GONE else View.VISIBLE
                        if (t != null) {
                            title.text = t.title
                            artist.text = t.artist
                            art.load(t.artwork) { crossfade(true) }
                        }
                    }
                }
                launch {
                    MusicPlayer.playing.collect { p ->
                        play.setImageResource(if (p) R.drawable.ic_pause else R.drawable.ic_play)
                    }
                }
                launch {
                    while (true) {
                        val d = MusicPlayer.duration
                        bar.progress = if (d > 0) ((MusicPlayer.position * 1000) / d).toInt() else 0
                        delay(500)
                    }
                }
            }
        }
    }

    private fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 10)
        }
    }

    companion object {
        const val EXTRA_TAB = "tab"
        const val TAB_DOWNLOADS = "downloads"
        const val TAB_MUSIC = "music"
    }
}
