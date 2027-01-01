> 历史记录：本文原样保留旧版接入设计（API82 等历史配置）。当前 API102 与构建命令请见 [构建说明](../docs/BUILD.md)。

# 快捷启动 0.3.7 · 小米系统设置接入

## 选择与停用

仍用原来的包名 `com.ghzzz.bmw.ql`，版本码 11。A 保留小米桌面签名权限与原下键来源检查，Q 通过点按确认。两者均有可选 LSPosed 版和独立版。四种包共用配置和入口，每块表只选一种。管理器无需参与快启的运行。请勿卸载或清空数据。

- **Watch 5 eSIM 且已有兼容框架**。覆盖安装原渠道的 `-lsposed` 版。只为快启选择 `com.xiaomi.miwear.settings`，让设置进程重新加载后进入系统设置首页。无需为快启勾选桌面、系统框架、管理器或其他应用。快启可以单独加载，管理器的模块开关独立。
- **适配按实际能力判断**。196、202 以及后续固件都不靠增量版本号放行或拒绝。系统设置入口须通过下述宿主身份、权限、页面和接口检查。202 已由用户确认设备与设置包版本，仍需实测框架加载和原生行。任一条件不满足，可从管理器点「快捷启动」，或长按原有托盘空白处进入独立设置。普通桌面入口需要 Q。
- **下键与设置分开校验**。A 的下键确认保留 `grasslte`、API 35、小米系统桌面版本码 601003、平台签名、签名级权限及归属、系统绑定、两次入口形态与回焦等检查。去除增量号条件不代表已验证新系统的按键行为。自动模式不满足条件时仍可点按。Q 始终用点按确认。管理器 0.1.4 的系统设置挂接有独立的版本判断，本轮没有改动管理器。若管理器的原生行不出现，可直接从应用列表打开管理器。
- **关闭接入**。先在框架中停用快启模块，让设置进程重新加载，原生行随页面销毁而消失。可以继续用同一 APK，也可以同签名覆盖安装同渠道无模块版。已确认的快启偏好继续有效。需要恢复旧实现时用 0.3.6 同码回退包。系统设置页面异常时从框架侧停用，无需反复打开设置，不改系统授权。
- **异常或不显示**。不要放宽身份条件。优先走独立设置。如果系统设置在包切换时一直开着，先让设置进程重新加载。新旧 APK 不共享挂接对象。

## 如何使用

系统设置中的「快捷启动」由快启模块提供。点「显示开关」允许本次页面显示三项开关，或点「打开完整设置」进入原页面而不向宿主回传配置。再次点入口可刷新。实际切换要在快启内再次确认。取消与返回保留原值。独立页或托盘在此期间更新过配置时，旧请求只能刷新。新的操作需再次点击。

| 系统设置行 | 原设置 | 实际效果 |
| --- | --- | --- |
| 启用快启 | 首页 · 启用快启 | 关闭后入口打开快启设置，保留已选应用 |
| 反向表冠 | 操作设置 · 表冠方向 | 只改变快启内部滚动方向 |
| 刻度振动 | 操作设置 · 刻度振动 | 开启时遵守系统振动设置，不修改系统设置 |

管理器 0.1.4 的「BetterMiWatch → 快捷启动入口」仍只管管理器中入口的显示。不会代替「启用快启」。管理器和快启可以分别加载，两个入口都存在时仍单独授权、独立回读。

## 证据与代码

