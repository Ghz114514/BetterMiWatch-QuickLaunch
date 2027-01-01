package com.ghzzz.bmw.ql.identity;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import com.ghzzz.bmw.ql.nativeprefs.PackageTrust;

/** This allowlist applies only to the native Settings integration, never the lower-key path. */
public final class Caller {
    private Caller() {}
    public static final String PKG = "com.xiaomi.miwear.settings";
    public static final String HOME = PKG + ".MainSettingsActivity";
    public static final String FRAGMENT = HOME + "$MainSettingsFragment";
    public static final String PERMISSION = "android.permission.WRITE_SECURE_SETTINGS";
    private static final String CERT = "ACD34B850C0F3D743E4E22F564A711AC4EF5DF9464296D490BFDCCE237C4E9FF";

    // The stock Settings application requires API 35. OTA strings are not capabilities.
    // A platform match is only a precondition for the package and ABI checks below.
    public static boolean platform() {
        return Build.VERSION.SDK_INT >= 35 && "grasslte".equals(Build.DEVICE);
    }

    public static boolean systemApp(ApplicationInfo app, int uid) {
        return uid == 1000 && app != null && app.uid == uid && PKG.equals(app.packageName)
                && PKG.equals(app.processName) && app.enabled && (app.flags & ApplicationInfo.FLAG_SYSTEM) != 0
                && (app.flags & (ApplicationInfo.FLAG_SUSPENDED | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) == 0
                && app.minSdkVersion == 35 && app.targetSdkVersion == 30;
    }

    public static boolean allowed(PackageManager pm, int uid) throws Exception {
        if (!platform() || uid != 1000) return false;
        PackageInfo host = PackageTrust.exact(pm, PKG, CERT, 35L, "15");
        return systemApp(host.applicationInfo, uid)
                && pm.checkPermission(PERMISSION, PKG) == PackageManager.PERMISSION_GRANTED;
    }
}
