# HDR 主链回归

在仓库根目录运行：

```sh
python3 tests/hdr-core/run.py
python3 tests/hdr-core/run.py fallback_exit specific_downgrade
```

需要 Python 3、JDK 17+ 和 Kotlin 编译器。脚本优先使用 `PATH` 中的
`kotlinc`，否则读取 `GRADLE_USER_HOME`（默认 `~/.gradle`）里的项目 Kotlin
编译器缓存；也可以通过 `KOTLIN_COMPILER_CLASSPATH` 指定编译器及其依赖。
脚本不执行 Gradle、不下载依赖，每次都在临时目录编译当前真实
`HdrBoostHook.kt`，每个场景在独立 JVM 中执行。

这些回归覆盖缺失曲线与比值上限为 1 时保持 SDR、合法曲线目标、GENERIC 退出、
GENERIC 中途切到 SPECIFIC 后退出、纯 SPECIFIC 退出、迟到队列任务失效、专项链
降级、ColorOS 原生设备捕获及比值恢复，以及跨前台用户的开关缓存。
禁用场景覆盖当前用户切换、亮度/HBM 与原生链路清理、瞬时失败重试、迟到的比值
回写、过期提亮任务失效，以及禁用期间的媒体和窗口生命周期。
ColorOS 上限热更新回归通过 DPC 边界回调驱动真实后处理 hook，覆盖 5→2→5 的
物理 nits 重算、发布比值时序、NaN 保留、禁用/结束/旧 generation 任务失效、缺失
handler 时延后重试，以及原生和 fallback 两条路径的下降硬上限与面板曲线约束。

Android、Xposed、配置和 SDR 矩阵是边界桩，因而不能替代 LSPosed、厂商 ROM
和屏幕硬件验收。
