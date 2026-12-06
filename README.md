# FkHDR — ColorOS / HyperOS 的 HDR 提亮修复

[![License](https://img.shields.io/badge/license-Apache--2.0-blue.svg)](LICENSE)
[![Framework](https://img.shields.io/badge/LSPosed-libxposed%20API%20102-blue.svg)](https://github.com/LSPosed/LSPosed)

ColorOS / HyperOS 的显示栈在播放 HDR 内容时不一定提亮面板，也不一定把真实的 HDR/SDR 比值发布给应用。表现就是「HDR 视频看着没比 SDR 亮」「验收工具显示 ❌ 或比率恒为 1.0」。FkHDR 是一个 LSPosed 模块，优先使用可用的厂商原生提亮链，失配时尝试 AOSP 通用链路；实际效果取决于系统接口与面板能力。

> 当前版本 **v1.8.2 / versionCode 36**，模块框架 **libxposed API 102**（LSPosed 2.x）。
> 最低支持 **Android 12（API 31）**；主模块、历史模块和探针播放器统一使用此下限，不再维护更低版本兼容分支。
> 实现细节：[hdr-module/README.md](hdr-module/README.md)　AOSP 逐条对照：[docs/aosp-alignment.md](docs/aosp-alignment.md)

## 功能

- **面板提亮**：在曲线、亮度量纲与接口可用时计算受面板和用户上限约束的目标，退出后恢复本模块接管的状态。
- **比值发布**：在系统比值链路可用时发布 `hdrSdrRatio`；应用侧公开的 `Display.getHdrSdrRatio()` / `registerHdrSdrRatioChangedListener()` 需要 API 34 及以上，并需检查比值是否可用。
- **SDR 压暗**：ColorOS 路径按观测比值给 SDR 窗口施加颜色矩阵，目标是维持 SDR 参考亮度、给 HDR 高光留出余量；可见覆盖范围受合成方式限制。
- **运行时兜底**：专项链失配时尝试 GENERIC 链路；缺少可信曲线、字段或同步锁时跳过相应写入，保留系统行为。兜底已安装不代表每台设备都能提亮。
- **不碰危险状态位**：不写 `mSupportUltraHDR` / `mForceSurfaceControl`，也不改面板背光通路 —— 这两条都会让屏幕点不亮（见 [docs/aosp-alignment.md](docs/aosp-alignment.md)）。

## 兼容范围

主模块、历史模块和探针播放器均以 **Android 12（API 31）** 为最低系统版本。受 API 等级、ROM 私有接口和硬件限制，支持范围内的设备也可能只有部分功能可用：Android 12/12L/13 没有 API 34 新增的公开 HDR/SDR 比值接口；Android 13 起的系统 SDR 调光仍依赖 HWC/HAL 与设备实现。系统调光与模块的窗口颜色矩阵是两条路径，不能用一个「支持 HDR」标志代替逐项验证。

详细版本表、功能前提与官方依据见 [API 等级与功能差异](hdr-module/README.md#api-compatibility)。

## 目录

| 路径 | 内容 |
|---|---|
| [`hdr-module/`](hdr-module) | **当前主线**：FkHDR 模块本体，包名 `io.github.benbaobaoshigemi.fkhdr`，libxposed API 102 |
| [`docs/`](docs) | 逆向与对齐记录：AOSP 基线对照、ColorOS 16/17 根因、历史会话 |
| [`module/`](module) | 历史 legacy 模块（Xposed API 82，FkOScreen 派生）与探针播放器 `module/player/`，只作参考 |
| [`alternatives/`](alternatives) | 未采用的备选方案（KernelSU 文件替换） |
| [`contrib/`](contrib) | 可以直接提给上游 FkOScreen 的补丁与诊断脚本 |

## 安装

1. 装 LSPosed 2.x（libxposed API 102）。
2. `adb install -r FkHDR-v1.8.2.apk`，在 LSPosed 里启用 FkHDR，重启 `system_server` 或整机。
3. 作用域已经静态写在 APK 里（`system` + `com.android.providers.settings`），不用手动勾选。
4. 验证：按该 ROM 可观测的日志与显示状态，核对 HDR 识别、提亮和退出恢复。在提供比值的设备上可用 `adb shell dumpsys display | grep -i hdrSdrRatio` 辅助检查；API 34+ 应用还可使用公开接口。缺少该字段或比值不可用，不能单独作为模块失败的判据；历史样机的「2 秒回落」也不是所有设备的时限承诺。

> **安装坑**：`adb install -r` 之后 LSPosed 记录的 `apkPath` 可能失效，模块会被静默跳过，日志里是 `Failed to parse package archive .../base.apk`。此时在 LSPosed 里 disable/enable 一次，让它重写路径。

## 构建

需要 JDK 21、Android SDK 37、Gradle 9.8.0、AGP 9.4.1、Kotlin 2.4.20。

```bash
cd hdr-module
echo "sdk.dir=$ANDROID_HOME" > local.properties   # 或用你自己的 SDK 路径
./gradlew :app:clean :app:assembleRelease --console=plain
# 产物：hdr-module/app/build/outputs/apk/release/app-release.apk
```

仓库里**不存放任何签名文件**（`*.jks` 已在 `.gitignore` 里）。构建脚本会检查 `hdr-module/keystore/fkoscreen-debug.jks`：

- 本地有：debug/release 都用它签（alias `fkoscreen`、口令 `android`），能覆盖安装自己之前的构建产物；
- 本地没有：release 退回 AGP 默认的 debug 签名（`~/.android/debug.keystore`，首次构建自动生成）。

这样从源码构建出来的 APK 与官方发布包签名不同，覆盖安装会被系统拒绝，需要先卸载再装。正式发布请换成自己的 key，不要用调试签名。

## 验收状态

**2026-12-05 本轮真机回归**：在一加平板 Pro OPD2404、Android 16 / API 36、ColorOS 16.0.1.301 上发现并修复了上限热更新只改发布比值、未同步亮度的问题。新 APK 的 20 个有效快照覆盖 SDR/HDR、5→2→5、cap 1、禁用及重新启用、半屏切换、快速重播与 EOF；亮度逻辑读数、device/base ratio 与矩阵保持一致，退出恢复基线。设备、构建哈希、首轮异常场景及未覆盖范围见 [真机回归记录](docs/device-validation-2026-12-05.md)。本轮没有 Android 12 真机结论，也没有亮度计测量。

下表保留 v1.7.6 验收与 v1.8.0 SDR 压暗复验的历史样本，只对应当时的版本、设备与 ROM：

| 设备 | 系统 | 结果 |
|---|---|---|
| Redmi 22041216C | Android 15 / HyperOS | 专项链（spline + 比值接管）自算，验收 App 比率 4.37、面板提亮 ✔ |
| 一加平板 Pro OPD2404 | Android 16 / ColorOS | 原生驱动提亮 + GENERIC 兜底，比率 8.51210、逻辑峰值 1728 cd/m²；关掉 HDR 后 2 秒回落 `1.0`；SDR 压暗系数 0.2 覆盖 17 个窗口并复位 |

此前修复已通过 60 项宿主回归、API 31/36 加载边界、三个 APK 的构建与 Lint，并核对最低 API 均为 31。本次热更新修复新增 9 项回归，完整主链 30/30 通过；主模块重新构建与 Lint 通过（0 错误、7 警告）。宿主检查的覆盖范围见 [tests/README.md](tests/README.md)。

## 已知边界

- **记录中的一加平板 Pro / Android 16 / ColorOS 样机只对 CLIENT 合成图层产生可见压暗**；DEVICE 合成的不透明应用窗口、输入法、系统 UI 不变暗。该机 HWC 的 `DisplayBrightnessCommand` 路径不可用（dump 里 `displayBrightness=nullopt`）；模块不强制全局 GPU 合成。其它设备需检查各自的合成实现，不能把这个样本推广为所有 HWC 的行为。详见 [docs/aosp-alignment.md §4.11](docs/aosp-alignment.md)。
- 压暗只覆盖登记在 `mWindowMap` 的窗口；SurfaceView 子图层按设计不压（视频本身要亮），全屏游戏 Surface 的观感未单独验证。
- 记录中的 Android 16 / ColorOS 平板缺少 `sdrToHdrRatioSpline`，该样机未验证专项链，使用 OEM 原生驱动与 GENERIC；不能据此断言所有 Android 16 设备都缺少该字段。
- 面板本身没有 HDR color mode 的机型，天生是「tone-map 到 SDR 容器 + 面板提亮」，不是真正的 HDR 输出链路 —— 这是硬件限制，不是模块能补的。
- 其它 ROM、多显示器实例隔离、仪器化测试都还没做。

## 文档

| 文档 | 内容 |
|---|---|
| [`hdr-module/README.md`](hdr-module/README.md) | 模块当前行为、安装与开关、日志判读、构建与验收记录（**权威**） |
| [`docs/aosp-alignment.md`](docs/aosp-alignment.md) | 每个钩子对应的 AOSP 代码位置与取舍、三个会黑屏的坑、面板级压暗的硬件边界 |
| [`docs/device-validation-2026-12-05.md`](docs/device-validation-2026-12-05.md) | 本轮 Android 16 / ColorOS 真机回归、热更新缺陷与修复后读数、部署身份及覆盖边界 |
| [`docs/root-cause-framework.md`](docs/root-cause-framework.md) | ColorOS 16（Android 16）HDR/SDR 比率与亮度链路的完整逆向 |
| [`docs/root-cause-oplus.md`](docs/root-cause-oplus.md) | 同一条链路在 OPPO/一加（OPD2404）上的差异 |
| [`docs/c17-root-cause.md`](docs/c17-root-cause.md) | ColorOS 17（Android 17 / SDK 37）提亮失效的根因 |
| [`docs/lineage-aosp-no-effect.md`](docs/lineage-aosp-no-effect.md) | 为什么类原生（LineageOS）上这套链路本来就没被调用 |
| [`docs/hbm-module-coverage.md`](docs/hbm-module-coverage.md) | 设备上现成「改配置 + 反编译 jar」方案的解码与覆盖度对比 |
| [`docs/fkhdr-standalone.md`](docs/fkhdr-standalone.md) | 为什么把 HDR 链从 FkOScreen 里拆成独立模块 |
| [`docs/FEATURES.md`](docs/FEATURES.md) | 功能总览（历史版本口径） |
| [`docs/HANDOFF.md`](docs/HANDOFF.md) | 会话交接记录（历史版本口径） |
| [`docs/history/`](docs/history) | 早期 legacy 模块（`module/`）的验收记录 |

`aosp-alignment.md`、`hdr-module/README.md` 与按日期保存的真机回归记录描述本轮状态；其他历史文档只描述当时样本，不要拿旧数值当当前版本的验收证据。

## 许可

[Apache License 2.0](LICENSE)，Copyright 2026 benbaobaoshigemi。

`module/` 目录衍生自 [FkOScreen](https://github.com/benbaobaoshigemi/FkOScreen)（同样 Apache-2.0）。仓库内不含任何厂商闭源二进制，反编译产物与抓包数据均未入库。
