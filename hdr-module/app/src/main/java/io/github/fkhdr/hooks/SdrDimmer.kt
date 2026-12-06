package io.github.fkhdr.hooks

import io.github.fkhdr.xp.Xp
import io.github.fkhdr.xp.XpHelpers
import java.lang.reflect.Method
import java.util.IdentityHashMap

/**
 * 全局 SDR 压暗。
 *
 * ColorOS 的视频 HDR 只把面板亮度顶上去（厂商 convertNitToBrightness 把 nit 拉到面板上限），
 * 合成器不给 SDR 图层做 per-layer dimming：HDR 内容变亮的同时 SDR 内容也一起被抬亮。
 * MTK 机器上「HDR 亮、SDR 暗」来自 HWC/DPU 自己的 HDR dimmer，这台设备没有等价实现。
 *
 * 这里在 system_server 里补齐同一层语义：给所有 SDR 窗口的 SurfaceControl 下发
 * Transaction#setColorTransform（RGB 乘 1/ratio），把 SDR 层压回去。
 *
 * 视频走 SurfaceView 子图层，父窗口的颜色矩阵不下发到子图层，所以 HDR 内容不受影响；
 * 窗口自己 colorMode=HDR 时也直接跳过。
 *
 * 覆盖范围是整块屏幕上的所有 SDR 窗口（桌面、状态栏、通知、后台应用），不是只压前台一个窗口。
 *
 * 已知边界（一加平板 Pro / QC + ColorOS / Android 16 实测）：
 * 颜色矩阵由 GPU 在合成时执行，因此只有 CLIENT 合成的图层会在面板上真的变暗
 * （视频上的半透明 HUD、对话框、圆角/模糊层等）；不透明应用窗口、输入法、系统 UI 在这台机器上
 * 是 HWC DEVICE 合成，QC 的 composer 收下 setLayerColorTransform 但不执行，观感不变。
 * 试过的两条补救都没成：① SF 的 CompositionEngine 始终算 dimmingRatio=1.0（
 * displayBrightnessNits == sdrWhitePointNits，即 HWC 没上报 DisplayBrightnessCommand 能力），
 * 逐层 DPU dimming 在模块侧无法请求；② 给普通图层打 Transaction#setSecure 不会让
 * ColorOS 的 SF 强制 CLIENT 合成。所以这里不再尝试强制合成路径，避免引入 GPU 全屏合成的开销。
 */
internal object SdrDimmer {
    private const val TAG = "FkHDR:SdrDim"

    /** 最多压到 1/20，防止异常比值把屏幕压黑。 */
    private const val MIN_FACTOR = 0.05f

    private val zeros = floatArrayOf(0f, 0f, 0f)
    private var setColorTransform: Method? = null
    private var applyTx: Method? = null
    private var txClass: Class<*>? = null
    private var isSurfaceValid: Method? = null
    private var reflectFailed = false

    @Volatile private var factor = 1.0f
    /** 只记录已提交的矩阵，失败的写入留到下轮重试。 */
    private val appliedFactors = IdentityHashMap<Any, Float>()
    private var lastLogAt = 0L

    /** 供 watcher 判重：当前生效的压暗系数（1.0 = 未压暗）。 */
    fun currentFactor(): Float = factor

