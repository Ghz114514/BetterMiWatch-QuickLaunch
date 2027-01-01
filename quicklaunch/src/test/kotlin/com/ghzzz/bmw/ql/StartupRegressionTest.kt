package com.ghzzz.bmw.ql

import android.app.Activity
import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Intent
import android.os.Looper
import android.os.PowerManager
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.ghzzz.bmw.ql.domain.Phase
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import java.util.concurrent.TimeUnit

/** Reproduces a cold Activity creation, never a hardware key or proof of caller identity. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30, 34, 35], application = QuickLaunchApp::class,
    qualifiers = "zh-rCN-w240dp-h240dp-round-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class StartupRegressionTest {
    private val app get() = RuntimeEnvironment.getApplication() as QuickLaunchApp
    private val clock get() = shadowOf(Looper.getMainLooper())
    private val live = mutableListOf<ActivityController<*>>()

    @Before fun unlock() {
        @Suppress("DEPRECATION")
        shadowOf(app.getSystemService(PowerManager::class.java)).setIsInteractive(true)
        shadowOf(app.getSystemService(KeyguardManager::class.java)).apply {
            setKeyguardLocked(false)
            setIsDeviceLocked(false)
        }
        assertNull(app.current)
    }

    @After fun close() {
        live.asReversed().forEach { runCatching { it.pause().stop().destroy() } }
        app.disk.cancel()
    }

    private fun await(label: String, condition: () -> Boolean) {
        repeat(220) {
            clock.idleFor(5, TimeUnit.MILLISECONDS)
            if (condition()) return
            Thread.sleep(6)
        }
        fail("No $label, phase=${app.current?.machine?.phase}, trace=${app.traceLines()}")
    }

    private fun View.label(text: String): TextView? {
        if (this is TextView && this.text.toString() == text) return this
        if (this is ViewGroup) for (i in 0 until childCount) {
            getChildAt(i).label(text)?.let { return it }
        }
        return null
    }

    private fun body(a: Activity) = a.findViewById<ViewGroup>(android.R.id.content)

    @Test fun launcherColdStartShowsWorkingPicker() = firstRun(false)

    @Test fun quickKeyShapedColdStartShowsWorkingPicker() = firstRun(true)

    private fun firstRun(single: Boolean) {
        val launch = Intent.makeMainActivity(ComponentName(app, QuickEntryActivity::class.java))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (single) launch.putExtra("reason", "single_click_power_key")
            .putExtra("miwear.intent.extra.QUICK_LAUNCH_FROM_POWER_KEY", true)

        // Do not touch the decor, find a view or call setup() before exercising onCreate.
        // The affected Android 15 build died here, before the route or window attachment.
        val entry = Robolectric.buildActivity(QuickEntryActivity::class.java, launch).create()
        live.add(entry)
        assertFalse(entry.get().isFinishing)
        assertNull(shadowOf(entry.get()).nextStartedActivity)
        entry.start().postCreate(null).resume().visible().topActivityResumed(true).windowFocusChanged(true)
        await("entry handoff") { entry.get().isFinishing }
        val next = checkNotNull(shadowOf(entry.get()).nextStartedActivity)
        assertEquals(ComponentName(app, ArcPanelActivity::class.java), next.component)
        assertNull(shadowOf(entry.get()).nextStartedActivity)
        entry.pause().stop().destroy()
        live.remove(entry)

        val panel = Robolectric.buildActivity(ArcPanelActivity::class.java, next).setup().windowFocusChanged(true)
        live.add(panel)
        val a = panel.get()
        await("empty state") { app.current?.machine?.phase == Phase.EMPTY && body(a).label("添加应用") != null }
        val size = View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY)
        val content = body(a)
        content.measure(size, size)
        content.layout(0, 0, 480, 480)
        val add = checkNotNull(content.label("添加应用"))
        assertTrue(add.isShown && add.isEnabled && add.width > 0 && add.height > 0)
        assertFalse(a.isFinishing)
        assertNull(shadowOf(a).nextStartedActivity)
        assertTrue(add.performClick())
        val settings = checkNotNull(shadowOf(a).nextStartedActivity)
        assertEquals(ComponentName(app, QuickLaunchSettingsActivity::class.java), settings.component)
        assertNull(app.current)
        val picker = Robolectric.buildActivity(QuickLaunchSettingsActivity::class.java, settings)
            .setup().windowFocusChanged(true)
        live.add(picker)
        await("picker") { body(picker.get()).label("选择应用")?.isShown == true }
        assertFalse(picker.get().isFinishing)
        assertNull(shadowOf(picker.get()).nextStartedActivity)
    }
}
