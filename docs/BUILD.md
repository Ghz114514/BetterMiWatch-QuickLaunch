# 快启本地构建

JDK 21、Android SDK Platform 35、Gradle Wrapper 8.9（AGP 8.7.2、Kotlin 2.1.21、Java 17 目标）。设置 `JAVA_HOME` 与 `ANDROID_HOME`，安装 Android SDK Build Tools 36.0.0（验包脚本默认使用）。首次构建需要从标准依赖仓解析依赖。

在仓库根目录运行（Windows PowerShell 7；Linux/macOS 可改用 `pwsh` 和 `./gradlew`）：

```powershell
.\Prepare-Native.ps1
.\gradlew.bat :domain:test :quicklaunch:testStandaloneDebugUnitTest :quicklaunch:testProbeDebugUnitTest :qlhost:assembleDebug
.\gradlew.bat :quicklaunch:assembleStandaloneBeta :quicklaunch:assembleProbeBeta :quicklaunch:lintVitalStandaloneBeta :quicklaunch:lintVitalProbeBeta
.\gradlew.bat :quicklaunch:assembleStandaloneLsposed :quicklaunch:assembleProbeLsposed :quicklaunch:lintVitalStandaloneLsposed :quicklaunch:lintVitalProbeLsposed
.\Verify-Beta.ps1
.\Verify-Beta.ps1 -Lsposed
```

API102 变体和相关单元测试使用固定摘要的原版 `io.github.libxposed:api:102.0.0` 作编译接口。`Prepare-Native.ps1` 将经过验证的 JAR 放入忽略目录 `.buildenv/native016/`。不将外部框架代码打进 APK，不需要管理器项目、设备厂商软件或实际 LSPosed 环境来编译。普通 A/Q 的运行不依赖这个接口。

`standalone` 对应 Q，`probe` 对应 A。应用 APK 位于 `quicklaunch/build/outputs/apk/`；SDK 模拟宿主 `qlhost` 是测试专用应用，不属于交付。原联合仓的双模块测试宿主保留在旧 Git 历史中；新宿主只编译快启自身的设置适配。

默认为本地测试证书。`Verify-Beta.ps1` 可只读校验版本、签名、权限、组件和 API102 作用域，不连接手表。仅在核对本项目原发行身份时附加 `-RequirePublishedSigner`。自签产物不能当作原发行包覆盖安装，签名级设置协作在身份不匹配时按设计不会开启。不要替换密钥、绕过签名检查或为覆盖安装清除用户数据。

独立仓的本地构建不等于运行时实表验收。[既有发行与实表说明](https://github.com/Ghz114514/BetterMiWatch/releases/tag/v0.3.8-beta) 保留在原联合仓。

## 拆仓验收

在独立检出中使用本地依赖缓存及新生成的测试证书：A/Q 普通和 API102 共 4 种变体构建并通过 lintVital，SDK 模拟宿主构建通过。纯 Kotlin 54 项、A 与 Q 各 101 项（合计 256 项）全部通过，0 失败、0 跳过。4 个 APK 通过签名、包名、组件、权限与 API102 作用域检查。未连接实体手表，没有发布本地签名 APK。
