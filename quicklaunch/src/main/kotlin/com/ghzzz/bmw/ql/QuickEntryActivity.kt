package com.ghzzz.bmw.ql

import android.annotation.TargetApi
import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.view.View
import android.widget.Toast
import com.ghzzz.bmw.ql.domain.*
import com.ghzzz.bmw.ql.storage.Snapshot
import kotlinx.coroutines.*

internal object CallerVerifier {
    @TargetApi(35)
    private fun uid(activity: Activity, reentry: Boolean): Int = runCatching {
        if (reentry) activity.currentCaller.uid else activity.initialCaller.uid
    }.getOrDefault(-1)

    fun inspect(activity: Activity, intent: Intent, reentry: Boolean): EntrySignal {
        val uid = if (Build.VERSION.SDK_INT >= 35) uid(activity, reentry) else -1
        val source = when (uid) {
            Process.SYSTEM_UID -> Caller.SYSTEM
            -1 -> Caller.UNKNOWN
            else -> Caller.OTHER
        }
        val shape = runCatching {
            intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_LAUNCHER) &&
                intent.getStringExtra("reason") == "single_click_power_key" &&
                intent.getBooleanExtra("miwear.intent.extra.QUICK_LAUNCH_FROM_POWER_KEY", false) &&
                intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0
        }.getOrDefault(false)
        // A raw Intent, even if forwarded from SYSTEM, can never authorize confirmation.
        return EntrySignal(shape, source, approvedFirmware = false)
    }
}

class QuickEntryActivity : WatchActivity() {
    private var owner: OpenPanel? = null
    private var returningTo: Long? = null
    private var routeReady = false
    private var forwarded = false
    private var destinationSettings = false
    private val entryEntered = CompletableDeferred<Unit>()
    private var transitionReady = true

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (state != null) {
            services.record("ENTRY_RESTORED")
            finish()
            return
        }
        route(intent, false)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        route(intent, true)
    }

    override fun onEnterAnimationComplete() {
        super.onEnterAnimationComplete()
        entryEntered.complete(Unit)
    }

    private fun route(input: Intent, reentry: Boolean) {
        if (isFinishing) return
        if (!unlocked()) {
            services.record("ENTRY_NOT_INTERACTIVE_OR_LOCKED")
            finish()
            return
        }
        val signal = CallerVerifier.inspect(this, input, reentry)
        services.record("ENTRY ${if (reentry) "NEW" else "CREATE"} ${signal.caller} single=${signal.quickSingle}")
        val rejection = if (BuildConfig.PROBE) LauncherGate.rejection(this, input, reentry) else "PUBLIC"
        val kind = if (BuildConfig.PROBE) LauncherGate.referrerKind(this) else "NONE"
        val keyCandidate = rejection == null && signal.quickSingle && signal.caller != Caller.OTHER &&
            kind == "OS" && LauncherGate.matchesVersion()
        if (BuildConfig.PROBE) {
            services.record("SHAPE ${rejection ?: "OK"} ref=$kind version=${LauncherGate.matchesVersion()}")
        }
        val existing = services.current
        if (existing != null && existing.machine.alive(now())) {
            val pair = existing.protectedOpen && keyCandidate
            val decision = existing.machine.entry(signal.copy(approvedFirmware = pair, protectedPair = pair), now())
            services.record("ROUTE $decision ${existing.machine.phase}")
            if (existing === owner && !forwarded) return
            returningTo = existing.machine.sid
            finish()
            return
        }
        if (owner != null || forwarded) { finish(); return }
        val panel = services.open()
        owner = panel
        if (keyCandidate) {
            val app = services
            panel.source = app.disk.launch {
                val verified = LauncherGate.check(app)
                ensureActive()
                panel.protectedOpen = verified
            }
        }
        if (signal.quickSingle) {
            // This is only an animation hint. On some watches the OEM QUICK_LAUNCH transition
            // can merge both tasks and leave the panel surface NOT_VISIBLE indefinitely.
            // Present one empty entry window first. Never infer caller identity from it.
            transitionReady = false
            setContentView(View(this).apply { defaultFocusHighlightEnabled = false })
            ui.launch {
                val entered = withTimeoutOrNull(320L) { entryEntered.await() } != null
                if (entered) delay(32L)
                if (isFinishing || services.current !== panel) return@launch
                services.record(if (entered) "ENTRY_ANIMATION_DONE" else "ENTRY_ANIMATION_TIMEOUT")
                transitionReady = true
                dispatchIfReady()
            }
        }
        ui.launch {
            val readStart = now()
            val data = try {
                withTimeoutOrNull(1800) { services.configForEntry() }
            } catch (cancel: CancellationException) { throw cancel }
              catch (_: Exception) { null }
            if (isFinishing || panel !== services.current) { finish(); return@launch }
            services.record("CONFIG ms=${now() - readStart}")
            panel.config = (data as? Snapshot.Valid)?.value
            destinationSettings = panel.config?.enabled != true
            panel.config?.takeIf { it.enabled }?.let { panel.tray = services.prepare(it) }
            routeReady = true
            dispatchIfReady()
        }
    }

    override fun onResume() {
        super.onResume()
        dispatchIfReady()
    }

    private fun dispatchIfReady() {
        val panel = owner ?: return
        if (!routeReady || !transitionReady || !foreground || isFinishing || forwarded) return
        if (panel !== services.current || !unlocked()) { finish(); return }
        try {
            if (destinationSettings || !panel.machine.alive(now())) {
                services.discard(panel)
                settings()
            } else {
                services.record("OPEN_PANEL")
                startActivity(Intent(this, ArcPanelActivity::class.java)
                    .putExtra(ArcPanelActivity.SID, panel.machine.sid)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                forwarded = true
            }
        } catch (_: RuntimeException) {
            services.record("ROUTE_FAILED")
            if (foreground && unlocked()) Toast.makeText(this, "暂时无法打开快捷启动", Toast.LENGTH_SHORT).show()
        } finally { finish() }
    }

    override fun onStop() {
        if (!forwarded) finish()
        super.onStop()
    }

    override fun onDestroy() {
        if (!forwarded) owner?.let { services.discard(it) }
        returningTo?.let { services.wakes.tryEmit(it) }
        super.onDestroy()
    }
}
