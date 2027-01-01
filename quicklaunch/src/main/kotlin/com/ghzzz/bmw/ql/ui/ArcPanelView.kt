package com.ghzzz.bmw.ql.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.*
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import android.widget.Button
import android.widget.FrameLayout
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.customview.widget.ExploreByTouchHelper
import com.ghzzz.bmw.ql.domain.*
import com.ghzzz.bmw.ql.*
import kotlin.math.*

class ArcPanelView(
    context: Activity,
    val tray: Tray,
    val state: PanelSession,
    private val settings: QuickConfig,
    private val host: Host,
    private val allowLongPress: Boolean = settings.panelLongPress
) : FrameLayout(context) {
    interface Host {
        fun firstFrame()
        fun visibleFrame()
        fun committed()
        fun settled()
        fun frostStatus(status: String)
        fun selectionChanged(afterDrag: Boolean = false)
        fun updateTimer()
        fun launch(token: LaunchToken)
        fun cancel()
        fun openSettings()
    }

    private val renderer = ArcRenderer()
    private val crown = CrownInput()
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val accessibility = context.getSystemService(AccessibilityManager::class.java)
    private val helper = Buttons()
    private var position = 0f
    private val spring = TraySpring(tray.faces.size)
    private var enter = if (ValueAnimator.areAnimatorsEnabled()) 0f else TraySpring.DURATION.toFloat()
    private var renderedX = 0f
    private var renderedY = 0f
    private var visible = false
    internal var entranceSettled = false
        private set
    private var drawnEpoch = -1L
    val canConfirm get() = state.active && visible && drawnEpoch == state.epoch && tracked < 0 && !exploring &&
        !drag && abs(position - state.position) < .01f
    private var started = false
    private var enterMotion: ValueAnimator? = null
    private var scrollMotion: ValueAnimator? = null
    private var pressMotion: ValueAnimator? = null
    private var press = 0f
    private var pressedIndex = -1
    private var tracked = -1
    private var downX = 0f
    private var downY = 0f
    private var downAngle = 0f
    private var previousAngle = Float.NaN
    private var downId = -1
    private var downEpoch = 0L
    private var inGlass = false
    private var moved = false
    private var drag = false
    private var lastDirection = 1
    private var lastHaptic = -100L
    private var exploring = false
    private val scale get() = ArcGeometry.scale(width, height)
    private fun toDialX(px: Float) = (px - width * .5f) / scale + 240f - renderedX
    private fun toDialY(py: Float) = (py - height * .5f) / scale + 240f - renderedY
    private val longBlank = Runnable {
        if (allowLongPress && tracked != -1 && !moved && !inGlass && state.active) {
            tracked = -1
            host.openSettings()
        }
    }

    init {
        // This focusable view fills the whole display to support dismiss gestures. Framework
        // focus ripples would tint the entire watch face. The selected slot has its own light.
        defaultFocusHighlightEnabled = false
        isFocusable = true
        isFocusableInTouchMode = true
        isClickable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        ViewCompat.setAccessibilityDelegate(this, helper)
        if (Build.VERSION.SDK_INT >= 31) {
            TrayFrost.create(context, tray.faces.size, host::frostStatus)?.let {
                addView(it, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            }
        } else host.frostStatus("LEGACY")
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        requestFocus()
        if (enter < TraySpring.DURATION) {
            enterMotion = animateFloat(enter, TraySpring.DURATION.toFloat(), TraySpring.DURATION, true) { enter = it }
        }
    }

    private fun animateFloat(from: Float, to: Float, ms: Long, linear: Boolean = false, setter: (Float) -> Unit): ValueAnimator? {
        if (!ValueAnimator.areAnimatorsEnabled() || from == to) {
            setter(to)
            invalidate()
            return null
        }
        return ValueAnimator.ofFloat(from, to).apply {
            duration = ms
            interpolator = if (linear) LinearInterpolator() else DecelerateInterpolator()
            addUpdateListener { setter(it.animatedValue as Float); invalidate() }
            start()
        }
    }

    private fun settle(ms: Long) {
        scrollMotion?.cancel()
        val target = state.position.toFloat()
        val difference = target - position
        if (abs(difference) > 1f) position = target - sign(difference)
        scrollMotion = animateFloat(position, target, ms) { position = it }
        helper.invalidateRoot()
    }

    private fun pressTo(goal: Float) {
        pressMotion?.cancel()
        pressMotion = animateFloat(press, goal, if (goal > 0f) 60 else 80) { press = it }
    }

    // Only decorative views are below the panel. Input always uses the same coordinates
    // as the rendered icons and cannot be consumed by a mask.
    override fun onInterceptTouchEvent(ev: MotionEvent) = true

    override fun dispatchDraw(canvas: Canvas) {
        val save = canvas.save()
        val d = TraySpring.displacement(enter)
        renderedX = spring.axisX * d
        renderedY = spring.axisY * d
        // Move both the backdrop render nodes (physical pixels) and Canvas foreground
        // (480-unit dial) with one transform, including the first bounce and early exit.
        val s = scale
        canvas.translate(renderedX * s, renderedY * s)
        if (childCount != 0 && spring.intersectsDial(d)) super.dispatchDraw(canvas)
        canvas.translate(width * .5f, height * .5f)
        canvas.scale(s, s)
        canvas.translate(-240f, -240f)
        renderer.draw(canvas, tray, position, pressedIndex, press)
        if (abs(position - state.position) < .01f) drawnEpoch = state.epoch
        canvas.restoreToCount(save)
        if (!started) {
            started = true
            host.firstFrame()
        }
        if (!visible && abs(d) <= TraySpring.INTERACTIVE) {
            visible = true
            if (BuildConfig.PROBE && canvas.isHardwareAccelerated && viewTreeObserver.isAlive) {
                viewTreeObserver.registerFrameCommitCallback { if (isAttachedToWindow) host.committed() }
            }
            post { if (isAttachedToWindow) { host.visibleFrame(); helper.invalidateRoot() } }
        }
        if (!entranceSettled && enter >= TraySpring.DURATION) {
            entranceSettled = true
            post { if (isAttachedToWindow) { host.settled(); helper.invalidateRoot() } }
        }
    }

    fun wheel(raw: Float, at: Long): Boolean {
        if (!state.active || !hasWindowFocus()) return false
        if (drag || tray.faces.size == 1) return true
        val steps = crown.receive(raw, at, settings.crownReversed)
        if (steps != 0) step(steps)
        return true
    }

    private fun step(by: Int) {
        cancelTracking()
        if (state.moveTo(state.position + by, now())) {
            tick()
            host.selectionChanged()
        }
        settle(120)
        host.updateTimer()
    }

    private fun tick() {
        val time = now()
        if (settings.haptics && time - lastHaptic >= 40L) {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            lastHaptic = time
        }
        helper.invalidateRoot()
    }

    private fun pick(i: Int, epoch: Long) {
        val item = tray.faces.getOrNull(i) ?: return
        state.tap(item.id, epoch, now())?.let { host.launch(it) }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!visible || !state.active || !hasWindowFocus()) return true
        if (event.flags and (MotionEvent.FLAG_WINDOW_IS_OBSCURED or MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED) != 0 ||
            event.actionMasked == MotionEvent.ACTION_CANCEL || event.pointerCount > 1 ||
            event.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
            if (tracked != -1) cancelGesture()
            return true
        }
        val x = toDialX(event.x)
        val y = toDialY(event.y)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (tracked != -1) cancelTracking()
                tracked = event.getPointerId(0)
                downX = event.x; downY = event.y
                downAngle = ArcGeometry.angle(x,y)
                previousAngle = downAngle
                moved = false
                drag = false
                inGlass = ArcGeometry.inside(x,y,tray.faces.size)
                downEpoch = state.epoch
                downId = renderer.frame.hit(x,y)
                state.pauseIdle(now())
                if (inGlass) {
                    scrollMotion?.cancel()
                    if (downId >= 0) {
                        pressedIndex = downId
                        pressTo(1f)
                    }
                } else if (allowLongPress) postDelayed(longBlank, ViewConfiguration.getLongPressTimeout().toLong())
                host.updateTimer()
            }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                if (tracked < 0 || tracked != event.getPointerId(0)) return true
                val dx = event.x - downX
                val dy = event.y - downY
                if (!moved && hypot(dx,dy) > slop) {
                    moved = true
                    removeCallbacks(longBlank)
                    pressTo(0f)
                    val a = Math.toRadians(downAngle.toDouble())
                    val tangent = abs(-sin(a) * dx + cos(a) * dy)
                    val radial = abs(cos(a) * dx + sin(a) * dy)
                    if (inGlass && tangent >= radial && tray.faces.size > 1) {
                        state.beginDrag(now())
                        drag = true
                    }
                }
                if (drag) {
                    // Integrate adjacent samples, including across the -180°/180° seam.
                    // Crossing the unstable dial centre starts a fresh angular baseline.
                    val angle = if (hypot(x-ArcGeometry.CX, y-ArcGeometry.CY) > 65f) ArcGeometry.angle(x,y) else Float.NaN
                    if (previousAngle.isFinite() && angle.isFinite()) {
                        val delta = -ArcGeometry.delta(angle - previousAngle) / ArcGeometry.STEP
                        if (delta != 0f) lastDirection = if (delta > 0f) 1 else -1
                        position += delta
                        if (state.moveTo(ArcGeometry.snap(position, lastDirection), now())) tick()
                        invalidate()
                    }
                    previousAngle = angle
                }
                if (event.actionMasked != MotionEvent.ACTION_UP) return true
                val goBack = !inGlass && downX <= context.dp(16f) && dx > context.dp(40f) && dx > abs(dy) * 1.6f
                val clicked = !moved && downId >= 0 && downId == renderer.frame.hit(x,y)
                val blank = !moved && !inGlass
                val clickedId = downId
                val changed = drag && state.epoch != downEpoch
                cancelTracking()
                if (changed) host.selectionChanged(afterDrag = true)
                when {
                    goBack || blank -> host.cancel()
                    clicked -> pick(clickedId, downEpoch)
                    else -> settle(90)
                }
                host.updateTimer()
            }
        }
        return true
    }

    private fun cancelTracking() {
        removeCallbacks(longBlank)
        if (tracked >= 0) {
            if (drag) state.endDrag(now()) else state.resumeIdle(now())
        }
        if (downId >= 0 && tracked >= 0) pressTo(0f)
        tracked = -1
        downId = -1
        drag = false
        if (exploring) state.pauseIdle(now())
    }

    private fun cancelGesture() {
        cancelTracking()
        settle(90)
        host.updateTimer()
    }

    fun abortInput() {
        crown.clear()
        removeCallbacks(longBlank)
        tracked = -1
        drag = false
        exploring = false
        pressedIndex = -1
        downId = -1
        pressMotion?.cancel()
        scrollMotion?.cancel()
        position = state.position.toFloat()
        press = 0f
        invalidate()
    }

    /** One transform for the entire view. Keep the current spring offset on early dismissal. */
    fun dismiss(done: () -> Unit) {
        enterMotion?.cancel()
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        if (!visible || !isAttachedToWindow || !ValueAnimator.areAnimatorsEnabled()) {
            done()
            return
        }
        val remaining = (TraySpring.TRAVEL - TraySpring.displacement(enter)) * scale
        animate()
            .translationX(spring.axisX * remaining)
            .translationY(spring.axisY * remaining)
            .alpha(0f)
            .setDuration(185L)
            .setInterpolator(PathInterpolator(.35f, 0f, .78f, .58f))
            .withEndAction(done)
            .start()
    }

    override fun onDetachedFromWindow() {
        animate().cancel()
        abortInput()
        enterMotion?.cancel()
        super.onDetachedFromWindow()
    }

    override fun dispatchHoverEvent(event: MotionEvent): Boolean {
        if (accessibility.isTouchExplorationEnabled && state.active) {
            exploring = event.actionMasked != MotionEvent.ACTION_HOVER_EXIT
            if (exploring) state.pauseIdle(now()) else state.resumeIdle(now())
            host.updateTimer()
        }
        return helper.dispatchHoverEvent(event) || super.dispatchHoverEvent(event)
    }
    override fun dispatchKeyEvent(event: KeyEvent) = helper.dispatchKeyEvent(event) || super.dispatchKeyEvent(event)

    private inner class Buttons : ExploreByTouchHelper(this@ArcPanelView) {
        override fun getVirtualViewAt(x: Float, y: Float): Int =
            renderer.frame.hit(toDialX(x), toDialY(y)).takeIf { visible && it >= 0 } ?: INVALID_ID

        override fun getVisibleVirtualViews(ids: MutableList<Int>) {
            if (!visible) return
            for (i in 0 until renderer.frame.size) {
                val f = renderer.frame.faces[i]
                if (f.alpha >= .5f) ids.add(f.index)
            }
        }
        override fun onPopulateNodeForVirtualView(id: Int, node: AccessibilityNodeInfoCompat) {
            val item = tray.faces.getOrNull(id)
            node.className = Button::class.java.name
            node.contentDescription = if (item != null) "${item.name}，${id+1}/${tray.faces.size}" else "应用"
            node.isSelected = item?.id == state.selected
            node.isClickable = true
            node.addAction(AccessibilityNodeInfoCompat.ACTION_CLICK)
            if (allowLongPress) node.addAction(AccessibilityNodeInfoCompat.ACTION_LONG_CLICK)
            node.addAction(AccessibilityNodeInfoCompat.ACTION_DISMISS)
            if (tray.faces.size > 1) {
                node.isScrollable = true
                node.addAction(AccessibilityNodeInfoCompat.ACTION_SCROLL_FORWARD)
                node.addAction(AccessibilityNodeInfoCompat.ACTION_SCROLL_BACKWARD)
            }
            val bounds = Rect()
            for (i in 0 until renderer.frame.size) {
                val f = renderer.frame.faces[i]
                if (f.index == id) {
                    val x = (width * .5f + (f.x + renderedX - 240f) * scale).roundToInt()
                    val y = (height * .5f + (f.y + renderedY - 240f) * scale).roundToInt()
                    val h = (f.hit * scale).roundToInt()
                    bounds.set(x-h,y-h,x+h,y+h)
                }
            }
            node.setBoundsInParent(bounds)
        }
        override fun onPerformActionForVirtualView(id: Int, action: Int, args: Bundle?): Boolean {
            if (!visible || !state.active || !hasWindowFocus() || (0 until renderer.frame.size).none {
                    renderer.frame.faces[it].index == id && renderer.frame.faces[it].alpha >= .5f
                }) return false
            when (action) {
                AccessibilityNodeInfoCompat.ACTION_CLICK -> {
                    sendEventForVirtualView(id, AccessibilityEvent.TYPE_VIEW_CLICKED)
                    pick(id, state.epoch)
                }
                AccessibilityNodeInfoCompat.ACTION_LONG_CLICK -> {
                    if (!allowLongPress) return false
                    host.openSettings()
                }
                AccessibilityNodeInfoCompat.ACTION_DISMISS -> host.cancel()
                AccessibilityNodeInfoCompat.ACTION_SCROLL_FORWARD -> step(1)
                AccessibilityNodeInfoCompat.ACTION_SCROLL_BACKWARD -> step(-1)
                else -> return false
            }
            return true
        }
    }
}
