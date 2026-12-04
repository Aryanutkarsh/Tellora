package com.tellora.android.helper

import android.util.Log

/** Desktop mode: what to do with a freshly created desktop display. */
internal object Desktop {

    /** WindowConfiguration.WINDOWING_MODE_FREEFORM */
    private const val WINDOWING_MODE_FREEFORM = 5

    /**
     * Called once the desktop display exists. It is switched to freeform
     * windowing (a per-display setting that goes away with the display; no
     * global setting changes and no reboot): apps then open in resizable
     * windows, and Samsung's secondary-display home
     * (com.honeyspace.dexservice.SecondaryLauncher) shows its DeX-style
     * taskbar. The system starts that home by itself on a display with
     * system decorations; this starts it if it hasn't appeared.
     */
    fun prepare(displayId: Int) {
        val mode = shell("cmd", "window", "set-display-windowing-mode", "-d", "$displayId", "$WINDOWING_MODE_FREEFORM")
        Log.i(ShellEnvironment.TAG, "Display $displayId windowing: ${shell("cmd", "window", "get-display-windowing-mode", "-d", "$displayId")?.trim() ?: mode}")
        Thread({
            Thread.sleep(1500)
            if (!hasActivity(displayId)) {
                Log.i(ShellEnvironment.TAG, "No home on display $displayId yet; starting it")
                shell("am", "start", "--display", "$displayId", "-a", "android.intent.action.MAIN",
                    "-c", "android.intent.category.HOME", "-f", "0x10000000")
            }
        }, "Tellora-desktop").start()
    }

    private fun hasActivity(displayId: Int): Boolean {
        val out = shell("dumpsys", "activity", "activities") ?: return true
        var inDisplay = false
        for (line in out.lineSequence()) {
            val t = line.trim()
            if (t.startsWith("Display #")) inDisplay = t.startsWith("Display #$displayId ")
            if (inDisplay && t.startsWith("* ActivityRecord{")) return true
        }
        return false
    }

    /** Runs a command as the shell user; returns its output, or null if it failed. */
    fun shell(vararg command: String): String? = try {
        val process = ProcessBuilder(*command).redirectErrorStream(true).start()
        val text = process.inputStream.bufferedReader().readText()
        process.waitFor()
        text
    } catch (e: Exception) {
        Log.w(ShellEnvironment.TAG, "Couldn't run ${command.joinToString(" ")}: $e")
        null
    }
}
