import android.os.Handler
import android.os.SystemClock
import io.github.fkhdr.Config
import io.github.fkhdr.hooks.HdrBoostHook
import io.github.fkhdr.hooks.SdrDimmer
import io.github.fkhdr.xp.Xp
import io.github.fkhdr.xp.XpHelpers
import io.github.fkhdr.xp.XpHook

private fun set(name: String, value: Any?) {
    HdrBoostHook::class.java.getDeclaredField(name).also {
        it.isAccessible = true
    }.set(HdrBoostHook, value)
}

private fun get(name: String): Any? = HdrBoostHook::class.java.getDeclaredField(name).also {
    it.isAccessible = true
}.get(HdrBoostHook)

private fun call(name: String, vararg args: Any?): Any? {
    val method = HdrBoostHook::class.java.declaredMethods.single {
        it.name == name && it.parameterCount == args.size
    }
    method.isAccessible = true
    return method.invoke(HdrBoostHook, *args)
}

class Curve {
    fun getBacklightFromBrightness(value: Float): Float = value
    fun getNitsFromBacklight(value: Float): Float = value * 1000f
    fun getBacklightFromNits(value: Float): Float = value / 1000f
    fun getBrightnessFromBacklight(value: Float): Float = value
}
class RatioCurve {
    fun getHdrBrightnessFromSdr(value: Float, maximumRatio: Float): Float = value * 4f
}
class NitModel {
    fun getValueByCurve(kind: String, value: Float): Float = if (kind == "nits") value / 1000f else value * 1000f
}
class CurvePostManager { @JvmField val mBrightnessModel = NitModel() }

class Hbm {
    @JvmField var mIsHdrLayerPresent = false
    @JvmField var mMaxDesiredHdrSdrRatio = 1f
    @JvmField var mHbmMode = 0
    @JvmField var failNextUpdate = 0
    fun updateHbmMode() {
        if (failNextUpdate > 0) {
            failNextUpdate--
            error("temporary HBM failure")
        }
        mHbmMode = if (mIsHdrLayerPresent) 2 else 0
    }
}

class Attributes(private val hdr: Boolean) {
    @JvmField val packageName = "regression.test"
    fun getColorMode(): Int = if (hdr) 2 else 0
}
class Window(hdr: Boolean) { @JvmField val mAttrs = Attributes(hdr) }
class Display(hdr: Boolean) { @JvmField val mCurrentFocus = Window(hdr) }
class Root(private val hdr: Boolean) { fun getTopFocusedDisplayContent() = Display(hdr) }
class Wms(hdr: Boolean) {
    @JvmField val mRoot = Root(hdr)
    @JvmField val mWindowMap = emptyMap<Any, Any>()
}
class Dpc(private val onUpdate: (() -> Unit)? = null) {
    @JvmField var calls = 0
    fun updatePowerState() { calls++; onUpdate?.invoke() }
}
class Dev {
    @JvmField var mCurrentHdrSdrRatio = 1f
    @JvmField var mSyncRoot = Any()
    @JvmField var mState = 2
    @JvmField var lastBrightness = 0.5f
    @JvmField var failNextRequest = 0
    fun updateDeviceInfoLocked() {}
    fun requestDisplayStateLocked(state: Int, brightness: Float, sdr: Float): Runnable {
        if (failNextRequest > 0) {
            failNextRequest--
            error("temporary brightness failure")
        }
        return Runnable { lastBrightness = brightness }
    }
}
class NativeHdr {
    @JvmField var mEnterWhiteApp = true
    @JvmField var mNeedToEnhanceBrightness = true
    @JvmField var mIsEnhancedStatus = true
    @JvmField var exitCalls = 0
    @JvmField var failNextExit = 0
    fun postProcessing(builder: Any) {}
    fun checkIsPlayingHDR() {}
    fun exitEnhanceBrightness() {
        exitCalls++
        if (failNextExit > 0) {
            failNextExit--
            error("temporary native exit failure")
        }
        mIsEnhancedStatus = false
    }
}
class PostManager {
    fun convertNitToBrightness(builder: Any) {}
    fun postProcessing(builder: Any) {}
}
class NitBuilder(private var nit: Float, private var sdrNit: Float) {
    fun getNit(): Float = nit
    fun getSdrNit(): Float = sdrNit
    fun setNit(value: Float) { nit = value }
    fun setSdrNit(value: Float) { sdrNit = value }
    fun setHasEdrProcessed() {}
}
class Features {
    fun hasFeature(name: String): Boolean = false
    fun hasFeatureMap(name: String): Boolean = false
}
class DeviceExt { fun isSupportSdrToHdrRatio(): Boolean = false }
class MediaStack {
    fun addSession(record: Any) {}
    fun onPlaybackStateChanged(record: Any) {}
    fun removeSession(record: Any) {}
}
class Session(private val pkg: String) {
    @JvmField var mPlaybackState = 3
    fun getPackageName(): String = pkg
}

