package com.corbin.pocketagent

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/** Small helpers that build rounded shapes, gradients and colours from a [Palette]. */
object Ui {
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

    /** Styles a quiet secondary button (outlined input fill) with press ripple. */
    fun quietButton(button: Button, p: Palette, density: Float, radiusDp: Float = 14f) {
        button.stateListAnimator = null
        val shape = gradient(density, p.inputBarFill, p.inputFill, p.inputBarStroke, 1.3f, radiusDp)
        button.background = pressable(shape, 0x33FFFFFF)
        button.setTextColor(p.textPrimary)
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
            is Button -> {
                val density = v.resources.displayMetrics.density
                if (v.id == R.id.doneButton || v.id == R.id.clearCustomButton) {
                    quietButton(v, p, density, 12f)
                } else {
                    primaryButton(v, p, density, 12f)
                }
            }
            is EditText -> {
                val density = v.resources.displayMetrics.density
                v.background = gradient(density, p.inputFill, p.inputFill, p.inputStroke, 1.3f, 12f)
                v.setTextColor(p.inputText)
                v.setHintTextColor(p.inputHint)
            }
            is TextView -> {
                v.setTextColor(when (v.id) {
                    R.id.settingsHelp, R.id.settingsHelp2, R.id.builtinStatus, R.id.urlText,
                    R.id.filesHelp, R.id.filesStatus, R.id.scheduledHelp, R.id.scheduledStatus,
                    R.id.aboutText, R.id.memoryHelp,
                    R.id.memoryEmpty, R.id.settingsHelp -> p.textSecondary
                    else -> p.textPrimary
                })
            }
            is ViewGroup -> {
                for (i in 0 until v.childCount) styleChildren(v.getChildAt(i), p)
            }
        }
    }
}
