package com.corbin.pocketagent

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.min

/**
 * Piece 28 mesh canvas. Positions are computed once per workflow or width change.
 * Live status updates only change node colours and text, never the layout.
 * Colours come from the app Palette: black-blue Normal, dark red Abliterated.
 */
class WorkflowMeshView(context: Context, private val onNodeTap: (MeshBox) -> Unit) : View(context) {
    private var palette: Palette = Palettes.NORMAL
    private var layout: MeshLayout? = null
    private var signature: String = ""
    private var workflow: JSONObject? = null
    private var density: Float = resources.displayMetrics.density
    private var phase: Float = 0f
    private var animating = false
    private val nodeRects = HashMap<String, RectF>()

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val linkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
    private val detailPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    private val frame = object : Runnable {
        override fun run() {
            val anyRunning = layout?.boxes?.any { it.status == "running" } == true
            if (!anyRunning) { animating = false; return }
            phase = (phase + 0.06f) % 1f
            invalidate()
            postOnAnimation(this)
        }
    }

    fun setPalette(p: Palette) { palette = p; invalidate() }

    private fun computeSignature(wf: JSONObject, wDp: Float): String {
        val nodes = wf.optJSONArray("nodes")
        val sb = StringBuilder()
        sb.append(wDp.toInt()).append('|').append(wf.optString("id")).append('|')
        if (nodes != null) {
            for (i in 0 until nodes.length()) {
                val n = nodes.optJSONObject(i) ?: continue
                sb.append(n.optString("id")).append(':').append(n.optBoolean("enabled", true)).append(':').append(n.optString("label")).append('|')
            }
        }
        val links = wf.optJSONArray("links")
        sb.append('#')
        if (links != null) {
            for (i in 0 until links.length()) {
                val l = links.optJSONObject(i) ?: continue
                sb.append(l.optString("from")).append('>').append(l.optString("to")).append('|')
            }
        }
        return sb.toString()
    }

    /** Call when workspace changes. Layout is recomputed only when structure or width changes. */
    fun setWorkflow(wf: JSONObject) {
        workflow = wf
        val widthDp = if (width > 0) width / density else resources.displayMetrics.widthPixels / density
        val sig = computeSignature(wf, widthDp)
        if (sig == signature && layout != null) {
            // Fast path: keep geometry, refresh status and detail text only.
            val fresh = MeshLayoutRules.layout(wf, widthDp)
            val byId = fresh.boxes.associateBy { it.id }
            val updated = layout!!.boxes.map { old ->
                val n = byId[old.id]
                if (n != null) old.copy(detail = n.detail, status = n.status, label = n.label) else old
            }
            layout = layout!!.copy(boxes = updated)
            invalidate()
            return
        }
        signature = sig
        layout = MeshLayoutRules.layout(wf, widthDp)
        nodeRects.clear()
        requestLayout()
        invalidate()
    }

    private fun scaledLayout(): MeshLayout? {
        val l = layout ?: return null
        val scale = width / l.width
        return l
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val wDp = w / density
        val wf = workflow
        if (wf != null) {
            val sig = computeSignature(wf, wDp)
            if (sig != signature || layout == null) {
                signature = sig
                layout = MeshLayoutRules.layout(wf, wDp)
                nodeRects.clear()
            }
        }
        val hDp = layout?.height ?: 120f
        setMeasuredDimension(w, (hDp * density).toInt().coerceAtLeast((120 * density).toInt()))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        nodeRects.clear()
        val wf = workflow
        if (wf != null && w > 0) {
            val wDp = w / density
            val sig = computeSignature(wf, wDp)
            signature = sig
            layout = MeshLayoutRules.layout(wf, wDp)
            invalidate()
        }
    }

