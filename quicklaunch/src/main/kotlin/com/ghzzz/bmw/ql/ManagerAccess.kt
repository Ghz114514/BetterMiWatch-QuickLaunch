package com.ghzzz.bmw.ql

import android.content.ComponentName
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build

/** Configuration recovery needs more than the presence of a package with a familiar name. */
internal object ManagerAccess {
    const val PKG = "com.ghzzz.bmw.m"
    private const val MAIN = "$PKG.ManagerActivity"
    private const val SETTINGS = "$PKG.SettingsEntryActivity"

    private fun own(info: ActivityInfo, pkg: String, uid: Int): Boolean =
        info.packageName == pkg && info.applicationInfo?.uid == uid &&
            info.enabled && info.exported && info.processName == pkg

    @Suppress("DEPRECATION")
    fun available(context: Context): Boolean = try {
        val pm = context.packageManager
        val app = pm.getApplicationInfo(PKG, 0)
        val main = pm.getActivityInfo(ComponentName(PKG, MAIN), 0)
        if (app.packageName != PKG || !app.enabled || app.flags and ApplicationInfo.FLAG_SUSPENDED != 0 ||
            pm.checkSignatures(context.packageName, PKG) != PackageManager.SIGNATURE_MATCH ||
            pm.checkPermission(context.packageName + ".permission.OPEN_SETTINGS", PKG) != PackageManager.PERMISSION_GRANTED ||
            !own(main, PKG, app.uid) || main.name != MAIN || main.targetActivity != null) false
        else {
            val launch = pm.getLaunchIntentForPackage(PKG)?.component
            val desktop = launch?.let {
                if (it.packageName != PKG) false else {
                    val info = pm.getActivityInfo(it, 0)
                    own(info, PKG, app.uid) && (info.name == MAIN || info.targetActivity == MAIN)
                }
            } ?: false
            if (desktop) true else {
                // A modern Manager may have hidden only its separate launcher alias after verifying
                // the Settings route. Check that protected concrete route, never a package claim.
                if (Build.VERSION.SDK_INT < 34) false else {
                    val route = pm.getActivityInfo(ComponentName(PKG, SETTINGS), PackageManager.GET_META_DATA)
                    own(route, PKG, app.uid) && route.name == SETTINGS && route.targetActivity == null &&
                        route.permission == "android.permission.WRITE_SECURE_SETTINGS" &&
                        route.metaData?.getInt("bmw.settingsEntry") == 2
                }
            }
        }
    } catch (_: Exception) { false }
}
