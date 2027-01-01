package com.ghzzz.bmw.ql.domain

import kotlin.math.*

/** The whole tray follows one damped radial translation in dial units. */
class TraySpring(count: Int) {
    private val angle = Math.toRadians((ArcGeometry.FIRST + ArcGeometry.end(count)) / 2.0)
    val axisX = cos(angle).toFloat()
    val axisY = sin(angle).toFloat()
    // The farthest endpoints from the direction of travel reach the dial first.
    // Until then even the blur masks must stay out of the compositor's visible list.
    private val endX = ArcGeometry.x(ArcGeometry.end(count)) - ArcGeometry.CENTER
    private val endY = ArcGeometry.y(ArcGeometry.end(count)) - ArcGeometry.CENTER
    fun intersectsDial(distance: Float): Boolean {
        val x = endX + axisX * distance
        val y = endY + axisY * distance
        val reach = ArcGeometry.CENTER + ArcGeometry.HALF + 1f
        return x*x + y*y <= reach*reach
    }
    companion object {
        const val DURATION = 365L
        const val TRAVEL = 192f
        const val INTERACTIVE = 24f

        fun displacement(ms: Float): Float {
            if (ms <= 0f) return TRAVEL
            if (ms >= DURATION || !ms.isFinite()) return 0f
            val t = ms * .001
            val value = TRAVEL * exp(-14.4 * t) * (cos(17.45 * t) + (14.4 / 17.45) * sin(17.45 * t))
            // Smooth the last sub-pixel return to rest without replaying another bounce.
            return value.toFloat() * (1f - ArcGeometry.smooth((ms - 305f) / 60f))
        }
    }
}
