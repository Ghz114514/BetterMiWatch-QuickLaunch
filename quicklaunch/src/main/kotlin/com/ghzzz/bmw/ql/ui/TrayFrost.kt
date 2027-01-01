package com.ghzzz.bmw.ql.ui

import android.app.Activity
import android.app.Dialog
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.ColorDrawable
import android.os.PowerManager
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.View
import android.view.ViewGroup
import android.view.Window
import androidx.annotation.RequiresApi
import com.ghzzz.bmw.ql.R
import com.ghzzz.bmw.ql.domain.ArcGeometry
import com.ghzzz.bmw.ql.domain.FrostBudget
import com.ghzzz.bmw.ql.domain.FrostGeometry
import com.ghzzz.bmw.ql.domain.FrostRegion
import kotlin.math.roundToInt

/** The decor can query its outline before the first draw has set Drawable.bounds. */
internal class FrostShape(private val box: FrostRegion) : ColorDrawable(Color.TRANSPARENT) {
    override fun getOutline(outline: Outline) {
        outline.setRoundRect(0, 0, box.width, box.height, box.height * .5f)
        outline.alpha = 0f
    }
}

/**
 * The optional blur masks are ordinary, non-interactive children of the panel. A themed
 * Dialog supplies each public Window + rounded decor pair, but is never shown or registered
 * with WindowManager. On compatible platforms the decor submits a compositor region to
 * the SAME render tree as the glass. No capture, reflection, overlay or window IPC per frame.
 *
 * This composition is platform-dependent. Never request blur on the full-screen window.
 * An unsupported platform must still be able to draw and operate the transparent tray.
 */
@RequiresApi(31)
internal class TrayFrost private constructor(
    private val owner: Activity,
    private val count: Int,
    private val budget: FrostBudget,
    private val report: (String) -> Unit
) : ViewGroup(owner) {
    private val masks = ArrayList<Window>(4)
    private var boxes = emptyList<FrostRegion>()
    private var closed = false
    private var valid = false
    private var monitoring = false
    private var firstMaskDrawNs = -1L
    private var w = -1
    private var h = -1
    private val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
        if (!closed && metrics.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 0L &&
            !budget.acceptFrame(metrics.getMetric(FrameMetrics.TOTAL_DURATION),
                metrics.getMetric(FrameMetrics.DEADLINE),
                metrics.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP), firstMaskDrawNs)) {
            stop("SLOW_FRAMES")
        }
    }

    companion object {
        fun create(owner: Activity, count: Int, report: (String) -> Unit): View? {
            val start = SystemClock.uptimeMillis()
            val budget = FrostBudget(start)
            var layer: TrayFrost? = null
            return try {
                if (owner.getSystemService(PowerManager::class.java).isPowerSaveMode) {
                    report("POWER_SAVE")
                    return null
                }
                if (!owner.windowManager.isCrossWindowBlurEnabled) {
                    report("SYSTEM_OFF")
                    return null
                }
                val frost = TrayFrost(owner, count, budget, report)
                layer = frost
                if (!frost.prepare()) return null
                report("PREPARED masks=${frost.childCount} ms=${SystemClock.uptimeMillis()-start}")
                frost
            } catch (_: RuntimeException) {
                if (layer != null) layer.stop("UNAVAILABLE") else report("UNAVAILABLE")
                null
            }
        }
    }

    private fun prepare(): Boolean {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        isSaveEnabled = false
        isSaveFromParentEnabled = false
        val metrics = resources.displayMetrics
        val initial = FrostGeometry.insideTray(count, metrics.widthPixels, metrics.heightPixels)
        if (initial.isEmpty()) {
            stop("SIZE")
            return false
        }
        for (box in initial) {
            if (!budget.preparing(SystemClock.uptimeMillis())) {
                stop("SETUP_COST")
                return false
            }
            val mask = checkNotNull(Dialog(owner, R.style.Theme_Quick_Panel).window)
            masks.add(mask)
            @Suppress("DEPRECATION")
            mask.setDecorFitsSystemWindows(false)
            val decor = mask.decorView
            decor.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            decor.isFocusable = false
            decor.isClickable = false
            decor.defaultFocusHighlightEnabled = false
            decor.setOnApplyWindowInsetsListener { _, insets -> insets }
            mask.setBackgroundDrawable(FrostShape(box))
            addView(decor, LayoutParams(box.width, box.height))
        }
        return true
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (closed) return
        if (!isHardwareAccelerated) return stop("SOFTWARE")
        try {
            owner.window.addOnFrameMetricsAvailableListener(listener, handler)
            monitoring = true
        } catch (_: RuntimeException) {
            stop("MONITOR")
        }
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val width = MeasureSpec.getSize(widthSpec)
        val height = MeasureSpec.getSize(heightSpec)
        setMeasuredDimension(width, height)
        if (closed) return
        if (w != width || h != height) {
            w = width
            h = height
            boxes = FrostGeometry.insideTray(count, width, height)
        }
        if (boxes.size != childCount) return stop("SIZE")
        try {
            for (i in boxes.indices) {
                val box = boxes[i]
                val v = getChildAt(i)
                if (box.height != v.layoutParams.height || box.width != v.layoutParams.width) return stop("RESIZED")
                v.measure(MeasureSpec.makeMeasureSpec(box.width, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(box.height, MeasureSpec.EXACTLY))
                if (v.measuredWidth != box.width || v.measuredHeight != box.height) return stop("BOUNDS")
            }
        } catch (_: RuntimeException) {
            stop("MEASURE")
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        if (closed) return
        try {
            for (i in boxes.indices) {
                val box = boxes[i]
                val v = getChildAt(i)
                v.layout(box.left, box.top, box.left + box.width, box.top + box.height)
                if (!v.isAttachedToWindow || v.left != box.left || v.top != box.top || v.width != box.width ||
                    v.height != box.height || !v.matrix.isIdentity) return stop("POSITION")
            }
            // Register only on a live, measured decor tree. Before attachment the initial
            // region can be rectangular forever if animations are disabled and no redraw
            // follows. This still runs in the first traversal, before the entrance is visible.
            if (!valid) {
                val radius = (17f * ArcGeometry.scale(w,h)).roundToInt().coerceIn(8,24)
                for (mask in masks) mask.setBackgroundBlurRadius(radius)
                valid = true
                report("REQUESTED px=$radius")
            }
        } catch (_: RuntimeException) {
            stop("LAYOUT")
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (!valid || closed || !canvas.isHardwareAccelerated) return
        super.dispatchDraw(canvas)
        if (firstMaskDrawNs < 0L) {
            firstMaskDrawNs = System.nanoTime()
            report("DRAWN")
        }
    }

    private fun stop(reason: String? = null) {
        if (closed) return
        closed = true
        if (monitoring) runCatching { owner.window.removeOnFrameMetricsAvailableListener(listener) }
        masks.forEach { runCatching { it.setBackgroundBlurRadius(0) } }
        if (reason != null) {
            report(reason)
            invalidate()
        }
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }
}
