package com.ghzzz.bmw.ql.domain

import org.junit.Test
import org.junit.Assert.*
import kotlin.math.*

class TraySpringTest {
    @Test fun allSlotsAndTheirShadowsStartBeyondTheRoundScreen() {
        for (count in 1..QuickConfig.LIMIT) {
            val s = TraySpring(count)
            assertTrue(s.axisX > 0 && s.axisY > 0)
            val d = TraySpring.displacement(0f)
            for (a in 30..ArcGeometry.end(count).toInt()) {
                val x = ArcGeometry.x(a.toFloat()) - 240f + d * s.axisX
                val y = ArcGeometry.y(a.toFloat()) - 240f + d * s.axisY
                assertTrue(hypot(x, y) - 87f > 240f)
            }
        }
    }
    @Test fun oneGentleOvershootThenExactRest() {
        val samples = (0..420).map { TraySpring.displacement(it.toFloat()) }
        assertEquals(192f, samples.first(), .001f)
        assertTrue(samples.min() in -15f..-13f)
        assertTrue(samples.indexOfFirst { abs(it) <= TraySpring.INTERACTIVE } in 90..125)
        assertTrue(samples.take(180).zipWithNext().all { it.first >= it.second })
        assertTrue(samples.drop(180).all { it < 1f })
        assertTrue(samples.drop(365).all { it == 0f })
    }

    @Test fun movingBackdropIsPresentFromTheFirstVisibleShellPixel() {
        for (n in 1..QuickConfig.LIMIT) {
            val spring = TraySpring(n)
            assertFalse(spring.intersectsDial(TraySpring.TRAVEL))
            for (ms in 0..365) {
                val d = TraySpring.displacement(ms.toFloat())
                if (spring.intersectsDial(d)) continue
                for (angle in 30..ArcGeometry.end(n).toInt()) {
                    val x = ArcGeometry.x(angle.toFloat()) - 240f + spring.axisX*d
                    val y = ArcGeometry.y(angle.toFloat()) - 240f + spring.axisY*d
                    assertTrue(hypot(x,y) > 240f + ArcGeometry.HALF)
                }
            }
        }
    }
}
