package com.ghzzz.bmw.ql

import android.app.Application
import android.graphics.*
import android.graphics.drawable.BitmapDrawable
import android.view.View
import com.ghzzz.bmw.ql.domain.ArcGeometry
import com.ghzzz.bmw.ql.domain.Glass
import com.ghzzz.bmw.ql.domain.TraySpring
import com.ghzzz.bmw.ql.ui.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.*
import java.io.File
import kotlin.math.*

/** Native Skia test only. The dial and demo marks are fixtures, never bundled with Q. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "zh-rCN-w240dp-h240dp-round-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NativeRenderingTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val output get() = File(checkNotNull(System.getProperty("quicklaunch.frames"))).apply { mkdirs() }
    private val brush = Paint(Paint.ANTI_ALIAS_FLAG)
    private val names = listOf("计时", "电话", "运动", "日期", "录音")
    private val colors = listOf(0xff0ac3d8,0xff22ce59,0xffffaa15,0xfff5f6fc,0xff151524).map { it.toInt() }

    private fun mark(i: Int): IconArt {
        val image = Bitmap.createBitmap(144,144,Bitmap.Config.ARGB_8888)
        val c = Canvas(image)
        brush.apply { reset(); isAntiAlias = true }
        brush.color = colors[i]
        brush.shader = LinearGradient(72f,0f,72f,144f,colors[i],
            listOf(0xff078ca8,0xff13b946,0xfff18905,0xffe6e8ef,0xff171723)[i].toInt(), Shader.TileMode.CLAMP)
        c.drawCircle(72f,72f,72f,brush)
        brush.shader = null
        brush.color = Color.WHITE
        brush.style = Paint.Style.STROKE
        brush.strokeCap = Paint.Cap.ROUND
        brush.strokeJoin = Paint.Join.ROUND
        brush.strokeWidth = 10f
        when(i) {
            0 -> {
                c.drawCircle(72f,79f,39f,brush)
                c.drawLine(63f,22f,81f,22f,brush)
                c.drawLine(106f,42f,112f,36f,brush)
                c.drawLine(72f,79f,72f,54f,brush)
                c.drawLine(72f,79f,86f,86f,brush)
            }
            1 -> {
                brush.style = Paint.Style.FILL
                val path = Path().apply {
                    moveTo(33f,46f);quadTo(35f,27f,51f,29f);quadTo(59f,30f,66f,54f)
                    quadTo(67f,59f,57f,66f);quadTo(63f,81f,79f,88f)
                    quadTo(87f,76f,92f,78f);quadTo(116f,85f,116f,92f)
                    quadTo(116f,110f,100f,112f);cubicTo(74f,114f,33f,75f,33f,46f); close()
                }
                c.drawPath(path,brush)
            }
            2 -> {
                brush.style = Paint.Style.FILL
                c.drawCircle(89f,29f,11f,brush)
                brush.style = Paint.Style.STROKE
                val path = Path().apply {
                    moveTo(36f,64f); lineTo(55f,46f); lineTo(76f,52f); lineTo(60f,78f)
                    lineTo(85f,91f); lineTo(92f,115f)
                    moveTo(76f,52f); lineTo(94f,68f); lineTo(114f,68f)
                    moveTo(56f,93f); lineTo(43f,108f); lineTo(24f,104f)
                }
                c.drawPath(path,brush)
            }
            3 -> {
                brush.style = Paint.Style.FILL
                brush.color = 0xff232734.toInt()
                brush.typeface = Typeface.DEFAULT_BOLD
                brush.textSize = 68f; brush.textAlign = Paint.Align.CENTER
                c.drawText("27",72f,106f,brush)
                brush.color = 0xff186ef2.toInt()
                c.drawRoundRect(46f,28f,98f,39f,6f,6f,brush)
            }
            else -> {
                for (j in 0..6) {
                    val len = listOf(11,22,31,43,26,15,7)[j]
                    brush.color = if (j == 3) 0xffff6136.toInt() else Color.WHITE
                    brush.strokeWidth = 6f
                    c.drawLine(27f + j*15,72f-len,27f+j*15,72f+len,brush)
                }
            }
        }
        return IconNormalizer.create(BitmapDrawable(app.resources,image))
    }

    private fun dial(c: Canvas, light: Boolean) {
        brush.apply { reset(); isAntiAlias = true; style = Paint.Style.FILL }
        brush.shader = RadialGradient(145f,53f,450f,
            if (light) 0xffe5eded.toInt() else 0xff172436.toInt(),
            if (light) 0xff8598a7.toInt() else 0xff04080e.toInt(),Shader.TileMode.CLAMP)
        c.drawCircle(240f,240f,240f,brush)
        brush.shader = null
        for (j in 0 until 60) {
            brush.color = if (light) 0x54334154 else 0x80a4b6ca.toInt()
            brush.strokeWidth = if (j%5==0) 3f else 1.5f
            c.drawLine(240f,10f,240f,if (j%5==0) 22f else 15f,brush)
            c.rotate(6f,240f,240f)
        }
        brush.textAlign = Paint.Align.CENTER
        brush.typeface = Typeface.create("sans-serif",Typeface.BOLD)
        brush.textSize = 183f
        brush.color = if (light) 0xff47535f.toInt() else 0xff7c8fa7.toInt()
        c.drawText("09",235f,204f,brush)
        c.drawText("48",235f,354f,brush)
    }

    private fun save(b: Bitmap, name: String) {
        File(output,"$name.png").outputStream().use { assertTrue(b.compress(Bitmap.CompressFormat.PNG,100,it)) }
    }

    @Test fun sharedShellAndMovableFaces() {
        val icons = names.mapIndexed { i,s -> FaceArt("sample$i", s, mark(i)) }
        val renderer = ArcRenderer()
        fun image(n: Int = 5, t: Float = 0f, material: Glass = Glass.NORMAL, shell: Boolean = true,
                  faces: Boolean = true, backdrop: Int = 0, side: Int = 480, ms: Int = 365): Bitmap {
            val result = Bitmap.createBitmap(side,side,Bitmap.Config.ARGB_8888)
            val canvas = Canvas(result)
            canvas.scale(side / 480f,side / 480f)
            canvas.clipPath(Path().apply { addCircle(240f,240f,240f, Path.Direction.CW) })
            if (backdrop > 0) dial(canvas, backdrop == 2)
            val spring = TraySpring(n)
            val d = TraySpring.displacement(ms.toFloat())
            renderer.draw(canvas, Tray(GlassTrack.load(app.resources,n,material), icons.take(n), material), t,
                showShell = shell, showIcons = faces, dx = spring.axisX*d, dy = spring.axisY*d)
            return result
        }
        val bare = image(faces=false)
        val only = image(shell=false)
        save(bare,"01-shell")
        save(only,"02-icons")
        save(image(backdrop=1),"03-dark")
        save(image(backdrop=2),"04-light")
        save(image(1,backdrop=1),"05-one")
        save(image(2,backdrop=1),"06-two")
        save(image(t=3f,backdrop=1),"07-contrast-icons")
        save(image(t=1f,material=Glass.HIGH_CONTRAST,backdrop=2),"08-high")
        save(image(material=Glass.SOFT,backdrop=1),"09-soft")
        for (bg in 1..2) for (i in listOf(0,3,4)) {
            val frame = image(t=i.toFloat(),material=Glass.CLASSIC,backdrop=bg)
            val suffix = if (bg == 1) "dark" else "light"
            save(frame, "classic-" + suffix + if (i == 0) "" else "-$i")
            val center = image(t=i.toFloat(),material=Glass.CLASSIC,shell=false,backdrop=bg)
            assertEquals(center.getPixel(389,326),frame.getPixel(389,326))
            // The classic index is a single short arc at the rim, clear of the face.
            for (angle in 20..40) {
                val a = Math.toRadians(angle.toDouble())
                val x = (240 + 232 * kotlin.math.cos(a)).roundToInt()
                val y = (240 + 232 * kotlin.math.sin(a)).roundToInt()
                val color = frame.getPixel(x,y)
                if (angle in 26..34) assertEquals(Color.WHITE, color)
                if (angle !in 24..36) assertNotEquals(Color.WHITE, color)
            }
            assertNotEquals(Color.WHITE,frame.getPixel(346,301))
            assertNotEquals(Color.WHITE,frame.getPixel(432,351))
        }
        for (i in 0..4) save(image(t=i*.25f,material=Glass.CLASSIC,backdrop=1),"classic-step-$i")
        for (ms in listOf(0,50,100,150,180,260,365)) save(image(backdrop=1,ms=ms),"spring-$ms")
        for (n in 1..3) {
            val start = image(n,ms=0)
            val pixels = IntArray(480*480)
            start.getPixels(pixels,0,480,0,0,480,480)
            assertTrue("all parts begin off the dial",pixels.all { it == 0 })
        }
        for (i in 0..4) save(image(t=i*.25f,backdrop=1),"step-$i")
        for (s in listOf(384,454,480,512)) {
            val b = image(side=s)
            save(b,"transparent-$s")
            assertEquals(0,b.getPixel(s/2,s/2))
            assertTrue(Color.alpha(b.getPixel((389*s/480),(326*s/480))) > 250)
        }
        for (degrees in 30..98) {
            val x = ArcGeometry.x(degrees.toFloat()).roundToInt()
            val y = ArcGeometry.y(degrees.toFloat()).roundToInt()
            assertTrue("continuous glass at $degrees", Color.alpha(bare.getPixel(x,y)) in 75..145)
            // Slot 0 has a 46-unit radius, slot 1 only 37. The first visual gap is
            // offset towards the smaller icon, not at the centre-to-centre midpoint.
            if (degrees in 48..50 || degrees in 80..82)
                assertTrue("visible separation at $degrees", Color.alpha(only.getPixel(x,y)) < 32)
        }
        assertEquals(0,bare.getPixel(240,240))
        assertEquals(0,only.getPixel(240,240))
        assertTrue(Color.alpha(bare.getPixel(240,456)) > 75)
        assertTrue(Color.alpha(bare.getPixel(240,477)) < 45)
    }

    @Test fun onboardingAndSettingsLayout() {
        val welcome = WelcomeView(app,false,{},{})
        val menu = RoundMenu(app)
        menu.header("快捷启动")
        val tray = Tray(GlassTrack.load(app.resources,3,Glass.NORMAL),
            names.take(3).mapIndexed { i, s -> FaceArt("item$i",s,mark(i)) },Glass.NORMAL)
        menu.toggle("启用快启","已开启",true){}
        menu.row("管理应用","3 个可用 · 共 3 个"){}
        menu.row("操作设置","首选、表冠与超时"){}
        menu.row("柔光玻璃","普通"){}
        menu.preview().addView(TrayPreview(app,tray))
        menu.button("完成"){}
        listOf(welcome,menu).forEachIndexed { i,view ->
            val exact = View.MeasureSpec.makeMeasureSpec(480,View.MeasureSpec.EXACTLY)
            view.measure(exact,exact)
            view.layout(0,0,480,480)
            val b=Bitmap.createBitmap(480,480,Bitmap.Config.ARGB_8888)
            val canvas=Canvas(b)
            canvas.clipPath(Path().apply { addCircle(240f,240f,240f, Path.Direction.CW) })
            view.draw(canvas)
            save(b,if (i==0) "welcome" else "settings")
            assertNotEquals(0,b.getPixel(240,240))
        }
        assertEquals(96,welcome.getChildAt(3).height)
        assertTrue(menu.getChildAt(0).height > 480)
    }
}