private fun setup() {
    set("enabledCache", true)
    set("enabledAt", SystemClock.elapsedRealtime())
    set("aospMode", true)
    set("hdrOn", true)
    set("capCache", 5f)
    set("capAt", SystemClock.elapsedRealtime())
    set("lastModeCheckAt", SystemClock.elapsedRealtime())
    set("hdrMetaCache", true)
    set("hdrMetaAt", SystemClock.elapsedRealtime())
}

private fun startWatcher() {
    call("startWatcher")
    SdrDimmer.awaitTick()
}

private fun nextTick() {
    SdrDimmer.tick = java.util.concurrent.CountDownLatch(1)
    call("recheckNow")
    SdrDimmer.awaitTick()
}

private fun disable(switchUser: Boolean = true) {
    Config.enabled = false
    if (switchUser) Config.userId = 10 else set("enabledAt", -5000L)
}

private fun awaitDisabled() {
    val until = System.nanoTime() + 5_000_000_000L
    while (get("hdrOn") != false && System.nanoTime() < until) Thread.yield()
    check(get("hdrOn") == false) { "Disabled watcher did not end HDR" }
}

private data class Outputs(val dev: Dev, val hbm: Hbm, val dpc: Dpc)

private fun applyGeneric(): Outputs {
    val dev = Dev()
    val hbm = Hbm()
    val dpc = Dpc()
    set("aospDev", dev)
    set("hbmCtl", hbm)
    set("dpc", dpc)
    set("dpcHandler", Handler())
    set("aospSdr", 0.1f)
    set("displayConfig", Curve())
    call("pushAospBrightness", true)
    call("applyHbm", true)
    Handler.runImmediate()
    check(dev.lastBrightness > 0.1f && hbm.mIsHdrLayerPresent)
    return Outputs(dev, hbm, dpc)
}

private fun disabledRestore(switchUser: Boolean) {
    val out = applyGeneric()
    val gen = get("stateGen") as Long
    disable(switchUser)
    startWatcher()
    awaitDisabled()
    Handler.runImmediate()
    check(out.dev.lastBrightness == 0.1f && !out.hbm.mIsHdrLayerPresent && out.hbm.mHbmMode == 0) {
        "Disabled module retained owned brightness/HBM"
    }
    check((get("stateGen") as Long) > gen) { "Disabling did not invalidate queued HDR tasks" }
}

private fun disabledRestoreRetry() {
    val out = applyGeneric()
    out.dev.failNextRequest = 1
    out.hbm.failNextUpdate = 1
    disable()
    startWatcher()
    awaitDisabled()
    Handler.runImmediate()
    check(get("genericBrightnessApplied") == true && get("hbmForced") == true)
    val gen = get("stateGen")
    nextTick()
    Handler.runImmediate()
    check(out.dev.lastBrightness == 0.1f && out.hbm.mHbmMode == 0) {
        "Owned output cleanup did not retry after a transient failure"
    }
    check(get("stateGen") == gen) { "A disabled retry invalidated its own cleanup task" }
}

