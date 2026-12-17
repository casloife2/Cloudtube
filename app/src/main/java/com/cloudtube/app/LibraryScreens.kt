package com.cloudtube.app

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.cloudtube.app.data.Library
import com.cloudtube.app.data.LibraryState
import com.cloudtube.app.data.Taste
import com.cloudtube.app.download.Downloads
import com.cloudtube.app.music.MusicPlayer
import com.cloudtube.app.music.Track
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

enum class LibKind { LIKED, DOWNLOADED, RECENT, FOLDER, PLAYLIST }

data class LibRow(
    val kind: LibKind,
    val id: String,
    val title: String,
    val subtitle: String,
    val art: String?
)

class LibraryAdapter(
    private val onClick: (LibRow) -> Unit,
    private val onMore: (LibRow) -> Unit
) : RecyclerView.Adapter<LibraryAdapter.Holder>() {
    private var rows: List<LibRow> = emptyList()

    fun submit(list: List<LibRow>) {
        rows = list
        notifyDataSetChanged()
    }

    override fun getItemCount() = rows.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_library, parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(rows[position])

    inner class Holder(view: View) : RecyclerView.ViewHolder(view) {
        private val cover: ImageView = view.findViewById(R.id.cover)
        private val icon: ImageView = view.findViewById(R.id.icon)
        private val title: TextView = view.findViewById(R.id.title)
        private val subtitle: TextView = view.findViewById(R.id.subtitle)
        private val more: ImageButton = view.findViewById(R.id.more)

        fun bind(row: LibRow) {
            title.text = row.title
            subtitle.text = row.subtitle
            bindCover(cover, icon, row.kind, row.art)
            more.visibility = if (row.kind == LibKind.FOLDER || row.kind == LibKind.PLAYLIST) View.VISIBLE else View.GONE
            more.setOnClickListener { onMore(row) }
            itemView.setOnClickListener { onClick(row) }
        }
    }

    companion object {
        fun bindCover(cover: ImageView, icon: ImageView, kind: LibKind, art: String?) {
            val iconRes = when (kind) {
                LibKind.LIKED -> R.drawable.ic_heart
                LibKind.DOWNLOADED -> R.drawable.ic_download
                LibKind.RECENT -> R.drawable.ic_history
                LibKind.FOLDER -> R.drawable.ic_folder
                LibKind.PLAYLIST -> R.drawable.ic_music
            }
            if (kind == LibKind.PLAYLIST && art != null) {
                cover.background = null
                cover.load(art) { crossfade(true) }
                icon.visibility = View.GONE
            } else {
                cover.setImageDrawable(null)
                cover.setBackgroundResource(if (kind == LibKind.LIKED) R.drawable.bg_liked else R.drawable.bg_tile)
                icon.setImageResource(iconRes)
                icon.visibility = View.VISIBLE
            }
        }
    }
}

/** Aba Biblioteca: curtidas, baixadas, recentes, pastas e playlists. */
class LibraryFragment : Fragment(R.layout.fragment_library) {
    private var folderId: String? = null
    private lateinit var adapter: LibraryAdapter
    private lateinit var back: ImageButton
    private lateinit var logo: View
    private lateinit var titleView: TextView
    private lateinit var summary: TextView
    private val backCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = openFolder(null)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        back = view.findViewById(R.id.back)
        logo = view.findViewById(R.id.logo)
        titleView = view.findViewById(R.id.pageTitle)
        summary = view.findViewById(R.id.summary)
        val recycler = view.findViewById<RecyclerView>(R.id.recycler)

        adapter = LibraryAdapter(::openRow, ::more)
        val dm = resources.displayMetrics
        val span = ((dm.widthPixels / dm.density) / 460).toInt().coerceIn(1, 3)
        recycler.layoutManager = GridLayoutManager(requireContext(), span)
        recycler.adapter = adapter

