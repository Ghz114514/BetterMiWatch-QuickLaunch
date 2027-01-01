package com.ghzzz.bmw.ql

import android.app.Application
import android.graphics.*
import com.ghzzz.bmw.ql.domain.ArcGeometry
import com.ghzzz.bmw.ql.domain.Glass
import com.ghzzz.bmw.ql.ui.GlassTrack
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "zh-rCN-w240dp-h240dp-round-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GlassTextureTest {
    private val resources get() = RuntimeEnvironment.getApplication().resources
    private val g = ArcGeometry

    @Test fun everyFinishFollowsOneArcAndRetainsTransparency() {
        for (n in 1..3) {
            var lastAlpha = 0
            for (glass in listOf(Glass.SOFT, Glass.NORMAL, Glass.HIGH_CONTRAST)) {
                val shell = GlassTrack.load(resources, n, glass)
                assertEquals(listOf(179,245,335)[n-1], shell.image.width)
                assertEquals(241, shell.image.height)
                assertTrue(shell.image.hasAlpha())
                assertEquals(g.x(g.end(n)) - 87f, shell.dest.left, .001f)
                assertEquals(g.y(g.FIRST) - 87f, shell.dest.top, .001f)
                val image = Bitmap.createBitmap(480,480,Bitmap.Config.ARGB_8888)
                shell.draw(Canvas(image))
                assertEquals(0, image.getPixel(240,240))
                assertEquals(0, image.getPixel(479,479))
                val center = Color.alpha(image.getPixel(g.x(g.FIRST).roundToInt(),g.y(g.FIRST).roundToInt()))
                assertTrue(center > lastAlpha)
                lastAlpha = center
                for (a in g.FIRST.toInt()..g.end(n).toInt()) {
                    val radians = Math.toRadians(a.toDouble())
                    fun point(radius: Float): Int = image.getPixel(
                        (g.CX + radius * cos(radians)).roundToInt(),
                        (g.CY + radius * sin(radians)).roundToInt())
                    val pixel = point(g.RADIUS)
                    assertTrue(Color.alpha(pixel) in 49..240)
                    assertTrue(Color.red(pixel) > 210 && Color.blue(pixel) > 225)
                    for (direction in listOf(-1,1)) {
                        assertTrue(Color.alpha(point(g.RADIUS + direction * (g.HALF - 3f))) > 54)
                        assertTrue(Color.alpha(point(g.RADIUS + direction * (g.HALF + 3f))) < 90)
                    }
                }
            }
        }
    }

    @Test fun longerListsUseTheThreeSlotResourceAndEmptyNeverLoads() {
        assertEquals(335,GlassTrack.load(resources,12,Glass.NORMAL).image.width)
        assertThrows(IllegalArgumentException::class.java) { GlassTrack.load(resources,0,Glass.NORMAL) }
    }

    @Test fun classicAndNormalShareTheCompactSilhouetteButKeepDistinctSurfaces() {
        fun surface(n: Int, glass: Glass): Bitmap {
            val b = Bitmap.createBitmap(480,480,Bitmap.Config.ARGB_8888)
            GlassTrack.load(resources,n,glass).draw(Canvas(b))
            return b
        }
        for (n in 1..3) {
            val dark = surface(n,Glass.CLASSIC)
            val normal = surface(n,Glass.NORMAL)
            for (a in 30..g.end(n).toInt()) {
                val x = g.x(a.toFloat()).roundToInt()
                val y = g.y(a.toFloat()).roundToInt()
                val d = dark.getPixel(x,y)
                assertTrue(Color.red(d) < 115 && Color.alpha(d) > 145)
                assertTrue(Color.red(normal.getPixel(x,y)) > 200)
            }
            assertEquals(0,dark.getPixel(240,240))
            assertEquals(0,normal.getPixel(240,240))
        }
    }
}
