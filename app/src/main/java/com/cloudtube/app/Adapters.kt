package com.cloudtube.app

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.cloudtube.app.download.DlKind
import com.cloudtube.app.download.DlStatus
import com.cloudtube.app.download.DownloadItem
import com.google.android.material.progressindicator.LinearProgressIndicator

private fun View.focusZoom(scale: Float = 1.04f) {
    setOnFocusChangeListener { v, hasFocus ->
        val s = if (hasFocus) scale else 1f
        v.animate().scaleX(s).scaleY(s).setDuration(120).start()
    }
}

/** Lista de vídeos ou músicas. */
class VideoAdapter(
    private val layout: Int,
    private val onClick: (Video, Int) -> Unit,
    private val onAction: ((Video) -> Unit)? = null,
    private val isDownloaded: ((Video) -> Boolean)? = null
) : RecyclerView.Adapter<VideoAdapter.Holder>() {

    val items = mutableListOf<Video>()

    fun setItems(list: List<Video>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    fun addItems(list: List<Video>) {
        val fresh = list.filter { v -> items.none { it.url == v.url } }
        val start = items.size
        items.addAll(fresh)
        notifyItemRangeInserted(start, fresh.size)
    }

    fun refresh() = notifyItemRangeChanged(0, items.size)

    override fun getItemCount() = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(LayoutInflater.from(parent.context).inflate(layout, parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(items[position])

    inner class Holder(view: View) : RecyclerView.ViewHolder(view) {
        private val thumb: ImageView = view.findViewById(R.id.thumb)
        private val title: TextView = view.findViewById(R.id.title)
        private val channel: TextView = view.findViewById(R.id.channel)
        private val duration: TextView? = view.findViewById(R.id.duration)
        private val action: ImageButton? = view.findViewById(R.id.action)

        init {
            view.focusZoom(if (layout == R.layout.item_video) 1.05f else 1.02f)
        }

        fun bind(video: Video) {
            title.text = video.title
            channel.text = video.channel
            thumb.load(video.thumbnail) { crossfade(true) }
            duration?.let { d ->
                when {
                    video.isLive -> {
                        d.text = "AO VIVO"
                        if (layout != R.layout.item_song) d.setBackgroundResource(R.drawable.badge_live)
                        d.visibility = View.VISIBLE
                    }
                    video.durationSec > 0 -> {
                        d.text = Util.formatDuration(video.durationSec)
                        if (layout != R.layout.item_song) d.setBackgroundResource(R.drawable.badge)
                        d.visibility = View.VISIBLE
                    }
                    else -> d.visibility = View.GONE
                }
            }
            action?.let { a ->
                if (isDownloaded != null) {
                    val done = isDownloaded.invoke(video)
                    a.setImageResource(if (done) R.drawable.ic_done else R.drawable.ic_download)
                    a.setColorFilter(a.context.getColor(if (done) R.color.accent else R.color.text_secondary))
                }
                a.visibility = if (onAction == null) View.GONE else View.VISIBLE
                a.setOnClickListener { onAction?.invoke(video) }
            }
            itemView.setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) onClick(video, pos)
            }
        }
    }
}

/** Lista da aba Downloads. */
class DownloadAdapter(
    private val onClick: (DownloadItem) -> Unit,
    private val onDelete: (DownloadItem) -> Unit
) : RecyclerView.Adapter<DownloadAdapter.Holder>() {

    private var items: List<DownloadItem> = emptyList()

    fun submit(list: List<DownloadItem>) {
        items = list
        notifyDataSetChanged()
    }

    override fun getItemCount() = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_download, parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(items[position])

    inner class Holder(view: View) : RecyclerView.ViewHolder(view) {
        private val thumb: ImageView = view.findViewById(R.id.thumb)
        private val kind: ImageView = view.findViewById(R.id.kind)
        private val title: TextView = view.findViewById(R.id.title)
        private val subtitle: TextView = view.findViewById(R.id.subtitle)
        private val bar: LinearProgressIndicator = view.findViewById(R.id.bar)
        private val delete: ImageButton = view.findViewById(R.id.delete)

        init {
            view.focusZoom(1.02f)
        }

        fun bind(item: DownloadItem) {
            title.text = item.title
            kind.setImageResource(if (item.kind == DlKind.AUDIO) R.drawable.ic_music else R.drawable.ic_video)
            if (item.thumbFile.exists()) thumb.load(item.thumbFile) else thumb.setImageDrawable(null)
            when (item.status) {
                DlStatus.DONE -> {
                    bar.visibility = View.GONE
                    val dur = Util.formatDuration(item.durationSec)
                    subtitle.text = listOf(item.quality, Util.formatSize(item.bytes), dur)
                        .filter { it.isNotEmpty() }.joinToString("  •  ")
                }
                DlStatus.FAILED -> {
                    bar.visibility = View.GONE
                    subtitle.text = "Falhou: ${item.error ?: "erro"} (toque para tentar de novo)"
                }
                else -> {
                    bar.visibility = View.VISIBLE
                    bar.setProgressCompat(item.progress, true)
                    subtitle.text = if (item.status == DlStatus.QUEUED) "Na fila…"
                    else "Baixando ${item.progress}%  •  ${Util.formatSize(item.bytes)}"
                }
            }
            itemView.setOnClickListener { onClick(item) }
            delete.setOnClickListener { onDelete(item) }
        }
    }
}
