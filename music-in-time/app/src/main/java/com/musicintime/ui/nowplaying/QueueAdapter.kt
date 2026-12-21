package com.musicintime.ui.nowplaying

import android.graphics.Typeface
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.musicintime.R
import com.musicintime.databinding.ItemQueueSongBinding
import com.musicintime.playback.AlbumArt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

data class QueueRow(
    val filePath: String,
    val position: Int,
    val title: String,
    val subtitle: String,
    val isCurrent: Boolean,
    val isPlayed: Boolean,
    val rating: Int = 0,
)

class QueueAdapter(
    private val scope: CoroutineScope,
    private val onRowClick: (QueueRow) -> Unit,
    private val onRowLongClick: (QueueRow) -> Unit,
    private val onStartDrag: (RecyclerView.ViewHolder) -> Unit,
) : ListAdapter<QueueRow, QueueAdapter.VH>(DIFF) {

    class VH(val binding: ItemQueueSongBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val b = ItemQueueSongBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(b)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val row = getItem(position)
        with(holder.binding) {
            // Use the live adapter position, not row.position — the latter is only
            // as fresh as the last DB-driven render() and would show stale numbers
            // while a drag is in progress (moveItem() reorders the list directly).
            index.text = (position + 1).toString()
            songTitle.text = row.title
            songSub.text = row.subtitle
            songSub.visibility = if (row.subtitle.isEmpty()) View.GONE else View.VISIBLE
            badgeNow.visibility = if (row.isCurrent) View.VISIBLE else View.GONE
            rowContent.alpha = if (row.isPlayed && !row.isCurrent) 0.45f else 1f
            songTitle.typeface = Typeface.create(
                songTitle.typeface,
                if (row.isCurrent) Typeface.BOLD else Typeface.NORMAL,
            )
            swipeBg.visibility = View.INVISIBLE
            when (row.rating) {
                1 -> { ratingBadge.text = "❤"; ratingBadge.visibility = View.VISIBLE }
                -1 -> { ratingBadge.text = "💩"; ratingBadge.visibility = View.VISIBLE }
                else -> ratingBadge.visibility = View.GONE
            }
            rowContent.setOnClickListener { onRowClick(row) }
            rowContent.setOnLongClickListener { onRowLongClick(row); true }
            dragHandle.setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) onStartDrag(holder)
                false
            }

            thumb.setImageResource(R.drawable.ic_notification)
            thumb.tag = row.filePath
            scope.launch {
                val bmp = AlbumArt.load(thumb.context, row.filePath)
                if (thumb.tag == row.filePath && bmp != null) thumb.setImageBitmap(bmp)
            }
        }
    }

    fun rowAt(position: Int): QueueRow? = if (position in 0 until itemCount) getItem(position) else null

    /** Live-reorders during a drag gesture; the final order is persisted separately once the drag ends. */
    fun moveItem(from: Int, to: Int) {
        if (from == to) return
        val list = currentList.toMutableList()
        val item = list.removeAt(from)
        list.add(to, item)
        submitList(list)
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<QueueRow>() {
            override fun areItemsTheSame(a: QueueRow, b: QueueRow) = a.filePath == b.filePath
            override fun areContentsTheSame(a: QueueRow, b: QueueRow) = a == b
        }
    }
}