    private fun wrapLabel(text: String, paint: Paint, maxWidth: Float, maxLines: Int = 2): List<String> {
        val words = text.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        val lines = mutableListOf<String>()
        var cur = ""
        for (w in words) {
            val trial = if (cur.isEmpty()) w else "$cur $w"
            if (paint.measureText(trial) <= maxWidth) {
                cur = trial
            } else {
                if (cur.isNotEmpty()) lines.add(cur)
                cur = w
                if (lines.size == maxLines) break
            }
        }
        if (cur.isNotEmpty() && lines.size < maxLines) lines.add(cur)
        if (lines.size == maxLines && words.isNotEmpty() && lines.joinToString(" ").length < text.trim().length) {
            val last = lines[maxLines - 1]
            var trimmed = last
            while (trimmed.length > 2 && paint.measureText(trimmed + "…") > maxWidth) trimmed = trimmed.dropLast(1)
            lines[maxLines - 1] = trimmed.trimEnd() + "…"
        }
        return lines
    }

    private fun ellipsize(text: String, paint: Paint, maxWidth: Float): String {
        if (paint.measureText(text) <= maxWidth) return text
        var t = text
        while (t.length > 2 && paint.measureText(t + "…") > maxWidth) t = t.dropLast(1)
        return t.trimEnd() + "…"
    }

    private fun colorFor(status: String): Int = when (status) {
        "running" -> palette.accentTop
        "done" -> palette.successText
        "failed" -> palette.errorText
        "skipped" -> palette.textSecondary
        else -> palette.warningText
    }

    private fun fillFor(status: String): Int = when (status) {
        "running" -> blend(palette.cardTop, palette.accentTop, 0.22f)
        "done" -> blend(palette.cardTop, palette.successText, 0.10f)
        "failed" -> blend(palette.cardTop, palette.errorText, 0.14f)
        "skipped" -> blend(palette.cardTop, palette.background, 0.35f)
        else -> palette.cardTop
    }

