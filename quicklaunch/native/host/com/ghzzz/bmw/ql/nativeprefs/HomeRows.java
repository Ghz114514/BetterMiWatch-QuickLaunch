package com.ghzzz.bmw.ql.nativeprefs;

import android.app.Activity;
import android.app.ActivityOptions;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcel;
import android.os.ResultReceiver;
import com.ghzzz.bmw.ql.nativeprefs.QuickWire.State;
import com.ghzzz.bmw.ql.nativeprefs.QuickWire.Toggle;
import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.EnumMap;

/** All UI belongs to this screen and its classloader. The Settings process has no storage access. */
public final class HomeRows {
    public interface HostCheck { boolean accepts(Activity activity) throws Exception; }

    public static final class Profile {
        final String home, app, versionName, permission, base, normal, toggle;
        final long versionCode;
        final HostCheck host;
        public Profile(String home, String app, long code, String version, String permission,
                       String base, String normal, String toggle, HostCheck host) {
            this.home = home; this.app = app; versionCode = code; versionName = version;
            this.permission = permission; this.base = base; this.normal = normal; this.toggle = toggle;
            this.host = host;
        }

        private PackageInfo verify(Activity a) throws Exception {
            if (a == null || a.isFinishing() || a.isDestroyed() || !a.getClass().getName().equals(home)
                    || !host.accepts(a) || a.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED)
                throw new SecurityException();
            return PackageTrust.quick(a.getPackageManager(), app, versionCode, versionName, permission);
        }
    }

    private static final int ORDER = Integer.MAX_VALUE - 64;
    private static final int REQUEST = 0x514c; // Separate from the Manager's 0x4b37.
    private final Activity activity;
    private final Object fragment, screen;
    private final Profile profile;
    private final int uid;
    private final long updated;
    private final ClassLoader loader;
    private final Class<?> pref;
    private final Method find, add, remove;
    private final EnumMap<Toggle,Object> switches = new EnumMap<>(Toggle.class);
    private Object entry;
    private State displayed;
    private long generation;

    private HomeRows(Activity a, Object f, Object s, Profile p, PackageInfo info) throws Exception {
        activity = a; fragment = f; screen = s; profile = p;
        uid = info.applicationInfo.uid; updated = info.lastUpdateTime;
        loader = f.getClass().getClassLoader();
        pref = resolve(p.base);
        find = s.getClass().getMethod("findPreference", CharSequence.class);
        add = s.getClass().getMethod("addPreference", pref);
        remove = s.getClass().getMethod("removePreference", pref);
    }

    public static boolean attach(Object fragment, Profile profile) {
        try {
            if (Build.VERSION.SDK_INT < 34 || Looper.myLooper() != Looper.getMainLooper()) return false;
            Activity a = (Activity) fragment.getClass().getMethod("getActivity").invoke(fragment);
            PackageInfo info = profile.verify(a);
            Object screen = fragment.getClass().getMethod("getPreferenceScreen").invoke(fragment);
            HomeRows rows = new HomeRows(a, fragment, screen, profile, info);
            return rows.mount();
        } catch (Throwable ignored) { return false; }
    }

    private Class<?> resolve(String name) throws ClassNotFoundException {
        return Class.forName(name, false, loader);
    }

    private boolean mount() throws Exception {
        if (find.invoke(screen, QuickWire.ROOT) != null) return false;
        for (Toggle t : Toggle.values()) if (find.invoke(screen, t.key()) != null) return false;
        entry = row(null, "快捷启动", "开关与完整设置");
        try {
            append(entry, QuickWire.ROOT);
            return true;
        } catch (Throwable failed) {
            detach(entry, QuickWire.ROOT);
            return false;
        }
    }

    private Object row(Toggle t, String title, String detail) throws Exception {
        boolean root = t == null;
        Object row = resolve(root ? profile.normal : profile.toggle).asSubclass(pref)
                .getConstructor(Context.class).newInstance(activity);
        pref.getMethod("setPersistent", boolean.class).invoke(row, false);
        pref.getMethod("setKey", String.class).invoke(row, root ? QuickWire.ROOT : t.key());
        pref.getMethod("setOrder", int.class).invoke(row, root ? ORDER : ORDER + t.ordinal() + 1);
        pref.getMethod("setTitle", CharSequence.class).invoke(row, title);
        pref.getMethod("setSummary", CharSequence.class).invoke(row, detail);
        String name = root ? "OnPreferenceClickListener" : "OnPreferenceChangeListener";
        Class<?> listener = resolve(pref.getName() + "$" + name);
        Method expected = root ? listener.getMethod("onPreferenceClick", pref)
                : listener.getMethod("onPreferenceChange", pref, Object.class);
        if (expected.getReturnType() != boolean.class) throw new NoSuchMethodException();
        Object proxy = Proxy.newProxyInstance(loader, new Class<?>[]{listener}, (self, method, args) -> {
            if (method.getName().equals("equals")) return self == args[0];
            if (method.getName().equals("hashCode")) return System.identityHashCode(self);
            if (method.getName().equals("toString")) return name;
            try {
                if (expected.equals(method) && args[0] == row && (root || (switches.get(t) == row
                        && displayed != null && Boolean.valueOf(!displayed.value(t)).equals(args[1]))))
                    request(t);
            } catch (Throwable ignored) { /* Leave the host and the displayed value untouched. */ }
            return root; // The host cannot optimistically toggle or persist a preference.
        });
        pref.getMethod("set" + name, listener).invoke(row, proxy);
        return row;
    }

