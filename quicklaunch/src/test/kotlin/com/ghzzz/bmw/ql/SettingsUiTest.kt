package com.ghzzz.bmw.ql

import android.app.Activity
import android.content.res.Configuration
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import com.ghzzz.bmw.ql.ui.RoundMenu
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.roundToInt

/** Pin the Manager detail-page contract without linking or installing Manager. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w240dp-h240dp-round-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsUiTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private fun RoundMenu.layoutAt(side: Int = 480): ViewGroup {
        val exact = View.MeasureSpec.makeMeasureSpec(side, View.MeasureSpec.EXACTLY)
        measure(exact, exact)
        layout(0, 0, side, side)
        return getChildAt(0) as ViewGroup
    }
    private fun View.frame() = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        .also { draw(Canvas(it)) }

    @Test fun managerCardTypographySwitchAndButtonAreOneAccessibleTargetEach() {
        var clicks = 0
        val host = Robolectric.buildActivity(Activity::class.java).setup()
        val menu = RoundMenu(host.get()).apply {
            header("快捷启动")
            toggle("启用快启", "已开启", true) { clicks++ }
            row("管理应用", "3 个可用 · 共 3 个") { clicks++ }
            button("完成") { clicks++ }
        }
        // Framework node initialization requires an attached view.
        host.get().setContentView(menu)
        assertTrue(menu.isAttachedToWindow)
        val column = menu.layoutAt()
        val heading = column.getChildAt(0) as TextView
        assertTrue(heading.isAccessibilityHeading)
        assertEquals(62, heading.top)
        assertEquals(38f, heading.textSize, .01f)
        val first = column.getChildAt(1) as ViewGroup
        assertEquals(38, first.left)
        assertEquals(404, first.width)
        assertTrue(first.height >= 128)
        assertEquals(18, first.top - heading.bottom)
        val shape = (first.background as RippleDrawable).getDrawable(0) as GradientDrawable
        assertEquals(64f, shape.cornerRadius, .01f)
        assertEquals(0xff222222.toInt(), shape.color!!.defaultColor)
        val lines = first.getChildAt(0) as ViewGroup
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, lines.importantForAccessibility)
        val title = lines.getChildAt(0) as TextView
        val detail = lines.getChildAt(1) as TextView
        assertEquals(36f, title.textSize, .01f)
        assertEquals(Color.WHITE, title.currentTextColor)
        assertEquals(28f, detail.textSize, .01f)
        assertEquals(0xffb0b0b0.toInt(), detail.currentTextColor)
        val switch = first.getChildAt(1)
        assertEquals(80, switch.width)
        assertEquals(48, switch.height)
        val capture = menu.frame()
        assertEquals(Color.BLACK, capture.getPixel(240, 24))
        assertEquals(0xff4788ff.toInt(), capture.getPixel(first.left + switch.left + 18, first.top + switch.top + 24))
        with(first.createAccessibilityNodeInfo()) {
            assertEquals("android.widget.Switch", className)
            assertTrue(isCheckable)
            assertTrue(isChecked)
            assertTrue(isClickable)
            assertEquals("启用快启，已开启", contentDescription)
        }
        val second = column.getChildAt(2) as ViewGroup
        assertEquals(28, second.getChildAt(1).width)
        val done = column.getChildAt(3) as TextView
        assertEquals(307, done.width)
        assertTrue(done.height >= 96)
        assertEquals(0xff90bcff.toInt(), done.currentTextColor)
        for (target in listOf(first, second, done)) {
            assertTrue(target.isFocusable)
            assertTrue(target.performClick())
        }
        assertEquals(3, clicks)
        host.pause().stop().destroy()
    }

    @Test fun listEdgesAndArcMoveOnlyWithTheScrollOffset() {
        val menu = RoundMenu(app).apply {
            header("选择应用")
            repeat(12) { row("应用 $it") {} }
        }
        // ViewGroup dispatch applies the ScrollView's canvas translation, including the arc.
        val parent = FrameLayout(app).apply { addView(menu) }
        val exact = View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY)
        parent.measure(exact, exact)
        parent.layout(0, 0, 480, 480)
        val column = menu.getChildAt(0) as ViewGroup
        val middle = column.getChildAt(2)
        val edge = column.getChildAt(3)
        assertTrue(edge.alpha < middle.alpha && edge.scaleX < middle.scaleX)
        val first = parent.frame()
        menu.scrollBy(0, 64 * 3)
        assertEquals(1f, edge.scaleX, .001f)
        assertEquals(1f, edge.alpha, .001f)
        val next = parent.frame()
        fun brightY(image: Bitmap) = (170..310).first { y ->
            (458..475).any { x -> Color.red(image.getPixel(x, y)) > 180 }
        }
        assertTrue(brightY(next) > brightY(first))
        assertTrue(next.sameAs(parent.frame()))
    }

    @Test fun restoreAnchorAfterInsertionAndUseRadioSemantics() {
        fun RoundMenu.list(first: Int) {
            header("应用顺序")
            for (i in first..9) appRow("p/$i", "项目 $i", "第 $i 位") {}
            choice("普通", false) {}
            choice("经典深色", true) {}
        }
        val page = RoundMenu(app).apply { list(1) }
        val column = page.layoutAt()
        val item = column.findViewWithTag<View>("p/5")
        page.scrollTo(0, item.top + item.height / 2 - 240)
        val restored = RoundMenu(app, page.position()).apply { list(0) }
        val after = restored.layoutAt()
        val same = after.findViewWithTag<View>("p/5")
        assertEquals(240, same.top + same.height / 2 - restored.scrollY)
        assertTrue(restored.scrollY > page.scrollY)
        for (value in listOf("普通", "经典深色")) {
            with(after.findViewWithTag<View>(value).createAccessibilityNodeInfo()) {
                assertEquals("android.widget.RadioButton", className)
                assertTrue(isCheckable)
                assertEquals(value == "经典深色", isChecked)
            }
        }
    }

    @Test fun compactRoundAndLargeFontsReflowWithoutLosingStateOrAppLabels() {
        val name = "这是很长的运动和健康追踪应用名称 · Health & Fitness"
        for ((diameter, scale) in listOf(192 to 1f, 240 to 1.3f, 240 to 1.5f, 256 to 1f)) {
            val ctx = app.createConfigurationContext(Configuration(app.resources.configuration).apply {
                screenWidthDp = diameter
                screenHeightDp = diameter
                fontScale = scale
            })
            val menu = RoundMenu(ctx)
            menu.header("操作设置")
            menu.toggle("刻度振动", "跟随系统", false) {}
            menu.row("首选策略", "记住上次滚动位置") {}
            val icon = menu.appRow("p/c", name, "已添加 · 管理") {}
            menu.button("恢复上一次配置") {}
            val list = menu.layoutAt(diameter * 2)
            assertEquals(diameter >= 216 && scale <= 1.1f, icon != null)
            val toggle = list.getChildAt(1) as ViewGroup
            assertEquals((diameter * .84f).roundToInt() * 2, toggle.width)
            val lines = toggle.getChildAt(0) as ViewGroup
            assertTrue(lines.right <= toggle.getChildAt(1).left)
            assertTrue((lines.getChildAt(0) as TextView).textSize >= 35.5f)
            val status = (list.getChildAt(2) as ViewGroup).getChildAt(0) as ViewGroup
            val policy = status.getChildAt(1) as TextView
            assertEquals(0, policy.layout.getEllipsisCount(policy.lineCount - 1))
            val app = list.getChildAt(3) as ViewGroup
            assertTrue(app.contentDescription.startsWith(name))
            assertTrue(app.getChildAt(app.childCount - 1).left - app.getChildAt(app.childCount - 2).right >= 12)
            val appTitle = (app.getChildAt(if (icon == null) 0 else 1) as ViewGroup).getChildAt(0) as TextView
            assertTrue(appTitle.lineCount in 1..2)
            val done = list.getChildAt(4) as TextView
            menu.scrollTo(0, list.height)
            assertTrue(done.top - menu.scrollY >= 0 && done.bottom - menu.scrollY <= menu.height)
            assertEquals(0, done.layout.getEllipsisCount(done.lineCount - 1))
        }
    }

    @Test fun pickerAndCyclicSettingsAnnounceTheirActionWithoutDuplicateTargets() {
        val host = Robolectric.buildActivity(Activity::class.java).setup()
        val page = RoundMenu(host.get()).apply {
            appRow("p/a", "Find my phone", null, add = true) {}
            appRow("p/b", "Contacts", "已添加 · 管理") {}
            cycle("自动关闭", "4 秒") {}
        }
        host.get().setContentView(page)
        val rows = page.layoutAt()
        for ((i, expected) in listOf("添加到快启", "管理应用", "切换到下一项").withIndex()) {
            val row = rows.getChildAt(i) as ViewGroup
            val node = row.createAccessibilityNodeInfo()
            val click = node.actionList.single { it.id == android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK }
            assertEquals(expected, click.label)
            assertTrue((0 until row.childCount).none { row.getChildAt(it).isClickable })
        }
        host.pause().stop().destroy()
    }
}
