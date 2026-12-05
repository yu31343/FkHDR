package io.github.fkhdr

object Config {
    @JvmField var ratioMax = 5f
    @JvmField var enabled = true
    @JvmField var userId = 0
    fun isHdrFixEnabled(): Boolean = enabled
    fun getRatioMax(): Float = ratioMax
    fun settingsUserId(): Int = userId
}
