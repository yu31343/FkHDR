package io.github.fkhdr.boundary

import android.app.ActivityManager
import android.app.ActivityThread
import android.app.AppComponentFactory
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.view.SurfaceControl
import io.github.fkhdr.Config
import io.github.fkhdr.FkModule
import io.github.fkhdr.hooks.SdrDimmer
import io.github.fkhdr.hooks.SettingsProviderHook
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import java.io.File

class Window(var surface: SurfaceControl? = SurfaceControl()) {
    fun getSurfaceControl(): SurfaceControl? = surface
}

private fun expect(actual: Float, expected: Float) {
    check(kotlin.math.abs(actual - expected) < 0.0001f) { "expected $expected, got $actual" }
}

private fun systemConfig() {
    ActivityThread.app = null
    Process.uid = Process.SYSTEM_UID
    ActivityManager.foregroundUser = 10
    val owner = Context(Config.PACKAGE_NAME, 0).contentResolver
    val user = Context(Config.PACKAGE_NAME, 10).contentResolver
    Settings.System.putInt(owner, Config.KEY_HDR_RATIO, 1)
    Settings.System.putFloat(owner, Config.KEY_RATIO_MAX, 5f)
    Settings.System.putInt(user, Config.KEY_HDR_RATIO, 0)
    Settings.System.putFloat(user, Config.KEY_RATIO_MAX, 3f)
}

private class LoadedPackage(private val packageName: String = "com.android.providers.settings") : PackageReadyParam {
    val readyLoader = object : ClassLoader() {}
    val defaultLoader = object : ClassLoader() {}
    override fun getPackageName() = packageName
    override fun getApplicationInfo() = ApplicationInfo()
    override fun isFirstPackage() = true
    override fun getDefaultClassLoader() = defaultLoader
    override fun getClassLoader() = readyLoader
    override fun getAppComponentFactory(): AppComponentFactory = AppComponentFactory()
}

