package io.github.fkhdr.xp

open class XpHook {
    open fun beforeHookedMethod(param: MethodHookParam) {}
    open fun afterHookedMethod(param: MethodHookParam) {}
    class MethodHookParam(var thisObject: Any?, var args: Array<Any?>) {
        var result: Any? = null
    }
}

object Xp {
    val hooks = mutableMapOf<Pair<Class<*>, String>, MutableList<XpHook>>()

    fun log(message: String) { println(message) }
    fun hookAllMethods(cls: Class<*>, name: String, hook: XpHook): Set<Any> {
        if (cls.declaredMethods.none { it.name == name }) return emptySet()
        hooks.getOrPut(cls to name) { mutableListOf() }.add(hook)
        return setOf(hook)
    }
    fun hookAllConstructors(cls: Class<*>, hook: XpHook): Set<Any> {
        hooks.getOrPut(cls to "<init>") { mutableListOf() }.add(hook)
        return setOf(hook)
    }
    fun invokeBefore(cls: Class<*>, name: String, obj: Any, vararg args: Any?) {
        val param = XpHook.MethodHookParam(obj, arrayOf(*args))
        for (hook in hooks[cls to name].orEmpty()) hook.beforeHookedMethod(param)
    }
    fun invokeAfter(cls: Class<*>, name: String, obj: Any, vararg args: Any?) {
        val param = XpHook.MethodHookParam(obj, arrayOf(*args))
        for (hook in hooks[cls to name].orEmpty()) hook.afterHookedMethod(param)
    }
}

object XpHelpers {
    val classes = mutableMapOf<String, Class<*>>()
    @Volatile var afterGetFloatField: ((Any?, String, Float) -> Unit)? = null

    fun findClass(name: String, loader: ClassLoader): Class<*> =
        classes[name] ?: throw ClassNotFoundException(name)

    private fun field(obj: Any?, name: String): java.lang.reflect.Field {
        var cls: Class<*>? = obj!!.javaClass
        while (cls != null) {
            try {
                return cls.getDeclaredField(name).also { it.isAccessible = true }
            } catch (_: NoSuchFieldException) {
                cls = cls.superclass
            }
        }
        throw NoSuchFieldException(name)
    }

    fun getObjectField(obj: Any?, name: String): Any? = field(obj, name).get(obj)
    fun getBooleanField(obj: Any?, name: String): Boolean = field(obj, name).getBoolean(obj)
    fun getIntField(obj: Any?, name: String): Int = field(obj, name).getInt(obj)
    fun getFloatField(obj: Any?, name: String): Float {
        val value = field(obj, name).getFloat(obj)
        afterGetFloatField?.invoke(obj, name, value)
        return value
    }
    fun setObjectField(obj: Any?, name: String, value: Any?) { field(obj, name).set(obj, value) }
    fun setBooleanField(obj: Any?, name: String, value: Boolean) { field(obj, name).setBoolean(obj, value) }
    fun setFloatField(obj: Any?, name: String, value: Float) { field(obj, name).setFloat(obj, value) }

    fun callMethod(obj: Any?, name: String, vararg args: Any?): Any? {
        val method = obj!!.javaClass.methods.first {
            it.name == name && it.parameterCount == args.size
        }
        method.isAccessible = true
        return method.invoke(obj, *args)
    }

    fun callStaticMethod(cls: Class<*>, name: String, vararg args: Any?): Any? {
        val method = cls.methods.first { it.name == name && it.parameterCount == args.size }
        return method.invoke(null, *args)
    }
}
