package com.corbin.pocketagent

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

class ChatAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    private var items: MutableList<UiItem> = mutableListOf()
    private var palette: Palette = Palettes.NORMAL

    /** Uses the list directly, so the owner (SessionStore) controls the data. */
    fun bind(newItems: MutableList<UiItem>) {
        items = newItems
        notifyDataSetChanged()
    }

    fun setPalette(p: Palette) {
        palette = p
        notifyDataSetChanged()
    }

    fun lastIndex(): Int = items.size - 1

    override fun getItemCount(): Int = items.size

    override fun getItemViewType(position: Int): Int = when (items[position]) {
        is UiItem.User -> 0
        is UiItem.Agent -> 1
        is UiItem.Step -> 2
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        val layout = when (viewType) {
            0 -> R.layout.item_user
            1 -> R.layout.item_agent
            else -> R.layout.item_step
        }
        val view = inflater.inflate(layout, parent, false)
        return object : RecyclerView.ViewHolder(view) {}
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val density = holder.itemView.resources.displayMetrics.density
        when (val item = items[position]) {
            is UiItem.User -> {
                val card = holder.itemView.findViewById<LinearLayout>(R.id.card)
                card.background = Ui.rounded(density, palette.userFill, palette.userStroke, 1f, 20f)
                val tv = holder.itemView.findViewById<TextView>(R.id.messageText)
                tv.text = item.text
                tv.setTextColor(palette.textOnUser)
            }
            is UiItem.Agent -> {
                val card = holder.itemView.findViewById<LinearLayout>(R.id.card)
                card.background = Ui.rounded(density, palette.cardFill, palette.cardStroke, 1f, 20f)
                val tv = holder.itemView.findViewById<TextView>(R.id.messageText)
                tv.text = item.text
                tv.setTextColor(if (item.isError) palette.errorText else palette.textOnCard)
            }
            is UiItem.Step -> {
                val card = holder.itemView.findViewById<LinearLayout>(R.id.card)
                card.background = Ui.rounded(density, palette.stepFill, palette.stepStroke, 1f, 12f, floatArrayOf(5f, 3f))
                val tv = holder.itemView.findViewById<TextView>(R.id.stepText)
                val prefix = when (item.state) {
                    StepState.RUNNING -> "\u25B8 "
                    StepState.DONE -> "\u2713 "
                    StepState.FAILED -> "\u2717 "
                }
                tv.text = prefix + item.label
                tv.setTextColor(palette.stepText)
                tv.visibility = if (item.label.isBlank()) View.GONE else View.VISIBLE
            }
        }
    }
}
