package com.ghzzz.bmw.ql.ui

import android.content.Context
import android.graphics.*
import android.graphics.drawable.Drawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.*
import android.widget.*
import com.ghzzz.bmw.ql.dp
import kotlin.math.*

private object Palette {
    const val TEXT = 0xfff6f7fa.toInt()
    const val MUTED = 0xffb7bdc7.toInt()
    const val INK = 0xff11342f.toInt()
}

/** The original first-run and missing-app screens, separate from the settings theme. */
open class NightSurface(context: Context) : FrameLayout(context) {
    private val wash = Paint()
    init {
        setWillNotDraw(false)
        clipChildren = true
    }
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        if (w > 0 && h > 0) wash.shader = RadialGradient(w * .20f, h * .045f, max(w,h)*.94f,
            intArrayOf(0xff3a404c.toInt(),0xff171b24.toInt(),0xff08090d.toInt()),
            floatArrayOf(0f,.48f,1f), Shader.TileMode.CLAMP)
    }
    override fun onDraw(c: Canvas) {
        c.drawRect(0f,0f,width.toFloat(),height.toFloat(),wash)
    }
}

fun Context.label(textValue: String, sp: Float, color: Int = Palette.TEXT, bold: Boolean = false,
                  align: Int = Gravity.CENTER): TextView = TextView(this).apply {
    text = textValue
    gravity = align
    setTextColor(color)
    setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
    typeface = Typeface.create(if (bold) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
    includeFontPadding = false
    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
}

private fun Context.welcomePill(): Drawable {
    val fill = GradientDrawable(GradientDrawable.Orientation.TL_BR,
        intArrayOf(0xffcefff5.toInt(), 0xff93f3df.toInt(), 0xff7be5d6.toInt())).apply {
        cornerRadius = dp(32f).toFloat()
        setStroke(1, 0xbfffffff.toInt())
    }
    return RippleDrawable(ColorStateList.valueOf(0x30000000), fill, null)
}

class WelcomeView(context: Context, missing: Boolean, open: () -> Unit, close: () -> Unit) : NightSurface(context) {
    init {
        val mark = ImageView(context).apply {
            setImageResource(com.ghzzz.bmw.ql.R.drawable.ic_quick_launch)
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        addView(mark)
        addView(context.label(if (missing) "应用不可用" else "快捷启动", 19f, bold = true))
        addView(context.label(if (missing) "重新选择已安装的应用" else "下键唤起 · 表冠切换", 12f, Palette.MUTED))
        addView(context.label(if (missing) "管理应用" else "添加应用", 16f, Palette.INK, true).apply {
            background = context.welcomePill()
            isFocusable = true
            setOnClickListener { open() }
        })
        addView(context.label("关闭", 12f, Palette.MUTED).apply {
            isFocusable = true
            setOnClickListener { close() }
        })
    }
    private fun sizeAt(index: Int, w: Int, h: Int) {
        getChildAt(index).measure(MeasureSpec.makeMeasureSpec(w,MeasureSpec.EXACTLY),MeasureSpec.makeMeasureSpec(h,MeasureSpec.EXACTLY))
    }
    override fun onMeasure(w: Int, h: Int) {
        val dw = MeasureSpec.getSize(w)
        val dh = MeasureSpec.getSize(h)
        setMeasuredDimension(dw,dh)
        val s = min(dw,dh) / 480f
        sizeAt(0,(98*s).roundToInt(),(98*s).roundToInt())
        sizeAt(1,(395*s).roundToInt(),(64*s).roundToInt())
        sizeAt(2,(423*s).roundToInt(),(56*s).roundToInt())
        sizeAt(3,(302*s).roundToInt(),(96*s).roundToInt())
        sizeAt(4,(158*s).roundToInt(),(92*s).roundToInt())
    }
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val centers = intArrayOf(91, 179, 231, 320, 415)
        val s = min(width,height) / 480f
        for (i in centers.indices) {
            val v = getChildAt(i)
            val x = (width - v.measuredWidth) / 2
            val y = ((height - v.measuredHeight) / 2f + (centers[i] - 240) * s).roundToInt()
            v.layout(x,y,x+v.measuredWidth,y+v.measuredHeight)
        }
    }
}

/** The actual tray drawn at a smaller scale. No live app launch or rotary listener. */
class TrayPreview(context: Context, private val tray: Tray) : View(context) {
    private val renderer = ArcRenderer()
    private val center = ArcGeometryForPreview(tray.faces.size)
    private class ArcGeometryForPreview(n: Int) {
        val left = com.ghzzz.bmw.ql.domain.ArcGeometry.x(
            com.ghzzz.bmw.ql.domain.ArcGeometry.end(n)) - 62f
        val width = 454f - left
        val bottom = com.ghzzz.bmw.ql.domain.ArcGeometry.y(
            com.ghzzz.bmw.ql.domain.ArcGeometry.end(n).coerceAtMost(90f)) + 62f
    }
    override fun onDraw(canvas: Canvas) {
        val k = min(width / center.width, height / (center.bottom - 264f))
        canvas.save()
        canvas.translate(width / 2f, height / 2f)
        canvas.scale(k,k)
        canvas.translate(-center.left - center.width * .5f, -(264f + center.bottom) / 2f)
        renderer.draw(canvas, tray, 0f)
        canvas.restore()
    }
}
