package com.geniuskids.ytmp3

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class HistoryAdapter(
    private val onPlay: (HistoryItem) -> Unit,
    private val onLong: (HistoryItem) -> Unit
) : RecyclerView.Adapter<HistoryAdapter.VH>() {

    private var items: List<HistoryItem> = emptyList()
    var playingUri: String? = null
        set(v) { field = v; notifyDataSetChanged() }

    private val fmt = SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.US)

    fun submit(list: List<HistoryItem>) { items = list; notifyDataSetChanged() }

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val title: TextView = v.findViewById(R.id.itemTitle)
        val sub: TextView = v.findViewById(R.id.itemSub)
        val icon: ImageView = v.findViewById(R.id.itemIcon)
    }

    override fun onCreateViewHolder(p: ViewGroup, t: Int) =
        VH(LayoutInflater.from(p.context).inflate(R.layout.item_history, p, false))

    override fun getItemCount() = items.size

    override fun onBindViewHolder(h: VH, pos: Int) {
        val item = items[pos]
        h.title.text = item.title
        h.sub.text = "${fmt.format(Date(item.time))}  •  ${item.quality} kbps"
        h.icon.setImageResource(if (item.uri == playingUri) R.drawable.ic_equalizer else R.drawable.ic_music)
        h.itemView.setOnClickListener { _ -> onPlay(item) }
        h.itemView.setOnLongClickListener { _ -> onLong(item); true }
    }
}
