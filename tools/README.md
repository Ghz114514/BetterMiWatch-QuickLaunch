# 玻璃托盘静态纹理

`BakeGlass.java` 只在开发机运行。它用一段圆弧和两个圆头计算表面到中心线的距离，再合成乳白底色、漫反射、边缘高光和壳外阴影。算法没有输入图片，既不读取表盘，也不读取参考图或已安装应用。经典深色复用早一版的底色、双层阴影与轮廓算法，使用同一条新弧线。图标原色、表面光和右上选中光由手表端 `ArcRenderer` 处理。

## 在工程根目录复核

使用带 `java.desktop` 模块的 JDK 17 或更新版本。下面是 PowerShell 命令。将 `JAVA_HOME` 指向本地 JDK，若 `java` 已在 PATH 中，也可直接调用 `java`。

```powershell
& "$env:JAVA_HOME\bin\java.exe" '-Djava.awt.headless=true' tools/BakeGlass.java
```

默认只读校验，重新计算十二张纹理，并对照项目中每张 PNG 解码后的尺寸和全部 ARGB 像素。不同 JDK 的 PNG 压缩字节可能不同，校验按像素进行。任一资源缺失或不符，进程以非零状态退出。

## 生成缺少的纹理

```powershell
& "$env:JAVA_HOME\bin\java.exe" '-Djava.awt.headless=true' tools/BakeGlass.java --write
```

写入位置为 `quicklaunch/src/main/res/drawable-nodpi/glass_{soft,normal,high,classic}_{1,2,3}.png`。带 `--write` 也只新建缺失文件，遇到与算法不同的已有图会保留原图并报错。调整算法时可在独立的工作副本里先备份旧资源，再将需要重算的文件移出该资源目录。确认生成结果后才合入工程。

## 对齐与验证

- 以 480 × 480 虚拟表盘为基准，表盘圆心 (240, 240)，托盘弧心 (253.856406, 248)，弧半径 156，半宽 54，首项 30°，步距 34°。首项中心向上、末项中心向左各留 87 像素，右下边界在 (480, 480)。外壳纹理保留透明通道，图标未烘入。
- 一、二、三槽纹理分别为 179 × 241、245 × 241 和 335 × 241。三槽单张按 ARGB_8888 计算为 322,940 字节。Android 按原始像素大小解码，并映射回保留小数的裁剪矩形。实际屏幕适配由外层 Canvas 变换完成。
- 这十二个资源作为普通 Android 源资源提交。正常构建无须运行 Java 生成器。设备只解码所选材质和对应槽数的那一张，在手表端没有距离场逐像素循环。
- 改动几何时同步检查 `ArcGeometry`、`GlassTrack.load`、生成器中的常量和 `GlassTextureTest`。随后用 `NativeRenderingTest` 查看浅色与深色底图、单独外壳及图标、换档过程。运行本工具不能证明实机首帧耗时或帧率已有改善。
