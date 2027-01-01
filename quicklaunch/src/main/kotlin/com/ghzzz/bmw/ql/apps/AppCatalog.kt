package com.ghzzz.bmw.ql.apps

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.drawable.Drawable
import com.ghzzz.bmw.ql.domain.Target
import java.security.MessageDigest
import java.text.Collator
import kotlinx.coroutines.*

class AppEntry(val target: Target, val label: String, val modified: Long,
               val icon: () -> Drawable?, val history: Set<String> = emptySet()) {
    val id get() = target.component
}

/** All PackageManager I/O is called on a worker thread. */
class AppCatalog(private val app: Context) {
    private val pm = app.packageManager
    private val workers = Dispatchers.IO.limitedParallelism(2)
    private val controls = Regex("[\\p{Cntrl}\\u202a-\\u202e]")
    // The old pre-migration beta may still be installed alongside Q. Never select it
    // as a target or create a loop with the future manager.
    private val denied = setOf(app.packageName, "com.ghzzz.bmw.m", "dev.ghzzz.bettermiwatch.quicklaunch")
    private data class Install(val time: Long, val modified: Long, val signers: Set<String>, val history: Set<String>)

    private fun digest(bytes: ByteArray): String {
        val chars = "0123456789abcdef"
        return buildString(64) {
            for (b in MessageDigest.getInstance("SHA-256").digest(bytes)) {
                append(chars[(b.toInt() and 255) ushr 4])
                append(chars[b.toInt() and 15])
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun install(pkg: String): Install? {
        val info = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
        val signing = info.signingInfo ?: return null
        val active = signing.apkContentsSigners?.map { digest(it.toByteArray()) }?.toSet().orEmpty()
        if (active.isEmpty() || info.firstInstallTime <= 0) return null
        val history = if (signing.hasMultipleSigners()) emptySet()
            else signing.signingCertificateHistory?.map { digest(it.toByteArray()) }?.toSet().orEmpty()
        return Install(info.firstInstallTime, info.lastUpdateTime, active, history)
    }

    private fun usable(row: ResolveInfo): Boolean {
        val a = row.activityInfo ?: return false
        if (!a.exported || !a.enabled || !a.applicationInfo.enabled || a.packageName in denied) return false
        if (a.applicationInfo.flags and ApplicationInfo.FLAG_SUSPENDED != 0) return false
        return a.permission.isNullOrEmpty() || app.checkSelfPermission(a.permission) == PackageManager.PERMISSION_GRANTED
    }

    @Suppress("DEPRECATION")
    private fun query(pkg: String? = null, withLabels: Boolean = true): List<AppEntry> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg)
        val installs = mutableMapOf<String, Install>()
        return pm.queryIntentActivities(intent, 0).mapNotNull { row ->
            if (!usable(row)) return@mapNotNull null
            val a = row.activityInfo
            val component = ComponentName(a.packageName, a.name).flattenToString()
            try {
                val identity = installs[a.packageName] ?: install(a.packageName)?.also { installs[a.packageName] = it }
                    ?: return@mapNotNull null
                val label = if (!withLabels) "" else row.loadLabel(pm)?.toString()?.replace(controls, " ")
                    ?.trim()?.take(80).orEmpty().ifBlank { a.packageName }
                AppEntry(Target(component, identity.signers, identity.time), label, identity.modified,
                    { row.loadIcon(pm) }, identity.history)
            } catch (_: PackageManager.NameNotFoundException) {
                null
            } catch (_: RuntimeException) {
                null
            }
        }.distinctBy { it.id }
    }

    fun all(): List<AppEntry> {
        val collator = Collator.getInstance()
        return query().sortedWith { a, b ->
            val order = collator.compare(a.label, b.label)
            if (order == 0) a.id.compareTo(b.id) else order
        }
    }

    suspend fun available(items: List<Target>): Map<String, AppEntry> {
        val actual = coroutineScope {
            items.map { it.packageName }.distinct().map { pkg ->
                async(workers) { query(pkg) }
            }.awaitAll().flatten().associateBy { it.id }
        }
        return items.mapNotNull { saved ->
            actual[saved.component]?.takeIf { saved.isSameInstall(it.target, it.history) }?.let { saved.component to it }
        }.toMap()
    }

    fun verified(target: Target): Boolean = query(target.packageName, withLabels = false).any {
        target.isSameInstall(it.target, it.history)
    }
}
