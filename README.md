# BetterMiWatch 快捷启动

面向圆屏 Android 手表的三图标快捷托盘。支持实体下键、表冠选择和本地配置，可独立使用，不需要安装管理器。当前源码为 **0.3.9**（版本码 13，`com.ghzzz.bmw.ql`）。

**现成安装包：** 最近公开发行仍是原仓库 [v0.3.8-beta](https://github.com/Ghz114514/BetterMiWatch/releases/tag/v0.3.8-beta)。0.3.9 此处为源码，不把本地验证构建充当已验收发行 APK。

## 选择变体

| 变体 | 用法 |
| --- | --- |
| A (`probe`) | 受信的小米桌面下键路径可二次按键确认；不满足校验条件时降级为触控。 |
| Q (`standalone`) | 普通触控确认，不依赖专用小米按键路径。 |
| 可选 `-lsposed` | 仅在与手表和原生设置入口兼容时使用 API102 接入，作用域限小米设置；并非普通 A/Q 的运行要求。 |

同一块表只安装一种变体，保留应用包名和配置。原发行包与自签 APK 不可跨签名覆盖。使用 [BetterMiWatch 管理器](https://github.com/Ghz114514/BetterMiWatch) 时优先普通 A/Q，避免重复注入。0.3.9 的「面板长按进入设置」在安全设置入口不可用时自动恢复，不把用户锁在配置之外。

## 构建与证据

本仓库可独立构建 `quicklaunch`、`domain` 与模拟测试宿主 `qlhost`，无需克隆管理器。见 [构建、测试和验包命令](docs/BUILD.md)、[模块说明](quicklaunch/README.md)、[历史技术记录](TECHNICAL.md) 和 [第三方许可](THIRD_PARTY_NOTICES.md)。

[托盘样式历史预览](docs/compact-dark.png) · [浅色预览](docs/compact-light.png)

原联合仓的历史提交与发布不改写。此独立源码从原联合仓 [ca6236c](https://github.com/Ghz114514/BetterMiWatch/tree/ca6236ca644c54122568301cb4345adbda19f60f) 中已经公开的快启源码分出；生产功能与签名合同保持不变。

[问题反馈](https://github.com/Ghz114514/BetterMiWatch-QuickLaunch/issues) · [Apache License 2.0](LICENSE)
