package com.corbin.pocketagent

import android.app.Activity
import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/** Small helpers that build rounded shapes, gradients and colours from a [Palette]. */
object Ui {
    /** Motion tokens: 180 to 240 ms, fast-out. */
    const val MOTION_FAST = 180L
    const val MOTION_BASE = 220L
    const val MOTION_SLOW = 240L

    fun rounded(
        density: Float,
        fill: Int,
        stroke: Int? = null,
        strokeDp: Float = 1f,
        radiusDp: Float = 16f,
        dashDp: FloatArray? = null
    ): GradientDrawable {
        val d = GradientDrawable()
        d.shape = GradientDrawable.RECTANGLE
        d.setColor(fill)
        d.cornerRadius = radiusDp * density
        if (stroke != null) {
            val width = (strokeDp * density + 0.5f).toInt().coerceAtLeast(1)
            if (dashDp != null) {
                d.setStroke(width, stroke, dashDp[0] * density, dashDp[1] * density)
            } else {
                d.setStroke(width, stroke)
            }
        }
        return d
    }

    /** Rounded shape with a soft top-to-bottom gradient, for layered cards and buttons. */
    fun gradient(
        density: Float,
        top: Int,
        bottom: Int,
        stroke: Int? = null,
        strokeDp: Float = 1f,
        radiusDp: Float = 16f,
        orientation: GradientDrawable.Orientation = GradientDrawable.Orientation.TOP_BOTTOM
    ): GradientDrawable {
        val d = GradientDrawable(orientation, intArrayOf(top, bottom))
        d.shape = GradientDrawable.RECTANGLE
        d.cornerRadius = radiusDp * density
        if (stroke != null) {
            val width = (strokeDp * density + 0.5f).toInt().coerceAtLeast(1)
            d.setStroke(width, stroke)
        }
        return d
    }

    /** Adds a real press ripple to a shape, so buttons feel alive on touch. */
    fun pressable(content: GradientDrawable, rippleColor: Int): RippleDrawable =
        RippleDrawable(ColorStateList.valueOf(rippleColor), content, null)

    fun cardBackground(
        density: Float,
        top: Int,
        bottom: Int,
        stroke: Int,
        radiusDp: Float = 20f,
        strokeDp: Float = 1f
    ): GradientDrawable = gradient(density, top, bottom, stroke, strokeDp, radiusDp)

