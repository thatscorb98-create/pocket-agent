package com.corbin.pocketagent

import android.app.Activity
import android.graphics.drawable.GradientDrawable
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

/** Small helpers that build rounded shapes and colours from a [Palette]. */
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

    /** Soft coloured shadow on API 28+. Older phones just get the plain fill. */
    fun glow(view: View, color: Int?) {
        if (Build.VERSION.SDK_INT >= 28 && color != null) {
            view.outlineSpotShadowColor = color
            view.outlineAmbientShadowColor = color
        }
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

    /** Styles a simple screen (Settings, Browser) with the active palette. */
    fun styleScreen(root: View, p: Palette) {
        root.setBackgroundColor(p.background)
        styleChildren(root, p)
    }

    private fun styleChildren(v: View, p: Palette) {
        when (v) {
            is Button -> {
                val density = v.resources.displayMetrics.density
                if (v.id == R.id.doneButton || v.id == R.id.clearCustomButton) {
                    v.background = rounded(density, p.inputFill, p.inputStroke, 1.5f, 12f)
                    v.setTextColor(p.textPrimary)
                } else {
                    v.background = rounded(density, p.buttonFill, null, 0f, 12f)
                    v.setTextColor(p.buttonText)
                }
                glow(v, p.glow)
            }
            is EditText -> {
                val density = v.resources.displayMetrics.density
                v.background = rounded(density, p.inputFill, p.inputStroke, 1.5f, 12f)
                v.setTextColor(p.inputText)
                v.setHintTextColor(p.inputHint)
            }
            is TextView -> {
                v.setTextColor(when (v.id) {
                    R.id.settingsHelp, R.id.settingsHelp2, R.id.builtinStatus, R.id.urlText -> p.textSecondary
                    else -> p.textPrimary
                })
            }
            is ViewGroup -> {
                for (i in 0 until v.childCount) styleChildren(v.getChildAt(i), p)
            }
        }
    }
}
