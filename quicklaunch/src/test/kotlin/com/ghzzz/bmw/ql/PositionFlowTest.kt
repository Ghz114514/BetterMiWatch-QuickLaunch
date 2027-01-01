package com.ghzzz.bmw.ql

import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.*
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.*
import com.ghzzz.bmw.ql.domain.ArcGeometry
import com.ghzzz.bmw.ql.domain.Phase
import com.ghzzz.bmw.ql.domain.StartPolicy
import com.ghzzz.bmw.ql.domain.Target
import com.ghzzz.bmw.ql.storage.Snapshot
import com.ghzzz.bmw.ql.ui.ArcPanelView
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.*
import java.util.concurrent.TimeUnit

/** POSITION follows the tray's last resting place, independently of the last submitted intent. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = QuickLaunchApp::class, qualifiers = "zh-rCN-w240dp-h240dp-round-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class PositionFlowTest {
    private val app get() = RuntimeEnvironment.getApplication() as QuickLaunchApp
    private val clock get() = shadowOf(Looper.getMainLooper())
    private lateinit var items: List<Target>
    private lateinit var panel: ActivityController<ArcPanelActivity>
    private val activity get() = panel.get()
    private val content get() = activity.findViewById<ViewGroup>(android.R.id.content)
    private val tray get() = content.getChildAt(0) as ArcPanelView
    private fun saved() = runBlocking { (app.preferences.read() as Snapshot.Valid).value }

    @Before fun seed() {
        @Suppress("DEPRECATION")
        shadowOf(app.getSystemService(PowerManager::class.java)).setIsInteractive(true)
        shadowOf(app.getSystemService(KeyguardManager::class.java)).apply {
            setKeyguardLocked(false)
            setIsDeviceLocked(false)
        }
        val pm = shadowOf(app.packageManager)
        repeat(4) { n ->
            val pkg = "test.position$n"
            val component = ComponentName(pkg, "$pkg.Main")
            val info = ApplicationInfo().apply {
                packageName = pkg; name = pkg; uid = 15000 + n; enabled = true; targetSdkVersion = 35
            }
            pm.installPackage(PackageInfo().apply {
                packageName = pkg; applicationInfo = info; firstInstallTime = 1000L; lastUpdateTime = 2000L
                signingInfo = SigningInfo().also {
                    shadowOf(it).setSignatures(arrayOf(Signature(byteArrayOf(0x31, n.toByte()))))
                }
            })
            pm.addOrUpdateActivity(ActivityInfo().apply {
                packageName = pkg; applicationInfo = info; name = component.className
                enabled = true; exported = true; nonLocalizedLabel = "测试$n"
            })
            pm.addIntentFilterForActivity(component, IntentFilter(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
            })
            pm.addActivityIcon(component, ColorDrawable(Color.BLUE))
        }
        items = app.apps.all().map { it.target }.filter { it.packageName.startsWith("test.position") }
            .sortedBy { it.component }
        assertEquals(4, items.size)
        runBlocking { app.preferences.update(0) { it.copy(items = items, startPolicy = StartPolicy.POSITION) } }
    }

    @After fun stop() {
        if (::panel.isInitialized && !activity.isDestroyed) panel.pause().stop().destroy()
        app.disk.cancel()
    }

    private fun await(label: String, ready: () -> Boolean) {
        repeat(220) {
            clock.idleFor(5, TimeUnit.MILLISECONDS)
            if (ready()) return
            Thread.sleep(6)
        }
        fail("Timed out waiting for $label, phase=${app.current?.machine?.phase}, trace=${app.traceLines()}")
    }

    private fun draw() {
        val size = View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY)
        content.measure(size, size)
        content.layout(0, 0, 480, 480)
        content.draw(Canvas(Bitmap.createBitmap(480, 480, Bitmap.Config.ARGB_8888)))
    }

    private fun open(expected: Int) {
        if (::panel.isInitialized) panel.pause().stop().destroy()
        val intent = Intent.makeMainActivity(ComponentName(app, QuickEntryActivity::class.java))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val entry = Robolectric.buildActivity(QuickEntryActivity::class.java, intent).setup().windowFocusChanged(true)
        await("forwarded entry") { entry.get().isFinishing }
        val next = checkNotNull(shadowOf(entry.get()).nextStartedActivity)
        assertEquals(ComponentName(app, ArcPanelActivity::class.java), next.component)
        entry.pause().stop().destroy()
        panel = Robolectric.buildActivity(ArcPanelActivity::class.java, next).setup().windowFocusChanged(true)
        await("tray") { content.getChildAt(0) is ArcPanelView }
        draw()
        clock.idleFor(180, TimeUnit.MILLISECONDS)
        draw()
        await("focus") { tray.state.phase == Phase.READY }
        clock.idleFor(420, TimeUnit.MILLISECONDS)
        draw()
        assertEquals(items[expected].component, tray.state.selected)
        assertEquals(items[expected].component, tray.tray.faces.first().id)
    }

    private fun turn() {
        val t = SystemClock.uptimeMillis()
        val coords = MotionEvent.PointerCoords().apply { setAxisValue(MotionEvent.AXIS_SCROLL, -1f) }
        val event = MotionEvent.obtain(t, t, MotionEvent.ACTION_SCROLL, 1,
            arrayOf(MotionEvent.PointerProperties().apply { id = 0 }), arrayOf(coords),
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_ROTARY_ENCODER, 0)
        try { assertTrue(activity.dispatchGenericMotionEvent(event)) } finally { event.recycle() }
    }

    private fun gesture(vararg slots: Int) {
        val down = SystemClock.uptimeMillis()
        for (i in slots.indices) {
            val action = when (i) {
                0 -> MotionEvent.ACTION_DOWN
                slots.lastIndex -> MotionEvent.ACTION_UP
                else -> MotionEvent.ACTION_MOVE
            }
            val angle = ArcGeometry.FIRST + slots[i] * ArcGeometry.STEP
            val x = if (slots[i] < 0) 240f else ArcGeometry.x(angle)
            val y = if (slots[i] < 0) 240f else ArcGeometry.y(angle)
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try { assertTrue(tray.dispatchTouchEvent(event)) } finally { event.recycle() }
            if (i < slots.lastIndex) clock.idleFor(16, TimeUnit.MILLISECONDS)
        }
    }

    private fun dismiss() {
        gesture(-1, -1)
        await("blank tap closes tray") { activity.isFinishing }
        assertNull(app.current)
        assertNull(shadowOf(activity).nextStartedActivity)
    }

    private fun tapAndVerify(slot: Int, expected: Int) {
        gesture(slot, slot)
        await("target submitted") { activity.isFinishing }
        val intent = checkNotNull(shadowOf(activity).nextStartedActivity)
        assertEquals(Intent.ACTION_MAIN, intent.action)
        assertEquals(items[expected].component, intent.component?.flattenToString())
        assertNull(shadowOf(activity).nextStartedActivity)
        await("launch history") { saved().lastLaunched == items[expected].component }
    }

    @Test fun crownStepSurvivesImmediateDismissAndReopen() {
        open(0)
        turn()
        assertEquals(items[1].component, tray.state.selected)
        dismiss() // Before the 180 ms settling delay.
        await("last completed step") { saved().lastSelected == items[1].component }
        assertNull(saved().lastLaunched)
        open(1)
    }

    @Test fun repeatedDetentsOnlyPersistTheLastRestingSlot() {
        open(0)
        val before = saved().revision
        repeat(11) {
            turn()
            clock.idleFor(225, TimeUnit.MILLISECONDS)
            draw()
            assertEquals(items[(it + 1) % items.size].component, tray.state.selected)
        }
        assertEquals(before, saved().revision)
        clock.idleFor(200, TimeUnit.MILLISECONDS)
        await("one position commit") { saved().lastSelected == items[3].component }
        assertEquals(before + 1, saved().revision)
        dismiss()
        open(3)
        assertEquals(before + 1, saved().revision)
    }

    @Test fun dragPersistsItsRestingSlotAndNeverLaunches() {
        open(0)
        gesture(2, 1, 0, 0)
        assertEquals(Phase.READY, tray.state.phase)
        assertEquals(items[2].component, tray.state.selected)
        await("drag settled while panel is open") { saved().lastSelected == items[2].component }
        assertFalse(activity.isFinishing)
        dismiss()
        open(2)
        assertNull(saved().lastLaunched)
    }

    @Test fun tappingNeighborChangesLaunchHistoryButNotRestingSlot() {
        runBlocking { app.preferences.rememberSelection(items[1]) }
        open(1)
        tapAndVerify(1, 2)
        assertEquals(items[1].component, saved().lastSelected)
        open(1)
        assertEquals(items[2].component, saved().lastLaunched)
    }

    @Test fun historyWritesDuringOpenDoNotInvalidateAValidTarget() {
        open(0)
        val before = saved()
        turn()
        clock.idleFor(420, TimeUnit.MILLISECONDS)
        draw()
        await("wheel settled before tap") { saved().lastSelected == items[1].component }
        runBlocking { app.preferences.remember(items[3]) }
        val changed = saved()
        assertTrue(changed.revision > before.revision)
        assertEquals(items[3].component, changed.lastLaunched)
        tapAndVerify(0, 1)
        assertEquals(items[1].component, saved().lastSelected)
    }
}