    /** Full-screen soft gradient behind the chat and other screens. */
    fun screenBackground(p: Palette): GradientDrawable =
        GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(p.backgroundTop, p.backgroundMid, p.backgroundBottom)
        )

    /** Sheets and dialogs: rounded top surface with a hairline top border. */
    fun sheetBackground(p: Palette, density: Float): GradientDrawable =
        gradient(density, p.cardTop, p.sheetFill, p.cardStroke, 1f, 24f)

    /** Soft coloured shadow on API 28+. Older phones just get plain elevation. */
    fun glow(view: View, color: Int?) {
        if (Build.VERSION.SDK_INT >= 28 && color != null) {
            view.outlineSpotShadowColor = color
            view.outlineAmbientShadowColor = color
        }
    }

    /** Real depth: lift a view and tint its shadow to the mode colour. */
    fun elevate(view: View, density: Float, dp: Float, color: Int?) {
        view.elevation = dp * density
        glow(view, color)
    }

    /** Styles a rounded primary button with gradient fill and press ripple. */
    fun primaryButton(button: Button, p: Palette, density: Float, radiusDp: Float = 14f) {
        button.stateListAnimator = null
        val shape = gradient(density, p.accentTop, p.accentBottom, null, 0f, radiusDp)
        button.background = pressable(shape, 0x44FFFFFF)
        button.setTextColor(p.buttonText)
    }

    /** Styles a quiet secondary button (surface fill + hairline border) with press ripple. */
    fun quietButton(button: Button, p: Palette, density: Float, radiusDp: Float = 14f) {
        button.stateListAnimator = null
        val shape = gradient(density, p.inputBarFill, p.inputFill, p.inputBarStroke, 1f, radiusDp)
        button.background = pressable(shape, 0x22FFFFFF)
        button.setTextColor(p.textPrimary)
    }

    /** Styles a destructive text button (quiet surface, red text). */
    fun dangerButton(button: Button, p: Palette, density: Float, radiusDp: Float = 14f) {
        quietButton(button, p, density, radiusDp)
        button.setTextColor(p.errorText)
    }

    /** 40dp touch target, 24dp line icon, circular ripple on press. */
    fun iconButton(button: ImageButton, p: Palette, density: Float, tint: Int = p.textPrimary) {
        button.stateListAnimator = null
        button.background = RippleDrawable(
            ColorStateList.valueOf(withAlpha(p.textPrimary, 0.14f)),
            null,
            rounded(density, Color.WHITE, null, 0f, 20f)
        )
        button.imageTintList = ColorStateList.valueOf(tint)
        button.setPaddingRelative((8 * density).toInt(), (8 * density).toInt(), (8 * density).toInt(), (8 * density).toInt())
        button.scaleType = ImageView.ScaleType.CENTER_INSIDE
    }

    /** Tinted circular icon button with a filled surface (send, active mic). */
    fun filledIconButton(button: ImageButton, p: Palette, density: Float, top: Int, bottom: Int, tint: Int, radiusDp: Float = 22f) {
        button.stateListAnimator = null
        val shape = gradient(density, top, bottom, null, 0f, radiusDp)
        button.background = RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), shape, null)
        button.imageTintList = ColorStateList.valueOf(tint)
        button.setPaddingRelative((8 * density).toInt(), (8 * density).toInt(), (8 * density).toInt(), (8 * density).toInt())
        button.scaleType = ImageView.ScaleType.CENTER_INSIDE
    }

    /** Terminal-style send button: flat accent square, sharp corners, plain glyph, 44dp touch target. */
    fun terminalSendButton(button: Button, p: Palette, density: Float, enabled: Boolean) {
        button.stateListAnimator = null
        button.elevation = 0f
        val shape = rounded(
            density,
            if (enabled) p.accentTop else p.buttonDisabled,
            if (enabled) p.accentBottom else null,
            1f,
            2f
        )
        button.background = pressable(shape, 0x44FFFFFF)
        button.setTextColor(if (enabled) p.buttonText else p.inputHint)
    }

    /** Plain block caret for the terminal-style prompt box on API 29+. */
    fun blockCursor(density: Float, color: Int): GradientDrawable = rounded(density, color, null, 0f, 0f).apply {
        setSize((8 * density).toInt().coerceAtLeast(1), (21 * density).toInt().coerceAtLeast(1))
    }

    /** Mode segmented control: selected segment gets the accent fill, the other a quiet label. */
    fun segmentButton(button: Button, active: Boolean, p: Palette, density: Float) {
        button.stateListAnimator = null
        if (active) {
            val shape = gradient(density, p.accentTop, p.accentBottom, null, 0f, 10f)
            button.background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), shape, null)
            button.setTextColor(p.accentText)
            elevate(button, density, 1.5f, p.glow)
        } else {
            button.background = RippleDrawable(
                ColorStateList.valueOf(withAlpha(p.textPrimary, 0.08f)),
                null,
                null
            )
            button.setTextColor(p.textSecondary)
            button.elevation = 0f
        }
    }

    fun withAlpha(color: Int, alpha: Float): Int {
        val a = (alpha.coerceIn(0f, 1f) * 255f).toInt()
        return (a shl 24) or (color and 0x00FFFFFF)
    }

    /**
     * Draws the screen edge-to-edge and pads [content] for the status bar, nav bar, display cutout
     * and the on-screen keyboard. The window background stays the palette colour behind the bars.
     * When the keyboard opens, the bottom inset grows, so the input row rises above it.
     */
    fun applyEdgeToEdge(activity: Activity, root: View, content: View, onInsetsChanged: (() -> Unit)? = null) {
        val window = activity.window
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.isAppearanceLightStatusBars = false
        controller.isAppearanceLightNavigationBars = false

        val baseLeft = content.paddingLeft
        val baseTop = content.paddingTop
        val baseRight = content.paddingRight
        val baseBottom = content.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or
                    WindowInsetsCompat.Type.displayCutout() or
                    WindowInsetsCompat.Type.ime()
            )
            content.setPadding(
                baseLeft + bars.left,
                baseTop + bars.top,
                baseRight + bars.right,
                baseBottom + bars.bottom
            )
            onInsetsChanged?.invoke()
            insets
        }
        ViewCompat.requestApplyInsets(root)
    }

    /** Styles a simple screen (Settings, Files, Scheduled, Viewer) with the active palette. */
    fun styleScreen(root: View, p: Palette) {
        root.background = screenBackground(p)
        styleChildren(root, p)
    }

    private fun styleChildren(v: View, p: Palette) {
        when (v) {
            is ImageButton -> {
                val density = v.resources.displayMetrics.density
                if (v.id == R.id.doneButton) {
                    iconButton(v, p, density)
                } else {
                    iconButton(v, p, density)
                }
            }
            is Button -> {
                val density = v.resources.displayMetrics.density
                when (v.id) {
                    R.id.doneButton, R.id.clearCustomButton -> quietButton(v, p, density, 12f)
                    else -> primaryButton(v, p, density, 12f)
                }
            }
            is EditText -> {
                val density = v.resources.displayMetrics.density
                v.background = gradient(density, p.inputFill, p.inputFill, p.inputStroke, 1f, 12f)
                v.setTextColor(p.inputText)
                v.setHintTextColor(p.inputHint)
            }
            is TextView -> {
                v.setTextColor(when (v.id) {
                    R.id.settingsHelp, R.id.settingsHelp2, R.id.builtinStatus, R.id.urlText,
                    R.id.filesHelp, R.id.filesStatus, R.id.scheduledHelp, R.id.scheduledStatus,
                    R.id.aboutText, R.id.memoryHelp, R.id.screenControlHelp, R.id.memoryEmpty ->
                        p.textSecondary
                    else -> p.textPrimary
                })
            }
            is ViewGroup -> {
                for (i in 0 until v.childCount) styleChildren(v.getChildAt(i), p)
            }
        }
    }

    /** Simple bottom sheet: rounded top surface, hairline border, drag handle, slide-in motion. */
    fun bottomSheet(
        activity: Activity,
        p: Palette,
        title: String,
        message: String,
        actionLabel: String = "Close",
        onAction: (() -> Unit)? = null
    ) {
        val density = activity.resources.displayMetrics.density
        val d = Dialog(activity)
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = sheetBackground(p, density)
            setPadding((24 * density).toInt(), (12 * density).toInt(), (24 * density).toInt(), (24 * density).toInt())
            clipToOutline = true
        }
        val handle = View(activity).apply {
            background = rounded(density, withAlpha(p.textSecondary, 0.45f), null, 0f, 2f)
        }
        content.addView(handle, LinearLayout.LayoutParams((36 * density).toInt(), (4 * density).toInt()).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = (20 * density).toInt()
        })
        val titleView = TextView(activity).apply {
            text = title
            textSize = 17f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(p.textPrimary)
        }
        content.addView(titleView)
        val bodyView = TextView(activity).apply {
            text = message
            textSize = 15f
            setTextColor(p.textSecondary)
            setLineSpacing((4 * density), 1f)
            setPadding(0, (8 * density).toInt(), 0, (20 * density).toInt())
        }
        content.addView(bodyView)
        val action = Button(activity).apply {
            text = actionLabel
            isAllCaps = false
            textSize = 15f
            minHeight = (48 * density).toInt()
            setOnClickListener {
                d.dismiss()
                onAction?.invoke()
            }
        }
        primaryButton(action, p, density, 14f)
        content.addView(action, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        d.setContentView(content)
        d.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.BOTTOM)
            attributes = attributes.apply {
                dimAmount = 0.55f
                windowAnimations = android.R.style.Animation_Dialog
            }
        }
        d.setOnShowListener {
            val w = d.window ?: return@setOnShowListener
            w.decorView.alpha = 0f
            w.decorView.translationY = 48f * density
            w.decorView.animate().alpha(1f).translationY(0f).setDuration(MOTION_BASE).setInterpolator(DecelerateInterpolator()).start()
        }
        d.show()
    }
}
