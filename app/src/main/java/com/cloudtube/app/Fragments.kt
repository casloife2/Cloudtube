package com.cloudtube.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.cloudtube.app.download.DlKind
import com.cloudtube.app.download.DlStatus
import com.cloudtube.app.download.DownloadItem
import com.cloudtube.app.download.Downloads
import com.cloudtube.app.music.MusicPlayer
import com.cloudtube.app.music.Track
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.CircularProgressIndicator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Tela com busca + categorias + lista (base de Vídeos e Músicas). */
abstract class BrowseFragment : Fragment(R.layout.fragment_browse) {

    abstract val pageTitle: String
    abstract val searchHint: String
    abstract val categories: List<Pair<String, String>>
    abstract fun createAdapter(): VideoAdapter
    abstract fun layoutManager(context: Context): RecyclerView.LayoutManager
    abstract suspend fun search(query: String): SearchResult

    protected lateinit var adapter: VideoAdapter
    private lateinit var recycler: RecyclerView
    private lateinit var progress: CircularProgressIndicator
    private lateinit var message: TextView
    private lateinit var searchBox: EditText
    private lateinit var chipRow: LinearLayout

    private var current: SearchResult? = null
    private var loadingMore = false
    private var job: Job? = null
    private var selectedChip: View? = null
    private var lastQuery: String? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        view.findViewById<TextView>(R.id.pageTitle).text = pageTitle
        recycler = view.findViewById(R.id.recycler)
        progress = view.findViewById(R.id.progress)
        message = view.findViewById(R.id.message)
        searchBox = view.findViewById(R.id.search)
        chipRow = view.findViewById(R.id.chips)
        val clear = view.findViewById<ImageButton>(R.id.clear)

        searchBox.hint = searchHint
        adapter = createAdapter()
        recycler.layoutManager = layoutManager(requireContext())
        recycler.adapter = adapter
        recycler.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                val last = when (val lm = rv.layoutManager) {
                    is LinearLayoutManager -> lm.findLastVisibleItemPosition()
                    else -> 0
                }
                if (last >= adapter.itemCount - 6) loadMore()
            }
        })

        searchBox.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH ||
                (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            ) {
                doSearch(); true
            } else false
        }
        searchBox.doAfterTextChanged { clear.visibility = if (it.isNullOrEmpty()) View.GONE else View.VISIBLE }
        clear.setOnClickListener {
            searchBox.setText("")
            chipRow.getChildAt(0)?.let { c -> selectChip(c, categories[0].second) }
        }

        val inflater = LayoutInflater.from(requireContext())
        categories.forEach { (label, query) ->
            val chip = inflater.inflate(R.layout.item_chip, chipRow, false) as TextView
            chip.text = label
            chip.setOnClickListener { selectChip(chip, query) }
            chipRow.addView(chip)
        }
        chipRow.getChildAt(0)?.let { selectChip(it, categories[0].second) }
    }

    fun focusContent() {
        if (::chipRow.isInitialized) chipRow.getChildAt(0)?.requestFocus()
    }

    private fun selectChip(chip: View, query: String) {
        selectedChip?.isSelected = false
        chip.isSelected = true
        selectedChip = chip
        load(query)
    }

    private fun doSearch() {
        val text = searchBox.text.toString().trim()
        if (text.isEmpty()) return
        (requireContext().getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(searchBox.windowToken, 0)
        selectedChip?.isSelected = false
        selectedChip = null
        load(text)
        recycler.requestFocus()
    }

    private fun load(query: String) {
        job?.cancel()
        lastQuery = query
        current = null
        adapter.setItems(emptyList())
        message.visibility = View.GONE
        progress.visibility = View.VISIBLE
        job = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val result = search(query)
                progress.visibility = View.GONE
                current = result
                adapter.setItems(result.videos)
                recycler.scrollToPosition(0)
                if (result.videos.isEmpty()) showMessage("Nada encontrado. Tente outra busca.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                progress.visibility = View.GONE
                showMessage("Não foi possível carregar.\nVerifique a internet e toque numa categoria.\n\n(${e.javaClass.simpleName})")
            }
        }
    }

    private fun loadMore() {
        val prev = current ?: return
        if (loadingMore || prev.nextPage == null) return
        loadingMore = true
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val result = YouTubeRepo.more(prev)
                if (current === prev) {
                    current = result
                    adapter.addItems(result.videos)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            } finally {
                loadingMore = false
            }
        }
    }

    private fun showMessage(text: String) {
        message.text = text
        message.visibility = View.VISIBLE
    }
}

class VideosFragment : BrowseFragment() {
    override val pageTitle = "Vídeos"
    override val searchHint = "Pesquisar vídeos"
    override val categories = listOf(
        "Em alta" to "vídeos em alta Brasil",
        "Notícias" to "notícias Brasil hoje",
        "Infantil" to "desenhos infantis em português",
        "Games" to "gameplay em português",
        "Futebol" to "futebol melhores momentos",
        "Filmes" to "trailer filme dublado",
        "Humor" to "comédia stand up brasileiro",
        "Receitas" to "receitas fáceis",
        "Podcasts" to "podcast completo",
        "Tecnologia" to "tecnologia novidades"
    )

