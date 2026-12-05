#!/usr/bin/env python3
"""Compile real legacy Kotlin against host stubs; sandbox the diagnostic script.

Run: python3 tests/legacy/run_regressions.py [--only color|hdr|diagnostic]
Requires Python 3.7+, a JDK, tar, and Kotlin compiler jars in GRADLE_USER_HOME.
No Gradle build, Android device, real su, or repository build output is used.
"""
import argparse
import glob
import os
from pathlib import Path
import subprocess
import sys
import tarfile
import tempfile
import zipfile

ROOT = Path(__file__).resolve().parents[2]
CALC = ROOT / "module/app/src/main/java/io/github/fkoscreen/util/ColorBallCalculator.kt"
HDR = ROOT / "module/app/src/main/java/io/github/fkoscreen/hooks/HdrBoostHook.kt"


def kotlin_jars():
    cache = Path(os.environ.get("GRADLE_USER_HOME", Path.home() / ".gradle")) / "caches/modules-2/files-2.1"
    artifacts = [
        ("org.jetbrains.kotlin", "kotlin-compiler-embeddable", "2.4.20"),
        ("org.jetbrains.kotlin", "kotlin-stdlib", "2.4.20"),
        ("org.jetbrains.kotlin", "kotlin-script-runtime", "2.4.20"),
        ("org.jetbrains.kotlin", "kotlin-reflect", None),
        ("org.jetbrains.intellij.deps", "trove4j", None),
        ("org.jetbrains.kotlinx", "kotlinx-coroutines-core-jvm", "1.10.2"),
        ("org.jetbrains", "annotations", None),
    ]
    result = []
    for group, artifact, version in artifacts:
        jars = sorted(glob.glob(str(cache / group / artifact / (version or "*") / "*" / "*.jar")))
        if not jars:
            raise RuntimeError(f"Missing cached dependency {artifact}; compile the project once to populate Gradle's cache")
        result.append(jars[-1])
    return result


def function(source, name):
    start = source.index(f"    private fun {name}(")
    brace = source.index("{", start)
    depth = 1
    cursor = brace + 1
    # These functions have balanced braces in their string templates/comments.
    while depth:
        depth += (source[cursor] == "{") - (source[cursor] == "}")
        cursor += 1
    # Expression-bodied functions may continue after the try block.
    while True:
        tail = cursor
        while source[tail].isspace():
            tail += 1
        if not (source.startswith("catch ", tail) or source.startswith("finally ", tail)):
            break
        cursor = source.index("{", tail) + 1
        depth = 1
        while depth:
            depth += (source[cursor] == "{") - (source[cursor] == "}")
            cursor += 1
    return source[start:cursor]


