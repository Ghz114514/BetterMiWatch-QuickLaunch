package com.ghzzz.bmw.ql.nativeprefs;

import android.os.Bundle;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/** One method per Settings process. The SDK fixture supplies a no-op installer. */
public final class AttachGuard {
    public interface After { void register(Method method) throws Throwable; }
    private boolean installed;

    public synchronized boolean install(String scope, String pkg, String process, boolean first,
                                       ClassLoader loader, String fragment, After after) {
        if (installed || !first || loader == null || !scope.equals(pkg) || !scope.equals(process)) return false;
        try {
            Method m = Class.forName(fragment, false, loader).getDeclaredMethod(
                    "onCreatePreferences", Bundle.class, String.class);
            int access = m.getModifiers();
            if (m.getReturnType() != void.class || !Modifier.isPublic(access)
                    || !Modifier.isFinal(access) || Modifier.isStatic(access) || Modifier.isAbstract(access))
                return false;
            after.register(m);
            installed = true;
            return true;
        } catch (Throwable unavailable) { return false; }
    }
}