        back.setOnClickListener { openFolder(null) }
        view.findViewById<View>(R.id.add).setOnClickListener { create() }
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, backCallback)

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(Library.state, Downloads.items, MusicPlayer.current) { s, _, _ -> s }
                    .collect { render(it) }
            }
        }
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        backCallback.isEnabled = !hidden && folderId != null
    }

    private fun openFolder(id: String?) {
        folderId = id
        backCallback.isEnabled = id != null
        render(Library.state.value)
    }

    private fun render(s: LibraryState) {
        val fid = folderId
        val folder = fid?.let { id -> s.folders.firstOrNull { it.id == id } }
        if (fid != null && folder == null) {
            folderId = null
            backCallback.isEnabled = false
        }
        val inFolder = folder != null
        back.visibility = if (inFolder) View.VISIBLE else View.GONE
        logo.visibility = if (inFolder) View.GONE else View.VISIBLE
        titleView.text = folder?.name ?: "Biblioteca"

        val rows = mutableListOf<LibRow>()
        if (!inFolder) {
            rows += LibRow(LibKind.LIKED, "liked", "Músicas curtidas", "Playlist  •  ${s.liked.size} músicas", null)
            rows += LibRow(LibKind.DOWNLOADED, "downloaded", "Baixadas", "Offline  •  ${Downloads.doneAudios.size} músicas", null)
            rows += LibRow(LibKind.RECENT, "recent", "Tocadas recentemente", "${Taste.recentSongs.size.coerceAtMost(100)} músicas", null)
            s.folders.sortedBy { it.name.lowercase() }.forEach { f ->
                val n = s.playlists.count { it.folderId == f.id }
                rows += LibRow(LibKind.FOLDER, f.id, f.name, "Pasta  •  $n playlists", null)
            }
        }
        s.playlists.filter { it.folderId == folder?.id }.sortedByDescending { it.created }.forEach { p ->
            rows += LibRow(LibKind.PLAYLIST, p.id, p.name, "Playlist  •  ${p.tracks.size} músicas", p.tracks.firstOrNull()?.artwork)
        }
        summary.text = if (inFolder) "Pasta  •  ${rows.size} playlists"
        else "${s.playlists.size} playlists  •  ${s.folders.size} pastas"
        adapter.submit(rows)
    }

    private fun openRow(row: LibRow) {
        if (row.kind == LibKind.FOLDER) {
            openFolder(row.id)
            return
        }
        startActivity(
            Intent(requireContext(), PlaylistActivity::class.java)
                .putExtra(PlaylistActivity.EXTRA_KIND, row.kind.name)
                .putExtra(PlaylistActivity.EXTRA_ID, row.id)
        )
    }

    private fun create() {
        val ctx = requireContext()
        val options = if (folderId == null) arrayOf("Nova playlist", "Nova pasta") else arrayOf("Nova playlist nesta pasta")
        MaterialAlertDialogBuilder(ctx)
            .setTitle("Criar")
            .setItems(options) { _, which ->
                if (which == 0) SongMenu.askText(ctx, "Nova playlist", "") { Library.createPlaylist(it, folderId) }
                else SongMenu.askText(ctx, "Nova pasta", "") { Library.createFolder(it) }
            }
            .show()
    }

    private fun more(row: LibRow) {
        val ctx = requireContext()
        if (row.kind == LibKind.FOLDER) {
            MaterialAlertDialogBuilder(ctx)
                .setTitle(row.title)
                .setItems(arrayOf("Renomear pasta", "Excluir pasta (mantém as playlists)")) { _, which ->
                    if (which == 0) SongMenu.askText(ctx, "Renomear pasta", row.title) { Library.renameFolder(row.id, it) }
                    else Library.deleteFolder(row.id)
                }
                .show()
        } else {
            PlaylistActivity.playlistMenu(ctx, row.id) {}
        }
    }
}

