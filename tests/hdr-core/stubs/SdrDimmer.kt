package io.github.fkhdr.hooks

object SdrDimmer {
    @Volatile var tick = java.util.concurrent.CountDownLatch(1)
    fun update(active: Boolean, ratio: Float, windows: List<Pair<Any, Boolean>>) {
        tick.countDown()
    }
    fun awaitTick() {
        check(tick.await(5, java.util.concurrent.TimeUnit.SECONDS)) { "Watcher did not finish a tick" }
    }
}
