package com.ghzzz.bmw.ql.domain

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class FrostGeometryTest {
    @Test fun noWindowForEmptyOrUndersizedSurface() {
        assertTrue(FrostGeometry.insideTray(0,480,480).isEmpty())
        assertTrue(FrostGeometry.insideTray(3,319,480).isEmpty())
    }

    @Test fun masksStayInsideTheSharedGlassAtDifferentScalesAndAspectRatios() {
        for ((w,h) in listOf(320 to 320, 384 to 384, 454 to 454, 466 to 466,
            480 to 480, 512 to 512, 480 to 560, 577 to 477, 641 to 641)) {
            val scale = ArcGeometry.scale(w,h)
            for (n in 1..3) {
                val regions = FrostGeometry.insideTray(n,w,h)
                assertEquals(listOf(1,3,4)[n-1], regions.size)
                for (box in regions) {
                    assertTrue(box.left >= 0 && box.top >= 0 && box.left+box.width <= w && box.top+box.height <= h)
                    val r = box.height / 2f
                    val y = box.top + r
                    for (x in box.left + r.toInt()..box.left + box.width - r.toInt()) {
                        for (angle in 0..359) {
                            val a = Math.toRadians(angle.toDouble())
                            val px = 240f + (x + cos(a).toFloat()*r - w*.5f) / scale
                            val py = 240f + (y + sin(a).toFloat()*r - h*.5f) / scale
                            assertTrue("outside tray on $w x $h n=$n", ArcGeometry.inside(px,py,n))
                        }
                    }
                }
            }
        }
    }

    @Test fun masksOverlapThroughTheEntireArcWithoutFollowingTheNumberOfApps() {
        for (n in 1..QuickConfig.LIMIT) {
            val masks = FrostGeometry.insideTray(n,480,480)
            assertEquals(FrostGeometry.insideTray(min(n,3),480,480),masks)
            for (degree in ArcGeometry.FIRST.toInt()..ArcGeometry.end(n).toInt()) {
                for (radius in -41..41) {
                    val a = Math.toRadians(degree.toDouble())
                    val x = ArcGeometry.CX + (ArcGeometry.RADIUS + radius)*cos(a)
                    val y = ArcGeometry.CY + (ArcGeometry.RADIUS + radius)*sin(a)
                    assertTrue("hollow at $degree d=$radius",masks.any {
                        val r = it.height / 2.0
                        val cx = x.coerceIn(it.left + r, it.left + it.width - r)
                        hypot(cx-x, it.top+r-y) <= r
                    })
                }
            }
        }
    }
}
