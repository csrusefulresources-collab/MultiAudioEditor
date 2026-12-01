package com.multiaudio.editor

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Saves errors (date, time, feature, reason) to a file while "APK Error Log" is enabled. */
object ErrorLog {
    @Volatile var enabled = false
    private var file: File? = null
    private var installed = false

    fun init(ctx: Context) {
        if (file == null) file = File(ctx.applicationContext.filesDir, "apk_error_log.txt")
    }

    @Synchronized
    fun log(feature: String, t: Throwable?, note: String? = null) {
        if (!enabled) return
        val f = file ?: return
        try {
            val now = Date()
            val sb = StringBuilder()
            sb.append("Date: ").append(SimpleDateFormat("yyyy-MM-dd", Locale.US).format(now)).append('\n')
            sb.append("Time: ").append(SimpleDateFormat("HH:mm:ss", Locale.US).format(now)).append('\n')
            sb.append("Feature: ").append(feature).append('\n')
            val reason = if (t != null) "${t.javaClass.name}: ${t.message}" else (note ?: "Unknown")
            sb.append("Error: ").append(reason).append('\n')
            if (t != null) {
                if (note != null) sb.append("Note: ").append(note).append('\n')
                t.cause?.let { sb.append("Caused by: ${it.javaClass.name}: ${it.message}\n") }
                val trace = t.stackTrace.take(8)
                if (trace.isNotEmpty()) {
                    sb.append("Details:\n")
                    trace.forEach { sb.append("  at ").append(it.toString()).append('\n') }
                }
            }
            sb.append("----------------------------------------\n")
            f.appendText(sb.toString())
        } catch (_: Exception) {
        }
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
