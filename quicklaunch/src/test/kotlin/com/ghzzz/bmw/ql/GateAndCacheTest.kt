package com.ghzzz.bmw.ql

import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import com.ghzzz.bmw.ql.apps.AppEntry
import com.ghzzz.bmw.ql.domain.Target
import com.ghzzz.bmw.ql.ui.FaceStore
import com.ghzzz.bmw.ql.ui.IconArt
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = QuickLaunchApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GateAndCacheTest {
    private val app get() = RuntimeEnvironment.getApplication() as QuickLaunchApp
    private fun candidate() = Intent.makeMainActivity(ComponentName(app, QuickEntryActivity::class.java))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
        .apply { sourceBounds = Rect(401,302,501,402) }
        .putExtra(LauncherGate.REASON, "single_click_power_key").putExtra(LauncherGate.POWER, true)

    @Test fun protectedPermissionOnlyInProbeAndEntryStillUnique() {
        val pm = app.packageManager
        val c = ComponentName(app, QuickEntryActivity::class.java)
        @Suppress("DEPRECATION")
        val entry = pm.getActivityInfo(c, 0)
        assertEquals(if (BuildConfig.PROBE) LauncherGate.PERMISSION else null, entry.permission)
        assertTrue(entry.exported)
        assertFalse(LauncherGate.check(app))
    }

    @Test fun evenExactExtrasNeverConstituteAnAuthorizedEntry() {
        val a = Robolectric.buildActivity(QuickEntryActivity::class.java, candidate()).get()
        assertNull(LauncherGate.rejection(a, candidate(), false))
        assertEquals("REENTRY", LauncherGate.rejection(a, candidate(), true))
        assertFalse(CallerVerifier.inspect(a, candidate(), false).approvedFirmware)
        assertFalse(CallerVerifier.inspect(a, candidate(), false).protectedPair)
        val bad = listOf(
            candidate().putExtra(Intent.EXTRA_REFERRER_NAME, "android-app://android"),
            candidate().putExtra(Intent.EXTRA_REFERRER, Uri.parse("android-app://android")),
            candidate().putExtra("APP_START_SOURCE", "unknown"),
            candidate().putExtra("target", "name"),
            candidate().setAction("com.xiaomi.miwear.action.KEY_PRE_LAUNCH_CLEANUP"),
            candidate().setPackage("another.package"),
            candidate().setFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            candidate().setType("text/plain"),
            candidate().apply { identifier = "unrelated" },
            candidate().apply { clipData = android.content.ClipData.newPlainText("target", "unexpected") },
            candidate().apply { removeExtra(LauncherGate.REASON) },
            candidate().apply { removeExtra(LauncherGate.POWER) },
            candidate().addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY),
            candidate().setData(Uri.parse("https://example.invalid")),
            candidate().setClass(app, ArcPanelActivity::class.java),
            candidate().apply { sourceBounds = Rect(1,1,10,10) },
            candidate().apply { sourceBounds = null },
            candidate().apply { selector = Intent(Intent.ACTION_VIEW) },
            candidate().addCategory(Intent.CATEGORY_BROWSABLE),
            candidate().putExtra(LauncherGate.POWER, false),
            candidate().putExtra(LauncherGate.POWER, "true"),
            candidate().putExtra(LauncherGate.REASON, "mcu_single_click_power_key"),
            candidate().putExtra(LauncherGate.REASON, "double_click_power_key")
        )
        for (test in bad) assertNotNull(LauncherGate.rejection(a, test, false))
    }

    @Test fun privatePixelCacheValidatesBytesAndTracksInstallVersionAndTheme() {
        val dir = File(app.cacheDir,"test_faces")
        val store = FaceStore(dir)
        val target = Target("test.clock/test.clock.Main", setOf("a".repeat(64)), 101)
        fun key(t: Target = target, version: Long = 99, theme: Int = 3) =
            store.key(AppEntry(t, "Clock", version, { null }), theme)
        val id = key()
        assertFalse(id.contains("clock"))
        assertNotEquals(id, key(target.copy(signers = setOf("b".repeat(64)))))
        assertNotEquals(id, key(target.copy(firstInstallTime = 102)))
        assertNotEquals(id, key(version = 111))
        assertNotEquals(id, key(theme = 4))
        val bmp = Bitmap.createBitmap(112,112, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(0xffde4831.toInt())
        val source = IconArt(bmp,.75f)
        assertNull(store.read(id))
        store.update(mapOf(id to source), setOf(id))
        val saved = checkNotNull(store.read(id))
        assertTrue(bmp.sameAs(saved.bitmap))
        assertEquals(.75f, saved.highlight)
        val file = File(dir,id)
        file.writeBytes(file.readBytes().apply { this[99] = 0 })
        assertNull(store.read(id))
        file.writeBytes(byteArrayOf(1,2))
        assertNull(store.read(id))
        store.update(emptyMap(), emptySet())
        assertFalse(file.exists())
    }
}
