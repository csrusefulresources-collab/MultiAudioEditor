package com.multiaudio.editor

import android.content.Context
import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * "APK Error Log". While it is enabled it records
 *  - ERROR   : every error (date, time, feature, reason, stack)
 *  - ACTION  : every editing action / effect that was started (which audio, selection, all effect settings)
 *  - RESULT  : how that action ended (OK / FAILED, how long it took)
 *  - SESSION : device and app information, so the report can be analysed without asking questions
 */
object ErrorLog {
    @Volatile var enabled = false
    private var file: File? = null
    private var installed = false
    private const val MAX_BYTES = 1_500_000L
    private const val KEEP_CHARS = 700_000

    fun init(ctx: Context) {
        if (file == null) file = File(ctx.applicationContext.filesDir, "apk_error_log.txt")
    }

    private fun now(): Pair<String, String> {
        val d = Date()
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(d) to SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(d)
    }

    @Synchronized
    private fun append(text: String) {
        val f = file ?: return
        try {
            if (f.exists() && f.length() > MAX_BYTES) {
                val all = f.readText()
                f.writeText("... (older entries removed) ...\n" + all.takeLast(KEEP_CHARS))
            }
            f.appendText(text)
        } catch (_: Exception) {
        }
    }

    private fun block(type: String, feature: String, lines: List<String>): String {
        val (d, t) = now()
        val sb = StringBuilder()
        sb.append("Date: ").append(d).append('\n')
        sb.append("Time: ").append(t).append('\n')
        sb.append("Type: ").append(type).append('\n')
        sb.append("Feature: ").append(feature).append('\n')
        for (l in lines) sb.append(l).append('\n')
        sb.append("----------------------------------------\n")
        return sb.toString()
    }

    /** Device and app information (written when the log is enabled and at every app start). */
    fun session(ctx: Context) {
        if (!enabled) return
        val version = try {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"
        } catch (_: Exception) {
            "?"
        }
        val maxMb = Runtime.getRuntime().maxMemory() / (1024 * 1024)
        append(
            block(
                "SESSION", "App started",
                listOf(
                    "App: Multi Audio Editor v$version",
                    "Device: ${Build.MANUFACTURER} ${Build.MODEL}",
                    "Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
                    "Memory limit for the app: $maxMb MB"
                )
            )
        )
    }

    /** An editing action or effect was started: which feature and with which settings. */
    fun action(feature: String, details: String) {
        if (!enabled) return
        append(block("ACTION", feature, listOf("Details: $details")))
    }

    /** How the action ended. */
    fun result(feature: String, ok: Boolean, millis: Long, note: String? = null) {
        if (!enabled) return
        val lines = mutableListOf("Status: ${if (ok) "OK" else "FAILED"}", "Time taken: $millis ms")
        if (note != null) lines += "Note: $note"
        append(block("RESULT", feature, lines))
    }

    /** A problem that did not stop the work (a fallback, a suspected fault, a silent failure). */
    fun warn(feature: String, text: String) {
        if (!enabled) return
        append(block("WARNING", feature, listOf("Details: $text")))
    }

    fun log(feature: String, t: Throwable?, note: String? = null) {
        if (!enabled) return
        val lines = mutableListOf<String>()
        lines += "Error: " + (if (t != null) "${t.javaClass.name}: ${t.message}" else (note ?: "Unknown"))
        if (t != null) {
            if (note != null) lines += "Note: $note"
            t.cause?.let { lines += "Caused by: ${it.javaClass.name}: ${it.message}" }
            val trace = t.stackTrace.take(8)
            if (trace.isNotEmpty()) {
                lines += "Details:"
                trace.forEach { lines += "  at $it" }
            }
        }
        append(block("ERROR", feature, lines))
    }

    @Synchronized
    fun read(): String = try {
        file?.takeIf { it.exists() }?.readText() ?: ""
    } catch (_: Exception) {
        ""
    }

    @Synchronized
    fun clear() {
        try { file?.writeText("") } catch (_: Exception) {}
    }

    fun installCrashHandler() {
        if (installed) return
        installed = true
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            log("App crash (uncaught error)", e)
            previous?.uncaughtException(thread, e)
        }
    }
}
