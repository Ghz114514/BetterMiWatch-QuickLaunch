package com.ghzzz.bmw.ql.identity;

import android.content.pm.PackageManager;
import com.ghzzz.bmw.ql.nativeprefs.PackageTrust;

/** Only the SDK-based test host may invoke the separately installed, testOnly lab application. */
public final class Caller {
    public static final String PKG = "com.ghzzz.bmw.hostfixture";
    public static final String HOME = PKG + ".Home";
    public static final String PERMISSION = "com.ghzzz.bmw.ql.lab.permission.REVIEW_TEST";
    public static boolean allowed(PackageManager pm, int uid) throws Exception {
        return PackageTrust.exact(pm, PKG, PackageTrust.SIGNER, 2L, "ql-host-1").applicationInfo.uid == uid
                && pm.checkPermission(PERMISSION, PKG) == PackageManager.PERMISSION_GRANTED;
    }
}
