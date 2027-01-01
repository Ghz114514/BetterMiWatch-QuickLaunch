package com.ghzzz.bmw.ql.nativeprefs;

import android.os.Process;
import android.util.Log;
import com.ghzzz.bmw.ql.BuildConfig;
import com.ghzzz.bmw.ql.identity.Caller;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.HashSet;
import java.util.Set;
import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;

/** Modern API 102 entry. Keeps the Quick Review protocol and signed host boundary unchanged. */
public final class QuickSettingsHook extends XposedModule {
    private final AttachGuard guard = new AttachGuard();
    private final Set<String> seen = new HashSet<>();
    private String process;

    private synchronized void note(String stage) {
        if (!seen.add(stage)) return;
        try { Log.i("BMWQuickSettings", "039 " + stage); } catch (Throwable ignored) {}
        try { log(Log.INFO, "BMWQuickSettings", "039 " + stage); } catch (Throwable ignored) {}
    }

    @Override public void onModuleLoaded(ModuleLoadedParam p) {
        try {
            if (p.isSystemServer() || !Caller.PKG.equals(p.getProcessName())) return;
            if (getApiVersion() < 102) { note("unsupported-api"); return; }
            process = Caller.PKG;
            note("loaded");
        } catch (Throwable ignored) { note("load-error"); }
    }

    @Override public void onPackageReady(PackageReadyParam p) {
        try {
            if (process == null || !Caller.PKG.equals(p.getPackageName())) return;
            note("ready");
            if (!Caller.platform() || !Caller.systemApp(p.getApplicationInfo(), Process.myUid())) {
                note("host-mismatch"); return;
            }
            boolean mounted = guard.install(Caller.PKG, p.getPackageName(), process, p.isFirstPackage(),
                    p.getClassLoader(), Caller.FRAGMENT, this::bind);
            note(mounted ? "bound" : "not-bound");
        } catch (Throwable ignored) { note("ready-error"); }
    }

    // Same primary creation and optional resume opportunity as the working Manager. Existing
    // HomeRows checks the exact fragment, signed host and compatible native preference contract,
    // and will not add a second row if the existing key is already present.
    private void bind(Method create) {
        if (after(create, "create") == null) throw new IllegalStateException();
        try {
            Method resume = create.getDeclaringClass().getDeclaredMethod("onResume");
            int mod = resume.getModifiers();
            if (resume.getReturnType() != void.class || !Modifier.isPublic(mod) ||
                    !Modifier.isFinal(mod) || Modifier.isStatic(mod) || Modifier.isAbstract(mod))
                throw new NoSuchMethodException();
            if (after(resume, "resume") != null) note("resume-bound");
        } catch (Throwable ignored) { note("resume-unavailable"); }
    }

    private XposedInterface.HookHandle after(Method method, String stage) {
        return hook(method).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(chain -> {
            Object result = chain.proceed(); // Never replace or repeat the original host method.
            try {
                Object page = chain.getThisObject();
                if (page != null && page.getClass() == method.getDeclaringClass()) {
                    note(stage);
                    HomeRows.attach(page, new HomeRows.Profile(
                            Caller.HOME, QuickWire.APP, BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME,
                            Caller.PERMISSION, "androidx.preference.Preference",
                            Caller.PKG + ".RestrictedWearPreference",
                            Caller.PKG + ".RestrictedWearSwitchPreference",
                            a -> Caller.allowed(a.getPackageManager(), Process.myUid())));
                }
            } catch (Throwable ignored) { note("row-error"); }
            return result;
        });
    }
}