fun main(args: Array<String>) {
    when (args.single()) {
        "hdr_transition" -> {
            val w = Window()
            SdrDimmer.update(true, 5f, listOf(w to false))
            expect(w.surface!!.factor, 0.2f)
            SdrDimmer.update(true, 5f, listOf(w to true))
            expect(w.surface!!.factor, 1f)
            SdrDimmer.update(false, 1f, listOf(w to true))
            expect(w.surface!!.factor, 1f)
        }
        "restore_without_windows" -> {
            val w = Window()
            SdrDimmer.update(true, 5f, listOf(w to false))
            SdrDimmer.update(false, 1f, emptyList())
            SdrDimmer.update(false, 1f, listOf(w to false))
            expect(w.surface!!.factor, 1f)
        }
        "restore_failed_transaction" -> {
            val w = Window()
            SdrDimmer.update(true, 5f, listOf(w to false))
            SurfaceControl.Transaction.failApplies = 1
            SdrDimmer.update(false, 1f, listOf(w to false))
            expect(w.surface!!.factor, 0.2f)
            SdrDimmer.update(false, 1f, listOf(w to false))
            expect(w.surface!!.factor, 1f)
        }
        "retry_failed_dim" -> {
            val w = Window()
            SurfaceControl.Transaction.failApplies = 1
            SdrDimmer.update(true, 5f, listOf(w to false))
            expect(w.surface!!.factor, 1f)
            SdrDimmer.update(true, 5f, listOf(w to false))
            expect(w.surface!!.factor, 0.2f)
        }
        "new_surface" -> {
            val w = Window()
            SdrDimmer.update(true, 5f, listOf(w to false))
            val old = w.surface!!
            w.surface = SurfaceControl()
            SdrDimmer.update(true, 5f, listOf(w to false))
            expect(w.surface!!.factor, 0.2f)
            expect(old.factor, 1f)
        }
        "null_surface" -> {
            val w = Window(null)
            SdrDimmer.update(true, 5f, listOf(w to false))
            w.surface = SurfaceControl()
            SdrDimmer.update(true, 5f, listOf(w to false))
            expect(w.surface!!.factor, 0.2f)
        }
        "released_surface" -> {
            val w = Window()
            SdrDimmer.update(true, 5f, listOf(w to false))
            w.surface!!.valid = false
            SdrDimmer.update(false, 1f, emptyList())
            expect(SdrDimmer.currentFactor(), 1f)
        }
        "restore_failed_layer" -> {
            val w = Window()
            SdrDimmer.update(true, 5f, listOf(w to false))
            SurfaceControl.Transaction.failSurface = w.surface
            SdrDimmer.update(false, 1f, emptyList())
            expect(w.surface!!.factor, 0.2f)
            SdrDimmer.update(false, 1f, emptyList())
            expect(w.surface!!.factor, 1f)
        }
        "ui_user" -> {
            systemConfig()
            ActivityThread.app = Context(Config.PACKAGE_NAME, 10)
            Process.uid = 1010001
            ActivityManager.foregroundUser = 0
            check(Config.settingsUserId() == 10)
            check(!Config.isHdrFixEnabled())
            expect(Config.getRatioMax(), 3f)
        }
        "missing_config" -> {
            val ctx = Context(Config.PACKAGE_NAME, 10)
            ActivityThread.app = ctx
            ctx.getSharedPreferences(Config.PREFS_NAME, 0).edit().putFloat(Config.KEY_RATIO_MAX, 3f).apply()
            expect(Config.getRatioMax(), 3f)
        }
        "foreground_user" -> {
            systemConfig()
            check(!Config.isHdrFixEnabled()) { "system_server read owner switch for foreground user 10" }
            expect(Config.getRatioMax(), 3f)
        }
        "user_switch" -> {
            systemConfig()
            ActivityManager.foregroundUser = 0
            check(Config.isHdrFixEnabled())
            expect(Config.getRatioMax(), 5f)
            ActivityManager.foregroundUser = 10
            SystemClock.now += 1001
            check(!Config.isHdrFixEnabled()) { "switch cache did not follow foreground user" }
            expect(Config.getRatioMax(), 3f)
        }
        "root_user" -> {
            val ctx = Context(Config.PACKAGE_NAME, 10)
            ActivityThread.app = ctx
            Process.uid = 1010001
            Settings.System.rejectWrites = true
            Config.setRatioMax(ctx, 3f)
            Config.writeConfig(ctx, Config.KEY_HDR_RATIO, false)
            val log = File(System.getenv("FKHDR_TEST_SU_LOG"))
            val deadline = System.nanoTime() + 2_000_000_000L
            while ((!log.exists() || log.readText().count { it == '\n' } < 4) && System.nanoTime() < deadline) {
                Thread.sleep(10)
            }
            val commands = log.readText()
            check(commands.contains("settings --user 10 put system hdr_ratio_max 3.0")) { commands }
            check(commands.contains("settings --user 10 put system hdr_ratio_fix 0")) { commands }
        }
        "sdk31_loader", "sdk36_loader" -> {
            Build.VERSION.SDK_INT = if (args.single() == "sdk31_loader") 31 else 36
            val module = FkModule()
            val otherPackage = LoadedPackage("example.other")
            module.onPackageLoaded(otherPackage)
            module.onPackageReady(otherPackage)
            check(SettingsProviderHook.installCalls == 0) { "non-target package installed SettingsProvider hook" }

            val param = LoadedPackage()
            module.onPackageLoaded(param)
            check(SettingsProviderHook.installedLoader === param.defaultLoader) {
                "onPackageLoaded did not install SettingsProvider using defaultClassLoader"
            }
            module.onPackageReady(param)
            check(SettingsProviderHook.installCalls == 1) { "ready callback installed SettingsProvider twice" }
            check(SettingsProviderHook.installedLoader === param.defaultLoader)
        }
        else -> error("Unknown test ${args.single()}")
    }
}