private fun disabledSpecific() {
    val dev = Dev()
    val hbm = Hbm().also { it.mIsHdrLayerPresent = true; it.mHbmMode = 2 }
    set("aospDev", dev)
    set("hbmCtl", hbm)
    set("dpc", Dpc())
    set("dpcHandler", Handler())
    set("aospSdr", 0.1f)
    set("specificMode", true)
    set("splineInstalled", true)
    disable()
    startWatcher()
    awaitDisabled()
    check(Handler.pendingCount() == 0 && dev.lastBrightness == 0.5f && hbm.mHbmMode == 2) {
        "Disabling touched a pure SPECIFIC session without owned outputs"
    }
}

private fun disabledQueuedBoost() {
    val dev = Dev().also { it.mCurrentHdrSdrRatio = 3f }
    set("aospDev", dev)
    set("dpc", Dpc())
    set("dpcHandler", Handler())
    set("aospSdr", 0.1f)
    set("displayConfig", Curve())
    call("pushAospBrightness", true)
    val gen = get("stateGen") as Long
    disable()
    startWatcher()
    awaitDisabled()
    check((get("stateGen") as Long) > gen) { "Disabling retained the previous generation" }
    Config.enabled = true
    Config.userId = 0
    set("specificMode", true)
    set("splineInstalled", true)
    set("wms", Wms(true))
    nextTick()
    Handler.runImmediate()
    check(dev.lastBrightness == 0.5f) { "Old boost resumed after disable/re-enable" }
}

private fun disabledNative(retry: Boolean) {
    val native = NativeHdr().also { if (retry) it.failNextExit = 1 }
    val dev = Dev().also { it.mCurrentHdrSdrRatio = 5f }
    val dpc = Dpc()
    set("aospMode", false)
    set("hdrEnhance", native)
    set("nativeDriver", true)
    set("aospDev", dev)
    set("dpc", dpc)
    set("dpcHandler", Handler())
    disable()
    startWatcher()
    awaitDisabled()
    Handler.runImmediate()
    if (retry) nextTick()
    Handler.runImmediate()
    check(!native.mEnterWhiteApp && !native.mNeedToEnhanceBrightness && !native.mIsEnhancedStatus) {
        "Disabled module retained owned native enhancement"
    }
    check(native.exitCalls >= if (retry) 2 else 1) { "Native exit was not retried" }
    check(dev.mCurrentHdrSdrRatio == 1f) { "Disabled native ratio was not restored" }
    check(dpc.calls > 0) { "Native cleanup did not request DPC recomputation" }
}

private fun disabledLateRatio(native: Boolean) {
    val dev = if (native) {
        set("aospMode", false)
        set("hdrEnhance", NativeHdr())
        set("nativeDriver", true)
        set("dpc", Dpc())
        set("dpcHandler", Handler())
        Dev().also {
            it.mCurrentHdrSdrRatio = Float.NaN
            set("aospDev", it)
        }
    } else {
        applyGeneric().dev
    }
    disable()
    startWatcher()
    awaitDisabled()
    Handler.runImmediate()
    check(if (native) dev.mCurrentHdrSdrRatio.isNaN() else dev.mCurrentHdrSdrRatio == 1f) {
        "Cleanup changed a ratio that was not elevated"
    }
    dev.mCurrentHdrSdrRatio = 5f
    nextTick()
    Handler.runImmediate()
    check(dev.mCurrentHdrSdrRatio == 1f) { "Late owned HDR ratio remained after disabled cleanup" }
    set("disabledRatioRestoreUntil", SystemClock.elapsedRealtime() - 1L)
    nextTick()
    check(get("disabledRatioRestorePending") == false) { "Disabled ratio cleanup never expired" }
    dev.mCurrentHdrSdrRatio = 4f
    nextTick()
    check(dev.mCurrentHdrSdrRatio == 4f) { "Expired cleanup kept rewriting later system ratios" }
}

