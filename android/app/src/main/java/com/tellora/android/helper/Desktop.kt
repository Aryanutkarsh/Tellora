package com.tellora.android.helper

import android.util.Log

/** Desktop mode: what to do with a freshly created desktop display. */
internal object Desktop {

    /**
     * Called once the desktop display exists. With system decorations the
     * system starts the secondary-display home (Samsung's launcher) by itself;
     * this only makes sure something is shown if it doesn't.
     */
    fun prepare(displayId: Int) {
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
