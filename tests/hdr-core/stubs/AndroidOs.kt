package android.os

import java.io.FileDescriptor

class Handler(val looper: Looper? = null) {
    data class Task(val runnable: Runnable, val delayMs: Long)

    companion object {
        private val tasks = java.util.concurrent.ConcurrentLinkedQueue<Task>()
        fun pendingCount(): Int = tasks.size
        fun runImmediate() {
            val pending = tasks.toList()
            tasks.clear()
            for (task in pending) {
                if (task.delayMs == 0L) task.runnable.run() else tasks.add(task)
            }
        }
    }

    fun post(task: Runnable): Boolean = tasks.add(Task(task, 0L))
    fun postDelayed(task: Runnable, delayMs: Long): Boolean = tasks.add(Task(task, delayMs))
    fun removeCallbacks(task: Runnable) { tasks.removeIf { it.runnable === task } }
}

class Looper {
    companion object {
        @JvmStatic fun getMainLooper(): Looper = Looper()
    }
}

object SystemClock {
    @JvmStatic fun elapsedRealtime(): Long = 10_000L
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
