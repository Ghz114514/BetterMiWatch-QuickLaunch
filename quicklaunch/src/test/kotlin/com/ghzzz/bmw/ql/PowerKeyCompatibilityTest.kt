package com.ghzzz.bmw.ql

import android.content.ComponentName
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PermissionInfo
import android.content.pm.Signature
import android.provider.Settings
import com.ghzzz.bmw.ql.domain.Caller
import com.ghzzz.bmw.ql.domain.EntryDecision
import com.ghzzz.bmw.ql.domain.EntrySignal
import com.ghzzz.bmw.ql.domain.PanelSession
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBuild

/**
 * Local PackageManager and Settings fixtures only. No caller override, real system
 * grants, activity invocations or device settings writes. A passing check by
 * itself never authorizes an app launch.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = QuickLaunchApp::class)
@Suppress("DEPRECATION")
class PowerKeyCompatibilityTest {
    private val app get() = RuntimeEnvironment.getApplication() as QuickLaunchApp
    private val pm get() = shadowOf(app.packageManager)
    private val entry get() = ComponentName(app, QuickEntryActivity::class.java)
    private val homes = listOf(196 to 601003, 202 to 601008)

    @After fun stop() { app.disk.cancel() }

    private fun bind(pkg: String? = app.packageName, component: String? = entry.flattenToString()) {
        Settings.Global.putString(app.contentResolver, "single_press_on_power_target_package", pkg)
        Settings.Global.putString(app.contentResolver, "single_press_on_power_target_activity", component)
    }

    private fun fixture(ota: Int, code: Int, system: Boolean = true, signed: Boolean = true,
                        holder: Boolean = true, owner: String = LauncherGate.HOME,
                        level: Int = PermissionInfo.PROTECTION_SIGNATURE,
                        active: Boolean = true, suspended: Boolean = false) {
        ShadowBuild.setDevice("grasslte")
        ShadowBuild.setVersionIncremental("OS4.0.$ota.0.VOFAECNXM")
        // Opaque test identifiers, never an OEM certificate or platform key.
        fun pkg(id: String, signer: Int) = PackageInfo().apply {
            packageName = id
            applicationInfo = ApplicationInfo().apply {
                packageName = id
                enabled = active || id == "android"
                flags = if (system || id == "android") ApplicationInfo.FLAG_SYSTEM else 0
                if (suspended && id == LauncherGate.HOME) flags = flags or ApplicationInfo.FLAG_SUSPENDED
            }
            signatures = arrayOf(Signature(byteArrayOf(signer.toByte())))
        }
        pm.installPackage(pkg("android", 1))
        pm.installPackage(pkg(LauncherGate.HOME, if (signed) 1 else 2).apply {
            longVersionCode = code.toLong()
            requestedPermissions = if (holder) arrayOf(LauncherGate.PERMISSION) else emptyArray()
            requestedPermissionsFlags = if (holder) intArrayOf(PackageInfo.REQUESTED_PERMISSION_GRANTED) else intArrayOf()
        })
        pm.addPermissionInfo(PermissionInfo().apply {
            name = LauncherGate.PERMISSION
            packageName = owner
            protectionLevel = level
        })
        bind()
    }

    private fun checkGate(expected: Boolean, reason: String) {
        val actual = LauncherGate.check(app)
        assertEquals("$reason: " + app.traceLines().firstOrNull(), BuildConfig.PROBE && expected, actual)
        if (BuildConfig.PROBE) assertTrue(app.traceLines().first(), app.traceLines().first().endsWith("HOME_GATE $reason"))
        else assertTrue(app.traceLines().isEmpty())
    }

    private fun stock(ota: Int, code: Int) {
        fixture(ota, code)
        val home = app.packageManager.getPackageInfo(LauncherGate.HOME, 0)
        assertEquals(code.toLong(), home.longVersionCode)
        assertTrue(requireNotNull(home.applicationInfo).flags and ApplicationInfo.FLAG_SYSTEM != 0)
        checkGate(true, "OK")
    }

    @Test fun stock196FullBinding() = stock(196, 601003)
    @Test fun stock202FullBinding() = stock(202, 601008)

    @Test fun systemRepairWritesTheSameComponentInShortForm() {
        for ((ota, code) in homes) {
            fixture(ota, code)
            bind(component = entry.flattenToShortString())
            assertEquals(entry, ComponentName.unflattenFromString(entry.flattenToShortString()))
            assertTrue(LauncherGate.bound(app))
            checkGate(true, "OK")
        }
    }

    @Test fun packageAndComponentMustBothMatchAtEachCheck() {
        for ((ota, code) in homes) {
            fixture(ota, code)
            checkGate(true, "OK")
            for (other in listOf(null, "", "none", "other.app", app.packageName + " ")) {
                bind(pkg = other)
                assertFalse(LauncherGate.bound(app))
                checkGate(false, "MAPPING")
            }
            for (other in listOf(null, "", "none", entry.className, app.packageName,
                "other.app/" + entry.className, entry.flattenToShortString() + "Extra",
                entry.flattenToString() + " ", app.packageName + "/QuickEntryActivity",
                ComponentName(app, ArcPanelActivity::class.java).flattenToString(),
                ComponentName(app, QuickLaunchSettingsActivity::class.java).flattenToShortString())) {
                bind(component = other)
                assertFalse(LauncherGate.bound(app))
                checkGate(false, "MAPPING")
            }
            bind()
            checkGate(true, "OK")
        }
    }

    @Test fun aVersionCannotReplaceAnyOfTheOwnerChecks() {
        for ((ota, code) in homes) {
            fixture(ota, code, system = false)
            checkGate(false, "HOME")
            fixture(ota, code, signed = false)
            checkGate(false, "SIGNER")
            fixture(ota, code, holder = false)
            checkGate(false, "HOLDER")
            fixture(ota, code, owner = "another.package")
            checkGate(false, "OWNER")
            fixture(ota, code, level = PermissionInfo.PROTECTION_NORMAL)
            checkGate(false, "OWNER")
            fixture(ota, code, level = PermissionInfo.PROTECTION_SIGNATURE or PermissionInfo.PROTECTION_FLAG_PRIVILEGED)
            checkGate(false, "OWNER")
        }
    }

    @Test fun entryPermissionAndVisibilityAreMandatoryOnRecheck() {
        fixture(202, 601008)
        checkGate(true, "OK")
        val original = app.packageManager.getActivityInfo(entry, 0)
        for (bad in listOf(
            ActivityInfo(original).apply { permission = null },
            ActivityInfo(original).apply { permission = "another.permission" },
            ActivityInfo(original).apply { exported = false }
        )) {
            pm.addOrUpdateActivity(bad)
            checkGate(false, "ENTRY")
        }
    }

    @Test fun newBuildNumbersCannotGrantOrRevokeTheSameCapabilities() {
        fixture(999, 700001)
        checkGate(true, "OK")
        fixture(999, 700001, signed = false)
        checkGate(false, "SIGNER")
        fixture(202, 601008)
        ShadowBuild.setDevice("other")
        assertFalse(LauncherGate.check(app))
    }

    @Test fun inactiveHomeCannotAuthorizeEvenIfItsSignatureMatches() {
        fixture(202, 601008, active = false)
        assertFalse(LauncherGate.check(app))
        fixture(202, 601008, suspended = true)
        assertFalse(LauncherGate.check(app))
    }

    @Test fun settledSelectionNeedsFreshCapabilitiesAndCanOnlyBeConsumedOnce() {
        // Exercise the domain handoff with a model of two restricted deliveries.
        // The input is a domain value, never broadcast or passed to any Activity.
        for ((ota, code) in homes) for (change in listOf("none", "mapping", "signer", "grant")) {
            fixture(ota, code)
            val ready = LauncherGate.check(app)
            val session = PanelSession(11, 0)
            assertTrue(session.attach(1))
            session.loaded(listOf("clock", "calendar", "timer"), 4000, true, 3)
            session.onFrame(8)
            session.focused(10)
            assertTrue(session.moveTo(1, 410))
            session.loseFocus(1410, settled = true)
            val decision = session.entry(EntrySignal(true, Caller.UNKNOWN, ready, ready), 1460)
            if (!BuildConfig.PROBE) {
                assertEquals(EntryDecision.NO_IDENTITY, decision)
                assertNull(session.focused(1540))
                continue
            }
            assertEquals(EntryDecision.ACCEPTED, decision)
            val token = requireNotNull(session.focused(1540))
            assertTrue(token.viaKey)
            assertEquals("calendar", token.component)
            when (change) {
                "mapping" -> bind(component = ComponentName(app, ArcPanelActivity::class.java).flattenToString())
                "signer" -> fixture(ota, code, signed = false)
                "grant" -> fixture(ota, code, holder = false)
            }
            assertEquals(change, change == "none", session.consume(token, LauncherGate.check(app), 1550))
            assertFalse(session.consume(token, true, 1551))
        }
    }
}
