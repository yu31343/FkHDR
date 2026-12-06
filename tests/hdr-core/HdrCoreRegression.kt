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
    fun hasSdrToHdrRatioSpline(): Boolean = false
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
    fun relayoutWindow(session: Any, client: Any, attrs: Attributes, width: Int, height: Int, vis: Int) {}
    fun removeWindow(session: Any, client: Any) {}
}
class Dpc(@JvmField val mDisplayId: Int = 0, private val onUpdate: (() -> Unit)? = null) {
    @JvmField val mHandler = Handler()
    @JvmField val mDisplayDeviceConfig = Curve()
    @JvmField var calls = 0
    fun updatePowerState() { calls++; onUpdate?.invoke() }
}
class Dev(@JvmField val mIsFirstDisplay: Boolean = true) {
    @JvmField var mCurrentHdrSdrRatio = 1f
    @JvmField var mSyncRoot = Any()
    @JvmField var mState = 2
    @JvmField var lastBrightness = 0.5f
    @JvmField var failNextRequest = 0
    fun updateDeviceInfoLocked() {}
    fun handleHdrSdrNitsChanged(nits: Float, sdr: Float) {
        mCurrentHdrSdrRatio = if (nits.isFinite() && nits >= 0f && sdr.isFinite() && sdr > 0f)
            maxOf(1f, nits / sdr) else Float.NaN
    }
    fun requestDisplayStateLocked(state: Int, brightness: Float, sdr: Float): Runnable {
        if (failNextRequest > 0) {
            failNextRequest--
            error("temporary brightness failure")
        }
        return Runnable { lastBrightness = brightness }
    }
}
class DpcWrapper(private val displayId: Int) { fun getDisplayId(): Int = displayId }
class NativeHdr(displayId: Int = 0) {
    @JvmField val mDpcWrapper = DpcWrapper(displayId)
    @JvmField var mDisplayId = 0 // OEM 子类字段尚未 postProcessing 时仍为 0。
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
class FeatureManager(@JvmField val mHDREnhanceBrightness: NativeHdr)
class PostManager(@JvmField val mDisplayId: Int = 0) {
    @JvmField val mDisplayFeatureManager = FeatureManager(NativeHdr(mDisplayId))
    fun convertNitToBrightness(builder: Any) {}
    fun postProcessing(builder: Any) {}
}
class NitBuilder(private var nit: Float, private var sdrNit: Float, private val displayId: Int = 0) {
    var noAnimation = false
    var failNoAnimation = false
    private var rateValue = 80
    private var sdrRateValue = 70
    private var rateTypeValue = 7
    private var edrProcessed = false
    fun getDisplayId(): Int = displayId
    fun build(): NitBuilder = this
    fun getNit(): Float = nit
    fun getSdrNit(): Float = sdrNit
    fun setNit(value: Float) { nit = value }
    fun setSdrNit(value: Float) { sdrNit = value }
    fun setHasEdrProcessed() { edrProcessed = true }
    fun getRate(): Int = rateValue
    fun getSdrRate(): Int = sdrRateValue
    fun getRateType(): Int = rateTypeValue
    fun setRateWithType(rate: Int, rateType: Int) {
        if (rate == 0 || (rateValue != 0 && rate > rateValue)) {
            rateValue = rate
            rateTypeValue = rateType
        }
        if (!edrProcessed) setSdrRate(rate)
    }
    fun setSdrRate(rate: Int) {
        if (rate == 0 || (sdrRateValue != 0 && rate > sdrRateValue)) sdrRateValue = rate
    }
    fun setNoAnimation(sdr: Boolean, hdr: Boolean) {
        check(!failNoAnimation) { "temporary no-animation failure" }
        noAnimation = sdr && hdr
    }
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
    fun joinSession2Stack(record: Any) {}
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
    installAppliedObserver()
    applied(dev, 5f)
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
    check(dev.mCurrentHdrSdrRatio == 5f && SdrDimmer.lastActive && SdrDimmer.lastRatio == 5f) {
        "Disabled native cleanup removed compensation before applied brightness settled"
    }
    check(dpc.calls > 0) { "Native cleanup did not request DPC recomputation" }
    applied(dev, 1f)
    awaitDimRatio(1f)
    check(dev.mCurrentHdrSdrRatio == 1f) { "Settled native ratio was not retained" }
}

private fun disabledLateRatio(native: Boolean) {
    if (native) installAppliedObserver()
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
    if (native) applied(dev, 5f)
    nextTick()
    Handler.runImmediate()
    check(if (native) dev.mCurrentHdrSdrRatio == 5f && SdrDimmer.lastRatio == 5f
          else dev.mCurrentHdrSdrRatio == 1f) {
        "Late owned HDR output was not restored or compensated"
    }
    if (native) {
        applied(dev, 1f)
        awaitDimRatio(1f)
        SystemClock.now += 5001L
    }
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
        check(call("foregroundMediaPlaying") == true && call("sfLayerHasHdrMetadata", false) == true) {
            "Re-enabling lost ongoing HDR media"
        }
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
    check(dev.mCurrentHdrSdrRatio == 5f) { "Native ColorOS published ratio 1 before actual descent" }
    applied(dev, 1f)
    check(dev.mCurrentHdrSdrRatio == 1f) { "Native ColorOS lost the submitted baseline sample" }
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

private fun colorosExitApplied() {
    val dev = Dev().also { it.mCurrentHdrSdrRatio = 5f }
    set("aospMode", false)
    set("aospDev", dev)
    set("wms", Wms(false))
    set("hdrMetaCache", false)
    set("publishedNit", 500f)
    set("dpc", Dpc())
    set("dpcHandler", Handler())
    startWatcher()
    check(get("hdrOn") == false) { "Fresh no-HDR evidence did not end HDR" }
    check(SdrDimmer.lastActive && SdrDimmer.lastRatio >= 4.99f) {
        "Logical HDR exit removed SDR dimming while applied backlight was still 5x"
    }
    check(dev.mCurrentHdrSdrRatio == 5f) { "Exit published ratio 1 before applied backlight settled" }
}

private fun installAppliedObserver() {
    XpHelpers.classes["com.android.server.display.LocalDisplayAdapter\$LocalDisplayDevice"] = Dev::class.java
    check((call("hookAppliedRatioObserver", HdrBoostHook::class.java.classLoader) as Int) > 0)
}

private fun applied(dev: Dev, ratio: Float) {
    val nits = if (ratio.isNaN()) Float.NaN else ratio * 100f
    dev.handleHdrSdrNitsChanged(nits, 100f)
    Xp.invokeAfter(Dev::class.java, "handleHdrSdrNitsChanged", dev, nits, 100f)
}

private fun awaitDimRatio(ratio: Float) {
    val until = System.nanoTime() + 5_000_000_000L
    while (kotlin.math.abs(SdrDimmer.lastRatio - ratio) > 0.001f && System.nanoTime() < until) Thread.yield()
    check(kotlin.math.abs(SdrDimmer.lastRatio - ratio) < 0.001f) {
        "Watcher did not follow submitted ratio $ratio (was ${SdrDimmer.lastRatio})"
    }
}

private fun registerColorosPipeline() {
    XpHelpers.classes.putAll(mapOf(
        "com.android.server.display.feature.postprocess.OplusBrightnessPostProcessingManager" to PostManager::class.java,
        "com.android.server.display.feature.postprocess.OplusDisplayBrightnessState\$Builder" to NitBuilder::class.java,
        "com.android.server.display.DisplayPowerController" to Dpc::class.java,
        "com.android.server.display.LocalDisplayAdapter\$LocalDisplayDevice" to Dev::class.java,
    ))
    check(call("hookDisplayPowerController", HdrBoostHook::class.java.classLoader) == true)
    check((call("hookPostProcessBoost", HdrBoostHook::class.java.classLoader) as Int) > 0)
    installAppliedObserver()
}

private fun colorosExitPipeline(variant: String) {
    set("aospMode", false)
    set("nativeDriver", true)
    registerColorosPipeline()
    val manager = PostManager()
    Xp.invokeAfter(PostManager::class.java, "<init>", manager)
    val dev = Dev()
    applied(dev, 5f)
    set("publishedNit", 500f)
    val builders = mutableListOf<NitBuilder>()
    val controller = Dpc {
        // 接受正确SDR目标不代表已提交背光改变；applied()单独驱动下游current样本。
        val builder = NitBuilder(if (variant == "stale_target") 500f else 100f, 100f)
        builder.failNoAnimation = variant == "setter_failure" && builders.isEmpty()
        Xp.invokeBefore(PostManager::class.java, "convertNitToBrightness", manager, builder)
        if (variant == "later_override") {
            builder.setNoAnimation(false, false)
            builder.setRateWithType(400, 2)
            builder.setSdrRate(350)
        }
        Xp.invokeBefore(NitBuilder::class.java, "build", builder)
        builders.add(builder)
    }
    Xp.invokeAfter(Dpc::class.java, "<init>", controller)
    set("hdrOn", false)
    val gen = (get("stateGen") as Long) + 1L
    set("stateGen", gen)
    call("beginColorExit", SystemClock.elapsedRealtime(), gen)
    set("nativeRestorePending", true)
    set("nativeRestoreDriver", manager.mDisplayFeatureManager.mHDREnhanceBrightness)
    if (variant == "disabled") disable(false)
    call("restoreDisabledOutputs")
    check(controller.calls == 0) { "Exit cleanup ran outside the captured DPC handler" }
    check(Handler.pendingCount(controller.mHandler) == 1)
    Handler.runImmediate()
    check(builders.single().getNit() == 100f) { "Exit did not immediately request the SDR physical target" }
    if (variant == "later_override") {
        check(builders.single().getRate() == 0 && builders.single().getSdrRate() == 0) {
            "Later positive rate overrides replaced the owned exit's sticky dual zero rates"
        }
    }
    check(builders.single().noAnimation == (variant != "setter_failure" && variant != "later_override")) {
        "Owned exit did not select no-animation even though the target was already SDR"
    }
    check(dev.mCurrentHdrSdrRatio == 5f && call("sdrDimRatio") == 5f) {
        "Target acceptance was mistaken for submitted backlight settling"
    }
    if (variant == "setter_failure") {
        call("restoreDisabledOutputs")
        Handler.runImmediate()
        check(builders.size == 2 && builders.last().noAnimation) { "Exit did not retry unavailable no-animation" }
        check(dev.mCurrentHdrSdrRatio == 5f && call("sdrDimRatio") == 5f) {
            "Retrying the setter removed compensation before a new current-nits sample"
        }
    }
    for (ratio in listOf(4f, 2f, 1f)) {
        applied(dev, ratio)
        check(call("sdrDimRatio") == ratio) { "Compensation did not follow submitted $ratio x backlight" }
        check(get("hdrOn") == false && get("stateGen") == gen)
    }
    val calls = controller.calls
    call("restoreDisabledOutputs")
    Handler.runImmediate()
    check(controller.calls == calls) { "Settled exit kept requesting accelerated power updates" }
}

private fun colorosPrimaryRouting() {
    set("aospMode", false)
    set("nativeDriver", true)
    registerColorosPipeline()
    val primary = Dpc()
    val secondary = Dpc(5)
    Xp.invokeAfter(Dpc::class.java, "<init>", primary)
    Xp.invokeAfter(Dpc::class.java, "<init>", secondary)
    Xp.invokeAfter(Dpc::class.java, "<init>", Any())
    check(get("dpc") === primary && get("dpcHandler") === primary.mHandler &&
        get("displayConfig") === primary.mDisplayDeviceConfig) { "Non-primary DPC replaced the primary route" }
    val manager = PostManager()
    val other = PostManager(5)
    Xp.invokeAfter(PostManager::class.java, "<init>", manager)
    Xp.invokeAfter(PostManager::class.java, "<init>", other)
    Xp.invokeAfter(PostManager::class.java, "<init>", Any())
    check(get("hdrEnhance") === manager.mDisplayFeatureManager.mHDREnhanceBrightness) {
        "Secondary or unknown manager replaced the owned primary driver"
    }
    val dev = Dev()
    applied(dev, 5f)
    applied(Dev(false), 20f)
    Xp.invokeAfter(Dev::class.java, "handleHdrSdrNitsChanged", Any(), 2000f, 100f)
    check(get("aospDev") === dev && get("appliedHdrRatio") == 5f) { "Unknown/secondary nits became primary samples" }
    set("hdrOn", false)
    call("beginColorExit", SystemClock.elapsedRealtime(), get("stateGen"))
    val builder = NitBuilder(500f, 100f, 5)
    Xp.invokeBefore(PostManager::class.java, "convertNitToBrightness", other, builder)
    Xp.invokeBefore(NitBuilder::class.java, "build", builder)
    check(builder.getNit() == 500f && !builder.noAnimation) { "Primary exit modified secondary output" }
}

private fun colorosExitRecovery(variant: String) {
    set("aospMode", false)
    set("nativeDriver", true)
    registerColorosPipeline()
    val manager = PostManager()
    Xp.invokeAfter(PostManager::class.java, "<init>", manager)
    val dev = Dev()
    applied(dev, 5f)
    set("hdrOn", false)
    val gen = (get("stateGen") as Long) + 1L
    set("stateGen", gen)
    call("beginColorExit", SystemClock.elapsedRealtime(), gen)
    if (variant == "nan") {
        applied(dev, Float.NaN)
        check(call("sdrDimRatio") == 5f && dev.mCurrentHdrSdrRatio.isNaN()) {
            "Invalid sample erased compensation or normalized native NaN"
        }
        SystemClock.now += 5001L
        check(call("colorExitActive") == false) { "Invalid sample retained dimming without a bound" }
        val builder = NitBuilder(100f, 100f)
        Xp.invokeBefore(NitBuilder::class.java, "build", builder)
        check(!builder.noAnimation) { "Expired exit kept disabling ordinary brightness animations" }
    } else {
        val controller = Dpc()
        Xp.invokeAfter(Dpc::class.java, "<init>", controller)
        set("nativeRestorePending", true)
        set("nativeRestoreDriver", manager.mDisplayFeatureManager.mHDREnhanceBrightness)
        call("restoreDisabledOutputs")
        set("stateGen", gen + 1L)
        set("hdrOn", true)
        set("nativeRestorePending", false)
        set("hdrEntrySampleSeq", (get("appliedHdrSampleSeq") as java.util.concurrent.atomic.AtomicLong).get())
        applied(dev, 1f)
        Handler.runImmediate()
        val builder = NitBuilder(100f, 100f)
        Xp.invokeBefore(NitBuilder::class.java, "build", builder)
        check(controller.calls == 0 && !builder.noAnimation && get("hdrOn") == true) {
            "An old exit task or late baseline sample restored over a new HDR session"
        }
        check(manager.mDisplayFeatureManager.mHDREnhanceBrightness.exitCalls == 0)
    }
}

private fun mediaRecheck(cancel: Boolean) {
    XpHelpers.classes["com.android.server.media.MediaSessionStack"] = MediaStack::class.java
    call("hookMediaSessions", HdrBoostHook::class.java.classLoader)
    val stack = MediaStack()
    val record = Session("regression.event")
    Xp.invokeAfter(MediaStack::class.java, "addSession", stack, record)
    @Suppress("UNCHECKED_CAST")
    val playing = get("playingPkgs") as Map<String, Long>
    check(playing.containsKey("regression.event") && get("hdrMetaCache") == null)
    fun cached() {
        set("hdrMetaCache", true)
        set("hdrMetaAt", SystemClock.elapsedRealtime())
        (get("recheckPending") as java.util.concurrent.atomic.AtomicBoolean).set(false)
    }
    cached()
    Xp.invokeAfter(MediaStack::class.java, "onPlaybackStateChanged", stack, record)
    check(get("hdrMetaCache") == true) { "Unchanged PLAYING membership dumped SF again" }
    record.mPlaybackState = 2
    Xp.invokeAfter(MediaStack::class.java, "onPlaybackStateChanged", stack, record)
    check(!playing.containsKey("regression.event") && get("hdrMetaCache") == null) { "Media stop did not invalidate HDR evidence" }
    cached()
    if (cancel) {
        record.mPlaybackState = 3
        Xp.invokeAfter(MediaStack::class.java, "joinSession2Stack", stack, record)
        check(playing.containsKey("regression.event"))
        cached()
    }
    Handler.advanceBy(249L)
    check(get("hdrMetaCache") == true) { "Trailing recheck ran before SF teardown grace" }
    Handler.advanceBy(1L)
    check(get("hdrMetaCache") == if (cancel) true else null) { "Trailing event recheck was missing or survived newer playback" }
    cached()
    Handler.advanceBy(1000L)
    check(get("hdrMetaCache") == true) { "Trailing recheck rescheduled itself" }
    Xp.invokeAfter(MediaStack::class.java, "removeSession", stack, record)
    if (cancel) check(get("hdrMetaCache") == null && playing.isEmpty())
}

private fun colorosRestoreReentrant() {
    set("aospMode", false)
    set("hdrOn", false)
    registerColorosPipeline()
    val oldDriver = NativeHdr()
    val newDriver = NativeHdr()
    set("nativeRestorePending", true)
    set("nativeRestoreDriver", oldDriver)
    val initial = get("stateGen") as Long
    val controller = Dpc {
        set("stateGen", initial + 1L)
        set("nativeRestorePending", true)
        set("nativeRestoreDriver", newDriver)
    }
    Xp.invokeAfter(Dpc::class.java, "<init>", controller)
    call("restoreDisabledOutputs")
    Handler.runImmediate()
    check(controller.calls == 1 && oldDriver.exitCalls == 1)
    check(get("nativeRestorePending") == true && get("nativeRestoreDriver") === newDriver) {
        "Old native restore overwrote a newer generation created during DPC recomputation"
    }
}

private fun colorosExitOldBaseline() {
    set("aospMode", false)
    registerColorosPipeline()
    val dev = Dev()
    applied(dev, 1f)
    val sequence = (get("appliedHdrSampleSeq") as java.util.concurrent.atomic.AtomicLong).get()
    set("hdrEntrySampleSeq", sequence)
    // 新会话尚无current回调；上一轮的1x不能覆盖当前设备的高比值快照。
    dev.mCurrentHdrSdrRatio = 5f
    set("hdrOn", false)
    set("stateGen", 1L)
    call("beginColorExit", SystemClock.elapsedRealtime(), 1L)
    check(call("sdrDimRatio") == 5f && call("colorExitRestoring") == true) {
        "A baseline sample from before HDR entry prematurely completed the new exit"
    }
}

private fun windowExitRecheck() {
    XpHelpers.classes["com.android.server.wm.WindowManagerService"] = Wms::class.java
    check((call("hookWindowManager", HdrBoostHook::class.java.classLoader) as Int) > 0)
    val service = Wms(false)
    val session = Any()
    val client = Any()
    @Suppress("UNCHECKED_CAST")
    val windows = get("hdrWindows") as Set<Any>
    fun cached() {
        set("hdrMetaCache", true)
        set("hdrMetaAt", SystemClock.elapsedRealtime())
        (get("recheckPending") as java.util.concurrent.atomic.AtomicBoolean).set(false)
    }
    fun layout(visibility: Int) {
        Xp.invokeAfter(Wms::class.java, "relayoutWindow", service, session, client, Attributes(true), 0, 0, visibility)
    }
    layout(0)
    check(windows.contains(client))
    cached()
    layout(8)
    check(!windows.contains(client) && get("hdrMetaCache") == null) { "HDR window loss did not invalidate SF evidence" }
    cached()
    Handler.advanceBy(249L)
    check(get("hdrMetaCache") == true)
    Handler.advanceBy(1L)
    check(get("hdrMetaCache") == null) { "HDR window loss missed its trailing SF recheck" }
    layout(0)
    cached()
    Xp.invokeAfter(Wms::class.java, "removeWindow", service, session, client)
    check(!windows.contains(client) && get("hdrMetaCache") == null) { "Removed HDR window left cached evidence alive" }
}

private fun hdrMetadataCadence() {
    fun cache(value: Boolean) {
        set("hdrMetaCache", value)
        set("hdrMetaAt", SystemClock.elapsedRealtime())
        set("hdrQueryAt", SystemClock.elapsedRealtime())
    }

    for (previousEvidence in listOf(false, true)) {
        cache(previousEvidence)
        SystemClock.now += 399L
        check(call("sfLayerHasHdrMetadata", true) == previousEvidence)
        SystemClock.now += 1L
        check(call("sfLayerHasHdrMetadata", false) == previousEvidence)
        check(call("sfLayerHasHdrMetadata", true) == null) {
            "Fast HDR check reused stale evidence or hit the failure backoff"
        }
        val failedAt = SystemClock.elapsedRealtime()
        check(get("hdrQueryAt") == failedAt) { "Fast check did not query SurfaceFlinger" }
        SystemClock.now += 799L
        check(call("sfLayerHasHdrMetadata", true) == null && get("hdrQueryAt") == failedAt)
        SystemClock.now += 1L
        check(call("sfLayerHasHdrMetadata", true) == null && get("hdrQueryAt") == SystemClock.elapsedRealtime())
    }

    cache(false)
    SystemClock.now += 1999L
    check(call("sfLayerHasHdrMetadata", false) == false)
    SystemClock.now += 1L
    check(call("sfLayerHasHdrMetadata", false) == null && get("hdrQueryAt") == SystemClock.elapsedRealtime())
    SystemClock.now += 1L
    call("recheckNow")
    check(call("sfLayerHasHdrMetadata", false) == null && get("hdrQueryAt") == SystemClock.elapsedRealtime()) {
        "An explicit HDR lifecycle event did not bypass the query backoff"
    }
}

private fun colorosWindowEntryRecheck() {
    set("platform", "coloros")
    set("aospMode", false)
    XpHelpers.classes["com.android.server.wm.WindowManagerService"] = Wms::class.java
    check((call("hookWindowManager", HdrBoostHook::class.java.classLoader) as Int) > 0)
    val service = Wms(false)
    val session = Any()
    val client = Any()
    set("hdrMetaCache", false)
    Xp.invokeAfter(Wms::class.java, "relayoutWindow", service, session, client, Attributes(true), 0, 0, 0)
    check(get("hdrMetaCache") == null)
    // The first check can still see SDR before the first HDR buffer is composed.
    set("hdrMetaCache", false)
    Handler.advanceBy(249L)
    check(get("hdrMetaCache") == false)
    Handler.advanceBy(1L)
    check(get("hdrMetaCache") == null) { "HDR window entry missed its trailing SurfaceFlinger recheck" }
}

private fun colorosExitFinalSampleRace(beforeArm: Boolean) {
    set("aospMode", false)
    registerColorosPipeline()
    val dev = Dev()
    applied(dev, 5f)
    set("stateGen", 1L)
    set("nativeRestorePending", true)
    disable(false)
    if (beforeArm) {
        val read = java.util.concurrent.CountDownLatch(1)
        val resume = java.util.concurrent.CountDownLatch(1)
        val once = java.util.concurrent.atomic.AtomicBoolean(false)
        val failure = java.util.concurrent.atomic.AtomicReference<Throwable?>(null)
        XpHelpers.afterGetFloatField = { obj, name, value ->
            if (obj === dev && name == "mCurrentHdrSdrRatio" && once.compareAndSet(false, true)) {
                check(value == 5f)
                read.countDown()
                check(resume.await(5, java.util.concurrent.TimeUnit.SECONDS)) { "Exit race barrier was not released" }
            }
        }
        val exit = Thread {
            try {
                call("beginColorExit", SystemClock.elapsedRealtime(), 1L)
            } catch (t: Throwable) {
                failure.set(t)
            }
        }.apply { isDaemon = true; name = "ExitSnapshotRace" }
        try {
            exit.start()
            check(read.await(5, java.util.concurrent.TimeUnit.SECONDS)) { "Exit did not read its initial live snapshot" }
            // 唯一的最终样本先于初始化提交到达，之后不再补发回调。
            applied(dev, 1f)
        } finally {
            resume.countDown()
            exit.join(5000L)
            XpHelpers.afterGetFloatField = null
        }
        check(!exit.isAlive) { "Exit initialization deadlocked with the current-nits observer" }
        failure.get()?.let { throw it }
    } else {
        call("beginColorExit", SystemClock.elapsedRealtime(), 1L)
        // disabled watcher 在 begin 返回后才把 hdrOn 放下。
        check(get("hdrOn") == true)
        applied(dev, 1f)
    }
    set("hdrOn", false)
    check(dev.mCurrentHdrSdrRatio == 1f && call("sdrDimRatio") == 1f) {
        "Exit initialization lost the only final 1x sample and retained stale dimming"
    }
}

private fun colorosExitFinalSampleBeforeWatcher() {
    set("aospMode", false)
    registerColorosPipeline()
    val dev = Dev()
    applied(dev, 5f)
    set("publishedNit", 500f)
    disable(false)
    check(get("nativeRestorePending") == false)
    applied(dev, 1f)
    set("stateGen", 1L)
    set("nativeRestorePending", true)
    call("beginColorExit", SystemClock.elapsedRealtime(), 1L)
    set("hdrOn", false)
    check(call("sdrDimRatio") == 1f) {
        "Disable discarded the owned session's final sample before watcher cleanup began"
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
        "coloros_exit_applied" -> colorosExitApplied()
        "coloros_exit_pipeline" -> colorosExitPipeline("normal")
        "coloros_exit_stale_target" -> colorosExitPipeline("stale_target")
        "coloros_exit_disabled_pipeline" -> colorosExitPipeline("disabled")
        "coloros_exit_setter_retry" -> colorosExitPipeline("setter_failure")
        "coloros_exit_sticky_zero_rates" -> colorosExitPipeline("later_override")
        "coloros_primary_routing" -> colorosPrimaryRouting()
        "coloros_exit_nan_timeout" -> colorosExitRecovery("nan")
        "coloros_exit_new_generation" -> colorosExitRecovery("generation")
        "media_exit_recheck" -> mediaRecheck(false)
        "media_exit_recheck_cancel" -> mediaRecheck(true)
        "coloros_restore_reentrant" -> colorosRestoreReentrant()
        "coloros_exit_old_baseline" -> colorosExitOldBaseline()
        "window_exit_recheck" -> windowExitRecheck()
        "hdr_metadata_cadence" -> hdrMetadataCadence()
        "coloros_window_entry_recheck" -> colorosWindowEntryRecheck()
        "coloros_exit_final_sample_before_arm" -> colorosExitFinalSampleRace(true)
        "coloros_exit_final_sample_after_arm" -> colorosExitFinalSampleRace(false)
        "coloros_exit_final_sample_before_watcher" -> colorosExitFinalSampleBeforeWatcher()
        else -> error("Unknown case $name")
    }
    println("PASS ${args.single()}")
}
