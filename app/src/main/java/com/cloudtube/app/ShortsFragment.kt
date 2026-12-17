package com.cloudtube.app

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import coil.load
import com.cloudtube.app.data.Taste
import com.cloudtube.app.download.DlKind
import com.cloudtube.app.download.Downloads
import com.cloudtube.app.music.MusicPlayer
import com.cloudtube.app.player.StreamResolver
import com.google.android.exoplayer2.ExoPlayer
import com.google.android.exoplayer2.Player
import com.google.android.exoplayer2.ui.AspectRatioFrameLayout
import com.google.android.exoplayer2.ui.StyledPlayerView
import com.google.android.material.progressindicator.CircularProgressIndicator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.schabi.newpipe.extractor.stream.StreamInfo

/** Aba Shorts: vídeos curtos em tela cheia, deslizando para cima. */
class ShortsFragment : Fragment(R.layout.fragment_shorts) {

    private val items = mutableListOf<Video>()
    private val cache = mutableMapOf<String, StreamInfo>()
    private lateinit var pager: ViewPager2
    private lateinit var progress: CircularProgressIndicator
    private lateinit var message: TextView
    private lateinit var adapter: ShortsAdapter
    private lateinit var resolver: StreamResolver
    private var playerView: StyledPlayerView? = null
    private var player: ExoPlayer? = null
    private var playJob: Job? = null
    private var loading = false
    private var topics: List<String> = emptyList()
    private var topicIndex = 0
    private var currentPos = 0
    private var userPaused = false

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        pager = view.findViewById(R.id.pager)
        progress = view.findViewById(R.id.progress)
        message = view.findViewById(R.id.message)
        resolver = StreamResolver(requireContext())