    private void append(Object row, String key) throws Exception {
        if (find.invoke(screen, key) != null || !Boolean.TRUE.equals(add.invoke(screen, row))
                || find.invoke(screen, key) != row) throw new IllegalStateException();
    }

    private void detach(Object row, String key) {
        try {
            if (row != null && find.invoke(screen, key) == row) remove.invoke(screen, row);
        } catch (Throwable ignored) { /* Never remove a foreign row. */ }
    }

    private boolean live() throws Exception {
        if (fragment.getClass().getMethod("getActivity").invoke(fragment) != activity
                || fragment.getClass().getMethod("getPreferenceScreen").invoke(fragment) != screen
                || find.invoke(screen, QuickWire.ROOT) != entry) return false;
        PackageInfo info = profile.verify(activity);
        return info.applicationInfo.uid == uid && info.lastUpdateTime == updated;
    }

    private void request(Toggle t) {
        try {
            if (Build.VERSION.SDK_INT < 34 || !live() || !activity.hasWindowFocus()) return;
            if (t != null && find.invoke(screen, t.key()) != switches.get(t)) return;
            ResultReceiver sink = new Reply(this, ++generation).asPlatformReceiver();
            Intent request = QuickWire.request(profile.app, sink, t, displayed);
            activity.startActivityForResult(request, REQUEST,
                    ActivityOptions.makeBasic().setShareIdentityEnabled(true).toBundle());
        } catch (Throwable failed) { hint("请从快启或管理器打开设置"); }
    }

    private void hint(String text) {
        try { pref.getMethod("setSummary", CharSequence.class).invoke(entry, text); }
        catch (Throwable ignored) { }
    }

    private void display(State next) {
        try {
            if (displayed != null && next.revision < displayed.revision) return;
            displayed = null; // Ignore any vendor callbacks emitted while applying readback.
            if (switches.isEmpty()) {
                for (Toggle t : Toggle.values()) {
                    if (find.invoke(screen, t.key()) != null) throw new IllegalStateException();
                    switches.put(t, row(t, t.title, t.description));
                }
                for (Toggle t : Toggle.values()) append(switches.get(t), t.key());
            }
            for (Toggle t : Toggle.values()) {
                Object row = switches.get(t);
                if (find.invoke(screen, t.key()) != row) throw new IllegalStateException();
                row.getClass().getMethod("setChecked", boolean.class).invoke(row, next.value(t));
            }
            displayed = next;
            hint("刷新或完整设置");
        } catch (Throwable failed) {
            for (Toggle t : Toggle.values()) detach(switches.get(t), t.key());
            switches.clear();
            hint("开关不可用，点此重试或打开设置");
        }
    }

    private static final class Reply extends ResultReceiver {
        private final WeakReference<HomeRows> target;
        private final long generation;
        Reply(HomeRows rows, long generation) {
            super(new Handler(Looper.getMainLooper()));
            target = new WeakReference<>(rows);
            this.generation = generation;
        }
        // Ship the platform class, not a module class that the other loader cannot unmarshal.
        ResultReceiver asPlatformReceiver() {
            Parcel parcel = Parcel.obtain();
            try {
                writeToParcel(parcel, 0);
                parcel.setDataPosition(0);
                return ResultReceiver.CREATOR.createFromParcel(parcel);
            } finally { parcel.recycle(); }
        }
        @Override protected void onReceiveResult(int code, Bundle data) {
            HomeRows rows = target.get();
            target.clear();
            if (rows == null || code != Activity.RESULT_OK || generation != rows.generation) return;
            try {
                State state = State.decode(data);
                if (state != null && rows.live()) rows.display(state);
            } catch (Throwable ignored) { /* Old or invalid replies never update the screen. */ }
        }
    }
}
