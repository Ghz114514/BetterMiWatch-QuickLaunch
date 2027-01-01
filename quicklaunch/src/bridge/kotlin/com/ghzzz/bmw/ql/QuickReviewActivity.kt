package com.ghzzz.bmw.ql

import android.content.ComponentName
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.view.MotionEvent
import android.view.WindowManager
import com.ghzzz.bmw.ql.domain.QuickConfig
import com.ghzzz.bmw.ql.identity.Caller
import com.ghzzz.bmw.ql.nativeprefs.PackageTrust
import com.ghzzz.bmw.ql.nativeprefs.QuickWire
import com.ghzzz.bmw.ql.storage.RevisionConflict
import com.ghzzz.bmw.ql.storage.Snapshot
import com.ghzzz.bmw.ql.ui.RoundMenu
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** A single visible decision. The ordinary activity result is always empty and cancelled. */
class QuickReviewActivity : WatchActivity() {
    private var current: RoundMenu? = null
    private val touchGuard = ReviewTouches()
    private var used = false
    private var submitted = false

    private fun verified(): Boolean {
        if (Build.VERSION.SDK_INT < 34 || isFinishing || isDestroyed) return false
        return try {
            unlocked() && callingActivity == ComponentName(Caller.PKG, Caller.HOME) &&
                callingPackage == Caller.PKG && launchedFromPackage == Caller.PKG &&
                Caller.allowed(packageManager, launchedFromUid) &&
                PackageTrust.quick(packageManager, packageName, BuildConfig.VERSION_CODE.toLong(),
                    BuildConfig.VERSION_NAME, Caller.PERMISSION).applicationInfo?.uid == Process.myUid()
        } catch (_: Exception) { false }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (!BuildConfig.DEBUG) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (state != null || !verified()) return finish()
        val request = QuickWire.parse(intent, packageName) ?: return finish()
        if (request.toggle == null) {
            consent(request, null)
            return
        }
        // Read locally to explain exactly what the user would change. No result until confirmation.
        ui.launch {
            try {
                val cfg = read()
                if (!verified()) return@launch finish()
                consent(request, cfg)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { problem("无法读取快启配置") }
        }
    }

    private suspend fun read(): QuickConfig = (services.preferences.read() as Snapshot.Valid).value

    private fun page(title: String, message: String, actions: RoundMenu.() -> Unit) {
        if (isFinishing || isDestroyed) return
        val layout = RoundMenu(this).apply {
            filterTouchesWhenObscured = true
            header(title)
            note(message)
            actions()
            button("打开完整设置") {
                if (!consume()) return@button
                try {
                    startActivity(Intent(this@QuickReviewActivity, QuickLaunchSettingsActivity::class.java))
                } catch (_: RuntimeException) { /* No external fallback. */ }
                finally { finish() }
            }
            button("取消") { finish() }
        }
        current = layout
        setContentView(layout)
        layout.requestFocus()
    }

    private fun consent(request: QuickWire.Request, cfg: QuickConfig?) {
        val t = request.toggle
        val stale = cfg != null && !request.matches(cfg)
        val change = t != null && !stale
        val label = when {
            stale -> "仅刷新状态"
            !change -> "显示开关"
            request.expected -> "确认关闭"
            else -> "确认开启"
        }
        val title = if (change && t != QuickWire.Toggle.ENABLED) t.title else "快捷启动"
        val message = when {
            stale -> "快启配置已变化，未修改。\n刷新三项开关？"
            !change -> "允许系统设置显示快启、\n表冠方向和振动开关？"
            t == QuickWire.Toggle.ENABLED -> if (request.expected)
                "要关闭快捷启动吗？\n下次打开将进入设置" else "要启用快捷启动吗？\n已选应用保持不变"
            t == QuickWire.Toggle.REVERSED -> if (request.expected)
                "恢复默认滚动方向？\n仅影响快捷启动" else "反转表冠滚动方向？\n仅影响快捷启动"
            else -> if (request.expected) "关闭滚动时的振动？\n系统设置不受影响"
                    else "开启滚动时的振动？\n跟随系统振动设置"
        }
        page(title, message) {
            button(label) {
                if (!consume()) return@button
                if (submitted) return@button
                submitted = true
                ui.launch {
                    try {
                        val cfgNow = if (change) services.preferences.applyReviewed(request, requireNotNull(cfg))
                                     else read()
                        if (mayRespond()) {
                            request.reply.send(RESULT_OK, cfgNow.forSettingsHost().encode())
                        }
                        finish()
                    } catch (e: CancellationException) { throw e }
                    catch (_: RevisionConflict) { problem("快启配置已变化，\n请返回并重新刷新") }
                    catch (_: Exception) { problem("操作未完成，\n请在完整设置中核对") }
                }
            }
        }
    }

    private fun problem(message: String) {
        if (!verified()) return finish()
        // The failed operation cannot be retried. Only the independent settings and Cancel remain.
        used = false
        page("快捷启动", message) {}
    }

    private fun mayRespond() = foreground && hasWindowFocus() && verified()

    private fun consume(): Boolean {
        if (used || !mayRespond()) return false
        used = true
        return true
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (touchGuard.check(event.actionMasked, event.flags)) {
            ReviewTouches.Action.PASS -> return super.dispatchTouchEvent(event)
            ReviewTouches.Action.CANCEL -> {
                // Cancel the child's unoccluded DOWN. Do not replay coordinates as an UP.
                val cancel = MotionEvent.obtain(event.downTime, event.eventTime,
                    MotionEvent.ACTION_CANCEL, event.x, event.y, 0)
                try { super.dispatchTouchEvent(cancel) } finally { cancel.recycle() }
            }
            ReviewTouches.Action.DROP -> Unit
        }
        if (BuildConfig.DEBUG) android.util.Log.i("QuickReviewLab", "IGNORED_TOUCH")
        return true
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        val amount = event.wheel() ?: return super.dispatchGenericMotionEvent(event)
        current?.scrollBy(0, (-amount.coerceIn(-8f,8f) * 32f * resources.displayMetrics.density).roundToInt())
        return true
    }

    override fun onPause() {
        super.onPause()
        if (!isFinishing) finish()
    }
}

/** An overlay may disappear between DOWN and UP. Only a new, unobscured gesture can confirm. */
internal class ReviewTouches {
    enum class Action { PASS, CANCEL, DROP }
    private var blocked = false

    fun check(action: Int, flags: Int): Action {
        if (action == MotionEvent.ACTION_DOWN) blocked = false
        if (blocked) return Action.DROP
        val mask = MotionEvent.FLAG_WINDOW_IS_OBSCURED or MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED
        if (flags and mask == 0) return Action.PASS
        blocked = true
        return if (action == MotionEvent.ACTION_DOWN) Action.DROP else Action.CANCEL
    }
}
