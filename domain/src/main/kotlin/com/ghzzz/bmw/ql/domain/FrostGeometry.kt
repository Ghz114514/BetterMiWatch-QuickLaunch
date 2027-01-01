package com.ghzzz.bmw.ql.domain

import kotlin.math.floor
import kotlin.math.roundToInt

/** Conservative round rectangles for Android's cross-window blur. Pixel coordinates in the
 * panel's window. Never substitute the bounding rectangle of the whole concave tray. */
data class FrostRegion(val left: Int, val top: Int, val width: Int, val height: Int)

object FrostGeometry {
    fun insideTray(count: Int, width: Int, height: Int): List<FrostRegion> {
        if (count < 1 || minOf(width, height) < 320) return emptyList()
        val scale = ArcGeometry.scale(width, height)
        val regions = ArrayList<FrostRegion>(4)
        fun capsule(a: Float, b: Float = a) {
            // Centres of the two rounded ends span at most 17 degrees. The angled part
            // uses discs. The bottom part shares one horizontal capsule near the tangent.
            val leftX = ArcGeometry.x(b)
            val rightX = ArcGeometry.x(a)
            val centerY = (ArcGeometry.y(a) + ArcGeometry.y(b)) * .5f
            val half = floor((ArcGeometry.HALF - if (a == b) 2f else 3f) * scale).toInt()
            fun x(px: Float) = (width * .5f + (px - ArcGeometry.CENTER) * scale).roundToInt()
            val y = (height * .5f + (centerY - ArcGeometry.CENTER) * scale).roundToInt()
            regions.add(FrostRegion(x(leftX) - half, y - half, x(rightX) - x(leftX) + 2*half, 2*half))
        }
        val start = ArcGeometry.FIRST
        val step = ArcGeometry.STEP
        capsule(start)
        if (count > 1) {
            capsule(start + step * .5f)
            capsule(start + step)
        }
        if (count > 2) capsule(start + step * 1.5f, ArcGeometry.end(count))
        return regions
    }
}
