package com.ghzzz.bmw.ql

import android.app.Application
import android.content.ClipData
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.Signature
import android.net.Uri
import android.os.Bundle
import android.os.ResultReceiver
import android.view.MotionEvent
import com.ghzzz.bmw.ql.domain.*
import com.ghzzz.bmw.ql.domain.Target
import com.ghzzz.bmw.ql.identity.Caller
import com.ghzzz.bmw.ql.nativeprefs.AttachGuard
import com.ghzzz.bmw.ql.nativeprefs.PackageTrust
import com.ghzzz.bmw.ql.nativeprefs.QuickWire
import com.ghzzz.bmw.ql.nativeprefs.QuickWire.State
import com.ghzzz.bmw.ql.nativeprefs.QuickWire.Toggle
import com.ghzzz.bmw.ql.storage.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBuild
import java.io.File
import java.security.MessageDigest

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class NativeSettingsTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val target = Target("example/example.Main", setOf("a".repeat(64)), 3456L)
    private val base = QuickConfig(items = listOf(target), startPolicy = StartPolicy.POSITION,
        preferred = target.component, material = Glass.CLASSIC, confirmMode = ConfirmMode.TOUCH, idleMs = 6000L)
    private val receiver = ResultReceiver(null)
    private fun intent(toggle: Toggle? = Toggle.ENABLED, cfg: QuickConfig = base) =
        QuickWire.request(QuickWire.APP, receiver, toggle, cfg.forSettingsHost())
    private fun parse(i: Intent) = QuickWire.parse(i, QuickWire.APP)
    private fun decision(toggle: Toggle?, cfg: QuickConfig) = requireNotNull(parse(intent(toggle, cfg)))

    @Test fun otaLabelNeitherAuthorizesNorBlocksTheSameDevice() {
        ShadowBuild.setDevice("grasslte")
        for (label in listOf("OS4.0.196.0.VOFAECNXM", "OS4.0.202.0.VOFAECNXM", "future", "")) {
            ShadowBuild.setVersionIncremental(label)
            assertTrue(Caller.platform())
            assertTrue(LauncherGate.matchesVersion())
            assertFalse(Caller.allowed(app.packageManager, 2000))
            assertFalse(runCatching { Caller.allowed(app.packageManager, 1000) }.getOrDefault(false))
        }
        ShadowBuild.setDevice("grass")
        assertFalse(Caller.platform())
        assertFalse(LauncherGate.matchesVersion())
    }

    @Test @Config(sdk = [34]) fun oldSdkCannotBeEnabledByAnOtaLabel() {
        ShadowBuild.setDevice("grasslte")
        ShadowBuild.setVersionIncremental("OS4.0.202.0.VOFAECNXM")
        assertFalse(Caller.platform())
        assertFalse(LauncherGate.matchesVersion())
    }

    @Test @Config(application = QuickLaunchApp::class)
    fun matchingDeviceWithoutTheSignedLauncherAndBindingIsStillTouchOnly() {
        ShadowBuild.setDevice("grasslte")
        ShadowBuild.setVersionIncremental("OS4.0.202.0.VOFAECNXM")
        assertTrue(LauncherGate.matchesVersion())
        assertFalse(LauncherGate.check(app as QuickLaunchApp))
    }

    @Test fun onlyTheStockSettingsApplicationInItsPrimaryProcessMayAttach() {
        fun host() = ApplicationInfo().apply {
            uid = 1000; enabled = true
            packageName = Caller.PKG; processName = Caller.PKG
            flags = ApplicationInfo.FLAG_SYSTEM
            minSdkVersion = 35; targetSdkVersion = 30
        }
        assertTrue(Caller.systemApp(host(),1000))
        assertFalse(Caller.systemApp(null,1000))
        assertFalse(Caller.systemApp(host(),101000))
        for (bad in listOf(host().apply { uid = 2000 },host().apply { flags = 0 },
            host().apply { enabled = false },host().apply { packageName = "android" },
            host().apply { processName += ":worker" },host().apply { minSdkVersion = 30 },
            host().apply { targetSdkVersion = 35 },host().apply { flags = flags or ApplicationInfo.FLAG_SUSPENDED },
            host().apply { flags = flags or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP })) {
            assertFalse(Caller.systemApp(bad,1000))
        }
    }

    @Test fun signerRequiresOneExactCurrentDigest() {
        val data = byteArrayOf(1, 2, 3)
        val sig = Signature(data)
        val digest = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
        assertTrue(PackageTrust.signer(arrayOf(sig),digest))
        assertFalse(PackageTrust.signer(arrayOf(sig),PackageTrust.SIGNER))
        assertFalse(PackageTrust.signer(arrayOf(sig,sig),digest))
        assertFalse(PackageTrust.signer(emptyArray(),digest))
        assertFalse(PackageTrust.signer(null,digest))
    }

    open class Exact { fun onCreatePreferences(b: Bundle?, key: String?) = Unit }
    class Inherited : Exact()
    class WrongReturn { fun onCreatePreferences(b: Bundle?, key: String?) = 1 }
    open class Overridable { open fun onCreatePreferences(b: Bundle?, key: String?) = Unit }
    @Test fun attachRequiresExactFinalMethodAndIsRetryableOnlyOnFailure() {
        val g = AttachGuard()
        var count = 0
        val accept = AttachGuard.After { count++ }
        fun install(type: Class<*>, first: Boolean = true, process: String = Caller.PKG,
                    op: AttachGuard.After = accept) =
            g.install(Caller.PKG,Caller.PKG,process,first,type.classLoader,type.name,op)
        assertFalse(install(Exact::class.java, false))
        assertFalse(install(Exact::class.java, process = "android"))
        assertFalse(install(Inherited::class.java))
        assertFalse(install(WrongReturn::class.java))
        assertFalse(install(Overridable::class.java))
        assertFalse(install(Exact::class.java, op = AttachGuard.After { throw LinkageError() }))
        assertTrue(install(Exact::class.java))
        assertFalse(install(Exact::class.java))
        assertEquals(1,count)
    }

    @Test fun readOnlyAndWriteEnvelopesAreDistinctAndStrictlyTyped() {
        assertNull(decision(null,base).toggle)
        for (id in Toggle.entries) {
            val r = decision(id,base)
            assertEquals(id,r.toggle)
            assertEquals(base.revision,r.revision)
            assertTrue(r.matches(base))
        }
        val bad = listOf(
            intent(null).putExtra(QuickWire.EXPECTED,true),intent(null).putExtra(QuickWire.REV,0L),
            intent().putExtra("target","bogus"),intent().putExtra(QuickWire.OP,"quick_launch"),
            intent().putExtra(QuickWire.OP,"ENABLED"),intent().putExtra(QuickWire.OP,"items"),
            intent().putExtra(QuickWire.OP,42),intent().putExtra(QuickWire.REV,-1L),
            intent().putExtra(QuickWire.REV,1),intent().putExtra(QuickWire.EXPECTED,"false"),
            intent().putExtra(QuickWire.REPLY,"oops"),intent().apply { removeExtra(QuickWire.EXPECTED) },
            intent().apply { removeExtra(QuickWire.REPLY) },intent().apply { removeExtra(QuickWire.REV) },
            intent().apply { removeExtra(QuickWire.OP) },intent().putExtra("desired",false),
            intent().putExtra(QuickWire.REPLY,object : ResultReceiver(null){})
        )
        bad.forEach { assertNull(parse(it)) }
    }

    @Test fun noNestedRoutingGrantFlagsOrCallerSubstitution() {
        val bad = listOf(intent().setAction("bad"),intent().setPackage(QuickWire.APP),
            intent().setClassName(QuickWire.APP,QuickWire.APP+".QuickLaunchSettingsActivity"),
            intent().setData(Uri.parse("content://test")),intent().setType("text/plain"),
            intent().addCategory(Intent.CATEGORY_DEFAULT),intent().setIdentifier("unexpected"),
            intent().apply { clipData = ClipData.newPlainText("x","test") },
            intent().apply { selector = Intent(Intent.ACTION_VIEW) },
            intent().addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),intent().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            intent().putExtra(Intent.EXTRA_REFERRER_NAME, Caller.PKG))
        bad.forEach { assertNull(parse(it)) }
        assertNull(QuickWire.parse(intent(),Caller.PKG))
    }

    @Test fun noPrivateDataOrDefaultValuesInReadback() {
        val bundle = base.forSettingsHost().encode()
        assertEquals(setOf("enabled","reversed","haptics","revision"),bundle.keySet())
        val decoded = State.decode(bundle)
        for (id in Toggle.entries) {
            assertEquals(base.forSettingsHost().value(id),decoded.value(id))
            assertNull(State.decode(Bundle(bundle).apply { remove(id.id) }))
            assertNull(State.decode(Bundle(bundle).apply { putInt(id.id,0) }))
        }
        assertNull(State.decode(Bundle(bundle).apply { putString("items","") }))
        assertNull(State.decode(Bundle(bundle).apply { putLong("revision",-1) }))
        assertNull(State.decode(Bundle(bundle).apply { putInt("revision",1) }))
    }

    @Test fun obscuredTouchesNeverConfirmEvenIfTheOverlayGoesAway() {
        for (flags in listOf(MotionEvent.FLAG_WINDOW_IS_OBSCURED, MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED)) {
            val input = ReviewTouches()
            assertEquals(ReviewTouches.Action.DROP,input.check(MotionEvent.ACTION_DOWN,flags))
            assertEquals(ReviewTouches.Action.DROP,input.check(MotionEvent.ACTION_MOVE,0))
            assertEquals(ReviewTouches.Action.DROP,input.check(MotionEvent.ACTION_UP,0))
            assertEquals(ReviewTouches.Action.PASS,input.check(MotionEvent.ACTION_DOWN,0))
            assertEquals(ReviewTouches.Action.PASS,input.check(MotionEvent.ACTION_UP,0))
        }
    }

    @Test fun newlyCoveredGestureCancelsTheChildAndRequiresAFreshDown() {
        val input = ReviewTouches()
        for (action in listOf(MotionEvent.ACTION_MOVE,MotionEvent.ACTION_UP,MotionEvent.ACTION_POINTER_DOWN)) {
            assertEquals(ReviewTouches.Action.PASS,input.check(MotionEvent.ACTION_DOWN,0))
            assertEquals(ReviewTouches.Action.CANCEL,input.check(action,MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED))
            assertEquals(ReviewTouches.Action.DROP,input.check(MotionEvent.ACTION_UP,0))
        }
    }

    private fun store(test: suspend (ConfigRepository) -> Unit) = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try { test(ConfigRepository(app,scope)) }
        finally { scope.coroutineContext.job.cancelAndJoin() }
    }

    @Test fun eachReviewedSwitchMutatesOnlyItsRealFieldAndIncrementsOnce() = store { repo ->
        var c = repo.update(0) { base }
        for (id in Toggle.entries) repeat(2) {
            val request = decision(id,c)
            val next = when (id) {
                Toggle.ENABLED -> c.copy(enabled = !c.enabled)
                Toggle.REVERSED -> c.copy(crownReversed = !c.crownReversed)
                Toggle.HAPTICS -> c.copy(haptics = !c.haptics)
            }.copy(revision = c.revision+1)
            val updated = repo.applyReviewed(request,c)
            assertEquals(next,updated)
            assertEquals(Snapshot.Valid(next),repo.read())
            assertTrue(runCatching { repo.applyReviewed(request,c) }.exceptionOrNull() is RevisionConflict)
            c = next
        }
        assertEquals(base.copy(revision = c.revision),c)
    }

    @Test fun readConsentAndIncorrectOldValueCannotMutate() = store { repo ->
        val c = repo.update(0) { base }
        val wrong = decision(Toggle.ENABLED,c.copy(enabled = !c.enabled))
        for (request in listOf(decision(null,c),wrong,decision(Toggle.HAPTICS,c.copy(revision=0)))) {
            assertTrue(runCatching { repo.applyReviewed(request,c) }.exceptionOrNull() is RevisionConflict)
        }
        assertEquals(Snapshot.Valid(c),repo.read())
    }

    @Test fun concurrentEditHistoryOrSameRevisionSubstitutionCannotOverwrite() = store { repo ->
        val c = repo.update(0) { base }
        val r = decision(Toggle.REVERSED,c)
        val fake = c.copy(items=emptyList(),preferred=null)
        assertTrue(runCatching { repo.applyReviewed(r,fake) }.exceptionOrNull() is RevisionConflict)
        val edited = repo.updateSettings(c) { it.copy(idleMs=10000) }
        assertTrue(runCatching { repo.applyReviewed(r,c) }.exceptionOrNull() is RevisionConflict)
        val shown = decision(Toggle.REVERSED,edited)
        repo.rememberSelection(target)
        assertTrue(runCatching { repo.applyReviewed(shown,edited) }.exceptionOrNull() is RevisionConflict)
        assertEquals(Snapshot.Valid(edited.copy(revision=edited.revision+1,lastSelected=target.component)),repo.read())
    }

    @Test fun damagedOrNewerConfigurationStaysByteIdentical() {
        val file = File(app.filesDir,"datastore/quick_launch.v1.json")
        file.parentFile!!.mkdirs()
        for (raw in listOf("{bad", """{"schema":9}""")) {
            file.writeText(raw)
            store { repo ->
                assertFalse(repo.read() is Snapshot.Valid)
                assertTrue(runCatching { repo.applyReviewed(decision(Toggle.ENABLED,base),base) }.isFailure)
            }
            assertEquals(raw,file.readText())
        }
    }
}
