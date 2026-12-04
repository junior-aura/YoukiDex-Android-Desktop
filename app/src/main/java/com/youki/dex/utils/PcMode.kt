package com.youki.dex.utils

import android.content.Context
import android.content.SharedPreferences
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.provider.Settings

/**
 * ClauDEX: the ROM's "PC mode" as the window engine (owner, 04/12/2026).
 *
 * Measured on a Lenovo TB311FU (ZUI 17.5, Android 16): outside the PC mode
 * every free window is the ROM's own floating window - always on top and, for
 * apps in its "proportional" mode (Chrome, Google apps), drawn SCALED
 * (scaleX 0.77) with `am task resize` ignored or desynced from the surface.
 * Inside the PC mode free windows are plain desktop windows: caption with
 * minimize/maximize/close, no scale, not on top, and `am task resize` lands
 * to the pixel. The mode takes HOME away from every other app (the HOME
 * filter of the others is hidden from PackageManager), so ClauDEX does not
 * fight it: it switches the mode on, steps its dock aside (the mode brings a
 * taskbar) and keeps the rail, the switcher, tiling and the quick panel.
 *
 * Capability, not model: [probe] runs server/PcModeTool over Shizuku, which
 * looks the service and its methods up BY NAME. Any ROM without them answers
 * "supported=false" and nothing here does anything. The answer is kept per
 * build fingerprint (an `am`-class call costs ~0.5 s; asked once).
 *
 * State comes from the system setting the mode mirrors ("zui_pc_mode",
 * observable) or, if the ROM forbids reading it, from the service; the switch
 * itself only exists in the service.
 */
object PcMode {

    private const val TOOL = "com.youki.dex.server.PcModeTool"
    private const val STATE_KEY = "zui_pc_mode"
    /** The owner's last choice, followed in both directions (see setWanted). */
    private const val PREF_WANTED = "pcmode_wanted"

    private fun capKey() = "pcmode_supported_" + Build.FINGERPRINT.hashCode()

    /** true / false once probed on this build, null before. */
    fun knownSupported(prefs: SharedPreferences): Boolean? =
        if (prefs.contains(capKey())) prefs.getBoolean(capKey(), false) else null

    /**
     * Blocking (IO thread): asks the tool once per build whether the service
     * and its methods exist. Without Shizuku it answers from the cache, or
     * false without caching (so the next bind asks again).
     */
    fun probe(context: Context, prefs: SharedPreferences): Boolean {
        knownSupported(prefs)?.let { return it }
        val out = tool(context, "probe") ?: return false
        val supported = Regex("""supported=(true|false)""").find(out)?.groupValues?.get(1)
        EventJournal.log(context, "pcmode: probe -> ${out.take(120)}")
        // an error line (no "supported=") is not cached: it may be transient
        if (supported == null) return false
        val ok = supported == "true"
        prefs.edit().putBoolean(capKey(), ok).apply()
        return ok
    }

    @Volatile private var settingDenied = false

    /**
     * Blocking (IO thread): whether the mode is on. The mirrored setting
     * first; since Android 12 an app reading a framework-declared setting
     * that is not @Readable gets a SecurityException, so if this ROM declared
     * it that way the service itself answers through the tool. The route that
     * answered is journaled once.
     */
    fun readActive(context: Context): Boolean {
        if (!settingDenied) {
            try {
                return Settings.System.getInt(context.contentResolver, STATE_KEY, 0) == 1
            } catch (e: SecurityException) {
                settingDenied = true
                EventJournal.log(context, "pcmode: setting not readable, asking the service")
            } catch (e: Exception) {}
        }
        val out = tool(context, "probe") ?: return false
        return out.contains("active=true")
    }

    /** Calls [onChange] on [handler]'s thread whenever the mode flips. */
    fun observe(context: Context, handler: Handler, onChange: () -> Unit): ContentObserver? = try {
        val o = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) = onChange()
        }
        context.contentResolver.registerContentObserver(Settings.System.getUriFor(STATE_KEY), false, o)
        o
    } catch (e: Exception) { null }

    fun unobserve(context: Context, o: ContentObserver?) {
        if (o != null) try { context.contentResolver.unregisterContentObserver(o) } catch (e: Exception) {}
    }

    /** Default true: the owner chose this engine for the tablet (04/12/2026). */
    fun isWanted(prefs: SharedPreferences) = prefs.getBoolean(PREF_WANTED, true)

    /** Whatever turned the mode on or off last - the owner in the ROM's own
     *  screen, or ClauDEX - is what ClauDEX restores on its next start. */
    fun setWanted(prefs: SharedPreferences, on: Boolean) = prefs.edit().putBoolean(PREF_WANTED, on).apply()

    /** Blocking (IO thread). True when the service accepted the switch. */
    fun set(context: Context, on: Boolean): Boolean {
        val out = tool(context, if (on) "set 1" else "set 0")
        EventJournal.log(context, "pcmode: set ${if (on) 1 else 0} -> ${out?.take(120)}")
        return out?.contains("ret=true") == true
    }

    private fun tool(context: Context, args: String): String? {
        val shizuku = ShizukoManager.getInstance(context)
        if (!shizuku.hasPermission) return null
        return shizuku.runShellSync("CLASSPATH=${context.packageCodePath} app_process / $TOOL $args")
            ?.lineSequence()?.lastOrNull { it.startsWith("pcmode ") }
    }
}
