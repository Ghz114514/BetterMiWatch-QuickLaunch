package com.ghzzz.bmw.ql.ui

import android.graphics.*
import com.ghzzz.bmw.ql.domain.ArcGeometry
import com.ghzzz.bmw.ql.domain.Glass
import kotlin.math.*

/** Draws at 480 reference units. Callers own centering and scaling. */
class ArcRenderer {
    val frame = ArcGeometry.Frame()
    private val bitmap = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val dest = RectF()
    private val focusX = ArcGeometry.x(ArcGeometry.FIRST)
    private val focusY = ArcGeometry.y(ArcGeometry.FIRST)
    // A single short index at the rim, outside the shared shell. No change to icon colors.
    private val indexPen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private fun drawIndex(canvas: Canvas) {
        val alignment = (frame.focusLight - .5f) * 2f
        val sweep = 6f + 4f * alignment
        val inset = 8f
        val edge = ArcGeometry.CENTER * 2f - inset
        for (layer in 0..1) {
            indexPen.strokeWidth = if (layer == 0) 8.6f else 6.2f
            indexPen.color = if (layer == 0) 0xb5000c1d.toInt() else Color.WHITE
            indexPen.alpha = (indexPen.alpha * (.62f + .38f * alignment)).roundToInt()
            canvas.drawArc(inset, inset, edge, edge, ArcGeometry.FIRST - sweep * .5f,
                sweep, false, indexPen)
        }
    }
    private val focusPool = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(focusX, focusY, ArcGeometry.HALF,
            intArrayOf(0xb8ffffff.toInt(),0xadffffff.toInt(),0x9bffffff.toInt(),
                0x57ffffff,0x17ffffff,0x00ffffff),
            floatArrayOf(0f,.65f,.81f,.9f,.96f,1f), Shader.TileMode.CLAMP)
    }
    private val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(0f, 2f, 52f, intArrayOf(0x3a172c44,0x34172c44,0x18172c44,0x00172c44),
            floatArrayOf(0f,.82f,.91f,1f), Shader.TileMode.CLAMP)
    }
    private val gleam = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(-16.56f,-36.8f,66.24f,
            intArrayOf(0x21ffffff,0x0fffffff,0x00ffffff),
            floatArrayOf(0f,.55f,1f), Shader.TileMode.CLAMP).apply {
                setLocalMatrix(Matrix().apply { setScale(1f, .55f/.72f, -16.56f,-36.8f) })
            }
    }
    private val shell = Path()
    private var lastSlots = -1
    private fun clip(canvas: Canvas, n: Int) {
        val count = ArcGeometry.slots(n)
        if (lastSlots != count) {
            lastSlots = count
            val a = ArcGeometry.FIRST
            val b = ArcGeometry.end(n)
            val h = ArcGeometry.HALF
            val cx = ArcGeometry.CX
            val cy = ArcGeometry.CY
            val outer = ArcGeometry.RADIUS + h
            val inner = ArcGeometry.RADIUS - h
            fun cap(angle: Float, from: Float) {
                val x = ArcGeometry.x(angle)
                val y = ArcGeometry.y(angle)
                shell.arcTo(x - h, y - h, x + h, y + h, from, 180f, false)
            }
            shell.rewind()
            if (count == 1) shell.addCircle(ArcGeometry.x(a), ArcGeometry.y(a),h,Path.Direction.CW)
            else {
                shell.arcTo(cx-outer,cy-outer,cx+outer,cy+outer,a,b-a,true)
                cap(b,b)
                shell.arcTo(cx-inner,cy-inner,cx+inner,cy+inner,b,a-b,false)
                cap(a,a+180f)
                shell.close()
            }
        }
        canvas.clipPath(shell)
    }

    fun draw(canvas: Canvas, tray: Tray, position: Float, pressed: Int = -1, press: Float = 0f,
             showShell: Boolean = true, showIcons: Boolean = true, dx: Float = 0f, dy: Float = 0f) {
        frame.set(tray.faces.size, position)
        val save = canvas.save()
        canvas.translate(dx, dy)
        if (showShell) tray.track.draw(canvas)
        if (!showIcons) { canvas.restoreToCount(save); return }
        if (showShell && tray.glass == Glass.CLASSIC) drawIndex(canvas)
        clip(canvas, tray.faces.size)
        val light = when (tray.glass) {
            Glass.SOFT -> .55f
            Glass.NORMAL -> .92f
            Glass.CLASSIC -> .8f
            Glass.HIGH_CONTRAST -> 1f
        }
        if (showShell && tray.glass != Glass.CLASSIC) {
            focusPool.alpha = (255 * light * frame.focusLight).roundToInt()
            canvas.drawCircle(focusX,focusY,ArcGeometry.HALF,focusPool)
        }
        for (slot in 0 until frame.size) {
            val f = frame.faces[slot]
            val image = tray.faces[f.index].icon
            val alpha = (255 * f.alpha).roundToInt()
            if (alpha <= 0) continue
            val p = if (f.index == pressed) press else 0f
            val sc = f.diameter / ArcGeometry.FOCUS_DIAMETER * (1f - .05f * p)
            canvas.save()
            canvas.translate(f.x, f.y)
            canvas.scale(sc, sc)
            shadow.alpha = (alpha * (.78f + .14f * f.focus)).roundToInt()
            canvas.translate(0f, -p)
            canvas.drawCircle(0f, 2f, 52f, shadow)
            canvas.translate(0f, p)
            dest.set(-46f,-46f,46f,46f)
            bitmap.alpha = alpha
            canvas.drawBitmap(image.bitmap, null, dest, bitmap)
            gleam.alpha = (alpha * light * (1f + .18f * f.focus) * image.highlight).roundToInt().coerceIn(0,255)
            canvas.drawCircle(0f,0f,45.7f,gleam)
            canvas.restore()
        }
        canvas.restoreToCount(save)
    }
}