    override fun createAdapter() = VideoAdapter(R.layout.item_video, { video, _ ->
        startActivity(
            Intent(requireContext(), PlayerActivity::class.java)
                .putExtra(PlayerActivity.EXTRA_URL, video.url)
                .putExtra(PlayerActivity.EXTRA_TITLE, video.title)
        )
    })

    override fun layoutManager(context: Context): RecyclerView.LayoutManager {
        val dm = context.resources.displayMetrics
        val widthDp = dm.widthPixels / dm.density
        val span = (widthDp / 320).toInt().coerceIn(1, 5)
        return GridLayoutManager(context, span)
    }

    override suspend fun search(query: String) = YouTubeRepo.searchVideos(query)
}

class MusicFragment : BrowseFragment() {
    override val pageTitle = "Músicas"
    override val searchHint = "Pesquisar músicas e artistas"
    override val categories = listOf(
        "Top Brasil" to "top hits brasil",
        "Sertanejo" to "sertanejo",
        "Funk" to "funk",
        "Pagode" to "pagode",
        "Gospel" to "gospel",
        "Forró" to "forró piseiro",
        "MPB" to "mpb",
        "Rap / Trap" to "trap brasileiro",
        "Rock" to "rock",
        "Eletrônica" to "eletrônica",
        "Internacional" to "pop hits",
        "Anos 80" to "anos 80 internacional"
    )

    override fun createAdapter() = VideoAdapter(
        R.layout.item_song,
        onClick = { _, pos ->
            MusicPlayer.play(requireContext(), adapter.items.map { Track.from(it) }, pos)
        },
        onAction = { video ->
            if (Downloads.has(video, DlKind.AUDIO)) {
                Toast.makeText(requireContext(), "Já está nos Downloads", Toast.LENGTH_SHORT).show()
            } else {
                Downloads.enqueue(requireContext(), video, DlKind.AUDIO)
                Toast.makeText(requireContext(), "Baixando \"${video.title}\"", Toast.LENGTH_SHORT).show()
            }
        },
        isDownloaded = { Downloads.has(it, DlKind.AUDIO) }
    )

    override fun layoutManager(context: Context): RecyclerView.LayoutManager {
        val dm = context.resources.displayMetrics
        val widthDp = dm.widthPixels / dm.density
        val span = (widthDp / 420).toInt().coerceIn(1, 3)
        return GridLayoutManager(context, span)
    }

    override suspend fun search(query: String) = YouTubeRepo.searchMusic(query)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                Downloads.items.collect { adapter.refresh() }
            }
        }
    }
}

class DownloadsFragment : Fragment(R.layout.fragment_downloads) {
    private lateinit var adapter: DownloadAdapter

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val recycler = view.findViewById<RecyclerView>(R.id.recycler)
        val empty = view.findViewById<View>(R.id.empty)
        val summary = view.findViewById<TextView>(R.id.summary)

        adapter = DownloadAdapter(onClick = ::openItem, onDelete = ::confirmDelete)
        val dm = resources.displayMetrics
        val span = ((dm.widthPixels / dm.density) / 460).toInt().coerceIn(1, 3)
        recycler.layoutManager = GridLayoutManager(requireContext(), span)
        recycler.adapter = adapter

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                Downloads.items.collect { list ->
                    adapter.submit(list)
                    empty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
                    val done = list.filter { it.status == DlStatus.DONE }
                    val videos = done.count { it.kind == DlKind.VIDEO }
                    val songs = done.count { it.kind == DlKind.AUDIO }
                    val size = done.sumOf { it.bytes }
                    summary.text = if (list.isEmpty()) "Assista e ouça sem internet"
                    else "$videos vídeos  •  $songs músicas  •  ${Util.formatSize(size)} usados"
                }
            }
        }
    }

    private fun openItem(item: DownloadItem) {
        when (item.status) {
            DlStatus.DONE -> if (item.kind == DlKind.VIDEO) {
                startActivity(
                    Intent(requireContext(), PlayerActivity::class.java)
                        .putExtra(PlayerActivity.EXTRA_DOWNLOAD, item.key)
                        .putExtra(PlayerActivity.EXTRA_TITLE, item.title)
                )
            } else {
                val audios = Downloads.doneAudios
                val tracks = audios.map {
                    Track(
                        id = it.key, url = it.url, title = it.title, artist = it.channel,
                        artwork = if (it.thumbFile.exists()) it.thumbFile.absolutePath else null,
                        durationSec = it.durationSec, localAudio = it.audioFile.absolutePath
                    )
                }
                MusicPlayer.play(requireContext(), tracks, audios.indexOfFirst { it.key == item.key })
            }
            DlStatus.FAILED -> {
                val v = Video(item.url, item.title, item.channel, null, item.durationSec, false)
                val height = item.quality.removeSuffix("p").toIntOrNull() ?: 720
                Downloads.enqueue(requireContext(), v, item.kind, height)
            }
            else -> Toast.makeText(requireContext(), "Ainda baixando…", Toast.LENGTH_SHORT).show()
        }
    }

    private fun confirmDelete(item: DownloadItem) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(if (item.isActive) "Cancelar download?" else "Apagar download?")
            .setMessage(item.title)
            .setPositiveButton(if (item.isActive) "Cancelar download" else "Apagar") { _, _ ->
                Downloads.delete(item)
            }
            .setNegativeButton("Voltar", null)
            .show()
    }
}
