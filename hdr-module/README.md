# FkHDR — 独立 HDR 提亮修复模块

> 当前版本：v1.8.2 / versionCode 36（libxposed API 102）。实现细节与 AOSP 基线见 [docs/aosp-alignment.md](../docs/aosp-alignment.md)。
> 历史实机状态：Redmi 22041216C / Android 15 / HyperOS 在 v1.7.6 验收通过（专项链系统自算）；一加平板 Pro OPD2404 / Android 16 / ColorOS 在 v1.7.6 验收通过（原生驱动 + GENERIC 兜底，关掉 HDR 后比值 2 秒内回落），v1.8.0 在同一台平板上复验 SDR 压暗。这些记录不代表本轮源码或 Android 12 已完成真机验收。静态作用域写在 APK 里，无需手动勾选作用域。

| 项 | 值 |
|---|---|
| 包名 | `io.github.benbaobaoshigemi.fkhdr` |
| 最低系统 | Android 12（API 31） |
| 入口 | `io.github.fkhdr.FkModule`（注册在 `META-INF/xposed/java_init.list`） |
| 作用域 | `META-INF/xposed/scope.list`：`system`（system_server 的伪包名，不能写 `android`）+ `com.android.providers.settings`（免 root 写开关/上限），`staticScope=true` |
| 依赖 | `io.github.libxposed:api:102.0.0`（compileOnly，运行时由框架提供）；不用 Compose、不用 androidx |

---

## 为什么独立

原 FkOScreen 模块把 HDR 提亮和多个 ColorOS 专属功能放在一起。FkHDR 只负责 HDR 链，并在 AOSP 分支始终保留 GENERIC 兜底，避免只依赖某一种 ROM 的私有字段。

---

<a id="api-compatibility"></a>

## API 等级与功能差异

主模块、历史模块与探针播放器的 `minSdk` 均为 **31（Android 12）**，不再维护低于此版本的兼容分支。这是项目的支持下限，并不表示 Android 12 才开始支持 HDR：例如 `Display.getHdrCapabilities()` 从 API 24 就已存在。**满足系统版本下限，只表示满足 APK 的版本要求，不保证每项 HDR 功能可用。** 还需要兼容的模块框架、ROM 接口、面板与显示合成链路。

| 系统 / API 等级 | 可依赖的版本边界 | 功能限制与验收方式 |
|---|---|---|
| Android 12 / 12L，API 31 / 32 | 满足本项目最低系统版本；按运行时探测尝试 OEM 或 GENERIC 链路 | 没有 API 34 新增的公开比值查询/监听接口，也不能假定具备 Android 13 的系统 SDR 调光链路。按 ROM 日志、HDR 识别、亮度与退出恢复逐项验证。 |
| Android 13，API 33 | 系统提供 SDR 调光框架，实际支持取决于 HWC/HAL 与设备实现 | 仍没有上述公开比值接口；不能仅凭版本号认定提亮、逐层压暗或模块颜色矩阵一定有效。 |
| Android 14 及以上，API 34+ | 提供 `Display.getHdrSdrRatio()`、`isHdrSdrRatioAvailable()` 与 `registerHdrSdrRatioChangedListener(Executor, Consumer<Display>)` | 应先检查比值可用性，再观察播放与退出变化。接口存在、比值有限或验收 App 显示支持，都不能单独证明面板提亮或 HWC 调光正确。 |

厂商可能回移、修改或省略内部字段与方法，因此模块仍按运行时能力安装钩子，不用 API 等级强行打开私有通路：

- **面板提亮 / HBM**：需要可用的原生驱动，或可信的亮度曲线与一致量纲；没有可信目标就保持系统亮度，不用峰值强推。
- **专项链 / GENERIC**：专项链需通过曲线与比值写入验证，失配则降级；GENERIC 安装成功仅表示可以尝试可用钩子，不保证实际增亮或发布比值。
- **比值发布**：只有 ROM 实际提供相应字段、回调与同步条件时才尝试。把 APK 下限设为 31 不会给旧系统补上 API 34 的公开接口；内部 NaN 表示比值不可用。
- **SDR 压暗**：系统的 HWC 逐层调光与本模块 ColorOS 路径的 `SurfaceControl` 颜色矩阵是两条路径。后者按观测比值作用于登记的 SDR 窗口；记录中的一加平板 Pro 上仅 CLIENT 合成图层可见变暗，不能保证 DEVICE 合成或其它设备同样有效。AOSP 路径不重复施加该矩阵，也不代表系统调光一定可用。
- **ColorOS 快速退出**：依赖可识别的主屏 DPC、厂商亮度 builder 的无动画 / 零速率接口和下游 nits 回调。模块按运行时能力尝试加速 SDR 恢复；私有接口缺失时不会因 API 等级达标就认定加速成功，也不强写比值冒充背光已经回落。
- **硬件上限**：HDR 格式、面板峰值和 HWC 能力由设备决定，模块不能补出硬件缺失的 HDR 输出能力。