ANDROID = r'''
package android.content
open class ContentResolver
open class Context { val contentResolver = ContentResolver() }
'''
SETTINGS = r'''
package android.provider
import android.content.ContentResolver
object Settings {
    object System {
        val values = java.util.concurrent.ConcurrentHashMap<String, String>()
        @Volatile var deny = false
        @Volatile var throwWrites = false
        @JvmStatic fun getInt(c: ContentResolver, k: String, d: Int) = values[k]?.toIntOrNull() ?: d
        @JvmStatic fun getFloat(c: ContentResolver, k: String, d: Float) = values[k]?.toFloatOrNull() ?: d
        @JvmStatic fun putString(c: ContentResolver, k: String, v: String): Boolean {
            if (throwWrites) throw SecurityException("denied by test")
            if (deny) return false
            values[k] = v
            return true
        }
        @JvmStatic fun putFloat(c: ContentResolver, k: String, v: Float) = putString(c, k, v.toString())
        @JvmStatic fun putInt(c: ContentResolver, k: String, v: Int) = putString(c, k, v.toString())
    }
}
'''
OS = r'''
package android.os
object SystemClock { @Volatile var now = 100000L; @JvmStatic fun elapsedRealtime() = now }
class Handler {
    fun post(r: Runnable): Boolean { r.run(); return true }
    fun postDelayed(r: Runnable, ms: Long): Boolean = true
}
'''
XPOSED = r'''
package de.robv.android.xposed
open class XC_MethodHook {
    class MethodHookParam(val args: Array<Any?>)
    open fun afterHookedMethod(param: MethodHookParam) {}
}
object XposedBridge { fun log(s: String) {} }
object XposedHelpers {
    fun findClass(n: String, c: ClassLoader): Class<*> = Any::class.java
    fun callMethod(o: Any, n: String, vararg a: Any?): Any? {
        val m = o.javaClass.declaredMethods.first { it.name == n && it.parameterCount == a.size }
        m.isAccessible = true
        return m.invoke(o, *a)
    }
    fun getIntField(o: Any, n: String): Int = field(o, n).getInt(o)
    fun setBooleanField(o: Any, n: String, v: Boolean) = field(o, n).setBoolean(o, v)
    private fun field(o: Any, n: String) = o.javaClass.getDeclaredField(n).also { it.isAccessible = true }
}
'''
COLOR_TEST = r'''
import android.content.Context
import android.provider.Settings
import io.github.fkoscreen.util.ColorBallCalculator as Calc
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

object LegacyRace {
    val taken = CountDownLatch(1)
    val release = CountDownLatch(1)
    @Volatile var armed = false
    val idle = CountDownLatch(1)
    val releaseIdle = CountDownLatch(1)
    @Volatile var armedIdle = false
    fun beforeClear() {
        if (armed) {
            armed = false
            taken.countDown()
            check(release.await(5, TimeUnit.SECONDS)) { "queue scheduling barrier timed out" }
        }
    }
    fun beforeIdle() {
        if (armedIdle) {
            armedIdle = false
            idle.countDown()
            check(releaseIdle.await(5, TimeUnit.SECONDS)) { "queue idle barrier timed out" }
        }
    }
}
fun main(args: Array<String>) {
    try {
        val cr = Context()
        when (args[0]) {
            "color_boundary" -> {
                fun rgb(d: Double): List<Int> {
                    val a = Math.toRadians(d)
                    return Calc.calculateRange(a.toFloat(), (315 * kotlin.math.cos(a)).toFloat(), (315 * kotlin.math.sin(a)).toFloat(), 315f)
                        .split(",").take(3).map { it.toInt() }
                }
                for ((a,b) in listOf(-149.999 to -150.001, -179.999 to 179.999)) {
                    check(rgb(a).zip(rgb(b)).all { kotlin.math.abs(it.first - it.second) <= 1 }) {
                        "RGB discontinuity: $a=${rgb(a)}, $b=${rgb(b)}"
                    }
                }
            }
            "color_left_endpoint" -> {
                fun rgb(s: io.github.fkoscreen.util.ColorBallState) = listOf(s.r, s.g, s.b)
                fun atAngle(a: Float) = Calc.calculateRange(a, -315f, 0f, 315f)
                    .split(",").take(3).map { it.toInt() }
                val left = Calc.decompose(60f, 375f)
                val samples = linkedMapOf(
                    "decompose-left" to rgb(left),
                    "decompose-above" to rgb(Calc.decompose(60f, 374.999f)),
                    "decompose-below" to rgb(Calc.decompose(60f, 375.001f)),
                    "compose-roundtrip" to rgb(Calc.compose(left.cct, left.tint)),
                    "+Float-PI" to atAngle(Math.PI.toFloat()),
                    "-Float-PI" to atAngle((-Math.PI).toFloat())
                )
                check(samples.values.all { value ->
                    value.zip(listOf(950, 1000, 900)).all { kotlin.math.abs(it.first - it.second) <= 1 }
                }) { "left color endpoint discontinuity: $samples" }
            }
            "color_presets" -> {
                for ((mode, expected) in listOf(1 to -1, 3 to 1)) {
                    Settings.System.values.clear()
                    Settings.System.values["color_temperate_ball_mode"] = mode.toString()
                    val state = Calc.readFromSystem(cr)
                    check(state.cct * expected > 0.1f) { "preset mode $mode became ${state.cct}" }
                }
            }
            "color_false_write" -> {
                Settings.System.deny = true
                Calc.applyToSystem(cr, Calc.compose(0.4f, 0.1f))
                val log = File(System.getenv("LEGACY_SU_LOG"))
                val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
                while ((!log.exists() || log.length() == 0L) && System.nanoTime() < until) Thread.sleep(5)
                check(log.exists() && log.length() > 0L) { "false Settings write did not trigger root fallback" }
            }
            "color_queue" -> {
                Settings.System.throwWrites = true
                LegacyRace.armed = true
                Calc.applyToSystem(cr, Calc.compose(0.1f, 0f))
                check(LegacyRace.taken.await(3, TimeUnit.SECONDS)) { "worker did not reach pending-state barrier" }
                val last = Calc.compose(0.8f, 0f)
                val writer = Thread { Calc.applyToSystem(cr, last) }.also { it.start() }
                writer.join(150)
                LegacyRace.release.countDown()
                writer.join(3000)
                val log = File(System.getenv("LEGACY_SU_LOG"))
                val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
                while ((!log.exists() || !log.readText().contains(last.rgbStr)) && System.nanoTime() < until) Thread.sleep(5)
                check(log.exists() && log.readLines().last().contains(last.rgbStr)) { "final queued color state was lost" }
            }
            "color_queue_exit" -> {
                Settings.System.throwWrites = true
                LegacyRace.armedIdle = true
                Calc.applyToSystem(cr, Calc.compose(0.1f, 0f))
                check(LegacyRace.idle.await(3, TimeUnit.SECONDS)) { "worker did not reach idle barrier" }
                val last = Calc.compose(0.8f, 0f)
                val writer = Thread { Calc.applyToSystem(cr, last) }.also { it.start() }
                writer.join(150)
                LegacyRace.releaseIdle.countDown()
                writer.join(3000)
                val log = File(System.getenv("LEGACY_SU_LOG"))
                val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
                while ((!log.exists() || !log.readText().contains(last.rgbStr)) && System.nanoTime() < until) Thread.sleep(5)
                check(log.exists() && log.readLines().last().contains(last.rgbStr)) { "final color state was stranded while the worker exited" }
            }
        }
        println("PASS ${args[0]}")
        kotlin.system.exitProcess(0)
    } catch (t: Throwable) {
        System.err.println("FAIL ${args[0]}: ${t.message}")
        kotlin.system.exitProcess(1)
    }
}
'''
HDR_TEST = r'''
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
class FakeDriver {
    @JvmField var mEnterWhiteApp = true
    @JvmField var mNeedToEnhanceBrightness = true
    @Volatile var exited = false
    fun checkIsPlayingHDR() {}
    fun exitEnhanceBrightness() { exited = true }
}
class FakeDevice {
    @JvmField var mState = 2
    @Volatile var brightness = 1f
    fun requestDisplayStateLocked(st: Int, b: Float, sdr: Float): Runnable = Runnable { brightness = b }
}
class FakeDpc { fun updatePowerState() {} }
class FakeRecord(private val pkg: String = "player") {
    @JvmField var mPlaybackState = 3
    fun getPackageName() = pkg
}
object HdrHarness {
    private const val TAG = "test"
    private const val PLAYBACK_PLAYING = 3
    private const val HDR_EXIT_HOLD_MS = 1200L
    private const val POLL_MS = 5L
    @Volatile var switchEnabled = true
    @Volatile var hdrOn = false
    private var hdrOffSince = 0L
    private var gateUntil = 0L
    private var aospMode = true
    val device = FakeDevice()
    val driver = FakeDriver()
    private var hdrEnhance: Any? = driver
    private var dpc: Any? = FakeDpc()
    private val dpcHandler = android.os.Handler()
    private val hdrWindows = java.util.Collections.synchronizedSet(mutableSetOf<Any>())
    private var hdrMetaCache: Boolean? = true
    private var hdrMetaAt = 0L
    private var aospDev: Any? = device
    private var aospSdr = 0.2f
    private var aospState = 2
    private fun enabled() = switchEnabled
    private fun videoEnabled() = true
    private fun focusedPackage() = "player"
    private fun sfLayerHasHdrMetadata(): Boolean? = true
    private fun focusedWindowHdr(): Boolean? = false
    private fun sfHdrPlaying() = true
    private fun absMaxBrightness() = 1f
    private fun f2(v: Float) = v.toString()
    private fun driverState(d: Any?) = "driver"
    private fun logEvery(k: String, ms: Long, f: () -> String) {}
    private val mediaHooks = mutableMapOf<String, XC_MethodHook>()
    private fun hookAll(c: Class<*>, name: String, hook: XC_MethodHook): Int {
        mediaHooks[name] = hook
        return 1
    }
    private fun recheckNow() {}
    private fun mediaEvent(name: String, rec: FakeRecord) {
        mediaHooks.getValue(name).afterHookedMethod(XC_MethodHook.MethodHookParam(arrayOf(rec)))
    }
    private fun waitFor(message: String, predicate: () -> Boolean) {
        val until = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(3)
        while (!predicate() && System.nanoTime() < until) Thread.sleep(5)
        check(predicate()) { message }
    }
    // SOURCE_MEMBERS
    fun mediaTest() {
        noteSession(FakeRecord())
        android.os.SystemClock.now += 660000L
        check(videoPlaying()) { "continuous HDR session expired after eleven minutes" }
    }
    fun disableTest() {
        hdrOn = true
        switchEnabled = false
        startWatcher()
        val until = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(3)
        while ((!driver.exited || device.brightness != 0.2f || hdrOn) && System.nanoTime() < until) Thread.sleep(5)
        check(!hdrOn && driver.exited && !driver.mEnterWhiteApp && !driver.mNeedToEnhanceBrightness && device.brightness == 0.2f) {
            "disable failed: hdr=$hdrOn exited=${driver.exited} enter=${driver.mEnterWhiteApp} need=${driver.mNeedToEnhanceBrightness} brightness=${device.brightness}"
        }
        pushAospBrightness(true)
        check(device.brightness == 0.2f) { "a queued boost restored peak brightness after disable" }
    }
    fun reenableTest(addWhileDisabled: Boolean) {
        hookMediaSessions(HdrHarness::class.java.classLoader)
        val rec = FakeRecord()
        if (!addWhileDisabled) mediaEvent("addSession", rec)
        hdrOn = true
        switchEnabled = false
        startWatcher()
        waitFor("disable did not restore SDR") { !hdrOn && device.brightness == 0.2f }
        if (addWhileDisabled) mediaEvent("addSession", rec)
        switchEnabled = true
        waitFor("live media session did not reactivate after enable") { hdrOn && device.brightness == 1f }
    }
    fun sessionRemovalTest() {
        hookMediaSessions(HdrHarness::class.java.classLoader)
        val first = FakeRecord()
        val second = FakeRecord()
        mediaEvent("addSession", first)
        mediaEvent("addSession", second)
        mediaEvent("removeSession", first)
        check(videoPlaying()) { "removing one session removed another live session from the same package" }
        mediaEvent("removeSession", second)
        check(!videoPlaying()) { "removed media session retained HDR ownership" }
    }
}
fun main(args: Array<String>) {
    try {
        when (args[0]) {
            "hdr_media" -> HdrHarness.mediaTest()
            "hdr_disable" -> HdrHarness.disableTest()
            "hdr_reenable" -> HdrHarness.reenableTest(false)
            "hdr_disabled_session" -> HdrHarness.reenableTest(true)
            "hdr_session_removal" -> HdrHarness.sessionRemovalTest()
        }
        println("PASS ${args[0]}")
        kotlin.system.exitProcess(0)
    } catch (t: Throwable) {
        System.err.println("FAIL ${args[0]}: ${t.message}")
        kotlin.system.exitProcess(1)
    }
}
'''


