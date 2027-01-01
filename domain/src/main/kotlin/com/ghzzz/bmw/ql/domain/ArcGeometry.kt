package com.ghzzz.bmw.ql.domain

import kotlin.math.*

/** 480 px virtual dial, angles increase clockwise from 3 o'clock. */
object ArcGeometry {
    const val CENTER = 240f
    // Shrink about the selected slot, keeping the power-key target fixed on the dial.
    const val RADIUS = 156f
    const val HALF = 54f
    const val FIRST = 30f
    const val CX = CENTER + 13.856406f
    const val CY = CENTER + 8f
    const val STEP = 34f
    const val HIT = 48f
    const val FOCUS_DIAMETER = 92f
    const val NORMAL_DIAMETER = 74f
    fun scale(width: Int, height: Int) = min(width, height).coerceAtLeast(1) / 480f
    fun slots(n: Int) = n.coerceIn(0, 3)
    fun end(n: Int) = FIRST + STEP * (slots(n) - 1).coerceAtLeast(0)
    fun angle(x: Float, y: Float) = Math.toDegrees(atan2((y - CY).toDouble(), (x - CX).toDouble())).toFloat()
    fun delta(degrees: Float): Float = ((degrees + 180f) % 360f + 360f) % 360f - 180f
    fun x(degrees: Float) = CX + RADIUS * cos(Math.toRadians(degrees.toDouble())).toFloat()
    fun y(degrees: Float) = CY + RADIUS * sin(Math.toRadians(degrees.toDouble())).toFloat()

    fun nearestAngle(x: Float, y: Float, n: Int): Float {
        val mid = (FIRST + end(n)) * .5f
        return (mid + delta(angle(x, y) - mid)).coerceIn(FIRST, end(n))
    }

    fun inside(px: Float, py: Float, n: Int): Boolean {
        if (n <= 0) return false
        val a = nearestAngle(px, py, n)
        return hypot(px - x(a), py - y(a)) <= HALF
    }

    fun smooth(t: Float): Float = t.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
    fun snap(t: Float, direction: Int) = if (direction < 0) ceil(t - .5f).toInt() else floor(t + .5f).toInt()

    class Face {
        var index = -1
        var x = 0f
        var y = 0f
        var diameter = 0f
        var alpha = 0f
        var focus = 0f
        var hit = 0f
    }

    /** The overlapping endpoints are culled rather than drawing the same package twice. */
    class Frame {
        val faces = Array(3) { Face() }
        var size = 0
            private set
        var focusLight = 0f
            private set
        fun set(n: Int, position: Float): Frame {
            size = 0
            focusLight = 0f
            if (n <= 0) return this
            val t = if (n == 1) 0f else position
            // One stationary pool of light. Zero slope at both whole and half steps.
            // Its strength cannot jump when a departing face is culled.
            focusLight = 1f - .5f * smooth(2f * abs(t - round(t)))
            val m = slots(n)
            val firstCandidate = floor(t - .5f).toInt() + 1
            for (j in firstCandidate until firstCandidate + m) {
                val p = j - t
                if (p >= m - .5f || p <= -.5f) continue
                val edge = (1f - 2f * max(0f, max(-p, p - (m - 1)))).coerceIn(0f, 1f)
                val degrees = FIRST + STEP * p
                val face = faces[size++]
                face.index = Math.floorMod(j, n)
                face.x = x(degrees)
                face.y = y(degrees)
                // Keep focus independent of endpoint clipping and press scale.
                face.focus = 1f - smooth(abs(p))
                face.diameter = (NORMAL_DIAMETER + (FOCUS_DIAMETER - NORMAL_DIAMETER) * face.focus) * edge
                face.alpha = smooth(edge)
                face.hit = HIT * edge
            }
            return this
        }
        fun hit(px: Float, py: Float): Int {
            var found = -1
            var best = Float.POSITIVE_INFINITY
            for (i in 0 until size) {
                val face = faces[i]
                val d = hypot(px - face.x, py - face.y)
                if (face.alpha >= .5f && d <= face.hit && d < best) {
                    best = d
                    found = face.index
                }
            }
            return found
        }
    }
}

class CrownInput(private val step: Float = 1f) {
    init { require(step > 0f && step.isFinite()) }
    private var remainder = 0f
    private var time = -1L

    fun receive(raw: Float, at: Long, reverse: Boolean = false): Int {
        if (!raw.isFinite() || raw == 0f) return 0
        val samples = (if (reverse) raw else -raw) / step
        if (time < 0 || at - time !in 0..220 || samples * remainder < 0f) remainder = 0f
        time = at
        remainder += samples.coerceIn(-12f, 12f)
        val steps = remainder.toInt()
        remainder -= steps
        return steps
    }
    fun clear() { remainder = 0f; time = -1L }
}
