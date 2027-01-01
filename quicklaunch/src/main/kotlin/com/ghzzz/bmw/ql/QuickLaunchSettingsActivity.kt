package com.ghzzz.bmw.ql

import android.content.*
import android.os.Bundle
import android.view.MotionEvent
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.Toast
import com.ghzzz.bmw.ql.domain.*
import com.ghzzz.bmw.ql.apps.AppEntry
import com.ghzzz.bmw.ql.storage.Snapshot
import com.ghzzz.bmw.ql.ui.*
import kotlinx.coroutines.*
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

class QuickLaunchSettingsActivity : WatchActivity() {
    private enum class Page { HOME, ORDER, PICK, ITEM, ACTIONS, APPEARANCE, HELP, TRACE, RESET }
    private data class Route(val page: Page, val item: String = "", var position: Bundle? = null)
    private val pages = mutableListOf(Route(Page.HOME))
    private val route get() = pages.last()
    private var menu: RoundMenu? = null
    private var displayed: Route? = null
    private var cfg = QuickConfig()
    private var rows: List<AppEntry> = emptyList()
    private var byId: Map<String,AppEntry> = emptyMap()
    private var loading: Job? = null
    private var drawing: Job? = null
    private val saving = AtomicBoolean(false)
    private var needsRefresh = false
    private var valid = false
    private var loadState: Snapshot? = null
    private var observed = false
    private var scrollFraction = 0f
    private var showHint = false
    private val needsPicker get() = pages.any { it.page == Page.PICK }
    private val changed = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!observed) return
            // ADDED completes a replacement. The picker must also discover new apps.
            if (intent.action == Intent.ACTION_PACKAGE_REMOVED &&
                intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return
            val pkg = intent.data?.schemeSpecificPart
            if (valid && !needsPicker && !saving.get() && loading?.isActive != true &&
                pkg != null && pkg != ManagerAccess.PKG && cfg.items.none { it.packageName == pkg }) return
            services.art.trim()
            reload()
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        showHint = intent.getBooleanExtra("showPicker", false)
        val stack = state?.getBundle("pages")
        if (stack != null) {
            pages.first().position = stack.getBundle("position0")
            for (i in 1 until stack.getInt("size")) {
                val page = Page.entries.find { it.name == stack.getString("page$i") } ?: break
                pages.add(Route(page, stack.getString("item$i").orEmpty(), stack.getBundle("position$i")))
            }
        } else if (showHint) pages.add(Route(Page.PICK))
        showStatus("正在读取应用")
    }

    private fun rememberPosition() {
        displayed?.position = menu?.position()
    }

    override fun onSaveInstanceState(out: Bundle) {
        rememberPosition()
        super.onSaveInstanceState(out)
        // Only navigation state is restorable. Always reload configuration and app identity.
        out.putBundle("pages", Bundle().apply {
            putInt("size", pages.size)
            pages.forEachIndexed { i, route ->
                putString("page$i", route.page.name)
                putString("item$i", route.item)
                putBundle("position$i", route.position)
            }
        })
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addDataScheme("package")
        }
        registerReceiver(changed, filter)
        observed = true
        reload()
    }
    override fun onStop() {
        if (observed) { unregisterReceiver(changed); observed = false }
        loading?.cancel()
        drawing?.cancel()
        rememberPosition()
        super.onStop()
    }

    private fun showStatus(message: String) {
        displayed = null
        drawing?.cancel()
        menu = RoundMenu(this).also {
            it.header("快捷启动")
            it.note(message)
            setContentView(it)
        }
    }

    private fun reload() {
        if (!observed || isFinishing) return
        if (saving.get()) { needsRefresh = true; return }
        rememberPosition()
        loading?.cancel()
        drawing?.cancel()
        val fullList = needsPicker
        loading = ui.launch {
            try {
                val data = services.preferences.read()
                // Settings and preview need only live, verified configured targets. A picker
                // below an item editor still needs the complete set when the user goes back.
                val installed = when {
                    data !is Snapshot.Valid -> emptyList()
                    fullList -> withContext(Dispatchers.IO) { services.apps.all() }
                    else -> services.apps.available(data.value.items).values.toList()
                }
                loadState = data
                if (data is Snapshot.Valid) cfg = data.value
                rows = installed
                byId = rows.associateBy { it.id }
                valid = data is Snapshot.Valid
            } catch (c: CancellationException) { throw c }
              catch (_: Exception) { valid = false; loadState = null }
            render()
        }
    }

    private fun push(page: Page, item: String = "") {
        if (saving.get()) return
        rememberPosition()
        scrollFraction = 0f
        pages.add(Route(page,item))
        if (page == Page.PICK) {
            showStatus("正在读取应用")
            reload()
        } else render()
    }

    override fun navigateBack() {
        if (pages.size == 1) finish()
        else {
            scrollFraction = 0f
            val leavingPicker = route.page == Page.PICK && loading?.isActive == true
            pages.removeAt(pages.lastIndex)
            if (leavingPicker) {
                loading?.cancel()
                if (!valid) { reload(); return }
            }
            render()
        }
    }
    private fun root() {
        pages.subList(1, pages.size).clear()
        pages.first().position = null
        scrollFraction = 0f
        render()
    }

    private fun message(text: String) {
        if (!isFinishing) Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }

    private fun save(pop: Boolean = false, change: (QuickConfig) -> QuickConfig) {
        if (!valid || !saving.compareAndSet(false,true)) return
        val original = route
        val base = cfg
        loading?.cancel()
        val operation = services.disk.async { runCatching {
            services.preferences.updateSettings(base) { latest ->
                val next = change(latest)
                if (latest.panelLongPress && !next.panelLongPress && !ManagerAccess.available(services))
                    throw java.io.IOException("需保留可用的设置入口")
                next
            }
        } }
        ui.launch {
            val updated = operation.await().getOrNull()
            saving.set(false)
            if (updated == null) {
                message("配置有变动，已重新读取")
                reload()
                return@launch
            }
            cfg = updated
            if (needsRefresh) { needsRefresh = false; reload(); return@launch }
            if (pop && route === original) navigateBack()
            else {
                rememberPosition()
                render()
            }
        }
    }

    private fun recover(backup: Boolean) {
        if (!saving.compareAndSet(false,true)) return
        val op = services.disk.async { runCatching { services.preferences.recover(backup) } }
        ui.launch {
            if (op.await().isFailure) message("未能恢复，已保留原配置")
            saving.set(false)
            pages.clear(); pages.add(Route(Page.HOME)); reload()
        }
    }

    private fun available(): List<AppEntry> {
        val allowed = cfg.items.filter { target ->
            byId[target.component]?.let { target.isSameInstall(it.target,it.history) } == true
        }.map { it.component }.toSet()
        return cfg.order(allowed).mapNotNull { byId[it.component] }
    }

    private fun render() {
        if (isFinishing || isDestroyed || !observed) return
        drawing?.cancel()
        val current = RoundMenu(this, route.position)
        displayed = route
        menu = current
        val pictures = mutableListOf<Pair<ImageView, AppEntry>>()
        var preview: FrameLayout? = null
        val usable = available()
        val mapping = usable.associateBy { it.id }
        val currentMaterial = cfg.material
        fun entry(item: AppEntry, detail: String?, add: Boolean = false, click: () -> Unit) {
            current.appRow(item.id, item.label, detail, add = add, action = click)?.let {
                pictures.add(it to item)
            }
        }
        with(current) {
            if (!valid) recoveryPage()
            else when (route.page) {
                Page.HOME -> {
                    header("快捷启动")
                    toggle("启用快启", if (cfg.enabled) "已开启" else "已关闭", cfg.enabled) {
                        save { it.copy(enabled = !it.enabled) }
                    }
                    if (!cfg.enabled) note("关闭后，启动入口会打开设置")
                    if (cfg.items.isEmpty()) row("添加应用", "最多 ${QuickConfig.LIMIT} 个") { push(Page.PICK) }
                    else row("管理应用", "${usable.size} 个可用 · 共 ${cfg.items.size} 个") { push(Page.ORDER) }
                    if (showHint && usable.isNotEmpty()) note(if (cfg.panelLongPress) "点图标打开应用\n长按面板空白回到设置" else "点图标打开应用\n请从管理器打开设置")
                    row("操作设置", "首选、表冠与超时") { push(Page.ACTIONS) }
                    row("柔光玻璃", materialTitle(cfg.material)) { push(Page.APPEARANCE) }
                    if (usable.isNotEmpty()) preview = preview()
                    row("使用说明", if (BuildConfig.PROBE) "小米下键版" else "独立版") { push(Page.HELP) }
                    if (BuildConfig.PROBE) row("入口诊断", "仅记录本次运行") { push(Page.TRACE) }
                    button("完成") { finish() }
                }
                Page.ORDER -> {
                    header("应用顺序")
                    if (cfg.items.size < QuickConfig.LIMIT) button("添加应用") { push(Page.PICK) }
                    else note("已达 ${QuickConfig.LIMIT} 项上限")
                    cfg.items.forEachIndexed { i, saved ->
                        val app = mapping[saved.component]
                        val open = { push(Page.ITEM, saved.component) }
                        if (app == null) appRow(saved.component, "不可用", saved.packageName, missing = true, action = open)
                        else {
                            val first = cfg.startPolicy == StartPolicy.FIXED && usable.firstOrNull()?.id == app.id
                            entry(app, "第 ${i+1} 位" + if (first) " · 首选" else "", click = open)
                        }
                    }
                    if (cfg.items.isEmpty()) note("尚未添加应用")
                }
                Page.PICK -> {
                    header("选择应用")
                    button("完成 · ${cfg.items.size}/${QuickConfig.LIMIT}") { root() }
                    if (rows.isEmpty()) note("暂无可添加的应用")
                    val chosen = cfg.items.associateBy { it.component }
                    val duplicates = rows.groupingBy { it.label }.eachCount()
                    rows.forEach { app ->
                        val old = chosen[app.id]
                        val active = old != null && app.id in mapping
                        val detail = when {
                            active -> "已添加 · 管理"
                            old != null -> "应用已更换 · 重新选择"
                            (duplicates[app.label] ?: 0) > 1 -> app.id
                            else -> null
                        }
                        entry(app, detail, add = !active) {
                            when {
                                active -> push(Page.ITEM, app.id)
                                old != null -> save { c -> c.copy(items = c.items.map { if (it == old) app.target else it }) }
                                cfg.items.size >= QuickConfig.LIMIT -> message("最多可以选择 ${QuickConfig.LIMIT} 个应用")
                                else -> save { it.add(app.target) }
                            }
                        }
                    }
                    button("完成选择") { root() }
                }
                Page.ITEM -> {
                    val id = route.item
                    val i = cfg.items.indexOfFirst { it.component == id }
                    header("管理应用")
                    if (i < 0) note("该项已移除")
                    else {
                        val app = mapping[id]
                        note(app?.label ?: cfg.items[i].packageName, accent = true)
                        if (app != null) button("设为首选") {
                            save(true) { it.copy(startPolicy = StartPolicy.FIXED, preferred = id) }
                        }
                        if (i > 0) button("上移一位") { save { it.move(id,-1) } }
                        if (i < cfg.items.lastIndex) button("下移一位") { save { it.move(id,1) } }
                        button("从快启移除", danger = true) { save(true) { it.remove(id) } }
                    }
                }
                Page.ACTIONS -> controls(cfg, BuildConfig.PROBE && LauncherGate.matchesVersion(), ManagerAccess.available(this@QuickLaunchSettingsActivity)) { save(change = it) }
                Page.APPEARANCE -> {
                    header("柔光玻璃")
                    if (usable.isNotEmpty()) preview = preview()
                    Glass.entries.forEach { mode ->
                        choice(materialTitle(mode), cfg.material == mode) {
                            if (cfg.material != mode) save { it.copy(material = mode) }
                        }
                    }
                }
                Page.HELP -> help(getString(R.string.app_name), BuildConfig.VERSION_NAME, cfg.panelLongPress)
                Page.TRACE -> {
                    val trace = if (BuildConfig.PROBE) services.traceLines() else emptyList()
                    header("入口诊断")
                    note("新记录在前\n时间为进程启动后的毫秒数")
                    if (trace.isEmpty()) note("暂无入口事件")
                    trace.forEach { note(it) }
                }
                Page.RESET -> { header("快捷启动"); note("当前配置正常") }
            }
            if (!valid || route.page != Page.HOME) button(if (pages.size == 1) "关闭" else "返回") { navigateBack() }
        }
        setContentView(current)
        if (preview == null && pictures.isEmpty()) return
        val theme = services.artTheme
        drawing = ui.launch {
            preview?.let { holder ->
                val tray = runCatching { withContext(Dispatchers.Default) {
                    services.art.prepare(usable, currentMaterial, theme)
                } }.getOrNull()
                ensureActive()
                if (tray != null && menu === current) holder.addView(TrayPreview(this@QuickLaunchSettingsActivity, tray))
            }
            for ((view,item) in pictures) {
                ensureActive()
                val image = withContext(Dispatchers.IO) { services.art.icon(item,theme) }
                if (menu !== current) return@launch
                view.setImageBitmap(image.bitmap)
            }
        }
    }

    private fun RoundMenu.recoveryPage() {
        header(if (route.page == Page.RESET) "重置快启" else "快捷启动")
        when (loadState) {
            Snapshot.Broken -> {
                if (route.page == Page.RESET) {
                    note("重置后需要重新选择应用。\n原文件会单独保留。")
                    button("确认重置", danger = true) { recover(false) }
                } else {
                    note("配置无法读取，未覆盖原文件")
                    button("恢复上一次配置") { recover(true) }
                    row("重置选项") { push(Page.RESET) }
                }
            }
            is Snapshot.Newer -> note("配置来自更新版本，请先更新快捷启动")
            else -> { note("暂时无法读取配置"); button("重试") { reload() } }
        }
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        val amount = event.wheel()
        val list = menu
        if (amount != null && amount.isFinite() && list != null) {
            scrollFraction += amount.coerceIn(-8f,8f) * (32f * resources.displayMetrics.density) *
                if (cfg.crownReversed) 1 else -1
            val pixels = scrollFraction.roundToInt()
            scrollFraction -= pixels
            list.scrollBy(0,pixels)
            return true
        }
        return super.dispatchGenericMotionEvent(event)
    }
}