private fun disabledMediaLifecycle() {
    XpHelpers.classes["com.android.server.media.MediaSessionStack"] = MediaStack::class.java
    call("hookMediaSessions", HdrBoostHook::class.java.classLoader)
    val stack = MediaStack()
    val first = Session("regression.first")
    Xp.invokeAfter(MediaStack::class.java, "addSession", stack, first)
    @Suppress("UNCHECKED_CAST")
    val playing = get("playingPkgs") as Map<String, Long>
    check(playing.containsKey("regression.first"))
    disable()
    // 后续 tick 停在循环尾，避免 SF 空桩覆盖本例显式注入的 HDR 证据。
    val watcherLock = get("watcherLock") as java.util.concurrent.locks.ReentrantLock
    watcherLock.lock()
    try {
        startWatcher()
        awaitDisabled()
        check(playing.containsKey("regression.first")) { "Disabling forgot a still-playing media session" }
        val second = Session("regression.test")
        Xp.invokeAfter(MediaStack::class.java, "addSession", stack, second)
        check(playing.containsKey("regression.test")) { "Media starting while disabled was ignored" }
        first.mPlaybackState = 2
        Xp.invokeAfter(MediaStack::class.java, "onPlaybackStateChanged", stack, first)
        check(!playing.containsKey("regression.first")) { "Paused media remained active while disabled" }
        Config.enabled = true
        Config.userId = 0
        set("wms", Wms(false))
        (get("recheckPending") as java.util.concurrent.atomic.AtomicBoolean).set(false)
        set("hdrMetaCache", true)
        set("hdrMetaAt", SystemClock.elapsedRealtime())
        check(call("videoPlaying") == true) { "Re-enabling lost ongoing HDR media" }
        Xp.invokeAfter(MediaStack::class.java, "removeSession", stack, second)
        check(!playing.containsKey("regression.test"))
    } finally {
        watcherLock.unlock()
    }
}

private fun disabledWindowLifecycle() {
    @Suppress("UNCHECKED_CAST")
    val windows = get("hdrWindows") as MutableSet<Any>
    val client = Any()
    windows.add(client)
    disable()
    startWatcher()
    awaitDisabled()
    check(windows.contains(client)) { "Disabling forgot a still-visible HDR window" }
}

private fun brightness(noCurve: Boolean, cap: Float) {
    Config.ratioMax = cap
    set("capCache", cap)
    if (!noCurve) set("displayConfig", Curve())
    val param = XpHook.MethodHookParam(Any(), arrayOf(0.1f, 0.1f))
    (get("brightnessHook") as XpHook).beforeHookedMethod(param)
    val actual = param.args[0] as Float
    val expected = if (noCurve) 0.1f else 0.1f * (cap + (1f - cap) * 0.1f)
    check(kotlin.math.abs(actual - expected) < 0.00001f) {
        "Expected validated target $expected, got $actual (curve=${!noCurve}, cap=$cap)"
    }
    check(param.args[1] == 0.1f) { "SDR white point changed" }
}

private fun fallbackExit() {
    val hbm = Hbm()
    val dev = Dev()
    val dpc = Dpc()
    set("hbmCtl", hbm)
    set("dpc", dpc)
    set("dpcHandler", Handler())
    set("aospDev", dev)
    set("aospSdr", 0.1f)
    set("displayConfig", Curve())
    set("specificMode", true)
    set("splineInstalled", true)
    set("specFallback", true)
    call("pushAospBrightness", true)
    Handler.runImmediate()
    call("applyHbm", true)
    check(hbm.mIsHdrLayerPresent)
    set("wms", Wms(false))
    set("hdrOffSince", SystemClock.elapsedRealtime() - 5000)
    set("hdrMetaCache", false)
    startWatcher()
    check(get("hdrOn") == false) { "HDR did not exit" }
    check(!hbm.mIsHdrLayerPresent && hbm.mHbmMode == 0) { "Forced HBM remained enabled after exit" }
    Handler.runImmediate()
    check(dpc.calls > 0) { "DPC was not asked to restore SDR" }
    check(dev.lastBrightness == 0.1f) { "Generic boost was not restored: ${dev.lastBrightness}" }
}

