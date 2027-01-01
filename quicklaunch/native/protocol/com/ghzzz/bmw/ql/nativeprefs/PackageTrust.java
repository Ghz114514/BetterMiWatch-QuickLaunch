package com.ghzzz.bmw.ql.nativeprefs;

import android.content.ComponentName;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import java.security.MessageDigest;

/** Fixed current signer, not certificate history, a shared UID alone, or a caller-supplied name. */
public final class PackageTrust {
    private PackageTrust() {}
    public static final String SIGNER = "4C04A837258EAF5C8793914BDFE6C042D2BF2CD200035EB29CCEDB659CC6BF33";

    public static boolean signer(Signature[] current, String sha256) throws Exception {
        if (current == null || current.length != 1 || current[0] == null || sha256.length() != 64) return false;
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(current[0].toByteArray());
        for (int i = 0; i < digest.length; ++i) {
            int j = i * 2;
            if ((digest[i] & 255) != Integer.parseInt(sha256.substring(j, j + 2), 16)) return false;
        }
        return true;
    }

    @SuppressWarnings("deprecation")
    public static PackageInfo exact(PackageManager pm, String pkg, String certificate, long code, String version)
            throws Exception {
        PackageInfo pi = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES);
        ApplicationInfo app = pi.applicationInfo;
        if (!pkg.equals(pi.packageName) || app == null || !pkg.equals(app.packageName)
                || !app.enabled || (app.flags & ApplicationInfo.FLAG_SUSPENDED) != 0
                || pi.getLongVersionCode() != code || !version.equals(pi.versionName)
                || pi.signingInfo == null || pi.signingInfo.hasMultipleSigners()
                || !signer(pi.signingInfo.getApkContentsSigners(), certificate)) throw new SecurityException();
        return pi;
    }

    /** Both ends check the installed review component. No implicit fallback or launcher intent. */
    @SuppressWarnings("deprecation")
    public static PackageInfo quick(PackageManager pm, String app, long code, String version,
                                    String permission) throws Exception {
        PackageInfo pi = exact(pm, app, SIGNER, code, version);
        ActivityInfo ai = pm.getActivityInfo(new ComponentName(app, QuickWire.REVIEW), 0);
        if (!app.equals(pi.applicationInfo.processName) || ai.applicationInfo.uid != pi.applicationInfo.uid
                || !app.equals(ai.packageName) || !QuickWire.REVIEW.equals(ai.name)
                || !app.equals(ai.processName) || ai.targetActivity != null || !ai.enabled || !ai.exported
                || !permission.equals(ai.permission)) throw new SecurityException();
        return pi;
    }
}
