package com.ghzzz.bmw.ql

import android.app.*
import android.content.*
import android.content.pm.*
import android.graphics.*
import android.graphics.drawable.ColorDrawable
import android.os.*
import android.view.*
import android.widget.TextView
import com.ghzzz.bmw.ql.domain.*
import com.ghzzz.bmw.ql.storage.Snapshot
import com.ghzzz.bmw.ql.ui.*
import kotlinx.coroutines.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.*
import java.io.File
import java.util.concurrent.TimeUnit

/** Android 15 adapter checks. No platform ADB client or watch is used. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],application=QuickLaunchApp::class,qualifiers="zh-rCN-w240dp-h240dp-round-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class WatchFlowTest {
    private val app get() = RuntimeEnvironment.getApplication() as QuickLaunchApp
    private val pm get() = shadowOf(app.packageManager)
    private val clock get() = shadowOf(Looper.getMainLooper())
    private var appList = emptyList<com.ghzzz.bmw.ql.domain.Target>()
    private val activities = mutableListOf<ActivityController<*>>()

    @Before fun wake() {
        shadowOf(app.getSystemService(PowerManager::class.java)).setIsInteractive(true)
        shadowOf(app.getSystemService(KeyguardManager::class.java)).apply {
            setKeyguardLocked(false)
            setIsDeviceLocked(false)
        }
    }
    @After fun stop() {
        activities.reversed().forEach { runCatching { it.pause().stop().destroy() } }
        app.disk.cancel()
    }

    private fun install(index: Int, enabled: Boolean = true, exported: Boolean = true): ComponentName {
        val p = "test.application$index"
        val component = ComponentName(p,"$p.Main")
        val application = ApplicationInfo().apply {
            packageName = p
            name = p
            this.enabled = enabled
            uid = 13000 + index
            targetSdkVersion = 35
        }
        val screen = ActivityInfo().apply {
            applicationInfo = application
            packageName = p
            name = component.className
            this.enabled = enabled
            this.exported = exported
            nonLocalizedLabel = listOf("计时器","电话","运动","日历","天气","健康")[index]
        }
        val pkg = PackageInfo().apply {
            packageName = p
            applicationInfo = application
            // Install the package first. Adding an existing component in this shadow
            // updates its metadata without creating an intent-filter list.
            firstInstallTime = 11111L
            lastUpdateTime = 12345L
            val cert = Signature(byteArrayOf(0x20,0x11,index.toByte()))
            signingInfo = SigningInfo().also { shadowOf(it).setSignatures(arrayOf(cert)) }
        }
        pm.installPackage(pkg)
        pm.addOrUpdateActivity(screen)
        pm.addIntentFilterForActivity(component, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
        pm.addActivityIcon(component, ColorDrawable(Color.BLUE))
        return component
    }

    @Suppress("DEPRECATION")
    private fun installManager(signed: Boolean = true, granted: Boolean = true, active: Boolean = true) {
        val p = ManagerAccess.PKG
        val label = "$p.ManagerActivity"
        val cert = Signature(byteArrayOf(7, 33, 9))
        val self = app.packageManager.getPackageInfo(app.packageName,
            PackageManager.GET_SIGNATURES or PackageManager.GET_ACTIVITIES or PackageManager.GET_PERMISSIONS or PackageManager.GET_META_DATA)
        self.signatures = arrayOf(cert)
        pm.installPackage(self)
        val application = ApplicationInfo().apply {
            packageName = p; processName = p; enabled = active; uid = 14200
        }
        val main = ActivityInfo().apply {
            applicationInfo = application; packageName = p; processName = p; name = label
            enabled = true; exported = true
        }
        pm.installPackage(PackageInfo().apply {
            packageName = p; applicationInfo = application
            signatures = arrayOf(if (signed) cert else Signature(byteArrayOf(99)))
            requestedPermissions = if (granted) arrayOf(app.packageName + ".permission.OPEN_SETTINGS") else emptyArray()
            requestedPermissionsFlags = if (granted) intArrayOf(PackageInfo.REQUESTED_PERMISSION_GRANTED) else intArrayOf()
        })
        pm.addOrUpdateActivity(main)
        pm.addIntentFilterForActivity(ComponentName(p,label),
            IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
    }

    private fun seed() {
        repeat(4) { install(it) }
        appList = app.apps.all().map { it.target }.filter { it.packageName.startsWith("test.") }.sortedBy { it.component }
        assertEquals(4,appList.size)
        runBlocking { app.preferences.update(0) { it.copy(items = appList) } }
    }

    private fun until(what: String, condition: () -> Boolean) {
        for (i in 0..200) {
            clock.idleFor(5,TimeUnit.MILLISECONDS)
            if (condition()) return
            Thread.sleep(6)
        }
        fail("Timed out: $what, phase=${app.current?.machine?.phase}, trace=${app.traceLines()}")
    }

    private inline fun <reified T : Activity> launch(intent: Intent): ActivityController<T> {
        val c = Robolectric.buildActivity(T::class.java,intent).setup()
        // A warm router can finish before setup returns. There is then no live window
        // for the test harness to focus. Never simulate focus on a destroyed decor.
        if (c.get() !is QuickEntryActivity) {
            until("window attached for ${T::class.java.simpleName}") {
                c.get().isFinishing || c.get().window.peekDecorView()?.isAttachedToWindow == true
            }
        }
        if (!c.get().isFinishing && c.get().window.peekDecorView()?.isAttachedToWindow == true)
            c.windowFocusChanged(true)
        activities.add(c)
        return c
    }
    private fun startIntent(): Intent = Intent.makeMainActivity(ComponentName(app,QuickEntryActivity::class.java))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    private fun panel(expect: Phase = Phase.READY): ActivityController<ArcPanelActivity> {
        val entry = launch<QuickEntryActivity>(startIntent()).get()
        until("entry forwards to panel") { entry.isFinishing }
        val intent = shadowOf(entry).nextStartedActivity
        assertEquals(ArcPanelActivity::class.java.name,intent.component!!.className)
        val panel = launch<ArcPanelActivity>(intent)
        val a = panel.get()
        until("panel view") { content(a).childCount > 0 }
        draw(content(a))
        if (org.robolectric.shadows.ShadowChoreographer.isPaused()) {
            repeat(12) { clock.idleFor(16, TimeUnit.MILLISECONDS) }
        } else clock.idleFor(180,TimeUnit.MILLISECONDS)
        draw(content(a))
        until("panel arms") { app.current?.machine?.phase == expect }
        if (org.robolectric.shadows.ShadowChoreographer.isPaused()) {
            repeat(14) { clock.idleFor(16, TimeUnit.MILLISECONDS) }
        } else clock.idleFor(220,TimeUnit.MILLISECONDS)
        draw(content(a))
        return panel
    }

    private fun content(a: Activity) = a.findViewById<ViewGroup>(android.R.id.content)
    private fun draw(v: View,name: String? = null) {
        val exact = View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY)
        v.measure(exact,exact)
        v.layout(0,0,480,480)
        val image = Bitmap.createBitmap(480,480,Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        canvas.clipPath(Path().apply { addCircle(240f,240f,240f,Path.Direction.CW) })
        v.draw(canvas)
        if (name != null) {
            val root = File(checkNotNull(System.getProperty("quicklaunch.frames"))).apply { mkdirs() }
            File(root,"$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG,100,it) }
        }
    }

    private fun touch(v: View, a: Int, x: Float, y: Float, flags: Int = 0) {
        val now = SystemClock.uptimeMillis()
        val point = MotionEvent.PointerCoords().apply { this.x = x; this.y = y }
        val e = MotionEvent.obtain(now,now,a,1,arrayOf(MotionEvent.PointerProperties().apply { id = 0 }),
            arrayOf(point),0,0,1f,1f,0,0,InputDevice.SOURCE_TOUCHSCREEN,flags)
        try { v.dispatchTouchEvent(e) } finally { e.recycle() }
    }
    private fun turn(activity: Activity, amount: Float): Boolean {
        val t = SystemClock.uptimeMillis()
        val props = MotionEvent.PointerProperties().apply { id = 0 }
        val coords = MotionEvent.PointerCoords().apply { setAxisValue(MotionEvent.AXIS_SCROLL,amount) }
        val e = MotionEvent.obtain(t,t, MotionEvent.ACTION_SCROLL,1,arrayOf(props),arrayOf(coords),
            0,0,1f,1f,0,0,InputDevice.SOURCE_ROTARY_ENCODER,0)
        return try { activity.dispatchGenericMotionEvent(e) } finally { e.recycle() }
    }
    private fun View.find(text: String): View? {
        if (this is TextView && this.text.toString() == text) return this
        if (this is ViewGroup) for (i in 0 until childCount) getChildAt(i).find(text)?.let { return it }
        return null
    }
    private fun click(a: Activity, text: String) {
        until(text) { content(a).find(text) != null }
        var v = content(a).find(text)!!
        while (!v.isClickable) v = v.parent as View
        assertTrue(v.performClick())
    }
    private fun saved() = runBlocking { (app.preferences.read() as Snapshot.Valid).value }

    @Test fun manifestBoundaries() {
        val p = app.packageManager
        fun info(c: Class<*>) = p.getActivityInfo(ComponentName(app,c),0)
        val entry = info(QuickEntryActivity::class.java)
        val arc = info(ArcPanelActivity::class.java)
        val manager = info(QuickLaunchSettingsActivity::class.java)
        assertEquals("com.ghzzz.bmw.ql",app.packageName)
        assertEquals("快捷启动",entry.loadLabel(p).toString())
        assertTrue(entry.exported)
        assertFalse(arc.exported)
        assertNotEquals(entry.taskAffinity,arc.taskAffinity)
        assertNotEquals(entry.taskAffinity,manager.taskAffinity)
        assertNotEquals(arc.taskAffinity,manager.taskAffinity)
        assertNotEquals(entry.loadLabel(p),arc.loadLabel(p))
        assertEquals(app.packageName + ".permission.OPEN_SETTINGS",manager.permission)
        assertEquals(PackageManager.PERMISSION_DENIED,p.checkPermission(android.Manifest.permission.INTERNET,app.packageName))
    }

    @Test fun firstRunToPickerSaveAndReadBack() {
        install(0); install(1); install(2)
        val a = panel(Phase.EMPTY).get()
        click(a,"添加应用")
        val settings = shadowOf(a).nextStartedActivity
        assertEquals(QuickLaunchSettingsActivity::class.java.name,settings.component?.className)
        val page = launch<QuickLaunchSettingsActivity>(settings).get()
        click(page,"电话")
        until("phone added") { saved().items.size == 1 && content(page).find("完成 · 1/12") != null }
        click(page,"运动")
        until("sports added") { saved().items.size == 2 && content(page).find("完成 · 2/12") != null }
        draw(content(page),"picker")
        click(page,"完成 · 2/12")
        until("live preview has loaded") {
            fun hasTray(v: View): Boolean = v is TrayPreview ||
                (v is ViewGroup && (0 until v.childCount).any { hasTray(v.getChildAt(it)) })
            hasTray(content(page))
        }
        draw(content(page),"first-settings")
        click(page,"管理应用")
        click(page,"运动")
        click(page,"上移一位")
        until("reordered") { saved().items.first().packageName == "test.application2" && content(page).find("下移一位") != null }
        click(page,"设为首选")
        until("new preferred") { saved().preferred == saved().items.first().component }
    }

    @Test fun settingsRequeriesTheFullCatalogOnlyWhenEnteringPicker() {
        seed()
        install(5)
        val a = launch<QuickLaunchSettingsActivity>(Intent(app, QuickLaunchSettingsActivity::class.java)).get()
        until("configured apps") { content(a).find("管理应用") != null }
        val list = a.javaClass.getDeclaredField("rows").apply { isAccessible = true }
        assertEquals(4, (list.get(a) as List<*>).size)
        install(4)
        click(a, "管理应用")
        click(a, "添加应用")
        click(a, "天气")
        until("new app saved") { saved().items.size == 5 && content(a).find("完成 · 5/12") != null }
        click(a, "天气")
        click(a, "返回")
        click(a, "完成 · 5/12")
        click(a, "管理应用")
        until("retained new entry") { content(a).find("天气") != null }
    }

    private fun settingsController() = launch<QuickLaunchSettingsActivity>(Intent(app, QuickLaunchSettingsActivity::class.java))

    private fun settingsMenu(a: Activity): RoundMenu {
        val root = content(a)
        draw(root)
        return root.getChildAt(0) as RoundMenu
    }

    @Test fun settingsKeepRoutesAndTheCentredRowAcrossRecreationAndBack() {
        seed()
        val c = settingsController()
        val a = c.get()
        until("home") { content(a).find("启用快启") != null }
        val home = settingsMenu(a)
        assertTrue(turn(a, -.25f))
        assertTrue(turn(a, -.75f))
        assertEquals(64, home.scrollY)
        click(a, "管理应用")
        val order = settingsMenu(a)
        order.scrollTo(0, 236)
        click(a, "添加应用")
        until("full picker") { content(a).find("完成 · 4/12") != null }
        val picker = settingsMenu(a)
        picker.scrollTo(0, 202)
        click(a, "运动")
        assertNotNull(content(a).find("从快启移除"))
        c.recreate()
        val active = c.get()
        until("restored item") { content(active).find("从快启移除") != null }
        click(active, "返回")
        assertNotNull(content(active).find("完成 · 4/12"))
        assertEquals(202, settingsMenu(active).scrollY)
        click(active, "返回")
        assertNotNull(content(active).find("应用顺序"))
        assertEquals(236, settingsMenu(active).scrollY)
        click(active, "返回")
        assertEquals(64, settingsMenu(active).scrollY)
        assertEquals(1L, saved().revision)
    }

    @Test fun controlsAndMaterialWriteTheSameConfigAndRespectCrownDirection() {
        seed()
        val a = settingsController().get()
        click(a, "操作设置")
        fun edit(label: String, predicate: (QuickConfig) -> Boolean) {
            val old = settingsMenu(a)
            click(a, label)
            until("save $label") { content(a).getChildAt(0) !== old && predicate(saved()) }
        }
        edit("首选策略") { it.startPolicy == StartPolicy.LAST }
        edit("首选策略") { it.startPolicy == StartPolicy.POSITION }
        edit("表冠方向") { it.crownReversed }
        val actions = settingsMenu(a)
        assertTrue(turn(a, 2f))
        assertEquals(128, actions.scrollY)
        edit("刻度振动") { !it.haptics }
        assertEquals(128, settingsMenu(a).scrollY)
        edit("自动关闭") { it.idleMs == 6000L }
        edit("打开方式") { it.confirmMode == ConfirmMode.TOUCH }
        click(a, "返回")
        click(a, "柔光玻璃")
        edit("经典深色") { it.material == Glass.CLASSIC }
        val after = saved()
        click(a, "经典深色")
        click(a, "返回")
        assertNotNull(content(a).find("经典深色"))
        assertEquals(after, saved())
        assertEquals(appList, after.items)
    }

    // Verify the next live panel, not just the settings row or serialized boolean.
    private fun nextPanelFeedback(enabled: Boolean) {
        seed()
        val editor = settingsController()
        val page = editor.get()
        click(page, "操作设置")
        fun toggle(label: String, ready: (QuickConfig) -> Boolean) {
            val previous = settingsMenu(page)
            click(page, label)
            until(label) { content(page).getChildAt(0) !== previous && ready(saved()) }
        }
        toggle("刻度振动") { !it.haptics }
        if (enabled) toggle("刻度振动") { it.haptics }
        toggle("表冠方向") { it.crownReversed }
        click(page, "返回")
        click(page, "完成")
        editor.pause().stop()
        val tray = panel().get()
        val view = content(tray).getChildAt(0) as ArcPanelView
        val feedback = shadowOf(view)
        assertNotEquals(HapticFeedbackConstants.CLOCK_TICK, feedback.lastHapticFeedbackPerformed())
        assertTrue(turn(tray, -1f))
        assertEquals(appList.last().component, app.current?.machine?.selected)
        assertEquals(enabled, feedback.lastHapticFeedbackPerformed() == HapticFeedbackConstants.CLOCK_TICK)
    }

    @Test fun editorEffectVibrationOffReversesCrownWithoutClockTick() = nextPanelFeedback(false)
    @Test fun editorEffectVibrationRestoredReversesCrownWithClockTick() = nextPanelFeedback(true)

    @Test fun editorEffectRecoveryButtonReadsTheRealPreviousSnapshot() {
        val bad = File(app.filesDir, "datastore/quick_launch.v1.json")
        bad.parentFile!!.mkdirs()
        bad.writeText("bad-settings")
        val original = QuickConfig(revision = 7, enabled = false, startPolicy = StartPolicy.POSITION,
            material = Glass.SOFT, idleMs = 10000L, haptics = false, confirmMode = ConfirmMode.TOUCH)
        File(app.noBackupFilesDir, "quick_launch.previous.json").writeBytes(
            com.ghzzz.bmw.ql.storage.ConfigSerializer.encode(original))
        val page = settingsController().get()
        click(page, "恢复上一次配置")
        until("recovered home") { content(page).find("启用快启") != null }
        assertEquals(original.copy(revision = 8), saved())
        assertNotNull(content(page).find("已关闭"))
        val copy = bad.parentFile!!.listFiles()!!.single { it.name.startsWith("unreadable-") }
        assertEquals("bad-settings", copy.readText())
        click(page, "启用快启")
        until("recovered editor can save") { saved().enabled }
        assertEquals(original.copy(revision = 9, enabled = true), saved())
    }

    @Test fun removeInItemEditorReturnsToListWithoutChangingOtherApps() {
        seed()
        val a = settingsController().get()
        click(a, "管理应用")
        click(a, "电话")
        click(a, "从快启移除")
        until("removed from list") { content(a).find("应用顺序") != null && saved().items.size == 3 }
        assertNull(content(a).find("电话"))
        assertEquals(appList - appList[1], saved().items)
        click(a, "返回")
        assertNotNull(content(a).find("3 个可用 · 共 3 个"))
    }

    @Test fun helpIsSharedAndOnlyTheProbeHasAReadableVolatileTrace() {
        seed()
        app.record("ENTRY TEST")
        val a = settingsController().get()
        click(a, "使用说明")
        assertNotNull(content(a).find("版本 " + BuildConfig.VERSION_NAME))
        click(a, "返回")
        if (BuildConfig.PROBE) {
            click(a, "入口诊断")
            assertNotNull(content(a).find(app.traceLines().first { it.contains("ENTRY TEST") }))
            click(a, "返回")
        } else assertNull(content(a).find("入口诊断"))
        assertEquals(1L, saved().revision)
    }

    @Test fun damagedConfigRequiresASeparateConfirmationAndKeepsTheOriginal() {
        val file = File(app.filesDir, "datastore/quick_launch.v1.json")
        file.parentFile!!.mkdirs()
        file.writeText("not-json")
        val a = settingsController().get()
        click(a, "重置选项")
        assertNotNull(content(a).find("确认重置"))
        draw(content(a), "settings-reset")
        click(a, "返回")
        assertEquals("not-json", file.readText())
        assertNull(content(a).find("确认重置"))
        draw(content(a), "settings-repair")
        click(a, "重置选项")
        click(a, "确认重置")
        until("reset confirmed") { content(a).find("添加应用") != null }
        assertEquals(QuickConfig(revision = 1), saved())
        val original = file.parentFile!!.listFiles()!!.single { it.name.startsWith("unreadable-") }
        assertEquals("not-json", original.readText())
    }

    @Test fun futureConfigNeverOffersResetOrWritesDefaults() {
        val file = File(app.filesDir, "datastore/quick_launch.v1.json")
        file.parentFile!!.mkdirs()
        val original = """{"schema":23}"""
        file.writeText(original)
        val a = settingsController().get()
        until("newer settings") { content(a).find("配置来自更新版本，请先更新快捷启动") != null }
        assertNull(content(a).find("重置选项"))
        assertNull(content(a).find("启用快启"))
        click(a, "关闭")
        assertTrue(a.isFinishing)
        assertEquals(original, file.readText())
    }

    @Test fun closedAndRebuiltPanelCannotReplay() {
        val fake = Intent(app,ArcPanelActivity::class.java).putExtra(ArcPanelActivity.SID,313L)
        val panel = launch<ArcPanelActivity>(fake).get()
        assertTrue(panel.isFinishing)
        assertNull(shadowOf(panel).nextStartedActivity)
    }

    @Test fun untrustedEntryCannotTriggerLaunch() {
        seed()
        val a = panel().get()
        val next = startIntent().putExtra("reason","single_click_power_key")
            .putExtra("miwear.intent.extra.QUICK_LAUNCH_FROM_POWER_KEY",true)
        assertFalse(CallerVerifier.inspect(a,next,false).approvedFirmware)
        val second = launch<QuickEntryActivity>(next).get()
        assertTrue(second.isFinishing)
        assertNull(shadowOf(second).nextStartedActivity)
        assertNotEquals(Phase.LAUNCHING, app.current?.machine?.phase)
    }

    @Test fun tapUnselectedSlotStartsExactAllowedComponent() {
        seed()
        val a = panel().get()
        clock.idleFor(220,TimeUnit.MILLISECONDS)
        val v = content(a).getChildAt(0)
        draw(v)
        touch(v,MotionEvent.ACTION_DOWN,315f,395f)
        touch(v,MotionEvent.ACTION_UP,315f,395f)
        until("valid launch submitted") { a.isFinishing }
        val intent = shadowOf(a).nextStartedActivity
        assertEquals(appList[1].component,intent.component?.flattenToString())
        assertNull(intent.data)
        assertNull(intent.extras)
        assertNull(shadowOf(a).nextStartedActivity)
        until("last launched updated") { saved().lastLaunched == appList[1].component }
    }

    @Test fun wheelCancelsOldTouchThenChangesFocus() {
        seed()
        val a = panel().get()
        val v = content(a).getChildAt(0)
        draw(v)
        touch(v,MotionEvent.ACTION_DOWN,389f,326f)
        assertTrue(turn(a,-1f))
        assertEquals(appList[1].component,app.current?.machine?.selected)
        touch(v,MotionEvent.ACTION_UP,389f,326f)
        assertNull(shadowOf(a).nextStartedActivity)
        assertEquals(Phase.READY,app.current?.machine?.phase)
        assertTrue(turn(a,1f))
        assertEquals(appList[0].component,app.current?.machine?.selected)
    }

    @Test fun fullScreenFocusKeepsDialTransparentAndCrownUsable() {
        seed()
        val controller = panel()
        val activity = controller.get()
        val view = content(activity).getChildAt(0) as ArcPanelView
        assertFalse(view.defaultFocusHighlightEnabled)
        assertTrue(view.isFocusableInTouchMode)
        assertTrue(turn(activity,-1f))
        clock.idleFor(200, TimeUnit.MILLISECONDS)
        val b = Bitmap.createBitmap(480,480,Bitmap.Config.ARGB_8888)
        view.draw(Canvas(b))
        for (y in 0..230 step 4) for (x in 0..479 step 4) assertEquals(0,b.getPixel(x,y))
        assertEquals(0,b.getPixel(240,240))
        assertTrue(Color.alpha(b.getPixel(389,326)) > 245)
        assertEquals(appList[1].component, view.state.selected)
    }

    @Test fun blurOutlineIsAlreadyRoundedBeforeTheFirstDrawEvenIfThereIsNoAnimation() {
        for (n in 1..3) for (box in FrostGeometry.insideTray(n,480,480)) {
            val background = FrostShape(box)
            assertTrue(background.bounds.isEmpty)
            val outline = Outline()
            background.getOutline(outline)
            val bounds = Rect()
            assertTrue(outline.getRect(bounds))
            assertEquals(Rect(0,0,box.width,box.height),bounds)
            assertEquals(box.height * .5f,outline.radius,0f)
            assertEquals(Color.TRANSPARENT,background.color)
        }
    }

    @Test fun decorativeLayersCannotTakeFocusOrInterceptIconTaps() {
        seed()
        val a = panel().get()
        val v = content(a).getChildAt(0) as ArcPanelView
        val decoration = View(a).apply {
            isFocusableInTouchMode = true
            isClickable = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            setOnClickListener { fail("A decorative child received input") }
        }
        v.addView(decoration, ViewGroup.LayoutParams(-1,-1))
        draw(v)
        assertFalse(decoration.requestFocus())
        assertTrue(v.hasWindowFocus())
        touch(v,MotionEvent.ACTION_DOWN,389f,326f)
        touch(v,MotionEvent.ACTION_UP,389f,326f)
        until("selected app launched") { a.isFinishing }
        assertEquals(appList[0].component, shadowOf(a).nextStartedActivity?.component?.flattenToString())
    }

    @Test fun touchDragMovesToNextAndBackdropDismisses() {
        seed()
        val a = panel().get()
        val v = content(a).getChildAt(0)
        draw(v)
        touch(v,MotionEvent.ACTION_DOWN,315f,395f)
        touch(v,MotionEvent.ACTION_MOVE,389f,326f)
        touch(v,MotionEvent.ACTION_UP,389f,326f)
        assertEquals(appList[1].component,app.current?.machine?.selected)
        touch(v,MotionEvent.ACTION_DOWN,210f,230f)
        touch(v,MotionEvent.ACTION_UP,210f,230f)
        clock.idleFor(250,TimeUnit.MILLISECONDS)
        assertTrue(a.isFinishing)
        assertNull(shadowOf(a).nextStartedActivity)
    }

    @Test fun lostTargetNeverSubstitutesNeighbor() {
        seed()
        val a = panel().get()
        val v = content(a).getChildAt(0)
        draw(v)
        pm.removePackage(appList[0].packageName)
        touch(v,MotionEvent.ACTION_DOWN,389f,326f)
        touch(v,MotionEvent.ACTION_UP,389f,326f)
        until("rejected removed app") { a.isFinishing }
        assertNull(shadowOf(a).nextStartedActivity)
    }

    @Test fun disabledAndPrivateAppsStayOutOfCatalog() {
        install(0); install(1,exported=false); install(2,enabled=false)
        val picks = app.apps.all().map { it.target.packageName }.filter { it.startsWith("test.") }
        assertEquals(listOf("test.application0"),picks)
    }

    @Test fun longPressShowsSettingsWithoutOpeningApp() {
        seed()
        val a = panel().get()
        val v = content(a).getChildAt(0)
        touch(v,MotionEvent.ACTION_DOWN,240f,180f)
        clock.idleFor(ViewConfiguration.getLongPressTimeout() + 20L,TimeUnit.MILLISECONDS)
        touch(v,MotionEvent.ACTION_UP,240f,180f)
        assertEquals(QuickLaunchSettingsActivity::class.java.name,shadowOf(a).nextStartedActivity?.component?.className)
        assertNull(shadowOf(a).nextStartedActivity)
    }

    @Test fun settingsLongPressToggleNeedsAuthorizedManagerAndAffectsLivePanel() {
        installManager()
        assertTrue(ManagerAccess.available(app))
        seed()
        val editor = settingsController()
        val page = editor.get()
        click(page, "操作设置")
        val before = settingsMenu(page)
        click(page, "面板长按进入设置")
        until("long-press preference saved") { content(page).getChildAt(0) !== before && !saved().panelLongPress }
        click(page,"返回")
        click(page,"完成")
        editor.pause().stop()
        val a = panel().get()
        val v = content(a).getChildAt(0)
        touch(v,MotionEvent.ACTION_DOWN,240f,180f)
        clock.idleFor(ViewConfiguration.getLongPressTimeout()+20L,TimeUnit.MILLISECONDS)
        assertNull(shadowOf(a).nextStartedActivity)
        touch(v,MotionEvent.ACTION_UP,240f,180f)
        assertNull(shadowOf(a).nextStartedActivity)
        until("blank dismissal") { a.isFinishing }
        assertFalse(saved().panelLongPress)
        val second = panel().get()
        assertTrue(turn(second,-1f))
        // Default direction (not reversed) advances from the first to the second target.
        assertEquals(appList[1].component,app.current?.machine?.selected)
        second.cancel()
        until("second panel dismissed") { second.isFinishing }
        val restoredEditor = settingsController()
        val restoredPage = restoredEditor.get()
        click(restoredPage,"操作设置")
        val old = settingsMenu(restoredPage)
        click(restoredPage,"面板长按进入设置")
        until("long-press restored") { content(restoredPage).getChildAt(0) !== old && saved().panelLongPress }
    }

    @Test fun longPressTemporarilyRecoversIfManagerDisappearsWithoutRewritingPreference() {
        assertFalse(ManagerAccess.available(app))
        seed()
        runBlocking { app.preferences.updateSettings(saved()) { it.copy(panelLongPress = false) } }
        val a = panel().get()
        val v = content(a).getChildAt(0)
        touch(v,MotionEvent.ACTION_DOWN,240f,180f)
        clock.idleFor(ViewConfiguration.getLongPressTimeout()+20L,TimeUnit.MILLISECONDS)
        touch(v,MotionEvent.ACTION_UP,240f,180f)
        assertEquals(QuickLaunchSettingsActivity::class.java.name,shadowOf(a).nextStartedActivity?.component?.className)
        assertFalse(saved().panelLongPress)
    }

    @Test fun emptyPanelExplicitSetupRemainsReachableWhenLongPressOff() {
        installManager()
        assertTrue(ManagerAccess.available(app))
        runBlocking { app.preferences.update(0) { it.copy(panelLongPress = false) } }
        val a = panel(Phase.EMPTY).get()
        click(a,"添加应用")
        assertEquals(QuickLaunchSettingsActivity::class.java.name,shadowOf(a).nextStartedActivity?.component?.className)
    }

    @Test fun managerPresenceAloneCannotAuthorizeLongPressOptOut() {
        installManager(signed=false)
        assertFalse(ManagerAccess.available(app))
        installManager(granted=false)
        assertFalse(ManagerAccess.available(app))
        installManager(active=false)
        assertFalse(ManagerAccess.available(app))
        installManager()
        assertTrue(ManagerAccess.available(app))
    }

    // Pin both Android's animator setting and Robolectric's vsync. Automatic vsync drains
    // every animation frame even when the test clock advances by just one millisecond.
    private fun animatorScale(scale: Float) {
        org.robolectric.shadows.ShadowChoreographer.setPaused(true)
        org.robolectric.shadows.ShadowChoreographer.setFrameDelay(java.time.Duration.ofMillis(16))
        org.robolectric.util.ReflectionHelpers.callStaticMethod<Unit>(android.animation.ValueAnimator::class.java,
            "setDurationScale", org.robolectric.util.ReflectionHelpers.ClassParameter.from(Float::class.javaPrimitiveType, scale))
        assertEquals(scale != 0f, android.animation.ValueAnimator.areAnimatorsEnabled())
    }

    @Test fun frostIsRequestedBeforeFirstFrameWithoutArmingUntilFocusOrDuplicatingOnHandoff() {
        seed()
        val entry = launch<QuickEntryActivity>(startIntent()).get()
        until("launcher forwards") { entry.isFinishing }
        val instance = Robolectric.buildActivity(ArcPanelActivity::class.java,
            shadowOf(entry).nextStartedActivity).setup()
        activities.add(instance)
        val a = instance.get()
        until("panel attached") { a.window.peekDecorView()?.isAttachedToWindow == true }
        instance.windowFocusChanged(false)
        until("tray allocated") { content(a).getChildAt(0) is ArcPanelView }
        val v = content(a).getChildAt(0) as ArcPanelView
        assertEquals(if (BuildConfig.PROBE) 1 else 0, app.traceLines().count { it.endsWith("FROST_REQUEST") })
        draw(content(a))
        clock.idleFor(420,TimeUnit.MILLISECONDS)
        draw(content(a))
        clock.idle()
        assertTrue(v.entranceSettled)
        assertFalse(v.state.active)
        if (BuildConfig.PROBE) {
            val events = app.traceLines().reversed()
            assertTrue(events.indexOfFirst { it.endsWith("FROST_REQUEST") } < events.indexOfFirst { it.contains(" FRAME ") })
        }
        instance.windowFocusChanged(true)
        assertTrue(v.state.active)
        instance.windowFocusChanged(false)
        clock.idleFor(44, TimeUnit.MILLISECONDS)
        instance.windowFocusChanged(true)
        assertTrue(v.state.active)
        assertEquals(if (BuildConfig.PROBE) 1 else 0, app.traceLines().count { it.endsWith("FROST_REQUEST") })
        assertNull(shadowOf(a).nextStartedActivity)
    }

    @Test fun timeoutWithAnimationsDisabledHasNoInvisibleTail() {
        seed()
        val a = panel().get()
        animatorScale(0f)
        clock.idleFor(app.current!!.machine.nextDeadline - now(), TimeUnit.MILLISECONDS)
        assertTrue(a.isFinishing)
        assertNull(app.current)
        assertNull(shadowOf(a).nextStartedActivity)
    }

    @Test fun timeoutRetiresTheSessionBeforeTheTrayLeaves() {
        seed()
        val a = panel().get()
        animatorScale(1f)
        val v = content(a).getChildAt(0) as ArcPanelView
        val machine = v.state
        val remaining = machine.nextDeadline - now()
        assertTrue(remaining > 0)
        clock.idleFor(remaining - 1, TimeUnit.MILLISECONDS)
        assertTrue(machine.active)
        assertTrue("enabled", android.animation.ValueAnimator.areAnimatorsEnabled())
        assertTrue("window", a.foreground && a.hasWindowFocus() && a.unlocked() && v.isAttachedToWindow)
        assertTrue("stable", v.canConfirm)
        clock.idleFor(1, TimeUnit.MILLISECONDS)
        assertNull(app.current)
        assertTrue(machine.expiredWhileIdle)
        assertFalse(v.canConfirm)
        assertFalse("animation ended, alpha=${v.alpha} dx=${v.translationX} accessible=${v.importantForAccessibility}", a.isFinishing)
        touch(v, MotionEvent.ACTION_DOWN, 389f, 326f)
        touch(v, MotionEvent.ACTION_UP, 389f, 326f)
        assertFalse(v.wheel(-1f, now()))
        // Advance one vsync at a time. A single long jump schedules only one display pulse.
        repeat(7) { clock.idleFor(16, TimeUnit.MILLISECONDS) }
        assertTrue("dx=${v.translationX} dy=${v.translationY} alpha=${v.alpha}",
            v.translationX > 0f && v.translationY > v.translationX)
        assertTrue(v.alpha > 0f && v.alpha < 1f)
        assertFalse(a.isFinishing)
        repeat(9) { clock.idleFor(16, TimeUnit.MILLISECONDS) }
        assertTrue(a.isFinishing)
        assertNull(shadowOf(a).nextStartedActivity)
    }

    @Test fun focusInterruptionCutsShortTheDepartingSurface() {
        seed()
        val controller = panel()
        val a = controller.get()
        animatorScale(1f)
        a.cancel()
        assertNull(app.current)
        controller.pause()
        assertTrue(a.isFinishing)
        controller.stop().destroy()
        activities.remove(controller)
        // Retain the same paced frame clock through the next surface's first traversal.
        repeat(2) { clock.idleFor(16, TimeUnit.MILLISECONDS) }
        val next = panel().get()
        clock.idleFor(250, TimeUnit.MILLISECONDS)
        assertTrue(app.current!!.machine.active)
        assertFalse(next.isFinishing)
    }

    @Test fun timeoutAndScreenOffEndTheSession() {
        seed()
        val a = panel().get()
        clock.idleFor(5000,TimeUnit.MILLISECONDS)
        assertTrue(a.isFinishing)
        assertNull(app.current)
        val next = panel().get()
        app.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        clock.idle()
        assertTrue(next.isFinishing)
        assertNull(app.current)
    }

    @Test fun quickFocusReturnKeepsSelectionAndDoesNotReplayTouch() {
        seed()
        val panel = panel()
        val a = panel.get()
        val v = content(a).getChildAt(0)
        assertTrue(turn(a,-1f))
        clock.idleFor(160,TimeUnit.MILLISECONDS)
        draw(v)
        touch(v,MotionEvent.ACTION_DOWN,389f,326f)
        panel.windowFocusChanged(false).pause()
        assertEquals(Phase.HANDOFF,app.current?.machine?.phase)
        clock.idleFor(50,TimeUnit.MILLISECONDS)
        val untrusted = launch<QuickEntryActivity>(startIntent())
        assertTrue(untrusted.get().isFinishing)
        untrusted.pause().stop().destroy()
        activities.remove(untrusted)
        panel.resume().windowFocusChanged(true)
        clock.idleFor(40,TimeUnit.MILLISECONDS)
        touch(v,MotionEvent.ACTION_UP,389f,326f)
        assertEquals(Phase.READY,app.current?.machine?.phase)
        assertEquals(appList[1].component,app.current?.machine?.selected)
        assertNull(shadowOf(a).nextStartedActivity)
        assertTrue(turn(a,-1f))
        assertEquals(appList[2].component,app.current?.machine?.selected)
    }

    @Test fun delayedPauseCannotExtendFirstFocusLoss() {
        seed()
        val panel = panel()
        panel.windowFocusChanged(false)
        clock.idleFor(170,TimeUnit.MILLISECONDS)
        panel.pause()
        clock.idleFor(90,TimeUnit.MILLISECONDS)
        assertTrue(panel.get().isFinishing)
        assertNull(app.current)
        assertNull(shadowOf(panel.get()).nextStartedActivity)
    }

    @Test fun disabledLauncherGoesToRecoverableSettings() {
        seed()
        runBlocking { app.preferences.update(1) { it.copy(enabled = false) } }
        val entry = launch<QuickEntryActivity>(startIntent()).get()
        until("entry opens settings") { entry.isFinishing }
        val next = shadowOf(entry).nextStartedActivity
        assertEquals(QuickLaunchSettingsActivity::class.java.name,next.component?.className)
        assertNull(app.current)
        val settings = launch<QuickLaunchSettingsActivity>(next).get()
        click(settings,"启用快启")
        until("launcher re-enabled") { saved().enabled }
        assertEquals(4,saved().items.size)
    }

    @Test fun lockScreenAndStaleSavedStateCannotOpenPanel() {
        seed()
        val keyguard = shadowOf(app.getSystemService(KeyguardManager::class.java))
        keyguard.setKeyguardLocked(true)
        val entry = launch<QuickEntryActivity>(startIntent()).get()
        assertTrue(entry.isFinishing)
        assertNull(shadowOf(entry).nextStartedActivity)
        keyguard.setKeyguardLocked(false)
        val old = Robolectric.buildActivity(QuickEntryActivity::class.java,startIntent()).create(Bundle())
        assertTrue(old.get().isFinishing)
        assertNull(shadowOf(old.get()).nextStartedActivity)
        old.destroy()
        assertNull(app.current)
    }

    @Test fun obscuredUpOrCancelledGestureNeverCommits() {
        seed()
        val a = panel().get()
        val v = content(a).getChildAt(0)
        for (flag in listOf(MotionEvent.FLAG_WINDOW_IS_OBSCURED,MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED,0)) {
            touch(v,MotionEvent.ACTION_DOWN,389f,326f)
            if (flag == 0) touch(v,MotionEvent.ACTION_CANCEL,389f,326f)
            touch(v,MotionEvent.ACTION_UP,389f,326f,flag)
            assertEquals(Phase.READY,app.current?.machine?.phase)
        }
        assertNull(shadowOf(a).nextStartedActivity)
        clock.idleFor(4100,TimeUnit.MILLISECONDS)
        assertNull(app.current)
    }

    @Test fun continuousDraggingPastHalfCircleAndAcrossCentreDoesNotJump() {
        seed()
        val a = panel().get()
        val v = content(a).getChildAt(0)
        fun at(angle: Float, action: Int = MotionEvent.ACTION_MOVE) =
            touch(v,action,ArcGeometry.x(angle),ArcGeometry.y(angle))
        at(64f, MotionEvent.ACTION_DOWN)
        for (step in 1..8) {
            at(64f - step * 34f)
            assertEquals(step,app.current?.machine?.position)
        }
        touch(v,MotionEvent.ACTION_MOVE,240f,240f)
        at(98f)
        at(98f,MotionEvent.ACTION_UP)
        assertEquals(8,app.current?.machine?.position)
        assertEquals(Phase.READY,app.current?.machine?.phase)
        assertNull(shadowOf(a).nextStartedActivity)
    }

    @Test fun staleConfigurationAfterOpeningInvalidatesTouch() {
        seed()
        val a = panel().get()
        val v = content(a).getChildAt(0)
        runBlocking { app.preferences.update(1) { it.remove(appList[0].component) } }
        touch(v,MotionEvent.ACTION_DOWN,389f,326f)
        touch(v,MotionEvent.ACTION_UP,389f,326f)
        until("reject stale snapshot") { a.isFinishing }
        assertNull(shadowOf(a).nextStartedActivity)
        assertNull(saved().lastLaunched)
    }

    @Test fun probeIsVolatileRedactedAndHasNoStandalonePath() {
        seed()
        val a = panel().get()
        assertTrue(turn(a,-.4f))
        assertTrue(turn(a,-.6f))
        val first = app.traceLines()
        if (BuildConfig.PROBE) {
            assertTrue(first.any { it.contains("ENTRY CREATE") })
            assertTrue(first.any { it.contains("ROTARY") && it.contains("step=true") })
            assertTrue(first.none { it.contains("test.application") || it.contains("计时器") })
        } else assertTrue(first.isEmpty())
        repeat(50) { app.record("DUMMY $it") }
        assertEquals(if (BuildConfig.PROBE) 40 else 0,app.traceLines().size)
    }

    @Test @Config(sdk=[30,34])
    fun pre35StartsManuallyAndDoesNotAssumeSystemIdentity() {
        seed()
        val a = panel().get()
        val next = startIntent().putExtra("reason","single_click_power_key")
            .putExtra("miwear.intent.extra.QUICK_LAUNCH_FROM_POWER_KEY",true)
        val signal = CallerVerifier.inspect(a,next,false)
        assertTrue(signal.quickSingle)
        assertEquals(Caller.UNKNOWN,signal.caller)
        assertFalse(signal.approvedFirmware)
        assertEquals(EntryDecision.NO_IDENTITY,app.current?.machine?.entry(signal,now()))
        assertTrue(turn(a,-1f))
        clock.idleFor(240,TimeUnit.MILLISECONDS)
        val v = content(a).getChildAt(0)
        draw(v)
        touch(v,MotionEvent.ACTION_DOWN,389f,326f)
        touch(v,MotionEvent.ACTION_UP,389f,326f)
        until("older system touch submitted") { a.isFinishing }
        assertEquals(appList[1].component,shadowOf(a).nextStartedActivity.component?.flattenToString())
    }
}
