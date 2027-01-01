package com.ghzzz.bmw.ql

import android.content.*
import android.os.*
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.accessibility.AccessibilityManager
import android.widget.Toast
import com.ghzzz.bmw.ql.domain.*
import com.ghzzz.bmw.ql.domain.Target
import com.ghzzz.bmw.ql.storage.Snapshot
import com.ghzzz.bmw.ql.ui.ArcPanelView
import com.ghzzz.bmw.ql.ui.Tray
import com.ghzzz.bmw.ql.ui.WelcomeView
import kotlinx.coroutines.*

class ArcPanelActivity : WatchActivity(), ArcPanelView.Host {
    companion object { const val SID = "panelSid" }
    private var open: OpenPanel? = null
    private var panel: ArcPanelView? = null
    private var config: QuickConfig? = null
    private var effectiveLongPress = true
    private val handler = Handler(Looper.getMainLooper())
    private val checkTime = Runnable { updateTimer() }
    private val recheckFocus = Runnable { syncFocus() }
    private var focusedAt = 0L
    private val commitSelection = Runnable { flushPosition() }
    private var stableCandidate: Target? = null
    private var visible = false
    private var reported = false
    private var registered = false
    private var closing = false
    private var hadFocus = false
    private var lastSampleAt = -1000L
    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { closeNow() }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val p = services.current
        if (p == null || state != null || p.machine.sid != intent.getLongExtra(SID,-1L) ||
            !unlocked() || !p.machine.attach(now())) {
            finish()
            return
        }
        open = p
        val cfg = p.config
        if (cfg == null || !cfg.enabled) { closeNow(); return }
        config = cfg
        registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF))
        registered = true
        services.record("PANEL_CREATE")
        ui.launch {
            services.wakes.collect { sid ->
                if (sid == p.machine.sid) window.decorView.post { syncFocus() }
            }
        }
        updateTimer()
        ui.launch {
            try {
                val tray = (p.tray ?: services.prepare(cfg).also { p.tray = it }).await()
                // Only the opt-out case checks the recovery route, once per panel; no polling.
                effectiveLongPress = cfg.panelLongPress || withContext(Dispatchers.IO) { !ManagerAccess.available(services) }
                if (!cfg.panelLongPress && effectiveLongPress) services.record("LONG_PRESS_RECOVERY")
                if (isFinishing || closing || services.current !== p || !p.machine.alive(now()) || !unlocked()) {
                    closeNow()
                } else present(tray, cfg, p.machine)
            } catch (c: CancellationException) { throw c }
              catch (_: Exception) { fail("暂时无法读取应用") }
        }
    }

    private fun present(tray: Tray?, cfg: QuickConfig, machine: PanelSession) {
        val a11y = getSystemService(AccessibilityManager::class.java)
        val timeout = a11y.getRecommendedTimeoutMillis(cfg.idleMs.toInt(),
            AccessibilityManager.FLAG_CONTENT_ICONS or AccessibilityManager.FLAG_CONTENT_CONTROLS)
        machine.loaded(tray?.faces?.map { it.id }.orEmpty(), maxOf(timeout.toLong(), cfg.idleMs),
            cfg.confirmMode == ConfirmMode.AUTO, now())
        if (tray == null) {
            val welcome = WelcomeView(this, cfg.items.isNotEmpty(), ::openSettingsDirect, ::cancel)
            setContentView(welcome)
            welcome.post { if (!isFinishing) { firstFrame(); visibleFrame() } }
        } else {
            services.record("FROST_REQUEST")
            panel = ArcPanelView(this, tray, machine, cfg, this, effectiveLongPress)
            setContentView(panel)
        }
        syncFocus()
    }

    override fun firstFrame() {
        val s = open?.machine ?: return
        services.record("FRAME ${s.phase}")
    }
    override fun visibleFrame() {
        val s = open?.machine ?: return
        if (closing || isFinishing || visible) return
        visible = true
        s.onFrame(now())
        syncFocus()
    }
    override fun committed() { if (!closing) services.record("ON_SCREEN") }
    override fun settled() {
        if (closing) return
        services.record("SETTLED")
    }
    override fun frostStatus(status: String) { services.record("FROST $status") }

    override fun selectionChanged(afterDrag: Boolean) {
        val s = open?.machine ?: return
        val cfg = config ?: return
        if (closing || cfg.startPolicy != StartPolicy.POSITION || s.phase != Phase.READY) return
        stableCandidate = cfg.items.singleOrNull { it.component == s.selected }
        handler.removeCallbacks(commitSelection)
        // A crown can keep producing distinct steps after the 120 ms settle animation.
        // Coalesce that burst. Pause, launch and dismissal still flush immediately.
        handler.postDelayed(commitSelection, if (afterDrag) 160L else 350L)
    }

    private fun flushPosition() {
        handler.removeCallbacks(commitSelection)
        val item = stableCandidate ?: return
        stableCandidate = null
        services.savePosition(item)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // A re-delivered panel is never evidence of a physical confirmation.
        services.record("PANEL_REDELIVERY")
        if (intent.getLongExtra(SID, -1L) != open?.machine?.sid) closeNow()
    }

    override fun onResume() {
        super.onResume()
        syncFocus()
    }
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) syncFocus() else blur()
    }
    private fun syncFocus() {
        val p = open ?: return
        if (isFinishing || closing) return
        if (services.current !== p || !unlocked()) { closeNow(); return }
        if (!foreground || !hasWindowFocus()) return
        if (!hadFocus) {
            services.record("FOCUS ${p.machine.phase}")
            hadFocus = true
            focusedAt = now()
            panel?.requestFocus()
        }
        // The OEM transition can briefly grant focus and take it away again. Never extend the
        // session deadline. Demand one uninterrupted interval before consuming a key token.
        handler.removeCallbacks(recheckFocus)
        if (p.machine.awaitingConfirmation) {
            val wait = 50L - (now() - focusedAt)
            if (wait > 0L) {
                handler.postDelayed(recheckFocus, wait)
                updateTimer()
                return
            }
        }
        val token = p.machine.focused(now())
        if (visible && !reported && p.machine.active) {
            reported = true
            services.record("USABLE")
        }
        if (token != null) launch(token)
        updateTimer()
    }
    private fun blur() {
        val s = open?.machine ?: return
        if (closing || isFinishing) return
        if (hadFocus) services.record("BLUR ${s.phase}")
        handler.removeCallbacks(recheckFocus)
        hadFocus = false
        s.loseFocus(now(), panel?.canConfirm == true)
        panel?.abortInput()
        updateTimer()
    }

    override fun onPause() {
        flushPosition()
        super.onPause()
        if (closing) closeNow() else blur()
    }
    override fun onStop() { closeNow(); super.onStop() }
    override fun onDestroy() {
        detach()
        if (registered) { unregisterReceiver(screenOff); registered = false }
        super.onDestroy()
    }

    override fun updateTimer() {
        handler.removeCallbacks(checkTime)
        if (closing || isFinishing) return
        val machine = open?.machine ?: return
        val time = now()
        if (!machine.alive(time)) {
            if (machine.expiredWhileIdle && foreground && hasWindowFocus() && unlocked()) cancel()
            else closeNow()
            return
        }
        if (machine.nextDeadline != Long.MAX_VALUE) handler.postDelayed(checkTime, machine.nextDeadline - time)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        val axis = event.wheel()
        val before = if (BuildConfig.PROBE) open?.machine?.epoch else null
        if (axis != null && foreground && panel?.wheel(axis, event.eventTime) == true) {
            if (BuildConfig.PROBE) {
                val step = before != open?.machine?.epoch
                if (step || event.eventTime - lastSampleAt >= 150L) {
                    lastSampleAt = event.eventTime
                    val source = if (event.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER)) "ROTARY" else "MOUSE"
                    services.record("$source $axis step=$step")
                }
            }
            return true
        }
        return super.dispatchGenericMotionEvent(event)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // Observe only. Never intercept or consume the system's power button.
        if (BuildConfig.PROBE && event.keyCode == KeyEvent.KEYCODE_POWER) {
            val verified = runCatching {
                val manager = getSystemService(android.hardware.input.InputManager::class.java)
                manager.verifyInputEvent(event) is android.view.VerifiedKeyEvent
            }.getOrDefault(false)
            services.record("POWER_EVENT action=${event.action} verified=$verified")
        }
        return super.dispatchKeyEvent(event)
    }

    override fun launch(token: LaunchToken) {
        val p = open ?: return
        val cfg = config ?: return
        val target = cfg.items.singleOrNull { it.component == token.component } ?: run { closeNow(); return }
        services.record(if (token.viaKey) "CONFIRM_STABLE" else "TAP")
        flushPosition()
        panel?.abortInput()
        updateTimer()
        ui.launch {
            val valid = try {
                withContext(Dispatchers.IO) {
                    val current = services.preferences.read() as? Snapshot.Valid
                    val trusted = !token.viaKey || (p.protectedOpen && LauncherGate.check(services))
                    trusted && current?.value?.sameSettingsAs(cfg) == true && services.apps.verified(target)
                }
            } catch (c: CancellationException) { throw c }
              catch (_: Exception) { false }
            if (closing || isFinishing || services.current !== p) return@launch
            if (!p.machine.consume(token, valid && foreground && hasWindowFocus() && unlocked(), now())) {
                if (!valid) fail("应用已变更，请重新选择") else closeNow()
                return@launch
            }
            val component = ComponentName.unflattenFromString(target.component)
            if (component == null) { closeNow(); return@launch }
            try {
                startActivity(Intent.makeMainActivity(component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                services.record("SUBMITTED")
                services.disk.launch { runCatching { services.preferences.remember(target) } }
            } catch (_: RuntimeException) {
                fail("无法打开此应用")
            } finally { closeNow() }
        }
    }

    private fun fail(message: String) {
        if (foreground && !isFinishing && unlocked()) Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        services.record("FAILED")
        closeNow()
    }

    override fun openSettings() {
        if (effectiveLongPress) openSettingsDirect()
    }

    private fun openSettingsDirect() {
        if (!foreground || closing || isFinishing || !hasWindowFocus() || !unlocked()) return
        val add = config?.items?.isEmpty() == true
        detach()
        try { settings(add) }
        catch (_: RuntimeException) { fail("设置暂时不可用") }
        finally { finish() }
    }
    override fun navigateBack() = cancel()
    override fun cancel() {
        val shown = panel
        if (!foreground || closing || isFinishing) return
        // Revoke the session before animating. A departing panel can never confirm an app.
        detach()
        if (shown == null) finish() else shown.dismiss { if (!isFinishing) finish() }
    }
    private fun detach() {
        if (closing) return
        closing = true
        flushPosition()
        handler.removeCallbacks(recheckFocus)
        handler.removeCallbacks(checkTime)
        panel?.abortInput()
        services.discard(open)
        services.record("CLOSED")
    }
    private fun closeNow() {
        detach()
        panel?.animate()?.cancel()
        if (!isFinishing) finish()
    }
}