验收时先确认模块已加载，再核对 HDR 进入、亮度变化与退出恢复；只有设备实际提供比值时才增加该项检查。`dumpsys display` 缺少 `hdrSdrRatio` 或公开接口报告不可用，均不能单独证明模块加载失败。历史记录中的 2 秒回落与具体比值只是对应样机结果。

这里的 API 31 / 34 是 **Android SDK API 等级**；主模块要求的 **libxposed API 102** 是模块框架接口版本，两者不是同一套编号。基础 HDR 能力、公开比值接口和实际混合调光也应分别判断。

官方依据：[Display API 参考](https://developer.android.com/reference/android/view/Display)、[API 34 的 Display 接口变更](https://developer.android.com/sdk/api_diff/34/changes/android.view.Display)、[AOSP 混合 SDR/HDR 与 SDR 调光](https://source.android.com/docs/core/display/mixed-sdr-hdr)、[非 SDK 接口限制](https://developer.android.com/guide/app-compatibility/restrictions-non-sdk-interfaces)。

## 支持与兜底

| 平台 | 主链路 | 兜底 |
|---|---|---|
| ColorOS / 一加 / OPPO / realme | OEM 原生提亮驱动、后处理与 feature 钩子 | OPPO 通路失配时尝试 AOSP 兜底，仍受可用字段和曲线限制 |
| 类原生 / AOSP 显示栈 | 运行时验证成功后使用专项链（spline + 比值接管） | 始终尝试安装 request/state 捕获、亮度注入、比值发布、媒体/WMS 检测与 watcher；实际可用项由 ROM 决定 |
| 其他 | 通用 DPC / WMS / 媒体会话 / HDR 检测 | 找不到私有字段时不写系统状态，保持原路径 |

专项链只是运行时优化开关：`splineInstalled`、`ratioBypassInstalled`、`ratioBypassVerified` 全部成立才抑制 GENERIC 补偿；任一环节失败、曲线被系统换回、或 2 秒内仍没有有限有效比值，watcher 退回 GENERIC。

AOSP 分支不再强制 `isSupportSdrToHdrRatio()`，也不再写 `mSupportUltraHDR` / `mForceSurfaceControl`。无效比值计算保留 `Float.NaN`；在存在对应内部字段和更新方法的设备上，`hookRatioAvailability()` 会在重建 `DisplayDeviceInfo` 前把 NaN 归一成 `1.0`，让应用有机会注册后续比值监听。这会主动改变「不可用」的报告语义，不是 AOSP 对设备调光能力的认证，也不能补出旧系统缺少的公开 API。ColorOS 分支的 OPPO Ext feature 钩子与 HBM 控制器字段是另一套设计，不能和 AOSP 比率闸门混为一谈。

---

## v1.7.1 / v1.7.2 修了什么

以下版本小节保留当时的问题、修复与设备读数；本轮源码行为以「工作原理」为准，验证范围以文末「验证与 GAP」为准。

v1.7.0 换模块框架后出现三个真实问题，v1.7.1 与 v1.7.2 分别修掉：

1. **应用侧「HDR SDR调光支持」变 ❌**：v1.6.2 审查时删掉了「比值未知就归一成 1.0」的钩子，系统回报 `hdrSdrRatio = NaN`，`isHdrSdrRatioAvailable()` 为 false，验收 App 显示 ❌ + 比率 1.00000。现在由 `hookRatioAvailability()` 在 `LocalDisplayDevice.updateDeviceInfoLocked()` 之前把 NaN 归一成 1.0（AOSP 自己的下界，表示 HDR 与 SDR 同亮度）；HDR 播放时仍写真实比值。
2. **专项链永不启用、只剩 GENERIC 兜底**：`xp/Xp.kt` 的 hook id 只由「类名 + 方法名 + 参数表」拼成，而 `hookAospRatioBypass` 与 `hookRatioProbeOnly` 挂的是同一个 `handleHdrSdrNitsChanged(float,float)`；libxposed 对同 id 是原子替换，后装的只读 probe 把 bypass 顶掉，`ratioBypassVerified` 永远 false → `updateSpecificMode()` 永远 false → `chain` 停在 GENERIC。现在 id 末尾追加 hook 站点类名（匿名类每处唯一），不同钩子共存、同一处重装仍幂等。
3. **第二台设备上模块完全不加载（静态作用域写错包名）**：`scope.list` 原来写 `android`。新版 LSPosed 会把 `android` 归一到 system_server 的伪包名 `system`，但旧版守护进程（一加平板 Pro 上的 2.2.1/7912）原样落库成 `android`，注入点因此落在一个并不存在的进程上，system_server 里一行模块日志都没有。改成 `system` 后静态作用域直接生效，装好启用即可，不必手动勾作用域。

另有一处运维坑：`adb install -r` 后 LSPosed 记录的 `apkPath` 可能失效，模块会被静默跳过，需要 disable/enable 让 LSPosed 重写路径（见「安装」）。

## v1.7.5：提亮倍数和压暗倍数对齐

平板上出现过「提亮正常，但 SDR 部分没有压暗、整体偏亮」。根因是两个倍数不一致：

- 厂商原生驱动把 nit 直接顶到面板上限：`99.39909 -> 846.09`，也就是 8.51 倍；
- SurfaceFlinger 只按自己的 hdr/sdr ratio 压暗 SDR 层，那台机器上是 5.0 倍。

提亮 8.51 倍、压暗 5.0 倍，SDR 就按 8.51/5.0 ≈ 1.7 倍偏亮。现在 `hookPostProcessBoost()` 在 `convertNitToBrightness()` 之前把 nit 收口到 `sdrNit × 上限`（上限就是 App 里的「比值封顶上限」），实测：

```
hdr nit clamped 846.09 -> 497.0 (ratio 8.51 -> cap 5.0)
mgr pp ran nit=496.99548 sdrNit=99.39909 brightness=1660.9534
```

亮度从面板最大 2047 落到 1660.95，`dumpsys display` 的 `hdrSdrRatio` 同步变成 5.000007 —— 提亮倍数、SF 压暗倍数、界面显示的比值三者一致。上限还是实时可改：滑到 3.0，下一次后处理就把 nit 收到 `99.4 × 3.0`。

## v1.7.6：HDR 关掉之后比值要马上回落

ColorOS 平板上出现过「HDR 已经关了，比率还挂在 5.0，要等自动亮度动一下才降」。两条原因叠在一起：

1. **窗口的 `colorMode` 是残留信号**。HDR 关掉后窗口仍带 HDR colorMode，watcher 每 5 秒左右在「有 HDR」和「没有 HDR」之间翻一次，每翻回去就重新提亮一次。
2. **厂商驱动不看 SF 有没有 HDR 图层**，照样把 nit 顶到面板上限（`846.09`）。模块只在 HDR 开启时管亮度，退出后既没把 nit 按回 SDR，也没主动重写比值；驱动自己的 `handleHdrSdrNitsChanged()` 只在亮度变化时重算，于是比值一直挂着。

改法：

- HDR 判定优先采信 SF 的图层证据（`dataspace=0x188a`、`current hdr/sdr ratio`）：`sfMeta == true` 就是 HDR，`sfMeta == false` 且不是 AOSP 栈就不是 HDR，两者都拿不到才回落到窗口 colorMode、媒体会话与 `hdrWindows`。
- 新增 `suppressStaleBoost()`：HDR 已退出但驱动仍在抬 nit 时，把 nit 直接限回 `sdrNit`，日志 `hdr off but vendor boosting X -> sdr Y (suppressed)`。
- 当时把主动写回比值扩展到所有平台。当前 AOSP 路径保留有限旧比值回落；ColorOS 路径改为请求 SDR 亮度并跟踪下游已提交 nits，不能先强写 `1.0` 再等待背光下降。当前过渡行为见下文「HDR 停止时的背光恢复」。

平板实测（一加平板 Pro / Android 16 / ColorOS），开启 6 秒再关闭：

```text
on+6s  hdrSdrRatio 5.000007  brightness 1660
t+1    4.6617727             1540
t+2    1.0                   718
```

1 秒内快速开/关：`t+1 1.28 → t+2 1.82 → t+3 2.52 → t+4 起恒 1.0`，不再反复弹回。真 HDR 视频：`play+2 1.68 → play+5 5.000007` 保持，`stop+4 3.59 → stop+5 1.0`。

## v1.8.0：ColorOS 视频 HDR 的全局 SDR 压暗

问题：ColorOS 上视频 HDR 只把面板亮度顶上去（`mgr pp ran nit=496.99 sdrNit=99.4 brightness=1660.95`），合成器不给 SDR 图层做 per-layer dimming，于是 HDR 内容变亮的同时桌面、播放器 UI 这些 SDR 内容也被一起抬亮，观感就是「只提亮、没压暗」。AOSP 在 `OutputLayer.cpp:351-361` 会算 `dimmingRatio = clamp(sdrWhitePointNits / displayBrightnessNits, 0, 1)` 交给 HWC，但这台设备的 HWC 返回 `DimmingStage::NONE`，不执行这一层。

改法（只在 ColorOS 路径启用，当前还覆盖本模块提亮后的有界退出阶段）：`SdrDimmer` 在 system_server 里遍历 `WindowManagerService.mWindowMap` 的窗口，给 SDR 窗口的 `SurfaceControl` 下发 `SurfaceControl.Transaction#setColorTransform`（RGB 乘 1/ratio，口径与 AOSP 的 dimmingRatio 相同），批量 `apply()` 提交。窗口自己 `colorMode=HDR` 时跳过；视频走 SurfaceView 子图层，父窗口矩阵不用于压暗视频本身。当前实现按 Surface 实例跟踪已成功提交的矩阵，窗口变成 HDR、移出集合、替换 Surface 或完成 HDR 退出时恢复旧 Surface；失败的提交与恢复会重试。

- 系数：`f = max(0.05, 1/ratio)`；当前 ColorOS 路径优先采用本次 HDR 进入后收到的主屏下游 nits 比值，没有有效样本时回退到 `mCurrentHdrSdrRatio` 或厂商观测值。退出期间保留最后可信值，随有效提交值回落，不把 builder 目标当成完成证据。
- 仅在需要压暗时提交非 identity 矩阵；没有 HDR 或模块关闭后仍可下发 identity，恢复本模块已修改的 Surface，失败时继续重试。
- 范围是登记在 `mWindowMap` 里的所有窗口（桌面、状态栏、通知、后台应用），不是只压前台一个窗口。

实测（一加平板 Pro / Android 16 / ColorOS，HDR10 测试片，上限 5.0）：

```text
FkHDR:SdrDim: sdr dim factor=0.200 on 17 window(s), skipped 0 hdr window(s), failed 0 of 17
dumpsys SurfaceFlinger: colorTransform=[[0.200,0.000,0.000,0.000][0.000,0.200,0.000,0.000][0.000,0.000,0.200,0.000][0.000,0.000,0.000,1.000]
```

- 播放器 SDR 按钮（截图 (100,2800)-(600,2880) 均值）：播放前 `(95.3, 94.3, 96.2)` → 播放中 `(41.7, 41.7, 42.7)`（线性 0.2）→ 停止后 `(95.3, 94.3, 96.2)`，三通道一致。
- 同一帧里 HDR 视频的红色条仍是 `(255.0, 0.0, 30.2)`，与不压暗时一致 → HDR 内容没有被一起压。
- `dumpsys display` 的 `hdrSdrRatio` 播放中 5.000007、停止后 1.0。

关键坑：旧实现曾把 4×4 的 16 个 float 传给只接收 3×3 矩阵的接口，导致绿通道系数错位、画面发紫。当前传入 **9 个 float 的列主序 3×3 矩阵 + 3 个零偏移**；RGB 对角必须位于下标 0/4/8。

GAP：只在 ColorOS 路径启用；AOSP 路径由系统处理调光，模块不重复施加矩阵，但不保证每台 AOSP 设备实际支持逐层调光。此处压暗以面板亮度已按比值抬高为前提（历史样机由厂商驱动保证）。生效范围见下一节的硬件边界。

---
## v1.8.1：过渡斜坡 + 面板级压暗的硬件边界

两件事：平滑厂商后处理链的 nit 目标；把「为什么这台机器上压暗只对一部分窗口生效」查到底并写进边界。

过渡斜坡：厂商驱动和 DPU 都拿 `nit/sdrNit` 当比值用，nit 一跳 SDR 就一步变暗/变亮。`publishNit(builder, target, baseline)` 用一阶惯性（`nitSlewTauMs = 220f`，`next = cur + diff * (1 - exp(-dt/tau))`，dt 上限 200ms）平滑 HDR 提亮目标。当前退出抑制分支把发布值直接约束到 SDR，不再为下降目标叠加这一斜坡；退出 HDR 时仍重置下一次提亮的斜坡状态。

220ms 是该一阶惯性的时间常数，不是完成动画的固定时长；`SdrDimmer` 自身按观测比值更新矩阵，没有独立的 220ms 矩阵动画。

面板级压暗的边界（平板实测，HDR 播放中 `hdrSdrRatio=5.000007`）：

```text
dumpsys SurfaceFlinger: displayBrightnessNits=496.996185 sdrWhitePointNits=99.399094 ... displayBrightness=nullopt
Output Layer ×7:        whitePointNits=496.996185 dimmingRatio=1.000000
Layer state:            dimming enabled=true（全部图层）
hwc: layer=0x0815d composition=DEVICE (2)
```

- SurfaceFlinger 自己从不请求逐层压暗：AOSP 16 `OutputLayer.cpp:415` 的第一条分支是 `displayBrightnessNits == sdrWhitePointNits`，我们看到的输出（`whitePointNits` 等于显示亮度、`dimmingRatio=1`）正是这条分支。CompositionEngine 那份 output state 只在 HWC 支持 `DisplayBrightnessCommand` 时被写入，而 `displayBrightness=nullopt` 说明这台一直没进过那条分支。
- 所以「打开 `setDimmingEnabled` 让 SF 重算」是 no-op：图层状态本来就是 `dimming enabled=true`。
- `Transaction#setSecure(true)` 逼 CLIENT 合成也没用：HDR 播放中 24 个图层带着 0.2 矩阵，HWC entry 仍是 `composition=DEVICE (2)`，图层 dump 里 `secure: 1` 出现 0 次 —— ColorOS 的 SF 不接受给普通图层打 secure。
- 结论（仅此 QC / ColorOS 平板样本）：**只有 CLIENT 合成的图层在面板上可见变暗**（视频上的半透明 HUD、对话框、圆角/模糊层）；不透明应用窗口、输入法、系统 UI 在这台机器上是 DEVICE 合成，观感不变。此处不推广为所有 HWC 的行为，也不强制全局 GPU 合成。

---

## 模块框架：libxposed API 102

模块按新版 libxposed 规范实现，不再使用 legacy 的 `de.robv.android.xposed:api:82`。

| 项 | 值 |
|---|---|
| 入口类 | `io.github.fkhdr.FkModule`（继承 `io.github.libxposed.api.XposedModule`） |
| 注册 | `META-INF/xposed/java_init.list`（一行一个全限定类名） |
| 元数据 | `META-INF/xposed/module.prop`：`minApiVersion=102`、`targetApiVersion=102`、`staticScope=true`、`exceptionMode=protective` |
| 作用域 | `META-INF/xposed/scope.list` |
| 依赖 | `io.github.libxposed:api:102.0.0`（compileOnly） |

- 生命周期：`onModuleLoaded` 记日志 → `onSystemServerStarting` 挂 HDR 主链 → `onPackageLoaded` 在 `com.android.providers.settings` 出现时挂设置白名单。
- API 102 不允许再引用 `de.robv.android.xposed` 的任何类，所以原来的 `XC_MethodHook` before/after 钩子由 [xp/XpHook.kt](app/src/main/java/io/github/fkhdr/xp/XpHook.kt) 适配到拦截器链（`chain.proceed()` 前后执行）；[xp/Xp.kt](app/src/main/java/io/github/fkhdr/xp/Xp.kt) 提供 `hookAllMethods`/`hookAllConstructors`/`log`，[xp/XpHelpers.kt](app/src/main/java/io/github/fkhdr/xp/XpHelpers.kt) 替代 `XposedHelpers`。
- 钩子 id 是 `"fkhdr:" + 类名 + "#" + 方法名 + 参数表 + "@" + hook 站点类名`：同一处重装是原子替换（`init` 重跑不叠层），不同源码点挂在同一个 `Executable` 上也能共存。少了末尾的站点类名，后装的钩子会把先装的顶掉（v1.7.0 的 bypass 就是这样被只读 probe 替换掉的）。
- `SettingsProvider` 在目标包的 `onPackageLoaded` 中使用 `param.defaultClassLoader` 挂载，不依赖 system_server 的类加载器，也不保留低于 API 31 的加载分支。
- 热重载未启用（`autoHotReload` 未声明）；模块更新后仍需重启设备或重启 system_server。

---

## 安装

1. 安装 APK。需要支持 libxposed API 102 的框架（LSPosed 2.x，`lspctl status` 的 `apiVersion` 应为 102）。
2. 在 LSPosed 启用模块；作用域来自 APK 内的 `scope.list`（`staticScope=true`），正常无需手动勾选。system_server 那条必须写 `system`，写 `android` 只在部分 LSPosed 版本上被自动归一（见上文第 3 条）。
3. 重启设备或重启 system_server。
4. 每次 `adb install -r` 后核对 LSPosed 记录的 APK 路径与 API 版本：

```bash
pm path io.github.benbaobaoshigemi.fkhdr
lspctl --json module show io.github.benbaobaoshigemi.fkhdr
```

若 `apkPath` 与 `pm path` 不一致，模块会被静默跳过：system_server 里没有任何日志，LSPosed 侧只有 `Failure to parse package archive /data/app/~~.../base.apk`。让 LSPosed 重写路径：

```bash
lspctl --json module disable io.github.benbaobaoshigemi.fkhdr --user 0
lspctl --json module enable  io.github.benbaobaoshigemi.fkhdr --user 0
su -c 'killall system_server'
```

只 `killall system_server` 不够，必须 disable/enable 一次。

---

## 开关

优先级：系统属性 > 模块界面开关。界面写入 `hdr_ratio_fix` 与 `hdr_ratio_max`；两者都在 [SettingsProviderHook.kt](app/src/main/java/io/github/fkhdr/hooks/SettingsProviderHook.kt) 的模块白名单内。白名单写调用用 `MethodHookParam` extra 配对 before/after，权限检查只认调用栈标记与 `args[2] = callingPackage`，限制变更仍按 setting key 复核。

| 属性 | 默认 | 说明 |
|---|---|---|
| `persist.sys.fkhdr.fix` | 开 | `0` = 停止新增提亮与比值接管；仍维护窗口/会话生命周期，并恢复本模块接管的亮度、HBM、原生增强与 SDR 矩阵，失败时重试 |
| `persist.sys.fkhdr.factor` | 100 | 提亮倍数，由面板 nit 上限截断 |
| `persist.sys.fkhdr.ratio_max` | 5.0 | 人工覆盖面板曲线推出的上限（`ratioCapAt` 优先用它）；界面滑块走的是 Settings.System，不是这个属性 |
| `persist.sys.fkhdr.native` | 1 | `0` = 不用 OPPO 原生驱动 |
| `persist.sys.fkhdr.fallback` | 1 | `0` = 关闭 ColorOS 后处理兜底 |
| `persist.sys.fkhdr.video` | 1 | `0` = 不把视频播放算作 HDR 场景 |
| `persist.sys.fkhdr.hbm` | 1 | `0` = 不主动进 HBM |
| `persist.sys.fkhdr.aosp_force` | 0 | `1` = 在 ColorOS 上也强制走 AOSP 通路（调试用） |

### 比值封顶上限：App 里实时生效

`hdr_ratio_max`（Settings.System，默认 5.0，范围 1.0–20.0）由界面滑块写入，写进去之后：

- `ratioCap()` 的缓存 TTL 是 1 秒，值一变就打印 `read app ratio cap X -> Y`；
- watcher 每次唤醒调 `syncRatioCap()`，打印 `app ratio cap X -> Y, applying live`，并更新已安装 spline 的端点（`y=[cap, 1.0]`）；
- 活跃 ColorOS 会话在 DPC handler 线程上请求亮度重算，再由实际 nits 产生比值，避免只改发布比值而保留旧亮度。任务执行前检查开关、HDR 状态与会话 generation；尚未捕获 handler 时延后重试；
- 原生后处理和 GENERIC 兜底的下降目标都设硬上限，平滑旧值不能越过新目标；兜底取面板曲线与 App 上限的较小值。模块代发的比值仍经过 `cappedRatio()`。放宽上限允许提亮，不保证始终达到该值。

历史实测（Android 15 手机，HDR 播放中拖动滑块）：`dumpsys display` 的 `hdrSdrRatio` 在 cap 5.0 时 4.965725，改成 2.0 后 2.0，改回 5.0 后 4.2025065；每次 1 秒内完成，不需要重启 system_server 或应用。该读数不是当前源码的复验。当前上限作用于模块计算的亮度目标、可用 spline 端点、厂商后处理 nit 目标与模块代发比值；厂商完全独立发布的读数是否同步受限，仍需逐 ROM 验证。

旧属性 `persist.sys.fkoscreen.hdr_*` 会自动回落读取。UI 在后台线程持久化并回读；失败时提示检查两个 LSPosed 作用域或授予 root。

---

## 工作原理

1. **HDR 判定**：焦点窗口、正在播放的媒体会话、SurfaceFlinger 图层 HDR 元数据；退出有 1200ms 迟滞。
2. **GENERIC 兜底**：捕获设备与亮度请求，按精确 `(float)->float` 签名解析 nits 链，必要时在 `DisplayAdapter` 的 SyncRoot 下发布比值。拿不到锁就放弃写入，不无锁刷新 DeviceInfo。
3. **专项链**：兼容 AOSP15 `mSdrToHdrRatioSpline` 与 OEM `mHbmData/mHdrBrightnessData.sdrToHdrRatioSpline` 两种形状；x 轴来自运行时面板 nits，曲线工厂优先 `createMonotoneCubicSpline`，再回退 `createLinearSpline`。
4. **比值语义**：有效输入按 `max(1, nits/sdrNits)` 计算，再由 `cappedRatio()` 应用模块上限；无效计算保留 `Float.NaN`。发布可用性时的 NaN→1.0 是上文说明的兼容处理，不能当作实际调光能力证明。
5. **自愈与清理**：watcher 每 400ms 运行、每 3 秒自检；专项链失效时降级，曲线被换回时重装。关闭时使待写任务失效、保留窗口/会话生命周期并恢复本模块拥有的输出；清理后最多监测 5 秒迟到的有限高比值，NaN 保持不可用，新 HDR 会话会取消旧清理。
6. **量纲安全**：亮度目标由 `aospBoostTarget()` 统一计算；只有曲线有效、clamp 后仍高于 SDR 白点时才提亮。曲线不可用或厂商绝对量纲(0..2047)与 framework 0..1 不一致时保持系统原值，不硬推 `1.0`。

---

## 日志判读

启动：`init done [platform=... bypass=... aosp[dev=... bright=...] hbm=... probe=... forge=... dpc=... media=... wms=...] factor=...`。

```text
FkHDR:HdrFix: ratio bypass installed on N method(s)
FkHDR:HdrFix: ratio bypass target missing; GENERIC fallback stays active
FkHDR:HdrFix: specific chain sdrHdrRatioSpline replaced (shape ... x=[...] y=[...])
FkHDR:HdrFix: chain -> SPECIFIC(系统自算) / GENERIC(模块代劳) [spline=... bypass=... verified=... fallback=...]
FkHDR:HdrFix: ratio direct nits=... sdrNits=... -> ratio=... current=...
FkHDR:HdrFix: sync root unavailable, refusing unlocked ratio write
FkHDR:HdrFix: specific chain ineffective after 2s -> fallback to GENERIC for this session
FkHDR:HdrFix: HDR -> true/false
```

| 现象 | 含义 |
|---|---|
| 没有 `init done` | 模块未被 LSPosed 加载；检查作用域和 `apkPath` |
| `ratio bypass target missing` | 专项链比值接管没装上；GENERIC 仍在，属设计内降级 |
| `chain -> GENERIC` | 专项链未通过运行时验证，或已主动降级 |
| `spline install deferred` | 面板配置未就绪或字段形状不支持；watcher 会重试，GENERIC 钩子仍保留，但缺可信曲线时不会强推亮度 |
| `sync root unavailable` | 拒绝无锁写 / 放行原方法，优先保证不崩溃 |
| `SF layer dump failed` | HDR 证据不可用；清缓存后返回 null，不把旧 true 无限续命 |
| `ratio direct ... current=NaN` | 当前比值不可用，不是成功上报；检查 nits 链与设备日志 |

旧文档中的 `specific-chain probe -> true`、`SPECIFIC-ONLY(系统自算, 无补偿钩子)`、`aosp ratio gate opened` 不再出现；`Spline x=[2.0,650.0]` 在面板曲线可用时仍会打印。

---

## 构建

```bash
cd hdr-module
./gradlew :app:clean :app:assembleRelease --offline --console=plain
# 产物：app/build/outputs/apk/release/app-release.apk
```

要求：JDK 21、Android SDK 37、Gradle 9.8.0、AGP 9.4.1、Kotlin 2.4.20。`android.suppressUnsupportedCompileSdk=37` 与 `compileSdk = 37` 匹配。

签名：仓库不含 keystore。本地有 `keystore/fkoscreen-debug.jks` 时 debug/release 都用它签；没有就退回 AGP 默认 debug 签名，产物可直接安装，但与官方发布包签名不同、不能覆盖安装。

---

## 实机验证（v1.7.6 验收 / v1.8.0 复验）

设备：Redmi 22041216C / Android 15 / HyperOS / LSPosed 2.2.1（`lspctl status` 报 `apiVersion=102`）。验收 App：HDR能力检测 V0.7（`com.lns103.hdrCapability`）。

```text
lspctl --json module show io.github.benbaobaoshigemi.fkhdr
  minApiVersion=102 targetApiVersion=102 legacy=false staticScope=true
  declaredScope=["com.android.providers.settings","system"]
FkHDR:FkModule: loaded api=102 framework=LSPosed/2.2.1 systemServer=true process=system
FkHDR:HdrFix: init done [platform=aosp bypass=1 aosp[dev=1 bright=1] hbm=true probe=1 ratioAvail=1 forge=1 dpc=true media=3 wms=2] factor=100.0
FkHDR:HdrFix: ratio availability candidates=2 withUpdateDeviceInfo=1 hooked=1
FkHDR:HdrFix: ratio availability hook installed on 1 method(s)
FkHDR:HdrFix: specific chain sdrHdrRatioSpline replaced (DisplayDeviceConfig.mSdrToHdrRatioSpline Spline x=[2.0,650.0] y=[5.0,1.0])
FkHDR:HdrFix: ratio bypass nits=16.16 sdrNits=3.7 -> 4.37
FkHDR:HdrFix: ratio bypass nits=18.43 sdrNits=3.7 -> 4.98
FkHDR:HdrFix: setDisplayBrightness boost skipped (healthy specific chain)
FkHDR:FkModule: hooking SettingsProvider
FkHDR:SettingsProviderHook: initialized (module-only whitelist writes)
```

- 播放 HDR 时 `dumpsys display` 的 `DisplayDeviceInfo` / `mBaseDisplayInfo` / `mOverrideDisplayInfo` 三处 `hdrSdrRatio` 都是有限值（空闲 1.0，HDR 时随内容变化），不再出现 `not_available`。
- 验收 App 从「HDR SDR调光支持 ❌ / 比率 1.00000」变为「✔ / 4.37384」，与 bypass 日志的 4.37 一致 → 应用已注册监听并实时收到比值。
- `setDisplayBrightness boost skipped (healthy specific chain)` 说明专项链（系统自算比值）在跑，GENERIC 亮度补偿主动让位；HDR 退出后仍按 1200ms 迟滞回落。
- v1.7.3 复验（同一台手机，HDR 播放中点「HDR图片测试」）：`specific chain sdrHdrRatioSpline replaced (... Spline x=[2.0,650.0] y=[5.0,1.0])`、`HDR -> true(focus=true) [driver=null]`、`setDisplayBrightness boost skipped (healthy specific chain)`、`ratio bypass nits=55.6 sdrNits=22.1 -> 2.52`，`dumpsys display` 的 `hdrSdrRatio` 同步变化（1.4128228）—— 专项链在 v1.7.3 上仍然生效；上限滑块实测见上面的「比值封顶上限」小节（4.965725 → 2.0 → 4.2025065）。

### 第二台设备：一加平板 Pro（OPD2404，Android 16 / ColorOS，LSPosed 2.2.1 API 102）

`platform=coloros`：该机当时的 Android 16 / ColorOS ROM 走 OEM 原生驱动 + GENERIC 兜底，`sdrToHdrSpline=false`（缺少对应 spline 字段），未安装专项链。这不是所有 Android 16 设备的结论。

```text
FkHDR:FkModule: loaded api=102 framework=LSPosed/2.2.1 systemServer=true process=system
FkHDR:HdrFix: init done [platform=coloros features=2 ratioMax=true featCfg=4 fmgr=1 ratioFlag=1 native=true boost=1 forge=1 dpc=true media=3 wms=1] factor=100.0
FkHDR:HdrFix: panel config ready [sdrToHdrSpline=false]
FkHDR:HdrFix: chain = GENERIC(模块代劳, 兜底已安装)
FkHDR:HdrFix: driver ready [support=true maxNit=846.09 factor=0.0]
FkHDR:FkModule: hooking SettingsProvider
FkHDR:SettingsProviderHook: initialized (module-only whitelist writes)
FkHDR:HdrFix: HDR -> true(focus=true) [need=true enter=true enhanced=false playingHDR=0 battery=57 powerSave=false maxNit=846.09]
FkHDR:HdrFix: pp nit=99.39909/99.39909 cap=none(physical) [...]
FkHDR:HdrFix: fallback idle (native engaged, nit=846.09 sdrNit=99.4 ratio=8.51)
FkHDR:HdrFix: mgr pp ran nit=846.09485 sdrNit=99.39909 brightness=2047.0
```

验收 App：HDR SDR调光支持 ✔、HDR SDR调光比率 8.51210、逻辑峰值亮度 1728 cd/m²、HDR显示状态 ✔。

v1.8.0 在同一台平板上复验（探针播放器播 HDR10 测试片）：

- 模块：`init done [platform=coloros ... native=true boost=1 wms=1]`、`panel config ready [sdrToHdrSpline=false]`、`chain = GENERIC(模块代劳, 兜底已安装)`、`sdr dim factor=0.200 on 17 window(s), skipped 0 hdr window(s), failed 0 of 17`。
- `dumpsys SurfaceFlinger` 出现 `colorTransform=[[0.200,0.000,0.000,0.000][0.000,0.200,0.000,0.000][0.000,0.000,0.200,0.000][0.000,0.000,0.000,1.000]`，停止播放后该行计数归 0。
- 屏幕像素：SDR 按钮区 `(95.3, 94.3, 96.2)` → `(41.7, 41.7, 42.7)` → 停止后 `(95.3, 94.3, 96.2)`；HDR 视频红条 `(255.0, 0.0, 30.2)` 不受影响。
- `hdrSdrRatio` 播放中 5.000007、停止后 1.0。

## 验证与 GAP

- **v1.8.2**：跟踪 ColorOS HDR 活跃期间实际应用的亮度比值，并在退出 HDR 时执行限时恢复，抑制过期提亮目标；主链补充恢复、速切换与重试回归。宿主回归 86/86 通过，release 构建与 Lint 通过。OPD2404 / Android 16 上的停止恢复采样见 [真机回归记录](../docs/device-validation-2026-12-05.md)；该记录的设备 APK 是版本 1.8.1、versionCode 35 的验收构建。
- **本轮宿主验证（2026-12-05）**：首次 60 项回归通过，系统下限调整后另行复核 API 31/36 加载边界。当前工作区退出恢复改动后的完整宿主回归为 86/86（主链 47、边界 15、legacy 15、播放器 9）；主模块 release 构建与 Lint 通过，0 错误、7 警告。当前源码随后已在 OPD2404 上完成一次 HDR 停止恢复采样，具体范围和时间分辨率见 [真机回归记录](../docs/device-validation-2026-12-05.md)；旧版记录不作为当前实现的证据。测试运行方式和夹具边界见 [tests/README.md](../tests/README.md)。
- **真机发现后的追加修复**：ColorOS 上限热更新改为 DPC 重算，原生与 fallback 的下降目标均受限。新增 9 项源码回归，完整主链 30/30 通过；主模块重新构建与 Lint 通过（0 错误、7 警告）。媒体生命周期夹具的后台竞争另以测试同步消除，未因此修改生产逻辑。
- **本轮真机回归**：OPD2404、Android 16 / API 36、ColorOS 16.0.1.301。新 APK 的 20 个有效快照通过，SF nits 比随 cap 5→2→5 约为 5.000007→2.000768→5.000007，device/base ratio 与 SDR 矩阵近似反比对齐；SDR、cap 1、禁用/重新启用、半屏切换、快速重播及 EOF 清理通过。数值是系统逻辑读数，未使用亮度计；原始失败记录与首轮播放器异常场景见 [真机回归记录](../docs/device-validation-2026-12-05.md)。
- **历史真机样本**：v1.7.6 的 Android 15 / HyperOS 手机与 Android 16 / ColorOS 平板，以及 v1.8.0 的平板 SDR 压暗记录见上文。这些结果只对应当时的版本、设备和 ROM，不能作为本轮源码、所有 Android 12+ 设备或所有功能的验收证据。
- **仍待验证**：Android 12/12L/13 及本轮未列系统的真机；其它设备、ROM 和框架版本；专项链；多显示器及多用户隔离；仪器化测试；游戏全屏 Surface 的观感。该 OPD2404 ROM 仍缺少 spline；矩阵可见覆盖范围和硬件合成效果需逐设备复核。
- 宿主夹具无法证明 OEM 反射、Binder/SELinux、面板亮度或 HWC 行为。完整契约见 [docs/aosp-alignment.md](../docs/aosp-alignment.md)。
