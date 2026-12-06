package android.os

import java.io.FileDescriptor

class Handler(val looper: Looper? = null) {
    data class Task(val owner: Handler, val runnable: Runnable, val dueAt: Long)

    companion object {
        private val tasks = java.util.concurrent.ConcurrentLinkedQueue<Task>()
        fun pendingCount(owner: Handler? = null): Int = tasks.count { owner == null || it.owner === owner }
        fun runImmediate() {
            val pending = tasks.toList()
            tasks.clear()
            for (task in pending) {
                if (task.dueAt <= SystemClock.elapsedRealtime()) task.runnable.run() else tasks.add(task)
            }
        }
        fun advanceBy(ms: Long) { SystemClock.now += ms; runImmediate() }
    }

    fun post(task: Runnable): Boolean = tasks.add(Task(this, task, SystemClock.elapsedRealtime()))
    fun postDelayed(task: Runnable, delayMs: Long): Boolean = tasks.add(Task(this, task, SystemClock.elapsedRealtime() + delayMs))
    fun removeCallbacks(task: Runnable) { tasks.removeIf { it.runnable === task } }
}

class Looper {
    companion object {
        @JvmStatic fun getMainLooper(): Looper = Looper()
    }
}

object SystemClock {
    @Volatile var now = 10_000L
    @JvmStatic fun elapsedRealtime(): Long = now
    @JvmStatic fun uptimeMillis(): Long = elapsedRealtime()
}

object SystemProperties {
    @JvmStatic fun get(key: String, default: String): String = default
}

interface IBinder {
    fun dump(fd: FileDescriptor, args: Array<String>)
}

class ParcelFileDescriptor {
    val fileDescriptor = FileDescriptor()
    fun close() {}
    companion object {
        @JvmStatic fun createPipe() = arrayOf(ParcelFileDescriptor(), ParcelFileDescriptor())
    }
}

object ServiceManager {
    @JvmStatic fun getService(name: String): IBinder? = null
}
