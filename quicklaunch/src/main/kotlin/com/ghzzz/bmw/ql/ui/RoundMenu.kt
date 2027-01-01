package com.ghzzz.bmw.ql.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.text.LineBreaker
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.*
import com.ghzzz.bmw.ql.R
import com.ghzzz.bmw.ql.dp
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

private const val BLUE = 0xff4788ff.toInt()
private const val MUTED = 0xffb0b0b0.toInt()
private const val INK = 0xff222222.toInt()
private const val DANGER = 0xffff938d.toInt()

/**
 * The Manager 0.1.3 detail-page metrics, local to this independently installable APK.
 * A single scroll offset drives touch, accessibility and rotary input. Nothing ticks at rest.
 */
internal class RoundMenu @JvmOverloads constructor(
    context: Context, private var pending: Bundle? = null
) : ScrollView(context) {
    private val column = LinearLayout(context)
    private val diameter = resources.configuration.run { min(screenWidthDp, screenHeightDp) }
    private val rowWidth = context.dp((diameter * .84f).roundToInt().toFloat())
    private val narrow = diameter < 216 || resources.configuration.fontScale > 1.1f
    private val inset = context.dp(4f).toFloat()
    private val indicator = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = context.dp(2f).toFloat()
    }

    init {
        setBackgroundColor(Color.BLACK)
        isVerticalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
        isFocusableInTouchMode = true
        column.orientation = LinearLayout.VERTICAL
        column.gravity = Gravity.CENTER_HORIZONTAL
        column.setPadding(0, context.dp(31f), 0, context.dp(74f))
        addView(column, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        setOnScrollChangeListener { _, _, _, _, _ -> fitEdges() }
    }

    override fun onDrawForeground(canvas: Canvas) {
        super.onDrawForeground(canvas)
        val range = column.height - height
        if (range <= 0 || !resources.configuration.isScreenRound) return
        val sweep = (32f * height / column.height).coerceAtLeast(6f)
        val top = scrollY + inset
        val bottom = scrollY + height - inset
        indicator.color = 0xff393939.toInt()
        canvas.drawArc(inset, top, width - inset, bottom, -16f, 32f, false, indicator)
        indicator.color = 0xffededed.toInt()
        canvas.drawArc(inset, top, width - inset, bottom, -16f + (32f - sweep) * scrollY / range,
            sweep, false, indicator)
    }

    // Save the row nearest the centre, not a stale pixel offset after a font change.
    // For app lists a flattened component identifies the row even after insertion or sorting.
    fun position(): Bundle? {
        pending?.let { return it }
        if (height == 0 || scrollY == 0 || column.childCount == 0) return null
        val center = scrollY + height / 2
        val index = (0 until column.childCount).minBy { abs(column.getChildAt(it).middle - center) }
        val row = column.getChildAt(index)
        return Bundle().apply {
            putInt("index", index)
            putString("key", row.tag as? String)
            putFloat("delta", (row.middle - center).toFloat() / height)
        }
    }

    private val View.middle get() = top + height / 2

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        pending?.let { mark ->
            pending = null
            val child = mark.getString("key")?.let { column.findViewWithTag<View>(it) }
                ?: column.getChildAt(mark.getInt("index"))
            if (child != null) scrollTo(0, child.middle - height / 2 - (height * mark.getFloat("delta")).roundToInt())
        }
        fitEdges()
    }

    private fun fitEdges() {
        if (height <= 0 || !resources.configuration.isScreenRound) return
        val half = height / 2f
        for (i in 0 until column.childCount) {
            val child = column.getChildAt(i)
            if (child.bottom < scrollY || child.top > scrollY + height) continue
            val distance = abs(child.top + child.height / 2f - scrollY - half) / half
            val edge = ((distance - .36f) / .64f).coerceIn(0f, 1f)
            val scale = if (child.width >= rowWidth) 1f - .23f * edge * edge else 1f
            child.scaleX = scale
            child.scaleY = scale
            child.alpha = if (child.width < rowWidth && child.top >= scrollY &&
                child.bottom <= scrollY + height) 1f else 1f - .74f * edge * edge * edge
        }
    }

    private fun add(view: View, width: Int, top: Float, height: Int = WRAP_CONTENT) {
        column.addView(view, LinearLayout.LayoutParams(width, height).apply { topMargin = context.dp(top) })
    }

    fun header(value: String) {
        val title = context.label(value, 19f, Color.WHITE, true)
        title.minHeight = context.dp(28f)
        title.isAccessibilityHeading = true
        add(title, (rowWidth * .91f).toInt(), 0f)
    }

    fun note(value: String, accent: Boolean = false, gap: Float = 10f) {
        val text = context.label(value, 13f, if (accent) 0xff88b6ff.toInt() else MUTED)
        text.isAccessibilityHeading = accent
        text.breakStrategy = LineBreaker.BREAK_STRATEGY_BALANCED
        add(text, (rowWidth * .89f).toInt(), gap)
    }

    fun preview(): FrameLayout = FrameLayout(context).also {
        it.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        add(it, (rowWidth * .89f).toInt(), 9f, context.dp(84f))
    }

    fun button(title: String, danger: Boolean = false, action: () -> Unit) {
        val text = context.label(title, 16f, if (danger) DANGER else 0xff90bcff.toInt(), true)
        text.tag = title
        text.minHeight = context.dp(48f)
        text.setPadding(context.dp(6f), context.dp(6f), context.dp(6f), context.dp(6f))
        text.pill(28f, action)
        add(text, (rowWidth * .76f).toInt(), 10f)
    }

    fun row(title: String, detail: String? = null, action: () -> Unit) {
        card(title, detail, action)
    }

    fun cycle(title: String, detail: String, action: () -> Unit) {
        card(title, detail, action, clickLabel = "切换到下一项")
    }

    fun toggle(title: String, detail: String, checked: Boolean, action: () -> Unit) {
        card(title, detail, action, checked = checked)
    }

    fun choice(title: String, selected: Boolean, action: () -> Unit) {
        card(title, null, action, checked = selected, radio = true)
    }

    fun appRow(id: String, title: String, detail: String?, missing: Boolean = false,
               add: Boolean = false, action: () -> Unit): ImageView? =
        card(title, detail, action, id = id, missing = missing, add = add)

    private fun View.pill(radius: Float, action: () -> Unit, checked: Boolean? = null,
                          radio: Boolean = false, clickLabel: String? = null) {
        val shape = GradientDrawable().apply {
            setColor(INK)
            cornerRadius = context.dp(radius).toFloat()
        }
        background = RippleDrawable(ColorStateList.valueOf(0x40ffffff), shape, null)
        isFocusable = true
        setOnClickListener { action() }
        accessibilityDelegate = object : AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = when {
                    checked == null -> Button::class.java.name
                    radio -> RadioButton::class.java.name
                    else -> Switch::class.java.name
                }
                if (checked != null) {
                    info.isCheckable = true
                    info.isChecked = checked
                }
                if (clickLabel != null) {
                    info.addAction(AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, clickLabel))
                }
            }
        }
    }

    private fun card(title: String, detail: String?, action: () -> Unit, checked: Boolean? = null,
                     radio: Boolean = false, id: String? = null, missing: Boolean = false,
                     add: Boolean = false, clickLabel: String? = null): ImageView? {
        val row = LinearLayout(context).apply {
            tag = id ?: title
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = context.dp(64f)
            setPaddingRelative(context.dp(if (narrow) 12f else 16f), context.dp(10f), context.dp(12f), context.dp(10f))
            contentDescription = listOfNotNull(title, detail).joinToString("，")
            pill(32f, action, checked, radio, when {
                id == null -> clickLabel
                add -> "添加到快启"
                else -> "管理应用"
            })
        }
        val icon = if (id == null || missing || narrow) null else ImageView(context).also {
            it.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            row.addView(it, LinearLayout.LayoutParams(context.dp(32f), context.dp(32f)).apply {
                marginEnd = context.dp(9f)
            })
        }
        val lines = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            addView(context.label(title, 18f, if (missing) DANGER else Color.WHITE, true, Gravity.START).apply {
                if (id != null) {
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                }
            })
            if (detail != null) addView(context.label(detail, 14f, MUTED, align = Gravity.START).apply {
                if (id != null) {
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                }
                setPadding(0, context.dp(2f), 0, 0)
            })
        }
        row.addView(lines, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
            if (id != null) marginEnd = context.dp(6f)
        })
        if (checked != null) row.addView(Indicator(context, checked, radio),
            context.dp(if (radio) 24f else 40f), context.dp(24f))
        else row.addView(ImageView(context).apply {
            setImageResource(if (add) R.drawable.ic_settings_add else R.drawable.ic_settings_next)
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }, context.dp(14f), context.dp(14f))
        add(row, rowWidth, 9f)
        return icon
    }

    private class Indicator(context: Context, val checked: Boolean, val radio: Boolean) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val border = context.dp(2f).toFloat()
        init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
        override fun onDraw(canvas: Canvas) {
            val r = height * .5f
            if (radio) {
                paint.color = if (checked) BLUE else MUTED
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = border
                canvas.drawCircle(r, r, r - border, paint)
                paint.style = Paint.Style.FILL
                if (checked) canvas.drawCircle(r, r, r * .48f, paint)
            } else {
                paint.color = if (checked) BLUE else 0xff5c5c5c.toInt()
                canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, paint)
                paint.color = Color.WHITE
                val right = checked != (layoutDirection == LAYOUT_DIRECTION_RTL)
                canvas.drawCircle(if (right) width - r else r, r, r - border, paint)
            }
        }
    }
}
