package com.ghzzz.bmw.ql.nativeprefs

import android.content.pm.ApplicationInfo
import com.ghzzz.bmw.ql.identity.Caller
import com.xiaomi.miwear.settings.MainSettingsActivity.MainSettingsFragment
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModuleInterface
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBuild
import org.robolectric.shadows.ShadowProcess

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class ModernQuickHookTest {
    private val bindings = mutableListOf<Pair<Method, XposedInterface.Hooker>>()
    private var failResume = false

    private inline fun <reified T> fake(crossinline f: (String, Array<out Any?>) -> Any?): T =
        Proxy.newProxyInstance(javaClass.classLoader, arrayOf(T::class.java)) { _, method, args ->
            f(method.name, args ?: emptyArray())
        } as T

    private fun builder(method: Method): XposedInterface.HookBuilder {
        if (failResume && method.name == "onResume") error("optional")
        lateinit var self: XposedInterface.HookBuilder
        self = fake { op, args ->
            when (op) {
                "setExceptionMode" -> { assertEquals(XposedInterface.ExceptionMode.PROTECTIVE,args[0]); self }
                "intercept" -> { bindings += method to args[0] as XposedInterface.Hooker; fake<XposedInterface.HookHandle> { _, _ -> null } }
                else -> error(op)
            }
        }
        return self
    }

    private fun module(process: String = Caller.PKG): QuickSettingsHook {
        val m = QuickSettingsHook()
        m.attachFramework(fake<XposedInterface> { op,args -> when(op) {
            "hook" -> builder(args[0] as Method)
            "log" -> null
            else -> error(op)
        } }) {}
        m.onModuleLoaded(fake<XposedModuleInterface.ModuleLoadedParam> { op,_ -> when(op) {
            "getProcessName" -> process
            "isSystemServer" -> false
            else -> error(op)
        } })
        return m
    }

    private fun param(first: Boolean = true, pkg: String = Caller.PKG) =
        fake<XposedModuleInterface.PackageReadyParam> { op,_ -> when(op) {
            "getPackageName" -> pkg
            "getClassLoader" -> javaClass.classLoader
            "isFirstPackage" -> first
            "getApplicationInfo" -> ApplicationInfo().apply {
                packageName = pkg; processName = pkg; uid = 1000; enabled = true
                flags = ApplicationInfo.FLAG_SYSTEM; minSdkVersion = 35; targetSdkVersion = 30
            }
            else -> error(op)
        } }

    @Test fun modernReadyIsScopedAndBindsOnlyOnce() {
        ShadowBuild.setDevice("grasslte")
        ShadowProcess.setUid(1000)
        module("foreign").onPackageReady(param())
        val m = module()
        m.onPackageReady(param(false))
        m.onPackageReady(param(pkg = "android"))
        ShadowProcess.setUid(2000)
        m.onPackageReady(param())
        assertTrue(bindings.isEmpty())
        ShadowProcess.setUid(1000)
        m.onPackageReady(param())
        m.onPackageReady(param())
        assertEquals(listOf("onCreatePreferences","onResume"),bindings.map { it.first.name })
        assertTrue(bindings.all { it.first.declaringClass == MainSettingsFragment::class.java })
    }

    @Test fun originalResultAndExceptionSurviveAndOptionalResumeFailureIsIsolated() {
        ShadowBuild.setDevice("grasslte")
        ShadowProcess.setUid(1000)
        failResume = true
        module().onPackageReady(param())
        val primary = bindings.single().second
        val result = Any()
        val failure = IllegalStateException("original")
        var calls = 0
        assertSame(result,primary.intercept(fake<XposedInterface.Chain> { op,_ ->
            if (op == "proceed") { calls++; result } else MainSettingsFragment()
        }))
        val actual = runCatching {
            primary.intercept(fake<XposedInterface.Chain> { _,_ -> calls++; throw failure })
        }.exceptionOrNull()
        assertSame(failure,actual)
        assertEquals(2,calls)
    }
}