private fun genericToSpecificExit() {
    val hbm = Hbm()
    val dev = Dev().also { it.mCurrentHdrSdrRatio = 3f }
    val dpc = Dpc()
    set("hbmCtl", hbm)
    set("dpc", dpc)
    set("dpcHandler", Handler())
    set("aospDev", dev)
    set("aospSdr", 0.1f)
    set("displayConfig", Curve())
    call("pushAospBrightness", true)
    call("applyHbm", true)
    Handler.runImmediate()
    check(dev.lastBrightness > 0.1f && hbm.mIsHdrLayerPresent)
    set("specificMode", true)
    set("splineInstalled", true)
    set("specFallback", false)
    set("wms", Wms(false))
    set("hdrOffSince", SystemClock.elapsedRealtime() - 5000)
    set("hdrMetaCache", false)
    startWatcher()
    Handler.runImmediate()
    check(!hbm.mIsHdrLayerPresent && dev.lastBrightness == 0.1f) {
        "Generic outputs survived a mid-session promotion to SPECIFIC"
    }
}

private fun specificExit() {
    val hbm = Hbm()
    val dev = Dev().also { it.mCurrentHdrSdrRatio = 3f }
    set("hbmCtl", hbm)
    set("dpc", Dpc())
    set("dpcHandler", Handler())
    set("aospDev", dev)
    set("aospSdr", 0.1f)
    set("specificMode", true)
    set("splineInstalled", true)
    set("wms", Wms(false))
    set("hdrOffSince", SystemClock.elapsedRealtime() - 5000)
    set("hdrMetaCache", false)
    startWatcher()
    check(Handler.pendingCount() == 0 && dev.lastBrightness == 0.5f) {
        "A pure SPECIFIC session was forced through generic SDR restoration"
    }
}

private fun queuedBoostExit() {
    val dev = Dev().also { it.mCurrentHdrSdrRatio = 3f }
    set("dpc", Dpc())
    set("dpcHandler", Handler())
    set("aospDev", dev)
    set("aospSdr", 0.1f)
    set("displayConfig", Curve())
    call("pushAospBrightness", true)
    check(Handler.pendingCount() > 0)
    set("specificMode", true)
    set("splineInstalled", true)
    set("wms", Wms(false))
    set("hdrOffSince", SystemClock.elapsedRealtime() - 5000)
    set("hdrMetaCache", false)
    startWatcher()
    Handler.runImmediate()
    check(dev.lastBrightness == 0.5f) { "An old queued boost ran after HDR exited" }
}

private fun specificDowngrade() {
    val hbm = Hbm()
    val dev = Dev()
    val dpc = Dpc()
    set("hbmCtl", hbm)
    set("dpc", dpc)
    set("dpcHandler", Handler())
    set("aospDev", dev)
    set("aospSdr", 0.1f)
    set("displayConfig", Curve())
    set("specificMode", true)
    set("splineInstalled", true)
    set("specFallback", false)
    set("hdrOnSince", SystemClock.elapsedRealtime() - 3000)
    set("wms", Wms(true))
    startWatcher()
    check(get("specFallback") == true) { "Specific chain did not downgrade" }
    check(Handler.pendingCount() > 0) { "Downgrade did not schedule a brightness update" }
    Handler.runImmediate()
    check(dpc.calls > 0) { "Downgrade did not recalculate DPC" }
    check(dev.lastBrightness > 0.1f) { "Downgrade did not apply a validated boost" }
    check(hbm.mIsHdrLayerPresent) { "Downgrade did not activate generic HBM" }
}

