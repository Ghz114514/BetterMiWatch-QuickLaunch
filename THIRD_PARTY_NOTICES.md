# 第三方组件与许可说明

本项目的原创代码采用 [Apache License 2.0](LICENSE)。以下清单按应用、构建和测试用途区分，依据工程依赖声明、对应 Maven POM 和 APK 内的版本标记整理。各组件保留上游许可与归属。构建过程中使用的组件与压缩后 APK 实际保留的内容可能不同。

## 应用与主要传递依赖

| 组件 | 版本 | 用途 | 上游许可 |
| --- | --- | --- | --- |
| [Kotlin Standard Library](https://github.com/JetBrains/kotlin) | 2.1.21 | Kotlin 运行时 | Apache-2.0 |
| [kotlinx.coroutines](https://github.com/Kotlin/kotlinx.coroutines) | 1.9.0 | Core、Android 协程调度 | Apache-2.0 |
| [AndroidX DataStore](https://developer.android.com/jetpack/androidx/releases/datastore#1.1.7) | 1.1.7 | DataStore、Core 及其适配器。原生库 `libdatastore_shared_counter.so` 随 DataStore 提供 | Apache-2.0 |
| [AndroidX CustomView](https://developer.android.com/jetpack/androidx/releases/customview) | 1.1.0 | 自绘视图的无障碍支持 | Apache-2.0 |
| [AndroidX](https://cs.android.com/androidx/platform/frameworks/support) | Core 1.3.0、Lifecycle Runtime 2.0.0、VersionedParcelable 1.1.0 | Android 平台兼容组件 | Apache-2.0 |
| [Okio](https://github.com/square/okio/) | 3.4.0 | DataStore 的传递依赖 | Apache-2.0 |

## 构建与测试

| 组件 | 版本 | 用途 | 上游许可 |
| --- | --- | --- | --- |
| [Gradle Wrapper / Gradle](https://github.com/gradle/gradle/tree/v8.9.0) | 8.9 | 仓库中的 Wrapper 脚本、JAR 与其下载的构建工具 | Apache-2.0，发行包中的其他组件另有许可 |
| [Android Gradle Plugin](https://android.googlesource.com/platform/tools/base) | 8.7.2 | Android 编译、检查和打包 | Apache-2.0 |
| [Kotlin Gradle Plugin](https://github.com/JetBrains/kotlin) | 2.1.21 | Kotlin 编译与 Gradle 集成 | Apache-2.0 |
| [JUnit 4](https://github.com/junit-team/junit4) | 4.13.2 | 单元测试 | [EPL-1.0](https://www.eclipse.org/legal/epl-v10.html) |
| [Hamcrest Core](https://github.com/hamcrest/JavaHamcrest) | 1.3 | JUnit 测试依赖 | [BSD-3-Clause](https://opensource.org/license/bsd-3-clause) |
| [Robolectric](https://github.com/robolectric/robolectric) | 4.14.1 | 本地 Android 行为与图形测试 | [MIT](https://opensource.org/license/mit) |

查看具体构建变体的依赖树，可在仓库根目录运行以下命令。

```sh
./gradlew :quicklaunch:dependencies --configuration standaloneBetaRuntimeClasspath
./gradlew :quicklaunch:dependencies --configuration probeBetaRuntimeClasspath
./gradlew :quicklaunch:dependencies --configuration standaloneDebugUnitTestRuntimeClasspath
```

Android SDK、构建工具与测试所需的 Android 平台文件由开发环境另行提供或下载，适用各自的许可。用户设备上的第三方应用图标由系统在本地提供，其权利归各自权利人所有。

## Gradle 发行包声明

以下保留 Gradle 8.9 发行包原始 `NOTICE`。其中的 `LICENSE` 指该发行包自带的许可证文件。

```text
=========================================================================
==  NOTICE file corresponding to the section 4 d of                    ==
==  the Apache License, Version 2.0,                                   ==
==  in this case for the Gradle distribution.                          ==
=========================================================================

This product includes software developed by
The Apache Software Foundation (http://www.apache.org/).

It includes the following other software:

Groovy (http://groovy-lang.org)
SLF4J (http://www.slf4j.org)
JUnit (http://www.junit.org)
JCIFS (http://jcifs.samba.org)
HttpClient (https://hc.apache.org/httpcomponents-client-4.5.x/)

For licenses, see the LICENSE file.

If any software distributed with Gradle does not have an Apache 2 License, its license is explicitly listed in the
LICENSE file.
```


## 可选系统设置接入

[libxposed API](https://github.com/libxposed/api) `io.github.libxposed:api:102.0.0`（Apache-2.0）仅用作可选模块编译接口，构建时通过公开 Maven Central 另行获取、摘要校验，本仓库不附其 AAR 或 JAR，任何 APK 均不包含该框架实现。[旧 Xposed API 82](https://api.xposed.info/) 仅适用于历史版本。SDK 测试宿主属于本项目自有测试代码，不包含原厂实现。

设备厂商固件、系统 APK 和已安装的第三方应用均不随仓库分发。
