package com.ghzzz.bmw.ql.domain

import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class GeometryTest {
    private val g = ArcGeometry
    @Test fun knownCenters() {
        val f = ArcGeometry.Frame().set(3, 0f)
        val coords = listOf(388.96f to 326f, 322.24f to 388.21f, 232.15f to 402.48f)
        coords.forEachIndexed { i, c ->
            assertEquals(c.first, f.faces[i].x, .02f)
            assertEquals(c.second, f.faces[i].y, .02f)
            assertEquals(i, f.hit(c.first, c.second))
        }
        assertEquals(92f, f.faces[0].diameter)
        assertEquals(74f, f.faces[1].diameter)
        assertEquals(74f, f.faces[2].diameter)
        for (i in 0 until f.size) {
            val face = f.faces[i]
            assertEquals(if (i == 0) 1f else 0f, face.focus)
            assertEquals(48f,face.hit)
            // The smaller inactive faces retain the original touch diameter.
            val a = Math.toRadians((g.FIRST + g.STEP * i).toDouble())
            fun radial(d: Float) = f.hit(face.x + d*cos(a).toFloat(),face.y + d*sin(a).toFloat())
            assertEquals(i,radial(47f))
            assertEquals(-1,radial(49f))
        }
    }

    @Test fun sweepEveryPosition() {
        val f = ArcGeometry.Frame()
        var samples = 0
        var minGap = Float.MAX_VALUE
        for (n in 1..12) for (hundredth in -100*n..100*n) {
            val t = hundredth / 100f
            f.set(n, t)
            samples++
            assertTrue(f.size in 1..min(3, n))
            for (i in 0 until f.size) {
                val a = f.faces[i]
                val theta = g.nearestAngle(a.x, a.y, n)
                assertTrue(hypot(a.x - g.x(theta), a.y - g.y(theta)) + a.diameter / 2 <= g.HALF)
                assertTrue(hypot(a.x - 240, a.y - 240) + a.diameter / 2 <= 228f)
                if (a.alpha >= .5f) assertEquals(a.index, f.hit(a.x, a.y))
                for (j in i+1 until f.size) {
                    val b = f.faces[j]
                    assertNotEquals(a.index, b.index)
                    val gap = hypot(a.x - b.x, a.y - b.y) - (a.diameter + b.diameter) / 2
                    minGap = min(minGap, gap)
                    assertTrue(gap > 8f)
                }
                if (hundredth % 100 == 0) assertEquals(Math.floorMod(t.toInt() + i, n), a.index)
            }
        }
        assertEquals(15612, samples)
        assertEquals(8.22f, minGap, .02f)
    }

    @Test fun focusTransitionsContinuouslyAcrossEndpointCulling() {
        val f = ArcGeometry.Frame()
        for (count in listOf(1,2,3,4,12)) {
            var previous = 1f
            for (sample in -1000..1000) {
                f.set(count,sample / 1000f)
                val strength = f.focusLight
                for (i in 0 until f.size) assertTrue(f.faces[i].focus in 0f..1f)
                assertTrue(strength in .4999f..1.0001f)
                assertTrue(abs(strength - previous) < .004f)
                if (Math.floorMod(sample,1000) in 1..500) assertTrue(strength <= previous)
                else assertTrue(strength >= previous)
                if (count == 1 || sample % 1000 == 0) assertEquals(1f,strength,.0001f)
                if (count > 1 && abs(sample) == 500) assertEquals(.5f,strength,.0001f)
                previous = strength
            }
        }
    }

    @Test fun noHitInCenterAndOverlapPicksNearest() {
        val f = ArcGeometry.Frame().set(3, 0f)
        assertFalse(g.inside(240f, 240f, 3))
        assertTrue(g.inside(g.x(47f), g.y(47f), 3))
        assertEquals(0, f.hit(g.x(46.65f), g.y(46.65f)))
        assertEquals(1, f.hit(g.x(47.35f), g.y(47.35f)))
        assertEquals(-1, f.set(0, 0f).hit(389f, 326f))
        assertFalse(g.inside(389f, 326f, 0))
        assertTrue(g.inside(g.x(30f), g.y(30f), 1))
    }

    @Test fun sizesAndSignedSteps() {
        assertEquals(.8f, g.scale(384, 480))
        assertEquals(1f, g.scale(480, 480))
        assertEquals(2f, g.delta(-358f))
        assertEquals(-2f, g.delta(358f))
        assertEquals(1, g.snap(.5f, 1))
        assertEquals(0, g.snap(.5f, -1))
        assertEquals(-1, g.snap(-.5f, -1))
    }

    @Test fun crownAccumulatesButDoesNotLeakAcrossGapsOrReverse() {
        val wheel = CrownInput()
        assertEquals(0, wheel.receive(-.5f, 5))
        assertEquals(1, wheel.receive(-.5f, 18))
        assertEquals(0, wheel.receive(.8f, 29))
        assertEquals(0, wheel.receive(-.8f, 40))
        assertEquals(0, wheel.receive(-.5f, 270))
        assertEquals(-2, wheel.receive(2f, 271))
        assertEquals(1, wheel.receive(1f, 272, true))
        assertEquals(0, wheel.receive(Float.NaN, 273))
        assertEquals(0, wheel.receive(Float.POSITIVE_INFINITY, 274))
    }
}
