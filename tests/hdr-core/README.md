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
降级、ColorOS 原生设备捕获及比值时序，以及跨前台用户的开关缓存。
禁用场景覆盖当前用户切换、亮度/HBM 与原生链路清理、瞬时失败重试、迟到的比值
回写、过期提亮任务失效，以及禁用期间的媒体和窗口生命周期。
ColorOS 上限热更新回归通过 DPC 边界回调驱动真实后处理 hook，覆盖 5→2→5 的
物理 nits 重算、发布比值时序、NaN 保留、禁用/结束/旧 generation 任务失效、缺失
handler 时延后重试，以及原生和 fallback 两条路径的下降硬上限与面板曲线约束。

ColorOS 退出回归将后处理的 SDR 目标与下游已提交的 current nits 分开：目标已经
等于 SDR 时仍应设置退出专用 no-animation，真实比值仍为 5 时继续补偿，随后按
5→4→2→1 的样本更新压暗。覆盖禁用后的 owned cleanup、setter 调用重试、NaN
有界释放、新 generation 使旧恢复任务失效，以及主屏 0、其他显示 5 和未知对象的
路由隔离。原有 ColorOS「逻辑退出立即强写比值 1」断言会掩盖亮闪，现改为高比值
仍保留补偿、收到实际基线样本后才回到 1；AOSP 的恢复断言保持原义。
另用 DPC 重算回调内切换 generation 的重入用例，检查旧清理任务不能覆盖新一轮
恢复标志和驱动归属。

`coloros_exit_setter_retry` 只证明 setter 调用失败后会重试，并在仍收到高 current
nits 时保留补偿。它不模拟 ROM 动画器，也不证明重新构建相同目标能打断已开始的
SDR ramp：本 ROM 在目标亮度对与 barScale 均未改变时会跳过重新 animate，后续
builder 上的 no-animation 标志不能证明旧 ramp 已被打断。该情形继续依靠 current
nits 样本更新补偿，实际动画是否提早结束仍需设备证据。

`coloros_exit_sticky_zero_rates` 按本 ROM 的 builder 规则保存 HDR/SDR 两个 rate，
在已确认命中的 convert 入口设置双零，再模拟后续清 no-animation 标志及正 rate
覆盖，检查已经是 SDR 的目标仍保留双零。它证明发布的 rate 输入没有被后处理覆盖，
不证明面板已经落亮；after postProcessing 的一次节流日志也只读取返回 state 的
rate/sdrRate，不修改返回对象。

媒体会话用例通过真实 hook 检查集合先更新再失效 SF 证据、重复 PLAYING 不反复
清缓存，以及退出后的 250ms 单次补查。测试时钟可单调推进，handler 按到期时间和
所属对象保存队列，因而能检查 249ms 尚未补查、250ms 正好补查和新播放取消旧补查。
窗口用例覆盖 HDR 窗口变为不可见与 removeWindow 的失效和补查；会话入场序号用例
检查上一轮的 1x 样本不能提前结束新一轮高背光的退出恢复。
退出初始化竞争用例在读取旧 5x 快照后用闩锁暂停初始化，交付唯一的最终 1x 回调，
再让初始化完成；另覆盖已初始化但 disabled watcher 尚未放下 hdrOn 的同一回调。
禁用前置窗口用例还检查属性已关闭、watcher 尚未接管 cleanup 时，本模块已拥有的
HDR 会话仍能记录最终 1x 样本，且只读观察不会执行新的提亮。

Android、Xposed、配置和 SDR 矩阵是边界桩，因而不能替代 LSPosed、厂商 ROM
和屏幕硬件验收。current nits 回调是 ROM 已提交背光值的观察点，不能证明面板帧已
经显示；stop 到 nits 回落的延迟以及 nits 比值与压暗系数的乘积仍需设备采样验收。
