package io.github.fkhdr.hooks
object HdrBoostHook { fun init(loader: ClassLoader) {} }
object SettingsProviderHook {
    var installedLoader: ClassLoader? = null
    var installCalls = 0
    fun init(loader: ClassLoader) {
        installedLoader = loader
        installCalls++
    }
}
