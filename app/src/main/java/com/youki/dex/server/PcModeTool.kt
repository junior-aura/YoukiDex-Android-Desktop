package com.youki.dex.server

import android.os.IBinder

/**
 * ClauDEX: reads and switches the ROM's "PC mode" from the SHELL user.
 *
 * Started by utils/PcMode.kt over Shizuku as
 *   CLASSPATH=<this apk> app_process / com.youki.dex.server.PcModeTool probe|set 0|1
 * the same way ShellServer is started. It prints a single line:
 *   pcmode supported=<bool> active=<bool>      (probe)
 *   pcmode supported=<bool> ret=<bool>         (set)
 *   pcmode supported=false reason=...          (no such service on this ROM)
 *   pcmode error=<Exception>:<message>
 *
 * Why a tool and not `service call`: the methods are called BY NAME, through
 * reflection on the framework's own stub. A transaction number would silently
 * point at another method after a ROM update reorders the interface; a missing
 * name fails closed. An app_process started from the shell has no hidden-API
 * enforcement, so the reflection that an app process would be denied works
 * here (scrcpy's server relies on the same).
 *
 * Measured on a Lenovo TB311FU (ZUI 17.5, Android 16), 04/12/2026: the
 * service is "ov_desktop_service" (android.app.IOVDesktopManager, implemented
 * by com.android.server.wm.OVDesktopController). Its binder checks no
 * permission, setPcModeEnabled(true, "<caller>") from uid 2000 enters the PC
 * mode and returns true, (false, ...) leaves it and restores the HOME the
 * mode had stashed. Nothing here is specific to that device: whatever ROM
 * exposes the same service and method names gets the same behavior, any
 * other answers "supported=false".
 */
object PcModeTool {

    private const val SERVICE = "ov_desktop_service"
    private const val STUB = "android.app.IOVDesktopManager\$Stub"

    @JvmStatic
    fun main(args: Array<String>) {
        val line = try {
            run(args)
        } catch (t: Throwable) {
            val c = (t as? java.lang.reflect.InvocationTargetException)?.targetException ?: t
            "error=${c.javaClass.simpleName}:${c.message}"
        }
        println("pcmode $line")
        System.out.flush()
    }

    private fun run(args: Array<String>): String {
        val svc = service() ?: return "supported=false reason=no-service"
        val feature = call(svc, "isPcDesktopFeatureEnabled") as? Boolean ?: false
        return when (args.getOrNull(0)) {
            "set" -> {
                val on = args.getOrNull(1) == "1"
                val ret = call(svc, "setPcModeEnabled", on, "claudex") as? Boolean
                "supported=$feature ret=$ret"
            }
            else -> {
                val active = call(svc, "isUnderPcDesktopMode") as? Boolean ?: false
                "supported=$feature active=$active"
            }
        }
    }

    private fun service(): Any? {
        val sm = Class.forName("android.os.ServiceManager")
        val binder = sm.getMethod("checkService", String::class.java)
            .invoke(null, SERVICE) as? IBinder ?: return null
        val stub = try { Class.forName(STUB) } catch (e: ClassNotFoundException) { return null }
        return stub.getMethod("asInterface", IBinder::class.java).invoke(null, binder)
    }

    /** First public method with this name and arity; throws if the ROM has none. */
    private fun call(target: Any, name: String, vararg a: Any?): Any? {
        val m = target.javaClass.methods.firstOrNull { it.name == name && it.parameterTypes.size == a.size }
            ?: throw NoSuchMethodException(name)
        return m.invoke(target, *a)
    }
}
