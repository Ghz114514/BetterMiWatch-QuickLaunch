package com.ghzzz.bmw.ql.ui

import com.ghzzz.bmw.ql.domain.ConfirmMode
import com.ghzzz.bmw.ql.domain.Glass
import com.ghzzz.bmw.ql.domain.QuickConfig
import com.ghzzz.bmw.ql.domain.StartPolicy

internal fun materialTitle(material: Glass) = when (material) {
    Glass.NORMAL -> "普通"
    Glass.SOFT -> "弱光"
    Glass.HIGH_CONTRAST -> "高对比度"
    Glass.CLASSIC -> "经典深色"
}

/** Bind an immutable settings snapshot. Validation, I/O and navigation stay with the host. */
internal fun RoundMenu.controls(cfg: QuickConfig, supported: Boolean, managerAvailable: Boolean = true,
                                save: ((QuickConfig) -> QuickConfig) -> Unit) {
    header("操作设置")
    val policyTitle = when (cfg.startPolicy) {
        StartPolicy.FIXED -> "固定首选或第一项"
        StartPolicy.LAST -> "记住上次打开"
        StartPolicy.POSITION -> "记住上次滚动位置"
    }
    cycle("首选策略", policyTitle) {
        save { c ->
            val choices = StartPolicy.entries
            c.copy(startPolicy = choices[(c.startPolicy.ordinal + 1) % choices.size])
        }
    }
    toggle("表冠方向", if (cfg.crownReversed) "反向" else "默认", cfg.crownReversed) {
        save { it.copy(crownReversed = !it.crownReversed) }
    }
    toggle("刻度振动", if (cfg.haptics) "跟随系统" else "已关闭", cfg.haptics) {
        save { it.copy(haptics = !it.haptics) }
    }
    cycle("自动关闭", "${cfg.idleMs / 1000} 秒") {
        save { c ->
            val values = QuickConfig.IDLE_VALUES
            c.copy(idleMs = values[(values.indexOf(c.idleMs) + 1) % values.size])
        }
    }
    if (cfg.panelLongPress && !managerAvailable) note("面板长按进入设置 · 已开启\n启用同签名管理器后可关闭")
    else toggle("面板长按进入设置", if (cfg.panelLongPress) "已开启" else "已关闭", cfg.panelLongPress) {
        save { it.copy(panelLongPress = !it.panelLongPress) }
    }
    if (!cfg.panelLongPress && !managerAvailable) note("管理器不可用时临时恢复长按\n避免失去设置入口")
    val mode = if (supported) "自动 · 下键或点按" else "自动 · 仅点按"
    cycle("打开方式", if (cfg.confirmMode == ConfirmMode.AUTO) mode else "仅点按") {
        save { it.copy(confirmMode = if (it.confirmMode == ConfirmMode.TOUCH) ConfirmMode.AUTO else ConfirmMode.TOUCH) }
    }
    note(if (supported && cfg.confirmMode == ConfirmMode.AUTO)
        "从下键进入并停稳后，再单击下键打开右上应用。验证未通过时请点按。"
        else "请点按图标打开应用。")
}

internal fun RoundMenu.help(name: String, version: String, panelLongPress: Boolean = true) {
    header("使用说明")
    fun section(title: String, body: String) {
        note(title, accent = true, gap = 15f)
        note(body, gap = 5f)
    }
    section("绑定下键", "在系统按键设置中，\n将「下键单击」设为\n「$name」。")
    section("选择应用", "转动表冠或沿弧滑动，\n右上方是当前选择。\n点按任意图标即可打开。")
    section("关闭与设置", if (panelLongPress) "轻点空白处关闭面板，\n长按空白处进入设置。\n双击下键仍按系统设定执行。"
        else "轻点空白处关闭面板，\n长按进入设置已关闭。\n请从管理器打开快启设置。")
    section("设置首选", "在「管理应用」中调整顺序，\n或将某个应用设为首选。")
    section("操作设置", "点按首选策略、自动关闭\n或打开方式，即可切换选项。")
    section("首选策略", "可固定首选应用，\n也可记住上次打开的应用\n或上次滚动的位置。")
    note("记住滚动位置时，\n等图标停稳即可保存，\n无需打开应用。")
    note("版本 $version", gap = 19f)
}
