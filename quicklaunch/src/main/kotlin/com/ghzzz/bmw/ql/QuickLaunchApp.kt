package com.ghzzz.bmw.ql

import android.app.*
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.os.*
import android.util.Log
import android.view.*
import android.window.OnBackInvokedDispatcher
import com.ghzzz.bmw.ql.domain.*
import com.ghzzz.bmw.ql.domain.Target
import com.ghzzz.bmw.ql.apps.AppCatalog
import com.ghzzz.bmw.ql.storage.ConfigRepository
import com.ghzzz.bmw.ql.ui.ArtCache
import com.ghzzz.bmw.ql.ui.Tray
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow

fun now() = SystemClock.elapsedRealtime()

class OpenPanel(val machine: PanelSession, var config: QuickConfig? = null) {
    internal var tray: Deferred<Tray?>? = null
    internal var source: Job? = null
    @Volatile internal var protectedOpen = false
}
class QuickLaunchApp : Application() {
    val disk = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val preferences by lazy { ConfigRepository(this, disk) }
    val apps by lazy { AppCatalog(this) }
    private val artStore = lazy { ArtCache(resources, cacheDir, disk) }
    val art by artStore
    private var latestSelection: Job? = null
    var current: OpenPanel? = null
        private set
    val wakes = MutableSharedFlow<Long>(extraBufferCapacity = 4)
    private var counter = SystemClock.elapsedRealtimeNanos()
    private val started = now()
    private val trace = ArrayDeque<String>()
    val artTheme: Int get() {
        val c = resources.configuration
        return 31 * (31 * c.densityDpi + c.uiMode) + c.locales.hashCode()
    }

    fun open(): OpenPanel {
        discard(current)
        return OpenPanel(PanelSession(++counter, now())).also { current = it }
    }

    fun discard(panel: OpenPanel?) {
        panel?.tray?.cancel()
        panel?.source?.cancel()
        panel?.machine?.close()
        if (current === panel) current = null
    }

    // Main thread queues history changes in order. A quick close and reopen must see the last step.
    fun savePosition(target: Target) {
        val prior = latestSelection
        latestSelection = disk.launch {
            prior?.join()
            try { preferences.rememberSelection(target) }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { record("POSITION_WRITE_FAILED") }
        }
    }

    suspend fun configForEntry(): com.ghzzz.bmw.ql.storage.Snapshot {
        latestSelection?.join()
        return preferences.read()
    }

    // Work belongs to the session, never the transparent Activity which will finish first.
    fun prepare(cfg: QuickConfig) = disk.async {
        val startedAt = now()
        val allowed = apps.available(cfg.items)
        val entries = cfg.order(allowed.keys).mapNotNull { allowed[it.component] }
        record("CATALOG ms=${now() - startedAt}")
        ensureActive()
        if (entries.isEmpty()) { art.forgetStored(); return@async null }
        val theme = artTheme
        val shell = now()
        var icons = shell
        art.prepare(entries, cfg.material, theme) {
            icons = now()
            record("SHELL ms=${icons - shell}")
        }.also { record("ICONS ms=${now() - icons}") }
    }

    /** Probe-only, volatile ring buffer. Never log package names, components, user data or raw intents. */
    @Synchronized
    fun record(event: String) {
        if (!BuildConfig.PROBE) return
        val line = "+${now() - started} $event"
        Log.i("QuickLaunchA", line)
        if (trace.size >= 40) trace.removeFirst()
        trace.addLast(line)
    }
    @Synchronized fun traceLines() = trace.reversed()

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (!artStore.isInitialized()) return
        record("TRIM $level")
        if (level == ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) art.hidden() else art.trim()
    }
}

abstract class WatchActivity : Activity() {
    internal val services get() = application as QuickLaunchApp
    internal val ui = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    internal var foreground = false
        private set

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT < 35) window.setDecorFitsSystemWindows(false)
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) {
                navigateBack()
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // The transparent router owns no UI. API 35 PhoneWindow can dereference a null
        // mDecor inside getInsetsController() before any view has been attached.
        if (this is QuickEntryActivity || isFinishing || isDestroyed) return
        val decor = window.peekDecorView() ?: return
        if (!decor.isAttachedToWindow) return
        try {
            val controller = decor.windowInsetsController ?: return
            controller.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsets.Type.systemBars())
        } catch (_: RuntimeException) {
            // Immersive mode is optional on OEM windows. Keep the content interactive.
            services.record("SYSTEM_BARS_UNAVAILABLE")
        }
    }

    internal fun unlocked(): Boolean = getSystemService(PowerManager::class.java).isInteractive &&
        !getSystemService(KeyguardManager::class.java).isKeyguardLocked &&
        !getSystemService(KeyguardManager::class.java).isDeviceLocked

    internal fun settings(add: Boolean = false) {
        val i = Intent(this, QuickLaunchSettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (add) i.putExtra("showPicker", true)
        startActivity(i)
    }

    protected open fun navigateBack() { finish() }

    @Suppress("DEPRECATION")
    @Deprecated("For API 30 to 32")
    final override fun onBackPressed() = navigateBack()

    override fun onResume() { super.onResume(); foreground = true }
    override fun onPause() { foreground = false; super.onPause() }
    override fun onDestroy() { ui.cancel(); super.onDestroy() }
}

internal fun MotionEvent.wheel(): Float? {
    if (actionMasked != MotionEvent.ACTION_SCROLL) return null
    return when {
        isFromSource(InputDevice.SOURCE_ROTARY_ENCODER) -> getAxisValue(MotionEvent.AXIS_SCROLL)
        isFromSource(InputDevice.SOURCE_MOUSE) -> getAxisValue(MotionEvent.AXIS_VSCROLL)
        else -> null
    }?.takeIf { it.isFinite() }
}
internal fun Context.dp(n: Float) = (n * resources.displayMetrics.density + .5f).toInt()
