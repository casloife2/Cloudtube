package com.cloudtube.app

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
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private val categories = listOf(
        "Em alta" to "vídeos em alta Brasil",
        "Música" to "músicas mais tocadas Brasil",
        "Notícias" to "notícias Brasil hoje",
        "Infantil" to "desenhos infantis em português",
        "Games" to "games gameplay em português",
        "Esportes" to "esportes melhores momentos",
        "Filmes" to "trailer filme dublado",
        "Podcasts" to "podcast completo"
    )

    private lateinit var adapter: VideoAdapter
    private lateinit var recycler: RecyclerView
    private lateinit var progress: ProgressBar
    private lateinit var message: TextView
    private lateinit var searchBox: EditText
    private lateinit var chipRow: LinearLayout

    private var current: SearchResult? = null
    private var loadingMore = false
    private var job: Job? = null
    private var selectedChip: View? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        recycler = findViewById(R.id.recycler)
        progress = findViewById(R.id.progress)
        message = findViewById(R.id.message)
        searchBox = findViewById(R.id.search)
        chipRow = findViewById(R.id.chips)

        adapter = VideoAdapter { openVideo(it) }
        val widthDp = resources.displayMetrics.widthPixels / resources.displayMetrics.density
        val span = (widthDp / 300).toInt().coerceIn(1, 5)
        recycler.layoutManager = GridLayoutManager(this, span)
        recycler.adapter = adapter
        recycler.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                val lm = rv.layoutManager as GridLayoutManager
                if (lm.findLastVisibleItemPosition() >= adapter.itemCount - 6) loadMore()
            }
        })

        findViewById<ImageButton>(R.id.searchButton).setOnClickListener { doSearch() }
        searchBox.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH ||
                (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            ) {
                doSearch(); true
            } else false
        }

        buildChips()
        if (savedInstanceState == null) {
            chipRow.getChildAt(0)?.let { selectChip(it, categories[0].second) }
            chipRow.getChildAt(0)?.requestFocus()
        }
    }

    private fun buildChips() {
        val inflater = LayoutInflater.from(this)
        categories.forEach { (label, query) ->
            val chip = inflater.inflate(R.layout.item_chip, chipRow, false) as TextView
            chip.text = label
            chip.setOnClickListener { selectChip(chip, query) }
            chipRow.addView(chip)
        }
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
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(searchBox.windowToken, 0)
        selectedChip?.isSelected = false
        selectedChip = null
        load(text)
        recycler.requestFocus()
    }

    private fun load(query: String) {
        job?.cancel()
        current = null
        adapter.setItems(emptyList())
        message.visibility = View.GONE
        progress.visibility = View.VISIBLE
        job = lifecycleScope.launch {
            try {
                val result = YouTubeRepo.search(query)
                progress.visibility = View.GONE
                current = result
                adapter.setItems(result.videos)
                if (result.videos.isEmpty()) showMessage("Nenhum vídeo encontrado.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                progress.visibility = View.GONE
                showMessage("Não foi possível carregar.\n${e.javaClass.simpleName}: ${e.message ?: ""}")
            }
        }
    }

    private fun loadMore() {
        val prev = current ?: return
        if (loadingMore || prev.nextPage == null) return
        loadingMore = true
        lifecycleScope.launch {
            try {
                val result = YouTubeRepo.more(prev)
                if (current === prev) {
                    current = result
                    adapter.addItems(result.videos)
                }
            } catch (_: Exception) {
                // ignora: tenta de novo no próximo scroll
            } finally {
                loadingMore = false
            }
        }
    }

    private fun showMessage(text: String) {
        message.text = text
        message.visibility = View.VISIBLE
    }

    private fun openVideo(video: Video) {
        startActivity(
            Intent(this, PlayerActivity::class.java)
                .putExtra(PlayerActivity.EXTRA_URL, video.url)
                .putExtra(PlayerActivity.EXTRA_TITLE, video.title)
        )
    }
}