private fun colorosCapture() {
    set("aospMode", false)
    set("hdrOn", false)
    set("hdrMetaCache", false)
    XpHelpers.classes.putAll(mapOf(
        "com.android.server.content.OplusFeatureConfigManagerService" to Features::class.java,
        "com.android.server.display.feature.postprocess.OplusFeatureHDREnhanceBrightness" to NativeHdr::class.java,
        "com.android.server.display.feature.postprocess.OplusBrightnessPostProcessingManager" to PostManager::class.java,
        "com.android.server.display.LocalDisplayDeviceExtImpl" to DeviceExt::class.java,
        "com.android.server.display.LocalDisplayAdapter\$LocalDisplayDevice" to Dev::class.java,
        "com.android.server.display.DisplayPowerController" to Dpc::class.java,
        "com.android.server.wm.WindowManagerService" to Wms::class.java,
    ))
    HdrBoostHook.init(HdrBoostHook::class.java.classLoader)
    SdrDimmer.awaitTick()
    check(get("aospMode") == false) { "Native ColorOS unexpectedly enabled the AOSP path" }
    val dev = Dev().also { it.mCurrentHdrSdrRatio = Float.NaN }
    Xp.invokeBefore(Dev::class.java, "updateDeviceInfoLocked", dev)
    check(get("aospDev") === dev) { "Native ColorOS did not capture LocalDisplayDevice" }
    check(dev.mCurrentHdrSdrRatio.isNaN()) { "Capture changed native ratio availability" }
    check(Xp.hooks[Dev::class.java to "requestDisplayStateLocked"].isNullOrEmpty()) {
        "Native ColorOS installed AOSP brightness interception"
    }
    dev.mCurrentHdrSdrRatio = 5f
    set("gateUntil", SystemClock.elapsedRealtime() + 5000)
    SdrDimmer.tick = java.util.concurrent.CountDownLatch(1)
    call("recheckNow")
    SdrDimmer.awaitTick()
    check(dev.mCurrentHdrSdrRatio == 1f) { "Native ColorOS did not restore the exit ratio" }
}

private fun enabledUserChange() {
    check(call("enabled") == true)
    Config.enabled = false
    Config.userId = 10
    check(call("enabled") == false) { "Enabled cache leaked across foreground users" }
}

private fun colorosCapLive(variant: String) {
    val sdrNit = 99.399094f
    var physicalNit = sdrNit * 5f
    val dev = Dev().also { it.mCurrentHdrSdrRatio = if (variant == "nan") Float.NaN else 5f }
    val manager = PostManager()
    XpHelpers.classes["com.android.server.display.feature.postprocess.OplusBrightnessPostProcessingManager"] =
        PostManager::class.java
    check((call("hookPostProcessBoost", HdrBoostHook::class.java.classLoader) as Int) > 0)
    val dpc = Dpc {
        val builder = NitBuilder(846.09f, sdrNit)
        Xp.invokeBefore(PostManager::class.java, "convertNitToBrightness", manager, builder)
        physicalNit = builder.getNit()
        dev.mCurrentHdrSdrRatio = physicalNit / sdrNit
    }
    set("aospMode", false)
    set("aospDev", dev)
    set("dpc", dpc)
    set("dpcHandler", if (variant == "missing_handler") null else Handler())
    set("publishedNit", physicalNit)
    set("publishedNitAt", SystemClock.elapsedRealtime() - 200L)
    set("capApplied", 5f)
    Config.ratioMax = 2f
    set("capAt", -1000L)
    call("syncRatioCap")
    check(dpc.calls == 0) { "Cap update recomputed brightness outside the DPC handler" }
    check(if (variant == "nan") dev.mCurrentHdrSdrRatio.isNaN() else dev.mCurrentHdrSdrRatio == 5f) {
        "Cap update published a ratio before physical brightness changed"
    }
    if (variant == "missing_handler") {
        check(Handler.pendingCount() == 0)
        set("dpcHandler", Handler())
        call("syncRatioCap")
    }
    check(Handler.pendingCount() > 0) { "Live ColorOS cap did not queue a physical brightness recomputation" }
    when (variant) {
        "disabled" -> disable(false)
        "stale" -> set("stateGen", (get("stateGen") as Long) + 1L)
        "hdr_exit" -> set("hdrOn", false)
    }
    Handler.runImmediate()
    if (variant in setOf("disabled", "stale", "hdr_exit")) {
        check(dpc.calls == 0 && physicalNit == sdrNit * 5f) {
            "A stale or disabled live-cap task changed physical brightness"
        }
        return
    }
    check(dpc.calls > 0 && physicalNit / sdrNit <= 2.001f) {
        "Lowering the live ColorOS cap retained physical brightness above the new cap"
    }
    check(kotlin.math.abs(dev.mCurrentHdrSdrRatio - physicalNit / sdrNit) < 0.001f)
    val lowerNit = physicalNit
    Config.ratioMax = 5f
    set("capAt", -1000L)
    set("publishedNitAt", SystemClock.elapsedRealtime() - 200L)
    call("syncRatioCap")
    check(physicalNit == lowerNit && dev.mCurrentHdrSdrRatio <= 2.001f)
    Handler.runImmediate()
    check(physicalNit > lowerNit && physicalNit / sdrNit <= 5.001f) {
        "Raising the live ColorOS cap did not recompute the allowed physical target"
    }
    check(kotlin.math.abs(dev.mCurrentHdrSdrRatio - physicalNit / sdrNit) < 0.001f)
}