def run_kotlin(work, group):
    jars = kotlin_jars()
    stdlib = next(j for j in jars if "/kotlin-stdlib/" in j)
    sources = {"Context.kt": ANDROID, "Settings.kt": SETTINGS, "Os.kt": OS, "Xposed.kt": XPOSED}
    if group == "color":
        # Add a scheduling barrier without replacing any queue operations.
        source = CALC.read_text().replace("pendingRootState = null", "LegacyRace.beforeClear(); pendingRootState = null")
        source = "\n".join(line if "private var isRootWorkerRunning" in line else line.replace(
            "isRootWorkerRunning = false", "run { LegacyRace.beforeIdle(); isRootWorkerRunning = false }") for line in source.splitlines())
        source = source.replace("import android.content.Context", "import LegacyRace\nimport android.content.Context")
        sources.update({"ColorBallCalculator.kt": source, "ColorTest.kt": COLOR_TEST})
        cases = ["color_boundary", "color_left_endpoint", "color_presets", "color_false_write", "color_queue", "color_queue_exit"]
        entry = "ColorTestKt"
    else:
        source = HDR.read_text()
        members = []
        for field in ("playingPkgs", "sessionPkgs"):
            members.append(next(line for line in source.splitlines() if f"private val {field} =" in line))
        for name in ["hookMediaSessions", "noteSession", "videoPlaying", "callPriv", "requestPowerUpdate", "pushAospBrightness", "disableHdr", "startWatcher"]:
            if f"private fun {name}(" in source:
                members.append(function(source, name))
        sources["HdrTest.kt"] = HDR_TEST.replace("// SOURCE_MEMBERS", "\n".join(members))
        cases = ["hdr_media", "hdr_disable", "hdr_reenable", "hdr_disabled_session", "hdr_session_removal"]
        entry = "HdrTestKt"
    folder = work / group
    folder.mkdir()
    for name, text in sources.items():
        (folder / name).write_text(text)
    output = folder / "classes"
    cmd = ["java", "-cp", os.pathsep.join(jars), "org.jetbrains.kotlin.cli.jvm.K2JVMCompiler", "-no-stdlib", "-no-reflect", "-classpath", stdlib, "-d", str(output)]
    cmd += [str(p) for p in folder.glob("*.kt")]
    compiled = subprocess.run(cmd, capture_output=True, text=True, timeout=90)
    if compiled.returncode:
        print(compiled.stdout + compiled.stderr)
        raise RuntimeError(f"{group} Kotlin harness did not compile")
    fake_bin = folder / "bin"
    fake_bin.mkdir()
    su = fake_bin / "su"
    su.write_text('#!/bin/sh\nprintf "%s\\n" "$2" >> "$LEGACY_SU_LOG"\n')
    su.chmod(0o755)
    failed = 0
    for case in cases:
        env = os.environ.copy()
        env["PATH"] = str(fake_bin) + os.pathsep + env["PATH"]
        env["LEGACY_SU_LOG"] = str(folder / f"{case}.su.log")
        result = subprocess.run(["java", "-cp", str(output) + os.pathsep + stdlib, entry, case], env=env, capture_output=True, text=True, timeout=15)
        print((result.stdout + result.stderr).strip())
        failed += result.returncode != 0
    return failed