    /**
     * watcher 每轮调用。active = HDR 正在提亮、需要把 SDR 压回去；
     * ratio = 当前 hdr/sdr 比值（NaN 或 <=1 表示没有 HDR）；
     * windows = 当前所有窗口（WindowState, 该窗口自己是不是 HDR）。
     */
    fun update(active: Boolean, ratio: Float, windows: List<Pair<Any, Boolean>>) {
        val f = if (!active || !ratio.isFinite() || ratio <= 1.02f) 1.0f
        else Math.max(MIN_FACTOR, 1.0f / ratio)
        synchronized(this) {
            if (reflectFailed || !ensureReflection()) return
            val desired = IdentityHashMap<Any, Float>()
            if (f < 0.99f) {
                for ((window, isHdr) in windows) {
                    if (isHdr) continue
                    val surface = try {
                        XpHelpers.callMethod(window, "getSurfaceControl")
                    } catch (_: Throwable) {
                        null
                    } ?: continue
                    if (surfaceValid(surface)) desired[surface] = f
                }
            }
            val oldSurfaces = appliedFactors.keys.iterator()
            while (oldSurfaces.hasNext()) {
                val surface = oldSurfaces.next()
                if (!surfaceValid(surface)) oldSurfaces.remove()
                else if (!desired.containsKey(surface)) desired[surface] = 1.0f
            }
            val changes = IdentityHashMap<Any, Float>()
            for ((surface, target) in desired) {
                if (Math.abs((appliedFactors[surface] ?: 1.0f) - target) >= 0.002f) {
                    changes[surface] = target
                }
            }
            if (changes.isEmpty()) {
                factor = appliedFactors.values.minOrNull() ?: 1.0f
                logStatus(factor, windows)
                return
            }
            apply(changes)
        }
    }

    private fun surfaceValid(surface: Any): Boolean = try {
        isSurfaceValid?.invoke(surface) as? Boolean ?: true
    } catch (_: Throwable) {
        true
    }

    private fun apply(changes: Map<Any, Float>) {
        val tx = try {
            txClass!!.getConstructor().newInstance()
        } catch (t: Throwable) {
            logThrottled("Transaction() failed: " + t)
            return
        }
        val queued = IdentityHashMap<Any, Float>()
        try {
            for ((surface, target) in changes) {
                try {
                    setColorTransform!!.invoke(tx, surface, matrixOf(target), zeros)
                    queued[surface] = target
                } catch (t: Throwable) {
                    logThrottled("setColorTransform failed: " + t)
                }
            }
            applyTx!!.invoke(tx)
            for ((surface, target) in queued) {
                if (target >= 0.99f) appliedFactors.remove(surface)
                else appliedFactors[surface] = target
            }
            factor = appliedFactors.values.minOrNull() ?: 1.0f
            Xp.log("$TAG: sdr dim factor=" + fmt(factor) + " on " + appliedFactors.size + " window(s)")
        } catch (t: Throwable) {
            logThrottled("apply() failed: " + t)
        } finally {
            try {
                (tx as? AutoCloseable)?.close()
            } catch (_: Throwable) {
            }
        }
    }

    /** 系数和窗口集合都没变时的低频心跳，便于确认链路还活着。 */
    private fun logStatus(f: Float, windows: List<Pair<Any, Boolean>>) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastLogAt < 10000L) return
        lastLogAt = now
        Xp.log("$TAG: unchanged factor=" + fmt(f) + " windows=" + windows.size)
    }

    private fun ensureReflection(): Boolean {
        setColorTransform?.let { return true }
        return try {
            val scCls = Class.forName("android.view.SurfaceControl")
            val tx = Class.forName("android.view.SurfaceControl\$Transaction", false, scCls.classLoader)
            txClass = tx
            isSurfaceValid = try {
                scCls.getMethod("isValid")
            } catch (_: NoSuchMethodException) {
                null
            }
            setColorTransform = tx.getMethod(
                "setColorTransform", scCls, FloatArray::class.java, FloatArray::class.java
            )
            applyTx = tx.getMethod("apply")
            true
        } catch (t: Throwable) {
            reflectFailed = true
            Xp.log("$TAG: SurfaceControl.Transaction#setColorTransform unavailable: " + t)
            false
        }
    }

    /** SurfaceControl 使用列主序 3x3 矩阵；RGB 对角位于 0/4/8。 */
    private fun matrixOf(f: Float): FloatArray = floatArrayOf(
        f, 0f, 0f,
        0f, f, 0f,
        0f, 0f, f
    )

    private fun fmt(v: Float): String = String.format(java.util.Locale.US, "%.3f", v)

    private fun logThrottled(msg: String) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastLogAt < 5000L) return
        lastLogAt = now
        Xp.log("$TAG: " + msg)
    }
}
