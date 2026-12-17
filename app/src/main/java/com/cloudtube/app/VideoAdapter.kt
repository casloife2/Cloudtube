package com.cloudtube.app

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import coil.load

class VideoAdapter(
    private val onClick: (Video) -> Unit
) : RecyclerView.Adapter<VideoAdapter.Holder>() {

    private val items = mutableListOf<Video>()

    fun setItems(list: List<Video>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    fun addItems(list: List<Video>) {
        val start = items.size
        val fresh = list.filter { v -> items.none { it.url == v.url } }
        items.addAll(fresh)
        notifyItemRangeInserted(start, fresh.size)
    }

    override fun getItemCount() = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_video, parent, false)
        return Holder(view)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(items[position])
    }

    inner class Holder(view: View) : RecyclerView.ViewHolder(view) {
        private val thumb: ImageView = view.findViewById(R.id.thumb)
        private val title: TextView = view.findViewById(R.id.title)
        private val channel: TextView = view.findViewById(R.id.channel)
        private val duration: TextView = view.findViewById(R.id.duration)

        init {
            view.setOnFocusChangeListener { v, hasFocus ->
                val s = if (hasFocus) 1.05f else 1f
                v.animate().scaleX(s).scaleY(s).setDuration(120).start()
            }
        }

        fun bind(video: Video) {
            title.text = video.title
            channel.text = video.channel
            thumb.load(video.thumbnail) { crossfade(true) }
            when {
                video.isLive -> {
                    duration.text = "AO VIVO"
                    duration.setBackgroundResource(R.drawable.badge_live)
                    duration.visibility = View.VISIBLE
                }
                video.durationSec > 0 -> {
                    duration.text = formatDuration(video.durationSec)
                    duration.setBackgroundResource(R.drawable.badge)
                    duration.visibility = View.VISIBLE
                }
                else -> duration.visibility = View.GONE
            }
            itemView.setOnClickListener { onClick(video) }
        }
    }

    companion object {
        fun formatDuration(sec: Long): String {
            val h = sec / 3600
            val m = (sec % 3600) / 60
            val s = sec % 60
            return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
        }
    }
}