def run_diagnostic(work):
    failed = 0
    for case in ("tar", "zip", "failure", "copy_failure"):
        folder = work / f"diagnostic_{case}"
        folder.mkdir()
        for name in ("sdcard", "tmp", "bin"):
            (folder / name).mkdir()
        source = (ROOT / "contrib/fkoscreen_diag.sh").read_text()
        source = source.replace("/sdcard/", str(folder / "sdcard") + "/")
        source = source.replace("/data/local/tmp", str(folder / "tmp"))
        script = folder / "diagnostic.sh"
        script.write_text(source)
        bin_dir = folder / "bin"
        for name in ("getprop", "dumpsys", "logcat"):
            (bin_dir / name).write_text("#!/bin/sh\nexit 0\n")
        if case in ("zip", "failure"):
            (bin_dir / "tar").write_text("#!/bin/sh\nexit 1\n")
        if case == "failure":
            (bin_dir / "zip").write_text("#!/bin/sh\nexit 1\n")
            (bin_dir / "cp").write_text("#!/bin/sh\nexit 1\n")
        elif case == "copy_failure":
            (bin_dir / "cp").write_text("#!/bin/sh\nexit 1\n")
        else:
            (bin_dir / "zip").write_text("#!/usr/bin/env python3\nimport pathlib,sys,zipfile\np=pathlib.Path(sys.argv[-1])\nwith zipfile.ZipFile(sys.argv[-2], 'w') as z:\n for f in p.rglob('*'):\n  if f.is_file(): z.write(f,str(f))\n")
        for p in bin_dir.iterdir():
            p.chmod(0o755)
        env = os.environ.copy()
        env["PATH"] = str(bin_dir) + os.pathsep + env["PATH"]
        result = subprocess.run(["sh", str(script)], env=env, capture_output=True, text=True, timeout=15)
        archives = [p for p in (folder / "sdcard").iterdir() if p.is_file()]
        try:
            if case in ("failure", "copy_failure"):
                assert result.returncode != 0, "packaging failure returned success"
                assert (folder / "tmp/fkodiag/sysinfo.txt").is_file(), "packaging failure deleted collected diagnostics"
            else:
                assert result.returncode == 0 and len(archives) == 1, "missing diagnostic archive"
                archive = archives[0]
                assert (archive.suffix == ".zip" and zipfile.is_zipfile(archive)) or (archive.suffix == ".tar" and tarfile.is_tarfile(archive)), "archive suffix does not match file format"
                assert not (folder / "tmp/fkodiag").exists(), "successful packaging did not remove temporary work"
            print(f"PASS diagnostic_{case}")
        except AssertionError as error:
            failed += 1
            print(f"FAIL diagnostic_{case}: {error}")
    return failed


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--only", choices=["color", "hdr", "diagnostic"])
    args = parser.parse_args()
    failed = 0
    with tempfile.TemporaryDirectory(prefix="fkhdr-legacy-tests-") as temp:
        work = Path(temp)
        for group in ("color", "hdr", "diagnostic"):
            if args.only and args.only != group:
                continue
            failed += run_diagnostic(work) if group == "diagnostic" else run_kotlin(work, group)
    print(f"legacy regressions: {failed} failure(s)")
    return int(failed != 0)


if __name__ == "__main__":
    sys.exit(main())
