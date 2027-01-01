# BetterMiWatch · 快启

在圆屏手表上，用一个小巧的三图标面板快速切换和打开应用。支持表冠滚动、触控选择，以及部分小米手表的实体下键操作。

快启可以独立使用，不需要安装 BetterMiWatch 管理器。

## 界面预览

| 深色预览 | 浅色预览 |
| --- | --- |
| ![深色托盘](docs/compact-dark.png) | ![浅色托盘](docs/compact-light.png) |

*以上为早期设计预览，实际样式以安装版本为准。*

## 下载与选择

[下载 1.0.0（公开测试版）](https://github.com/Ghz114514/BetterMiWatch-QuickLaunch/releases)。旧版 [v0.3.8-beta](https://github.com/Ghz114514/BetterMiWatch/releases/tag/v0.3.8-beta) 保留在原仓库。

| 版本 | 适合 |
| --- | --- |
| A | 支持兼容的小米下键操作；其他情况仍可触控选择。 |
| Q | 只需要普通触控与表冠操作。 |
| LSPosed | 需要独立系统设置入口的兼容环境（API102）。 |

同一块手表只安装一个变体。配合 [BetterMiWatch 管理器](https://github.com/Ghz114514/BetterMiWatch) 时建议使用普通 A/Q，避免重复设置入口。自行构建的 APK 可能与原发行包签名不同。

1.0.0 加入面板长按进入设置的开关；设置入口的恢复机制仍保留。

## 构建与开发

本仓库包含快启、核心逻辑及测试宿主，可独立构建。

- [构建与测试指南](docs/BUILD.md)
- [模块文档](quicklaunch/README.md)
- [技术记录](TECHNICAL.md)
- [第三方许可](THIRD_PARTY_NOTICES.md)

项目从 BetterMiWatch 原联合仓库分出，原有历史和发行仍保留。

## 感谢

感谢 [LSPosed](https://github.com/LSPosed/LSPosed) 与 [libxposed API](https://github.com/libxposed/api) 提供的框架和编译接口，以及 [BetterMiWatch 主项目](https://github.com/Ghz114514/BetterMiWatch#感谢) 中的其他应用、工具和设计参考。

## 关于

作者：一千兆赫（Vibe Coding / AI 辅助开发）

有使用上的问题或建议，欢迎提交 [Issue](https://github.com/Ghz114514/BetterMiWatch-QuickLaunch/issues)。

[Apache License 2.0](LICENSE)
