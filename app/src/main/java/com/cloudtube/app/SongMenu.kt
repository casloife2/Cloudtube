package com.cloudtube.app

import android.content.Context
import android.text.InputType
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import com.cloudtube.app.data.Library
import com.cloudtube.app.download.DlKind
import com.cloudtube.app.download.Downloads
import com.cloudtube.app.music.MusicPlayer
import com.cloudtube.app.music.Track
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** Menu de opções de uma música (curtir, playlist, tocar a seguir, baixar). */
object SongMenu {

    fun show(context: Context, track: Track, fromPlaylist: String? = null) {
        val liked = Library.isLiked(track.id)
        val video = Video(track.url, track.title, track.artist, track.artwork, track.durationSec, false)
        val downloaded = Downloads.has(video, DlKind.AUDIO)

        val labels = mutableListOf<String>()
        val actions = mutableListOf<() -> Unit>()
        fun add(label: String, action: () -> Unit) {
            labels.add(label); actions.add(action)
        }

        add(if (liked) "♥  Remover das curtidas" else "♡  Curtir") {
            val now = Library.toggleLike(track)
            toast(context, if (now) "Adicionada às Músicas curtidas" else "Removida das curtidas")
        }
        add("＋  Adicionar à playlist") { pickPlaylist(context, track) }
        add("▶  Tocar a seguir") {
            MusicPlayer.playNext(context, track)
            toast(context, "Vai tocar a seguir")
        }
        if (!downloaded && track.localAudio == null) {
            add("⤓  Baixar para ouvir offline") {
                Downloads.enqueue(context, video, DlKind.AUDIO)
                toast(context, "Baixando \"${track.title}\"")
            }
        }
        if (fromPlaylist != null) {
            add("✕  Remover desta playlist") { Library.removeFromPlaylist(fromPlaylist, track.id) }
        }

        MaterialAlertDialogBuilder(context)
            .setTitle(track.title)
            .setItems(labels.toTypedArray()) { _, which -> actions[which]() }
            .show()
    }

    fun pickPlaylist(context: Context, track: Track) {
        val state = Library.state.value
        val playlists = state.playlists.sortedBy { it.name.lowercase() }
        val names = listOf("＋  Nova playlist") + playlists.map { p ->
            val folder = p.folderId?.let { id -> state.folders.firstOrNull { it.id == id }?.name }
            if (folder != null) "$folder  ›  ${p.name}" else p.name
        }
        MaterialAlertDialogBuilder(context)
            .setTitle("Adicionar à playlist")
            .setItems(names.toTypedArray()) { _, which ->
                if (which == 0) {
                    askText(context, "Nova playlist", "") { name ->
                        val p = Library.createPlaylist(name)
                        Library.addToPlaylist(p.id, track)
                        toast(context, "Adicionada a \"${p.name}\"")
                    }
                } else {
                    val p = playlists[which - 1]
                    val ok = Library.addToPlaylist(p.id, track)
                    toast(context, if (ok) "Adicionada a \"${p.name}\"" else "Já está em \"${p.name}\"")
                }
            }
            .show()
    }

    fun askText(context: Context, title: String, initial: String, onOk: (String) -> Unit) {
        val input = EditText(context).apply {
            setText(initial)
            setSelection(initial.length)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            hint = "Nome"
        }
        val pad = (20 * context.resources.displayMetrics.density).toInt()
        val box = FrameLayout(context).apply {
            setPadding(pad, pad / 2, pad, 0)
            addView(input)
        }
        MaterialAlertDialogBuilder(context)
            .setTitle(title)
            .setView(box)
            .setPositiveButton("Salvar") { _, _ ->
                val text = input.text.toString().trim()
                if (text.isNotEmpty()) onOk(text)
            }
            .setNegativeButton("Cancelar", null)
            .show()
        input.requestFocus()
    }

    private fun toast(context: Context, text: String) =
        Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
}