        adapter = ShortsAdapter()
        pager.adapter = adapter
        pager.offscreenPageLimit = 1
        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                currentPos = position
                userPaused = false
                attachAndPlay(position)
                if (position >= items.size - 4) loadMore()
            }
        })

        playerView = StyledPlayerView(requireContext()).apply {
            useController = false
            isFocusable = false
            isFocusableInTouchMode = false
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            setShutterBackgroundColor(Color.TRANSPARENT)
            setKeepContentOnPlayerReset(false)
            resizeMode = if (Util.isTv(requireContext())) AspectRatioFrameLayout.RESIZE_MODE_FIT
            else AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        topics = Taste.shortsTopics()
        loadMore()
    }

    private fun ensurePlayer(): ExoPlayer {
        player?.let { return it }
        val p = ExoPlayer.Builder(requireContext()).build()
        p.repeatMode = Player.REPEAT_MODE_ONE
        p.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                progress.visibility = if (state == Player.STATE_BUFFERING) View.VISIBLE else View.GONE
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                updatePausedIcon()
            }

            override fun onPlayerError(error: com.google.android.exoplayer2.PlaybackException) {
                progress.visibility = View.GONE
                items.getOrNull(currentPos)?.let { cache.remove(it.url) }
                showError(true)
            }
        })
        playerView?.player = p
        player = p
        return p
    }

    private fun loadMore() {
        if (loading || topics.isEmpty()) return
        loading = true
        if (items.isEmpty()) progress.visibility = View.VISIBLE
        val topic = topics[topicIndex % topics.size]
        topicIndex++
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val urls = items.map { it.url }.toSet()
                val fresh = YouTubeRepo.shorts(topic).filter { it.url !in urls }.shuffled()
                val start = items.size
                items.addAll(fresh)
                adapter.notifyItemRangeInserted(start, fresh.size)
                message.visibility = View.GONE
                if (start == 0 && fresh.isNotEmpty()) {
                    pager.post { attachAndPlay(0) }
                }
                if (items.size < 6 && topicIndex < topics.size) {
                    loading = false
                    loadMore()
                    return@launch
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (items.isEmpty()) {
                    progress.visibility = View.GONE
                    message.text = "Não foi possível carregar os Shorts.\nVerifique a internet."
                    message.visibility = View.VISIBLE
                }
            } finally {
                loading = false
            }
        }
    }

    private fun holderAt(pos: Int): ShortsAdapter.Holder? {
        val rv = pager.getChildAt(0) as? RecyclerView ?: return null
        return rv.findViewHolderForAdapterPosition(pos) as? ShortsAdapter.Holder
    }

    private fun attachAndPlay(pos: Int) {
        val video = items.getOrNull(pos) ?: return
        val pv = playerView ?: return
        val holder = holderAt(pos)
        if (holder == null) {
            pager.post { if (currentPos == pos && holderAt(pos) != null) attachAndPlay(pos) }
            return
        }
        (pv.parent as? ViewGroup)?.removeView(pv)
        holder.slot.addView(pv)
        play(video, pos)
    }

    private fun play(video: Video, pos: Int) {
        if (isHidden || !isResumed) return
        MusicPlayer.pause()
        showError(false)
        val p = ensurePlayer()
        p.stop()
        playJob?.cancel()
        progress.visibility = View.VISIBLE
        playJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val info = cache[video.url] ?: YouTubeRepo.stream(video.url).also { cache[video.url] = it }
                if (currentPos != pos) return@launch
                p.setMediaSource(resolver.build(info, 720).first)
                p.prepare()
                p.playWhenReady = !userPaused
                Taste.onShortWatched(video)
                // Já prepara o próximo para abrir mais rápido
                items.getOrNull(pos + 1)?.let { next ->
                    if (!cache.containsKey(next.url)) {
                        runCatching { cache[next.url] = YouTubeRepo.stream(next.url) }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                progress.visibility = View.GONE
                cache.remove(video.url)
                // Não pula sozinho: mostra o aviso e deixa a pessoa decidir
                if (currentPos == pos) showError(true)
            }
        }
    }

    private fun showError(show: Boolean) {
        holderAt(currentPos)?.errorView?.visibility = if (show) View.VISIBLE else View.GONE
    }

    private fun retry() {
        showError(false)
        userPaused = false
        attachAndPlay(currentPos)
    }

    fun togglePause() {
        if (holderAt(currentPos)?.errorView?.visibility == View.VISIBLE) {
            retry(); return
        }
        val p = player ?: return
        userPaused = p.isPlaying
        if (p.isPlaying) p.pause() else p.play()
        updatePausedIcon()
    }

    fun next() {
        if (currentPos < items.size - 1) pager.setCurrentItem(currentPos + 1, true)
    }

    fun previous() {
        if (currentPos > 0) pager.setCurrentItem(currentPos - 1, true)
    }

    private fun updatePausedIcon() {
        holderAt(currentPos)?.pausedIcon?.visibility =
            if (userPaused && player?.isPlaying != true) View.VISIBLE else View.GONE
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (hidden) player?.pause() else if (items.isNotEmpty()) attachAndPlay(currentPos)
    }

    override fun onPause() {
        super.onPause()
        player?.pause()
    }

    override fun onResume() {
        super.onResume()
        if (!isHidden && items.isNotEmpty() && player != null && !userPaused) player?.play()
    }

    override fun onDestroyView() {
        playJob?.cancel()
        player?.release()
        player = null
        playerView = null
        super.onDestroyView()
    }

    inner class ShortsAdapter : RecyclerView.Adapter<ShortsAdapter.Holder>() {
        override fun getItemCount() = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_short, parent, false))

        override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(items[position])

        inner class Holder(view: View) : RecyclerView.ViewHolder(view) {
            val slot: FrameLayout = view.findViewById(R.id.slot)
            val pausedIcon: ImageView = view.findViewById(R.id.pausedIcon)
            val errorView: TextView = view.findViewById(R.id.shortError)
            private val thumb: ImageView = view.findViewById(R.id.thumb)
            private val title: TextView = view.findViewById(R.id.title)
            private val channel: TextView = view.findViewById(R.id.channel)

            fun bind(v: Video) {
                title.text = v.title
                channel.text = "@" + v.channel
                thumb.load(v.thumbnail)
                pausedIcon.visibility = View.GONE
                errorView.visibility = View.GONE
                errorView.setOnClickListener { retry() }
                itemView.findViewById<View>(R.id.tapArea).setOnClickListener { togglePause() }
                itemView.findViewById<View>(R.id.btnDownload).setOnClickListener {
                    val ok = Downloads.enqueue(requireContext(), v, DlKind.VIDEO, 720)
                    Toast.makeText(
                        requireContext(),
                        if (ok) "Baixando o short" else "Já está nos Downloads",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                itemView.findViewById<View>(R.id.btnOpen).setOnClickListener {
                    player?.pause()
                    userPaused = true
                    startActivity(
                        Intent(requireContext(), PlayerActivity::class.java)
                            .putExtra(PlayerActivity.EXTRA_URL, v.url)
                            .putExtra(PlayerActivity.EXTRA_TITLE, v.title)
                    )
                }
            }
        }
    }
}