/** Tela de uma playlist (ou curtidas / baixadas / recentes). */
class PlaylistActivity : AppCompatActivity() {
    private lateinit var kind: LibKind
    private lateinit var id: String
    private var tracks: List<Track> = emptyList()
    private lateinit var adapter: VideoAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_playlist)
        kind = LibKind.valueOf(intent.getStringExtra(EXTRA_KIND) ?: LibKind.LIKED.name)
        id = intent.getStringExtra(EXTRA_ID) ?: ""

        val root = findViewById<View>(R.id.root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsetsCompat.CONSUMED
        }

        findViewById<View>(R.id.back).setOnClickListener { finish() }
        val more = findViewById<View>(R.id.more)
        more.visibility = if (kind == LibKind.PLAYLIST) View.VISIBLE else View.GONE
        more.setOnClickListener { playlistMenu(this, id) { finish() } }

        adapter = VideoAdapter(
            R.layout.item_song,
            onClick = { _, pos -> MusicPlayer.play(this, tracks, pos) },
            onAction = action@{ v ->
                val t = tracks.firstOrNull { it.url == v.url } ?: return@action
                SongMenu.show(this, t, if (kind == LibKind.PLAYLIST) id else null)
            }
        )
        val recycler = findViewById<RecyclerView>(R.id.recycler)
        val dm = resources.displayMetrics
        val span = ((dm.widthPixels / dm.density) / 460).toInt().coerceIn(1, 3)
        recycler.layoutManager = GridLayoutManager(this, span)
        recycler.adapter = adapter

        findViewById<View>(R.id.playAll).setOnClickListener { MusicPlayer.play(this, tracks, 0) }
        findViewById<View>(R.id.shuffle).setOnClickListener { MusicPlayer.play(this, tracks, 0, shuffle = true) }
        findViewById<View>(R.id.playAll).requestFocus()

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(Library.state, Downloads.items) { s, _ -> s }.collect { render(it) }
            }
        }
    }

    private fun render(s: LibraryState) {
        val title: String
        val label: String
        when (kind) {
            LibKind.LIKED -> { tracks = s.liked; title = "Músicas curtidas"; label = "PLAYLIST" }
            LibKind.RECENT -> { tracks = Taste.recentSongs.take(100); title = "Tocadas recentemente"; label = "HISTÓRICO" }
            LibKind.DOWNLOADED -> {
                tracks = Downloads.doneAudios.map {
                    Track(
                        id = it.key, url = it.url, title = it.title, artist = it.channel,
                        artwork = if (it.thumbFile.exists()) it.thumbFile.absolutePath else null,
                        durationSec = it.durationSec, localAudio = it.audioFile.absolutePath
                    )
                }
                title = "Baixadas"; label = "OFFLINE"
            }
            else -> {
                val p = Library.playlist(id)
                if (p == null) { finish(); return }
                tracks = p.tracks; title = p.name
                label = p.folderId?.let { f -> Library.folder(f)?.name?.let { "PLAYLIST  •  ${it.uppercase()}" } } ?: "PLAYLIST"
            }
        }
        findViewById<TextView>(R.id.title).text = title
        findViewById<TextView>(R.id.kindLabel).text = label
        val total = tracks.sumOf { it.durationSec }
        val dur = if (total > 0) "  •  ${total / 60} min" else ""
        findViewById<TextView>(R.id.subtitle).text = "${tracks.size} músicas$dur"
        LibraryAdapter.bindCover(
            findViewById(R.id.cover), findViewById(R.id.icon), kind, tracks.firstOrNull()?.artwork
        )
        findViewById<View>(R.id.empty).visibility = if (tracks.isEmpty()) View.VISIBLE else View.GONE
        findViewById<View>(R.id.playAll).isEnabled = tracks.isNotEmpty()
        findViewById<View>(R.id.shuffle).isEnabled = tracks.isNotEmpty()
        adapter.setItems(tracks.map { Video(it.url, it.title, it.artist, it.artwork, it.durationSec, false) })
    }

    companion object {
        const val EXTRA_KIND = "kind"
        const val EXTRA_ID = "id"

        /** Opções de uma playlist: renomear, mover para pasta, excluir. */
        fun playlistMenu(ctx: android.content.Context, playlistId: String, onDeleted: () -> Unit) {
            val p = Library.playlist(playlistId) ?: return
            MaterialAlertDialogBuilder(ctx)
                .setTitle(p.name)
                .setItems(arrayOf("Renomear", "Mover para pasta", "Excluir playlist")) { _, which ->
                    when (which) {
                        0 -> SongMenu.askText(ctx, "Renomear playlist", p.name) { Library.renamePlaylist(p.id, it) }
                        1 -> {
                            val folders = Library.state.value.folders.sortedBy { it.name.lowercase() }
                            val names = listOf("Sem pasta", "＋  Nova pasta") + folders.map { it.name }
                            MaterialAlertDialogBuilder(ctx)
                                .setTitle("Mover para")
                                .setItems(names.toTypedArray()) { _, w ->
                                    when (w) {
                                        0 -> Library.movePlaylist(p.id, null)
                                        1 -> SongMenu.askText(ctx, "Nova pasta", "") { name ->
                                            Library.movePlaylist(p.id, Library.createFolder(name).id)
                                        }
                                        else -> Library.movePlaylist(p.id, folders[w - 2].id)
                                    }
                                }
                                .show()
                        }
                        2 -> MaterialAlertDialogBuilder(ctx)
                            .setTitle("Excluir \"${p.name}\"?")
                            .setPositiveButton("Excluir") { _, _ ->
                                Library.deletePlaylist(p.id)
                                onDeleted()
                            }
                            .setNegativeButton("Cancelar", null)
                            .show()
                    }
                }
                .show()
        }
    }
}
