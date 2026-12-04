package com.youki.dex.utils

/**
 * ClauDEX: the AOSP WM Shell's own "move this task to the desktop" command.
 *
 * Measured on a Lenovo TB311FU (Android 16) in the ROM's PC mode, where the
 * caption's Maximize puts a task in FULLSCREEN mode:
 *   dumpsys activity service SystemUIService WMShell desktopmode moveTaskToDesk <id>
 * turned a fullscreen Settings task into a freeform window ([268,111][1378,752]),
 * the SAME task - unlike launching the app again (the path used on the
 * SM-A055M), which opens a second task for singleInstancePerTask apps such as
 * Chrome and leaves the fullscreen one behind.
 *
 * Capability, not model: the command is used only if WMShell's help lists it,
 * read once per process (~0.3 s).
 */
object DesktopMode {

    @Volatile private var canMove: Boolean? = null

    /** Blocking (IO thread). */
    fun canMoveToDesk(shizuku: ShizukoManager): Boolean {
        canMove?.let { return it }
        val help = shizuku.runShellSync("dumpsys activity service SystemUIService WMShell help") ?: return false
        return help.contains("moveTaskToDesk").also { canMove = it }
    }

    /** Blocking (IO thread). False when the command is not there. */
    fun moveToDesk(shizuku: ShizukoManager, taskId: Int): Boolean {
        if (!canMoveToDesk(shizuku)) return false
        shizuku.runShellSync("dumpsys activity service SystemUIService WMShell desktopmode moveTaskToDesk $taskId")
        return true
    }
}
