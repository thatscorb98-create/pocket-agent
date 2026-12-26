package com.corbin.pocketagent

import android.content.res.ColorStateList
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import java.io.File

class ChatAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    private var items: MutableList<UiItem> = mutableListOf()
    private var palette: Palette = Palettes.NORMAL

    /** Called when Corbin taps Answer on an ask card. */
    var onAskAnswer: ((Long, String) -> Unit)? = null

    /** Called when Corbin taps Approve (true) or Deny (false) on an approval card. */
    var onApprovalDecide: ((Long, Boolean) -> Unit)? = null

    /** Called when Corbin taps a hand-off line; opens that bot's chat. */
    var onOpenHandoff: ((Long) -> Unit)? = null

    /** Live browser card actions: take over, finish taking over, expand, and attach the WebView slot. */
    var onBrowserTakeOver: (() -> Unit)? = null
    var onBrowserDone: (() -> Unit)? = null
    var onBrowserExpand: (() -> Unit)? = null
    var onBrowserSlot: ((FrameLayout?) -> Unit)? = null
    var onBrowserRecycled: ((FrameLayout?) -> Unit)? = null

    /** Called when Corbin taps the button on a phone setup card. */
    var onOpenPhoneSettings: (() -> Unit)? = null

    /** Called when Corbin taps View or a file card. Files always open in Rook's viewer. */
    var onOpenFile: ((String) -> Unit)? = null
    var onShareFile: ((String) -> Unit)? = null

    /** Called when Corbin taps Extract table or Summarize sheet on a spreadsheet card. action is "extract" or "summarize". */
    var onSheetAction: ((String, String) -> Unit)? = null

    /** Called when Corbin taps an empty-state suggestion. */
    var onSuggestion: ((String) -> Unit)? = null

    /** Called when Corbin picks Save as skill in the long-press menu on a finished reply. */
    var onSaveSkill: ((SkillDraft) -> Unit)? = null

    /** Called when Corbin taps Save or No on the green skill offer line under a reply. */
    var onOfferSkillSave: ((Int, SkillDraft) -> Unit)? = null
    var onOfferSkillDismiss: ((Int) -> Unit)? = null

    /** Suggestion card buttons. Add opens the prefilled routine form; Dismiss removes it. */
    var onSuggestionAdd: ((Long) -> Unit)? = null
    var onSuggestionDismiss: ((Long) -> Unit)? = null

    /** Bubble long-press menu callbacks. */
    var onCopyText: ((String) -> Unit)? = null
    var onRetryItem: ((Int) -> Unit)? = null
    var onShareText: ((String) -> Unit)? = null
    /** Called when Corbin picks Share on a finished answer to make a public page. */
    var onSharePage: ((String) -> Unit)? = null
    /** Called when Corbin picks Save result on a finished answer. */
    var onSaveResult: ((String) -> Unit)? = null
    var onDeleteItem: ((Int) -> Unit)? = null

    /** Finds a file so picture cards can show their picture. */
    var imageLoader: ((String) -> File?)? = null

    /** Gives file cards their kind, size and a short preview. */
    var previewLoader: ((String) -> FilePreview?)? = null

    /** Set by the owner before notifyDataSetChanged so the newest card slides in. */
    var animateLast: Boolean = false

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
        is UiItem.Welcome -> 6
        is UiItem.Suggestion -> 8
        is UiItem.Approval -> 9
        is UiItem.Browser -> 10
        is UiItem.Handoff -> 11
        UiItem.Typing -> 7
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        val layout = when (viewType) {
            0 -> R.layout.item_user
            1 -> R.layout.item_agent
            2 -> R.layout.item_step
            3 -> R.layout.item_ask
            4 -> R.layout.item_phone_setup
            5 -> R.layout.item_file_offer
            6 -> R.layout.item_welcome
            8 -> R.layout.item_suggestion
            9 -> R.layout.item_approval
            10 -> R.layout.item_browser_card
            11 -> R.layout.item_handoff
            else -> R.layout.item_typing
        }
        val view = inflater.inflate(layout, parent, false)
        return object : RecyclerView.ViewHolder(view) {}
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        super.onViewRecycled(holder)
        holder.itemView.findViewById<FrameLayout?>(R.id.browserSlot)?.let { onBrowserRecycled?.invoke(it) }
    }

    private fun isImageName(name: String): Boolean =
        name.substringAfterLast('.', "").lowercase() in setOf("png", "jpg", "jpeg", "webp", "gif", "bmp")

    private fun tint(v: ImageView, color: Int) {
        v.imageTintList = ColorStateList.valueOf(color)
    }

    /** Long-press on a bubble opens the anchored popup menu. No text selection, no change to a normal tap. */
    private fun attachLongPress(card: View, item: UiItem, holder: RecyclerView.ViewHolder) {
        card.isLongClickable = true
        card.setOnLongClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos == RecyclerView.NO_POSITION) return@setOnLongClickListener true
            showBubbleMenu(card, item, pos)
            true
        }
    }

    private fun iconFor(action: BubbleAction): Int = when (action) {
        BubbleAction.COPY -> R.drawable.ic_file
        BubbleAction.SAVE_SKILL -> R.drawable.ic_star
        BubbleAction.SAVE_RESULT -> R.drawable.ic_library
        BubbleAction.RETRY -> R.drawable.ic_clock
        BubbleAction.SHARE -> R.drawable.ic_share
        BubbleAction.DELETE -> R.drawable.ic_trash
    }

    private fun showBubbleMenu(anchor: View, item: UiItem, position: Int) {
        val ctx = anchor.context
        val d = ctx.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(6), dp(6), dp(6), dp(6))
            background = Ui.pressable(Ui.cardBackground(d, palette.cardTop, palette.cardBottom, palette.cardStroke, 14f), 0x22FFFFFF)
        }
        Ui.elevate(box, d, 6f, palette.glow)
        val popup = PopupWindow(box, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, true)
        popup.isOutsideTouchable = true
        popup.elevation = 8f * d
        for (action in BubbleRules.actionsFor(item, !palette.showIncognitoBadge)) {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(9), dp(18), dp(9))
                isClickable = true
            }
            val icon = ImageView(ctx).apply {
                setImageResource(iconFor(action))
                imageTintList = ColorStateList.valueOf(palette.accentTop)
            }
            row.addView(icon, LinearLayout.LayoutParams(dp(24), dp(24)))
            val label = TextView(ctx).apply {
                text = BubbleRules.label(action)
                textSize = 14f
                setTextColor(palette.textOnCard)
                setPadding(dp(12), 0, 0, 0)
                setTypeface(typeface, Typeface.NORMAL)
            }
            row.addView(label, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.setOnClickListener {
                popup.dismiss()
                val text = when (item) {
                    is UiItem.User -> if (item.attachName != null) "${item.text}\n[Attached: ${item.attachName}]".trim() else item.text
                    is UiItem.Agent -> item.text
                    else -> ""
                }
                when (action) {
                    BubbleAction.COPY -> onCopyText?.invoke(text)
                    BubbleAction.SAVE_SKILL -> BubbleRules.skillDraft(items, position)?.let { onSaveSkill?.invoke(it) }
                    BubbleAction.SAVE_RESULT -> onSaveResult?.invoke(text)
                    BubbleAction.RETRY -> onRetryItem?.invoke(position)
                    BubbleAction.SHARE -> if (item is UiItem.Agent) onSharePage?.invoke(text) else onShareText?.invoke(text)
                    BubbleAction.DELETE -> onDeleteItem?.invoke(position)
                }
            }
            box.addView(row)
        }
        // Measure the popup, then place it right below the bubble; flip above if it would run off screen.
        val spec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        box.measure(spec, spec)
        val w = box.measuredWidth
        val h = box.measuredHeight
        val dm = ctx.resources.displayMetrics
        val loc = IntArray(2)
        anchor.getLocationOnScreen(loc)
        val below = loc[1] + anchor.height + dp(2)
        val y = if (below + h + dp(8) <= dm.heightPixels) below else (loc[1] - h - dp(2)).coerceAtLeast(dp(8))
        val x = (loc[0] + dp(4)).coerceIn(dp(8), (dm.widthPixels - w - dp(8)).coerceAtLeast(dp(8)))
        popup.showAtLocation(anchor, Gravity.NO_GRAVITY, x, y)
    }

    private fun bindBrowser(holder: RecyclerView.ViewHolder, item: UiItem.Browser, attachSlot: Boolean) {
                val density = holder.itemView.resources.displayMetrics.density
                val card = holder.itemView.findViewById<LinearLayout>(R.id.browserCard)
                card.background = Ui.cardBackground(density, palette.cardTop, palette.cardBottom, palette.cardStroke, 20f)
                Ui.elevate(card, density, 1f, null)
                holder.itemView.findViewById<ImageView>(R.id.browserIcon).imageTintList = ColorStateList.valueOf(palette.accentTop)
                val status = holder.itemView.findViewById<TextView>(R.id.browserStatus)
                status.text = item.status
                status.setTextColor(palette.textOnCard)
                val action = holder.itemView.findViewById<TextView>(R.id.browserAction)
                if (item.action.isBlank()) {
                    action.visibility = View.GONE
                } else {
                    action.visibility = View.VISIBLE
                    action.text = item.action
                    action.setTextColor(palette.accentTop)
                }
                val slot = holder.itemView.findViewById<FrameLayout>(R.id.browserSlot)
                slot.background = Ui.rounded(density, palette.stepFill, palette.cardStroke, 1f, 12f)
                slot.clipToOutline = true
                slot.outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
                slot.contentDescription = "Live web page"
                val expand = holder.itemView.findViewById<ImageButton>(R.id.browserExpand)
                Ui.iconButton(expand, palette, density)
                expand.contentDescription = "Open browser full screen"
                expand.setOnClickListener { onBrowserExpand?.invoke() }
                val take = holder.itemView.findViewById<Button>(R.id.browserTakeOver)
                val done = holder.itemView.findViewById<Button>(R.id.browserDone)
                take.stateListAnimator = null
                done.stateListAnimator = null
                take.text = "Take over"
                done.text = "I'm done in"
                if (item.takenOver) {
                    take.visibility = View.GONE
                    done.visibility = View.VISIBLE
                    Ui.primaryButton(done, palette, density, 12f)
                    done.isEnabled = true
                    done.alpha = 1f
                    done.setOnClickListener { onBrowserDone?.invoke() }
                } else {
                    take.visibility = View.VISIBLE
                    Ui.primaryButton(take, palette, density, 12f)
                    take.isEnabled = true
                    take.alpha = 1f
                    take.setOnClickListener { onBrowserTakeOver?.invoke() }
                    done.visibility = View.VISIBLE
                    Ui.quietButton(done, palette, density, 12f)
                    done.isEnabled = false
                    done.alpha = 0.45f
                    done.setOnClickListener(null)
                }
                if (attachSlot) onBrowserSlot?.invoke(slot)
                }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.contains("browser")) {
            val item = items[position]
            if (item is UiItem.Browser) {
                bindBrowser(holder, item, false)
                return
            }
        }
        super.onBindViewHolder(holder, position, payloads)
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val density = holder.itemView.resources.displayMetrics.density
        val item = items[position]
        holder.itemView.alpha = 1f
        holder.itemView.translationY = 0f
        if (animateLast && position == items.size - 1 && item !is UiItem.Welcome) {
            animateLast = false
            holder.itemView.alpha = 0f
            holder.itemView.translationY = 12f * density
            holder.itemView.animate().alpha(1f).translationY(0f).setDuration(Ui.MOTION_SLOW).start()
        }
        when (item) {
            is UiItem.User -> {
                val card = holder.itemView.findViewById<LinearLayout>(R.id.card)
                card.background = Ui.cardBackground(density, palette.userTop, palette.userBottom, palette.userStroke, 22f)
                Ui.elevate(card, density, 2f, palette.glow)
                val tv = holder.itemView.findViewById<TextView>(R.id.messageText)
                tv.text = if (item.attachName != null) "${item.text}\n[Attached: ${item.attachName}]".trim() else item.text
                tv.setTextColor(palette.textOnUser)
                tv.setTextIsSelectable(false)
                attachLongPress(card, item, holder)
            }
            is UiItem.Agent -> {
                val card = holder.itemView.findViewById<LinearLayout>(R.id.card)
                card.background = Ui.cardBackground(density, palette.cardTop, palette.cardBottom, palette.cardStroke, 22f)
                Ui.elevate(card, density, 1f, null)
                val tv = holder.itemView.findViewById<TextView>(R.id.messageText)
                tv.text = item.text
                tv.setTextColor(if (item.isError) palette.errorText else palette.textOnCard)
                tv.setTextIsSelectable(false)
                attachLongPress(card, item, holder)
                val offerRow = holder.itemView.findViewById<LinearLayout>(R.id.agentOfferRow)
                val show = BubbleRules.shouldOfferSkill(items, position, !palette.showIncognitoBadge)
                offerRow.visibility = if (show) View.VISIBLE else View.GONE
                if (show) {
                    val offerText = holder.itemView.findViewById<TextView>(R.id.agentOfferText)
                    offerText.text = "Save this as a skill?"
                    offerText.setTextColor(palette.successText)
                    val save = holder.itemView.findViewById<Button>(R.id.agentOfferSave)
                    save.text = "Save"
                    Ui.quietButton(save, palette, density, 10f)
                    save.setTextColor(palette.successText)
                    save.setOnClickListener {
                        BubbleRules.skillDraft(items, position)?.let { onOfferSkillSave?.invoke(position, it) }
                    }
                    val no = holder.itemView.findViewById<Button>(R.id.agentOfferNo)
                    no.text = "No"
                    Ui.quietButton(no, palette, density, 10f)
                    no.setTextColor(palette.textSecondary)
                    no.setOnClickListener { onOfferSkillDismiss?.invoke(position) }
                }
            }
            is UiItem.Step -> {
                val row = holder.itemView
                row.visibility = View.VISIBLE
                val icon = row.findViewById<ImageView>(R.id.stepIcon)
                val tv = row.findViewById<TextView>(R.id.stepText)
                val thinking = row.findViewById<TextView>(R.id.stepThinking)
                val result = row.findViewById<TextView>(R.id.stepResult)
                val toggle = row.findViewById<TextView>(R.id.stepDetailToggle)
                val detail = row.findViewById<TextView>(R.id.stepDetail)
                when (item.state) {
                    StepState.RUNNING -> {
                        icon.setImageResource(R.drawable.ic_chevron_right)
                        tint(icon, palette.textSecondary)
                    }
                    StepState.DONE -> {
                        icon.setImageResource(R.drawable.ic_check)
                        tint(icon, palette.successText)
                    }
                    StepState.FAILED -> {
                        icon.setImageResource(R.drawable.ic_close)
                        tint(icon, palette.errorText)
                    }
                }
                tv.text = item.label
                tv.setTextColor(palette.stepText)
                tv.visibility = if (item.label.isBlank()) View.GONE else View.VISIBLE
                thinking.text = item.thinking
                thinking.setTextColor(palette.textSecondary)
                thinking.visibility = if (item.thinking.isBlank()) View.GONE else View.VISIBLE
                result.text = item.result
                result.setTextColor(if (item.state == StepState.FAILED) palette.errorText else palette.textSecondary)
                result.visibility = if (item.result.isBlank()) View.GONE else View.VISIBLE
                val rawText = item.raw.trim()
                toggle.setTextColor(palette.textSecondary)
                toggle.visibility = if (rawText.isBlank()) View.GONE else View.VISIBLE
                detail.text = rawText
                detail.setTextColor(palette.textSecondary)
                detail.visibility = View.GONE
                toggle.text = "Details"
                toggle.setOnClickListener {
                    val open = detail.visibility == View.VISIBLE
                    detail.visibility = if (open) View.GONE else View.VISIBLE
                    toggle.text = if (open) "Details" else "Hide details"
                }
                row.visibility = if (item.label.isBlank()) View.GONE else View.VISIBLE
            }
            is UiItem.Ask -> {
                val card = holder.itemView.findViewById<LinearLayout>(R.id.card)
                card.background = Ui.cardBackground(density, palette.cardTop, palette.cardBottom, palette.cardStroke, 20f)
                Ui.elevate(card, density, 1f, null)
                val question = holder.itemView.findViewById<TextView>(R.id.askQuestion)
                question.text = item.question
                question.setTextColor(palette.textOnCard)
                val input = holder.itemView.findViewById<EditText>(R.id.askInput)
                val button = holder.itemView.findViewById<Button>(R.id.askButton)
                val answer = holder.itemView.findViewById<TextView>(R.id.askAnswer)
                input.background = Ui.gradient(density, palette.inputFill, palette.inputFill, palette.inputStroke, 1f, 12f)
                input.setTextColor(palette.inputText)
                input.setHintTextColor(palette.inputHint)
                Ui.primaryButton(button, palette, density, 12f)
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
                card.background = Ui.cardBackground(density, palette.cardTop, palette.cardBottom, palette.cardStroke, 20f)
                Ui.elevate(card, density, 1f, null)
                val tv = holder.itemView.findViewById<TextView>(R.id.phoneSetupText)
                tv.text = item.text
                tv.setTextColor(palette.textOnCard)
                val button = holder.itemView.findViewById<Button>(R.id.phoneSetupButton)
                Ui.primaryButton(button, palette, density, 12f)
                button.setOnClickListener { onOpenPhoneSettings?.invoke() }
            }
            is UiItem.FileOffer -> {
                val card = holder.itemView.findViewById<LinearLayout>(R.id.fileOfferCard)
                card.background = Ui.cardBackground(density, palette.cardTop, palette.cardBottom, palette.cardStroke, 20f)
                Ui.elevate(card, density, 1f, null)
                val tv = holder.itemView.findViewById<TextView>(R.id.fileOfferText)
                val image = holder.itemView.findViewById<ImageView>(R.id.fileOfferImage)
                val open = holder.itemView.findViewById<Button>(R.id.fileOfferOpen)
                val share = holder.itemView.findViewById<Button>(R.id.fileOfferShare)
                val imageFile = if (isImageName(item.name)) imageLoader?.invoke(item.name) else null
                if (imageFile != null && imageFile.isFile) {
                    val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                    val bmp = runCatching { BitmapFactory.decodeFile(imageFile.absolutePath, opts) }.getOrNull()
                    if (bmp != null) {
                        val screenH = holder.itemView.resources.displayMetrics.heightPixels
                        val maxH = (screenH * 0.52f).toInt().coerceAtMost((430 * density).toInt())
                        val lp = image.layoutParams
                        lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                        lp.width = ViewGroup.LayoutParams.MATCH_PARENT
                        image.layoutParams = lp
                        image.maxHeight = maxH
                        image.minimumHeight = (120 * density).toInt()
                        image.adjustViewBounds = true
                        image.scaleType = ImageView.ScaleType.FIT_CENTER
                        image.setImageBitmap(bmp)
                        image.visibility = View.VISIBLE
                        image.clipToOutline = true
                        image.outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
                        image.background = Ui.rounded(density, palette.stepFill, palette.cardStroke, 1f, 16f)
                        image.setOnClickListener { onOpenFile?.invoke(item.name) }
                    } else {
                        image.visibility = View.GONE
                    }
                } else {
                    image.setImageDrawable(null)
                    image.visibility = View.GONE
                }
                val preview = previewLoader?.invoke(item.name)
                val kind = preview?.kind ?: MediaRules.kindLabel(item.name)
                tv.text = if (imageFile != null) "Picture ready: ${item.name}" else "File ready: ${item.name}"
                tv.setTextColor(palette.textOnCard)
                val meta = holder.itemView.findViewById<TextView>(R.id.fileOfferMeta)
                val previewText = holder.itemView.findViewById<TextView>(R.id.fileOfferPreview)
                meta.text = if (preview != null) "$kind \u00B7 ${preview.size}" else kind
                meta.setTextColor(palette.textSecondary)
                if (preview != null && preview.preview.isNotBlank()) {
                    previewText.text = preview.preview
                    previewText.setTextColor(palette.textSecondary)
                    previewText.visibility = View.VISIBLE
                } else {
                    previewText.visibility = View.GONE
                }
                open.text = "View"
                Ui.primaryButton(open, palette, density, 12f)
                Ui.quietButton(share, palette, density, 12f)
                val openIt = { onOpenFile?.invoke(item.name) }
                card.setOnClickListener { openIt() }
                open.setOnClickListener { openIt() }
                share.setOnClickListener { onShareFile?.invoke(item.name) }
                val sheetRow = holder.itemView.findViewById<LinearLayout>(R.id.fileOfferSheetRow)
                val extract = holder.itemView.findViewById<Button>(R.id.fileOfferExtract)
                val summarize = holder.itemView.findViewById<Button>(R.id.fileOfferSummarize)
                val isSheet = SheetReader.isSheetName(item.name) || item.name.substringAfterLast('.', "").lowercase() == "xlsx"
                if (isSheet) {
                    sheetRow.visibility = View.VISIBLE
                    Ui.quietButton(extract, palette, density, 12f)
                    Ui.quietButton(summarize, palette, density, 12f)
                    extract.setOnClickListener { onSheetAction?.invoke("extract", item.name) }
                    summarize.setOnClickListener { onSheetAction?.invoke("summarize", item.name) }
                } else {
                    sheetRow.visibility = View.GONE
                }
            }
            is UiItem.Welcome -> {
                val card = holder.itemView.findViewById<LinearLayout>(R.id.welcomeCard)
                card.background = Ui.cardBackground(density, palette.cardTop, palette.cardBottom, palette.cardStroke, 20f)
                Ui.elevate(card, density, 1f, null)
                val icon = holder.itemView.findViewById<ImageView>(R.id.welcomeIcon)
                icon.setImageResource(R.drawable.ic_rook_line)
                icon.setPaddingRelative((8 * density).toInt(), (8 * density).toInt(), (8 * density).toInt(), (8 * density).toInt())
                icon.background = Ui.rounded(density, palette.badgeFill, palette.cardStroke, 1f, 12f)
                tint(icon, palette.accentTop)
                val title = holder.itemView.findViewById<TextView>(R.id.welcomeTitle)
                title.setTextColor(palette.textOnCard)
                val body = holder.itemView.findViewById<TextView>(R.id.welcomeText)
                body.text = item.text
                body.setTextColor(palette.textSecondary)
                val tips = listOf(
                    R.id.welcomeP1 to "Open example.com and tell me its title",
                    R.id.welcomeP2 to "Make a one-page PDF about chess openings",
                    R.id.welcomeP3 to "Draw a picture of a rook on a dark blue board"
                )
                for ((id, text) in tips) {
                    val b = holder.itemView.findViewById<Button>(id)
                    b.text = text
                    Ui.quietButton(b, palette, density, 12f)
                    b.setOnClickListener { onSuggestion?.invoke(text) }
                }
            }
            is UiItem.Suggestion -> {
                val card = holder.itemView.findViewById<LinearLayout>(R.id.suggestionCard)
                card.background = Ui.cardBackground(density, palette.cardTop, palette.cardBottom, palette.cardStroke, 18f)
                Ui.elevate(card, density, 1f, null)
                val tv = holder.itemView.findViewById<TextView>(R.id.suggestionText)
                tv.text = item.text
                tv.setTextColor(palette.textOnCard)
                val add = holder.itemView.findViewById<Button>(R.id.suggestionAdd)
                add.text = "Add"
                add.stateListAnimator = null
                Ui.primaryButton(add, palette, density, 12f)
                add.setOnClickListener { onSuggestionAdd?.invoke(item.id) }
                val dis = holder.itemView.findViewById<Button>(R.id.suggestionDismiss)
                dis.text = "Dismiss"
                dis.stateListAnimator = null
                Ui.quietButton(dis, palette, density, 12f)
                dis.setOnClickListener { onSuggestionDismiss?.invoke(item.id) }
            }
            is UiItem.Approval -> {
                val card = holder.itemView.findViewById<LinearLayout>(R.id.approvalCard)
                card.background = Ui.cardBackground(density, palette.cardTop, palette.cardBottom, palette.cardStroke, 20f)
                Ui.elevate(card, density, 1f, null)
                val heading = holder.itemView.findViewById<TextView>(R.id.approvalHeading)
                heading.text = "Approval needed"
                heading.setTextColor(palette.accentTop)
                val what = holder.itemView.findViewById<TextView>(R.id.approvalWhat)
                what.text = item.action
                what.setTextColor(palette.textOnCard)
                val target = holder.itemView.findViewById<TextView>(R.id.approvalTarget)
                target.text = if (item.target.isBlank()) "" else "Where: " + item.target
                target.setTextColor(palette.textSecondary)
                target.visibility = if (item.target.isBlank()) View.GONE else View.VISIBLE
                val detail = holder.itemView.findViewById<TextView>(R.id.approvalDetail)
                detail.text = item.detail
                detail.setTextColor(palette.textOnCard)
                detail.visibility = if (item.detail.isBlank()) View.GONE else View.VISIBLE
                val row = holder.itemView.findViewById<LinearLayout>(R.id.approvalButtons)
                val approve = holder.itemView.findViewById<Button>(R.id.approvalApprove)
                val deny = holder.itemView.findViewById<Button>(R.id.approvalDeny)
                val status = holder.itemView.findViewById<TextView>(R.id.approvalStatus)
                approve.text = "Approve"
                approve.stateListAnimator = null
                Ui.primaryButton(approve, palette, density, 13f)
                deny.text = "Deny"
                deny.stateListAnimator = null
                Ui.quietButton(deny, palette, density, 13f)
                if (item.status == "waiting") {
                    row.visibility = View.VISIBLE
                    status.visibility = View.GONE
                    approve.isEnabled = true
                    deny.isEnabled = true
                    approve.setOnClickListener { onApprovalDecide?.invoke(item.id, true) }
                    deny.setOnClickListener { onApprovalDecide?.invoke(item.id, false) }
                } else {
                    row.visibility = View.GONE
                    status.visibility = View.VISIBLE
                    val approved = item.status == "approved"
                    status.text = if (approved) "Approved" else "Denied. Cancelled."
                    status.setTextColor(if (approved) palette.successText else palette.errorText)
                }
            }
            is UiItem.Browser -> bindBrowser(holder, item, true)
            is UiItem.Handoff -> {
                val card = holder.itemView.findViewById<LinearLayout>(R.id.handoffCard)
                card.background = Ui.cardBackground(density, palette.stepFill, palette.stepFill, palette.stepStroke, 18f)
                val tv = holder.itemView.findViewById<TextView>(R.id.handoffText)
                tv.text = DelegationRules.handoffLine(item.targetName, item.task, item.status)
                tv.setTextColor(
                    when (item.status) {
                        "failed", "timeout" -> palette.errorText
                        "done" -> palette.successText
                        else -> palette.textSecondary
                    }
                )
                card.setOnClickListener { onOpenHandoff?.invoke(item.targetBotId) }
                card.contentDescription = "Hand-off to ${item.targetName}. Tap to open its chat."
            }
            UiItem.Typing -> {
                val card = holder.itemView.findViewById<LinearLayout>(R.id.typingCard)
                card.background = Ui.cardBackground(density, palette.cardTop, palette.cardBottom, palette.cardStroke, 18f)
                Ui.elevate(card, density, 1f, null)
                val dots = holder.itemView.findViewById<TypingDotsView>(R.id.typingDots)
                dots.setDotColor(palette.textSecondary)
                val tv = holder.itemView.findViewById<TextView>(R.id.typingText)
                tv.text = if (palette.showIncognitoBadge) "Abliterated is thinking" else "Rook is thinking"
                tv.setTextColor(palette.textSecondary)
            }
        }
    }
}
