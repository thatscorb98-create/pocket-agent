package com.corbin.pocketagent

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView

sealed class UiItem {
    data class User(val text: String) : UiItem()
    data class Agent(val text: String, val isError: Boolean = false) : UiItem()
    data class Step(val label: String, val state: StepState) : UiItem()
}

enum class StepState { RUNNING, DONE, FAILED }

class ChatAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    private val items = mutableListOf<UiItem>()

    fun add(item: UiItem) {
        items.add(item)
        notifyItemInserted(items.size - 1)
    }

    fun update(index: Int, item: UiItem) {
        if (index in items.indices) {
            items[index] = item
            notifyItemChanged(index)
        }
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
        when (val item = items[position]) {
            is UiItem.User -> {
                holder.itemView.findViewById<TextView>(R.id.messageText).text = item.text
            }
            is UiItem.Agent -> {
                val tv = holder.itemView.findViewById<TextView>(R.id.messageText)
                tv.text = item.text
                val color = if (item.isError) R.color.error_red else R.color.navy
                tv.setTextColor(ContextCompat.getColor(holder.itemView.context, color))
            }
            is UiItem.Step -> {
                val tv = holder.itemView.findViewById<TextView>(R.id.stepText)
                val prefix = when (item.state) {
                    StepState.RUNNING -> "\u25B8 "
                    StepState.DONE -> "\u2713 "
                    StepState.FAILED -> "\u2717 "
                }
                tv.text = prefix + item.label
                tv.visibility = if (item.label.isBlank()) View.GONE else View.VISIBLE
            }
        }
    }
}
