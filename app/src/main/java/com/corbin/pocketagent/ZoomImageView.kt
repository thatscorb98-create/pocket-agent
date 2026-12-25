package com.corbin.pocketagent

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import androidx.appcompat.widget.AppCompatImageView
import kotlin.math.min

/** Full-image view with pinch zoom, pan while zoomed, and double-tap to zoom or reset. */
class ZoomImageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : AppCompatImageView(context, attrs, defStyle) {
    /** Called on a fast left swipe while the image is at fit size. */
    var onSwipeLeft: (() -> Unit)? = null
    /** Called on a fast right swipe while the image is at fit size. */
    var onSwipeRight: (() -> Unit)? = null

    private val matrix = Matrix()
    private var baseScale = 1f
    private var zoom = 1f
    private var transX = 0f
    private var transY = 0f
    private var viewW = 0
    private var viewH = 0

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            zoom = (zoom * detector.scaleFactor).coerceIn(1f, 8f)
            applyMatrix()
            return true
        }
    })

    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
            if (zoom > 1.01f) {
                transX -= distanceX
                transY -= distanceY
                applyMatrix()
                return true
            }
            return false
        }

        override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
            if (zoom <= 1.05f && e1 != null) {
                val dx = e2.x - e1.x
                val dy = e2.y - e1.y
                if (kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.4f && kotlin.math.abs(dx) > 80f) {
                    if (velocityX < -300f || dx < -120f) { onSwipeLeft?.invoke(); return true }
                    if (velocityX > 300f || dx > 120f) { onSwipeRight?.invoke(); return true }
                }
            }
            return false
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (zoom > 1.5f) {
                zoom = 1f
                transX = 0f
                transY = 0f
            } else {
                zoom = 2.5f
            }
            applyMatrix()
            return true
        }
    })

    init {
        scaleType = ScaleType.MATRIX
        isClickable = true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        gestureDetector.onTouchEvent(event)
        return true
    }

    override fun setImageBitmap(bm: Bitmap?) {
        super.setImageBitmap(bm)
        if (viewW > 0 && viewH > 0) fit()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        viewW = w - paddingLeft - paddingRight
        viewH = h - paddingTop - paddingBottom
        fit()
    }

    private fun fit() {
        val d = drawable ?: return
        val dw = d.intrinsicWidth
        val dh = d.intrinsicHeight
        if (dw <= 0 || dh <= 0 || viewW <= 0 || viewH <= 0) return
        baseScale = min(viewW.toFloat() / dw, viewH.toFloat() / dh)
        zoom = 1f
        transX = (viewW - dw * baseScale) / 2f
        transY = (viewH - dh * baseScale) / 2f
        applyMatrix()
    }

    private fun applyMatrix() {
        val d = drawable ?: return
        val dw = d.intrinsicWidth.toFloat()
        val dh = d.intrinsicHeight.toFloat()
        val total = baseScale * zoom
        val scaledW = dw * total
        val scaledH = dh * total
        if (scaledW <= viewW) transX = (viewW - scaledW) / 2f else transX = transX.coerceIn(viewW - scaledW, 0f)
        if (scaledH <= viewH) transY = (viewH - scaledH) / 2f else transY = transY.coerceIn(viewH - scaledH, 0f)
        matrix.reset()
        matrix.postScale(total, total)
        matrix.postTranslate(transX + paddingLeft, transY + paddingTop)
        imageMatrix = matrix
    }

    /** Current zoom factor, 1 means fitted to the screen. Used by tests. */
    fun currentZoom(): Float = zoom
}