private fun colorosCapClampSlew(native: Boolean) {
    val sdrNit = 99.399094f
    Config.ratioMax = 2f
    set("capCache", 2f)
    set("aospMode", false)
    set("publishedNit", sdrNit * 5f)
    set("publishedNitAt", SystemClock.elapsedRealtime() - 200L)
    set("panelMaxNit", 846.09f)
    val builder = NitBuilder(if (native) 846.09f else sdrNit, sdrNit)
    check(call("boost", PostManager(), builder) == true)
    check(builder.getNit() / sdrNit <= 2.001f) {
        "Nit smoothing crossed the new physical cap during a downward update"
    }
}

private fun colorosCapCurveLimit() {
    val sdrNit = 99.399094f
    Config.ratioMax = 2f
    set("capCache", 2f)
    set("aospMode", false)
    set("displayConfig", RatioCurve())
    set("hasRatioSpline", true)
    set("panelMaxNit", 846.09f)
    set("publishedNitAt", SystemClock.elapsedRealtime())
    val builder = NitBuilder(sdrNit, sdrNit)
    check(call("boost", CurvePostManager(), builder) == true)
    check(builder.getNit() / sdrNit <= 2.001f) {
        "A finite panel curve bypassed the lower app cap"
    }
}

fun main(args: Array<String>) {
    setup()
    when (val name = args.single()) {
        "brightness_no_curve" -> brightness(true, 5f)
        "brightness_cap_one" -> brightness(false, 1f)
        "brightness_valid_curve" -> brightness(false, 5f)
        "fallback_exit" -> fallbackExit()
        "generic_to_specific_exit" -> genericToSpecificExit()
        "specific_exit" -> specificExit()
        "queued_boost_exit" -> queuedBoostExit()
        "specific_downgrade" -> specificDowngrade()
        "coloros_capture" -> colorosCapture()
        "enabled_user_change" -> enabledUserChange()
        "disabled_user_restore" -> disabledRestore(true)
        "disabled_direct_restore" -> disabledRestore(false)
        "disabled_restore_retry" -> disabledRestoreRetry()
        "disabled_specific" -> disabledSpecific()
        "disabled_queued_boost" -> disabledQueuedBoost()
        "disabled_native" -> disabledNative(false)
        "disabled_native_retry" -> disabledNative(true)
        "disabled_late_generic_ratio" -> disabledLateRatio(false)
        "disabled_late_native_ratio" -> disabledLateRatio(true)
        "disabled_media_lifecycle" -> disabledMediaLifecycle()
        "disabled_window_lifecycle" -> disabledWindowLifecycle()
        "coloros_cap_live" -> colorosCapLive("live")
        "coloros_cap_nan" -> colorosCapLive("nan")
        "coloros_cap_disabled_queue" -> colorosCapLive("disabled")
        "coloros_cap_stale_queue" -> colorosCapLive("stale")
        "coloros_cap_hdr_exit_queue" -> colorosCapLive("hdr_exit")
        "coloros_cap_missing_handler" -> colorosCapLive("missing_handler")
        "coloros_cap_clamp_slew" -> colorosCapClampSlew(true)
        "coloros_cap_fallback_slew" -> colorosCapClampSlew(false)
        "coloros_cap_curve_limit" -> colorosCapCurveLimit()
        else -> error("Unknown case $name")
    }
    println("PASS ${args.single()}")
}