    private fun blend(a: Int, b: Int, t: Float): Int {
        val ar = Color.red(a); val ag = Color.green(a); val ab = Color.blue(a)
        val br = Color.red(b); val bg = Color.green(b); val bb = Color.blue(b)
        return Color.rgb((ar + (br - ar) * t).toInt(), (ag + (bg - ag) * t).toInt(), (ab + (bb - ab) * t).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val l = layout ?: return
        val scale = if (l.width > 0f) width / l.width else 1f
        val rects = HashMap<String, RectF>()
        for (b in l.boxes) {
            val r = RectF((b.x + 2f) * scale, (b.y + 2f) * scale, (b.x + b.w - 2f) * scale, (b.y + b.h - 2f) * scale)
            rects[b.id] = r
        }
        nodeRects.clear()
        nodeRects.putAll(rects)

        // Links first, under the nodes.
        val byId = l.boxes.associateBy { it.id }
        linkPaint.color = blend(palette.cardStroke, palette.textSecondary, 0.45f)
        linkPaint.strokeWidth = 1.8f * density
        arrowPaint.color = linkPaint.color
        for (link in l.links) {
            val a = byId[link.from] ?: continue
            val b = byId[link.to] ?: continue
            val ra = rects[link.from] ?: continue
            val rb = rects[link.to] ?: continue
            val sameRow = abs(a.y - b.y) < 1f
            val sx: Float; val sy: Float; val ex: Float; val ey: Float
            if (sameRow) {
                sx = ra.right; sy = ra.centerY()
                ex = rb.left; ey = rb.centerY()
            } else {
                sx = ra.centerX(); sy = ra.bottom
                ex = rb.centerX(); ey = rb.top
            }
            val path = Path()
            val dx: Float; val dy: Float
            if (sameRow) {
                val mid = (sx + ex) / 2f
                path.moveTo(sx, sy)
                path.cubicTo(mid, sy, mid, ey, ex, ey)
                dx = 1f; dy = 0f
            } else {
                val down = if (ey >= sy) 1f else -1f
                // Curve down and around when the next row is on the same side, or diagonally into place.
                val c1x = sx
                val c1y = sy + down * (24f * density)
                val c2x = ex
                val c2y = ey - down * (24f * density)
                path.moveTo(sx, sy)
                path.cubicTo(c1x, c1y, c2x, c2y, ex, ey)
                dx = if (ex > sx) 0.35f else -0.35f
                dy = down
            }
            canvas.drawPath(path, linkPaint)
            // Arrow head at the target end, pointing along the link direction.
            val len = (dx * dx + dy * dy).let { kotlin.math.sqrt(it) }.coerceAtLeast(0.001f)
            val ux = dx / len; val uy = dy / len
            val size = 6.5f * density
            val px = -uy; val py = ux
            val tipX = ex; val tipY = ey
            val baseX = ex - ux * size; val baseY = ey - uy * size
            val arrow = Path()
            arrow.moveTo(tipX, tipY)
            arrow.lineTo(baseX + px * size * 0.55f, baseY + py * size * 0.55f)
            arrow.lineTo(baseX - px * size * 0.55f, baseY - py * size * 0.55f)
            arrow.close()
            canvas.drawPath(arrow, arrowPaint)
        }

        // Nodes.
        val titleSize = min(12.5f * density, 13f * density)
        val detailSize = 10.5f * density
        for (b in l.boxes) {
            val r = rects[b.id] ?: continue
            val radius = 12f * density
            fillPaint.color = fillFor(b.status)
            canvas.drawRoundRect(r, radius, radius, fillPaint)
            strokePaint.color = if (b.status == "waiting") palette.cardStroke else blend(palette.cardStroke, colorFor(b.status), 0.75f)
            strokePaint.strokeWidth = if (b.status == "running") 2.2f * density else 1.2f * density
            canvas.drawRoundRect(r, radius, radius, strokePaint)

            // Status dot.
            val dotR = 4f * density
            val dotX = r.left + 12f * density
            val dotY = r.top + 13f * density
            fillPaint.color = colorFor(b.status)
            canvas.drawCircle(dotX, dotY, dotR, fillPaint)
            if (b.status == "running") {
                // Moving mark around the running node border: one bright dot travels the edge.
                val per = 2f * (r.width() + r.height())
                var d = (phase * per) % per
                val mx: Float; val my: Float
                when {
                    d < r.width() -> { mx = r.left + d; my = r.top }
                    d < r.width() + r.height() -> { mx = r.right; my = r.top + (d - r.width()) }
                    d < 2 * r.width() + r.height() -> { mx = r.right - (d - r.width() - r.height()); my = r.bottom }
                    else -> { mx = r.left; my = r.bottom - (d - 2 * r.width() - r.height()) }
                }
                fillPaint.color = palette.accentText
                canvas.drawCircle(mx, my, 3.2f * density, fillPaint)
                fillPaint.color = palette.accentTop
                canvas.drawCircle(mx, my, 4.8f * density, strokePaint.apply { strokeWidth = 1.6f * density })
                strokePaint.strokeWidth = 1.2f * density
                if (!animating) { animating = true; postOnAnimation(frame) }
            }

            val pad = 10f * density
            val textLeft = r.left + pad
            val textWidth = r.width() - pad * 2
            textPaint.color = if (b.status == "skipped") palette.textSecondary else palette.textOnCard
            textPaint.textSize = titleSize
            val lines = wrapLabel(b.label, textPaint, textWidth, 2)
            var y = r.top + 27f * density
            for (line in lines) canvas.drawText(line, textLeft, y, textPaint)
            if (lines.size > 1) y += 14f * density
            detailPaint.color = if (b.status == "waiting") palette.warningText else palette.textSecondary
            detailPaint.textSize = detailSize
            val detail = ellipsize(b.detail, detailPaint, textWidth)
            // Keep the detail line clear of the label and inside the box.
            val detailY = (r.bottom - 10f * density).coerceAtLeast(y)
            canvas.drawText(detail, textLeft, detailY, detailPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_UP) {
            val l = layout ?: return true
            for (b in l.boxes) {
                val r = nodeRects[b.id] ?: continue
                if (r.contains(event.x, event.y)) {
                    onNodeTap(b)
                    try { performClick() } catch (e: Exception) { }
                    return true
                }
            }
        }
        return true
    }
}