- **运行期检查**。设备为 `grasslte`，API 至少 35。设置应用和主进程 `com.xiaomi.miwear.settings`，首应用、原系统包、UID 1000，应用版本名 15 / 码 35，清单 minSdk 35 / targetSdk 30。当前单签名 SHA-256 为 `ACD34B850C0F3D743E4E22F564A711AC4EF5DF9464296D490BFDCCE237C4E9FF`。系统设置进程匹配且目标方法存在时注册回调。添加入口、发起请求和回读时再校验身份、权限、组件与页面。应用版本、签名或权限不符就跳过，不在进入页面时读取整个 APK。
- **证据范围**。`OS4.0.196.0.VOFAECNXM` 的本地设置 APK SHA-256 为 `76AFB4020C7F031BB8660A4BE728CBB1088C559098F2CB71ADAC9313A1C9762F`。下述偏移只来自该文件。用户确认实表为 `OS4.0.202.0.VOFAECNXM`，读到相同的设置应用包名与版本 35 / 15。仅凭版本相同无法推断两份 APK、接口、权限或运行效果完全相同。未取得 202 的完整宿主样本，未连接实表。
- [QuickSettingsHook.java](src/lsposed/java/com/ghzzz/bmw/ql/nativeprefs/QuickSettingsHook.java) 和 [AttachGuard.java](native/host/com/ghzzz/bmw/ql/nativeprefs/AttachGuard.java) 限定一个类自身声明的 public final 方法 `com.xiaomi.miwear.settings.MainSettingsActivity$MainSettingsFragment.onCreatePreferences(android.os.Bundle, java.lang.String): void`。仅当原方法成功返回、实例类型精确匹配时尝试追加。不修改返回值、异常、用户绑定或现有条目。
- 离线核对 `classes.dex` 的方法代码偏移。首页 `startPreferenceFragment` 为 `0x30af74`，目标方法为 `0x30aa80`，其中装入 `res/xml/prefs_main.xml`。原生 `RestrictedWearPreference(Context)`、`RestrictedWearSwitchPreference(Context)` 分别位于 `0x30cb84`、`0x30cd18`。这些偏移只用于说明证据，代码不按偏移挂接。
- [HomeRows.java](native/host/com/ghzzz/bmw/ql/nativeprefs/HomeRows.java) 通过宿主加载器和上下文构造原生行。先设置 `persistent=false`。独立键 `com.ghzzz.bmw.ql.entry.v1`，三个子键分别以 `.enabled`、`.reversed`、`.haptics` 结尾。与管理器的 `com.ghzzz.bmw.m.entry.v1` 无交集。开关有序相邻。仅清理本屏中对象相等的自有行，局部失败时保留入口。请求码为 `0x514c`，管理器用 `0x4b37`。弱引用、递增序号、活动页面、安装更新时间和签名检查共同过滤过期回调。无定时刷新。
- [QuickWire.java](native/protocol/com/ghzzz/bmw/ql/nativeprefs/QuickWire.java) 固定显式目标和动作 `com.ghzzz.bmw.ql.REVIEW_SWITCHES_V1`。读请求仅含字符串 `op=show` 和框架 `ResultReceiver` 类型的 `reply`。切换请求以三项之一作为 `op`，额外要求布尔 `expected` 和非负 Long `revision`。不接收新值、其他字段、URI、嵌套跳转或授权标志。授权后仅回复三个布尔值和用于冲突判断的配置修订号。普通 Activity 结果始终为空。应用清单、组件、已选项目、次序、履历和材质留在快启中。
- [Caller.java](src/lsposed/java/com/ghzzz/bmw/ql/identity/Caller.java)、[PackageTrust.java](native/protocol/com/ghzzz/bmw/ql/nativeprefs/PackageTrust.java) 和 [QuickReviewActivity.kt](src/bridge/kotlin/com/ghzzz/bmw/ql/QuickReviewActivity.kt) 检查宿主及快启的当前签名、版本、实际权限、目标组件和来源。调用页面必须是 `MainSettingsActivity`，调用包、系统提供的来源包和 UID 必须一致。正式确认页要求调用方原本持有 `android.permission.WRITE_SECURE_SETTINGS`，快启不请求该权限。宿主不可见、权限未实际授予、来源不可核实时不提供桥接。不创建额外的公共通道。
- 独立页保持签名权限 `com.ghzzz.bmw.ql.permission.OPEN_SETTINGS`、契约 1。正式确认页启用防截屏，拦截遮挡触摸，确认要求解锁、处于前台并有焦点。每个请求只用一次，重建不续办。[ReviewedSwitches.kt](src/bridge/kotlin/com/ghzzz/bmw/ql/ReviewedSwitches.kt) 复用原 DataStore，在事务中比较完整快照和版本，只反转指定字段。过期、损坏和更高格式不写。即使来自受信宿主也不能自动确认。若受信系统进程、框架或同进程模块本身已被完全控制，应用层的来源校验无法为该环境提供绝对隔离。
- [LSPosed 作用域](https://github.com/LSPosed/LSPosed/wiki/Module-Scope) 与 [Xposed API](https://api.xposed.info/reference/de/robv/android/xposed/XposedBridge.html) 用于确定入口边界。调用方校验参考 Android 的[明确共享启动身份](https://developer.android.com/reference/android/app/ActivityOptions#setShareIdentityEnabled(boolean))和[启动来源](https://developer.android.com/reference/android/app/Activity#getLaunchedFromPackage())。遮挡判断参考 Android 的[触摸遮挡防护](https://developer.android.com/privacy-and-security/risks/tapjacking)。具体小米类与签名以本地静态证据为准。

## 可重复验证

- 运行本工程的独立单测及 `NativeSettingsTest`。构建时仅 LSPosed 变体需要已校验的 API 82 编译依赖。快启不把框架实现打进 APK。
- 测试宿主 `qlhost` 只使用 SDK 的 PreferenceActivity、Preference、SwitchPreference，编入两套实际列表绑定代码。使用不同包名的 Quick Lab 与已有 Manager Lab 连接，均仅用于隔离模拟器。Quick Lab 要求固定测试证书、宿主版本和专用签名权限。正式版既不认测试宿主，也不认实验权限。测试宿主和任何实验 APK 都不属于交付安装包。
- 联调关注同意、取消、独立页更新后的冲突、开关顺序、重复挂载、错误页面、未知键、坏类型、作用域失败和部分挂载撤销。验包分别用 `Verify-Beta.ps1` 和 `Verify-Beta.ps1 -Lsposed`。用户安装和保数据回退使用已验签的成品。
- 模拟器不运行小米 APK 或 LSPosed。实机需核对框架加载、宿主查询可见性、实际权限、原生绑定顺序、实体下键和表冠、返回栈及长期功耗。之后遇到具体故障时，按实际失败的接口或校验项排查。
