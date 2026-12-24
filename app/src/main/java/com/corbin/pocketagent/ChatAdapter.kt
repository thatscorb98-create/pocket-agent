package com.corbin.pocketagent

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

class ChatAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    private var items: MutableList<UiItem> = mutableListOf()
    private var palette: Palette = Palettes.NORMAL

    /** Called when Corbin taps Answer on an ask card. */
    var onAskAnswer: ((Long, String) -> Unit)? = null

    /** Called when Corbin taps the button on a phone setup card. */
    var onOpenPhoneSettings: (() -> Unit)? = null

    /** Called when Corbin taps Open or Share on a file offer card. */
    var onOpenFile: ((String) -> Unit)? = null
    var onShareFile: ((String) -> Unit)? = null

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
        is UiItem.Ask -> 3
        is UiItem.PhoneSetup -> 4
        is UiItem.FileOffer -> 5
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        val layout = when (viewType) {
            0 -> R.layout.item_user
            1 -> R.layout.item_agent
            2 -> R.layout.item_step
            3 -> R.layout.item_ask
            4 -> R.layout.item_phone_setup
            else -> R.layout.item_file_offer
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
                tv.text = if (item.attachName != null) "${item.text}\n[Attached: ${item.attachName}]".trim() else item.text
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
            is UiItem.Ask -> {
                val card = holder.itemView.findViewById<LinearLayout>(R.id.card)
                card.background = Ui.rounded(density, palette.cardFill, palette.cardStroke, 1f, 20f)
                val question = holder.itemView.findViewById<TextView>(R.id.askQuestion)
                question.text = item.question
                question.setTextColor(palette.textOnCard)
                val input = holder.itemView.findViewById<EditText>(R.id.askInput)
                val button = holder.itemView.findViewById<Button>(R.id.askButton)
                val answer = holder.itemView.findViewById<TextView>(R.id.askAnswer)
                input.background = Ui.rounded(density, palette.inputFill, palette.inputStroke, 1.5f, 12f)
                input.setTextColor(palette.inputText)
                input.setHintTextColor(palette.inputHint)
                button.background = Ui.rounded(density, palette.buttonFill, null, 0f, 12f)
                button.setTextColor(palette.buttonText)
                if (item.answer != null) {
                    input.visibility = View.GONE
                    button.visibility = View.GONE
                    answer.visibility = View.VISIBLE
                    answer.text = "Answered: ${item.answer}"
                    answer.setTextColor(palette.textOnCard)
                } else {
                    input.visibility = View.VISIBLE
                    button.visibility = View.VISIBLE
                    answer.visibility = View.GONE
                    input.setText("")
                    button.setOnClickListener {
                        val text = input.text.toString().trim()
                        if (text.isNotEmpty()) onAskAnswer?.invoke(item.id, text)
                    }
                }
            }
            is UiItem.PhoneSetup -> {
                val card = holder.itemView.findViewById<LinearLayout>(R.id.card)
                card.background = Ui.rounded(density, palette.cardFill, palette.cardStroke, 1f, 20f)
                val tv = holder.itemView.findViewById<TextView>(R.id.phoneSetupText)
                tv.text = item.text
                tv.setTextColor(palette.textOnCard)
                val button = holder.itemView.findViewById<Button>(R.id.phoneSetupButton)
                button.background = Ui.rounded(density, palette.buttonFill, null, 0f, 12f)
                button.setTextColor(palette.buttonText)
                button.setOnClickListener { onOpenPhoneSettings?.invoke() }
            }
            is UiItem.FileOffer -> {
                val card = holder.itemView.findViewById<LinearLayout>(R.id.fileOfferCard)
                card.background = Ui.rounded(density, palette.cardFill, palette.cardStroke, 1f, 18f)
                val tv = holder.itemView.findViewById<TextView>(R.id.fileOfferText)
                tv.text = "File ready: ${item.name}"
                tv.setTextColor(palette.textOnCard)
                val open = holder.itemView.findViewById<Button>(R.id.fileOfferOpen)
                val share = holder.itemView.findViewById<Button>(R.id.fileOfferShare)
                open.stateListAnimator = null
                share.stateListAnimator = null
                open.background = Ui.rounded(density, palette.buttonFill, null, 0f, 12f)
                open.setTextColor(palette.buttonText)
                Ui.glow(open, palette.glow)
                share.background = Ui.rounded(density, palette.inputFill, palette.inputStroke, 1.5f, 12f)
                share.setTextColor(palette.textPrimary)
                open.setOnClickListener { onOpenFile?.invoke(item.name) }
                share.setOnClickListener { onShareFile?.invoke(item.name) }
            }
        }
    }
}
