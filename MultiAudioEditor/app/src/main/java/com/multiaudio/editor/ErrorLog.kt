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
                var tail = all.takeLast(KEEP_CHARS)
                // the log restarts at a whole entry, never in the middle of one
                val cut = tail.indexOf("----------------------------------------\n")
                if (cut >= 0) tail = tail.substring(cut + 41)
                f.writeText("... (older entries removed) ...\n" + tail)
            }
            f.appendText(text)
        } catch (_: Throwable) {
            // the log must never crash the app or a recording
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
        append(block("SESSION", "App started", listOf("App: Multi Audio Editor v$version") + deviceLines(ctx)))
    }

    /** Everything an AI needs to know about the phone, in plain lines (also repeated at every recording start). */
    fun deviceLines(ctx: Context): List<String> {
        fun safe(f: () -> String): String = try { f() } catch (_: Throwable) { "unknown" }
        val maxMb = Runtime.getRuntime().maxMemory() / (1024 * 1024)
        val ram = safe {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
            val mi = android.app.ActivityManager.MemoryInfo()
            am.getMemoryInfo(mi)
            "total ${mi.totalMem / (1024 * 1024)} MB, free ${mi.availMem / (1024 * 1024)} MB, low-memory=${mi.lowMemory}"
        }
        val rom = safe {
            val st = android.os.StatFs(android.os.Environment.getDataDirectory().path)
            "total ${st.totalBytes / (1024 * 1024 * 1024)} GB, free ${st.availableBytes / (1024 * 1024 * 1024)} GB"
        }
        val battery = safe {
            val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as android.os.BatteryManager
            val lvl = bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
            val chg = bm.isCharging
            val ps = (ctx.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager).isPowerSaveMode
            "$lvl %, charging=$chg, power-saver=$ps"
        }
        val patch = safe { if (Build.VERSION.SDK_INT >= 23) Build.VERSION.SECURITY_PATCH else "n/a" }
        val cpu = safe {
            val soc = if (Build.VERSION.SDK_INT >= 31) "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}" else ""
            "$soc hardware=${Build.HARDWARE} board=${Build.BOARD} abi=${Build.SUPPORTED_ABIS.joinToString("/")} cores=${Runtime.getRuntime().availableProcessors()}".trim()
        }
        val audio = safe {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
            val sr = am.getProperty(android.media.AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)
            val fr = am.getProperty(android.media.AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)
            val outs = am.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS).joinToString(",") { it.type.toString() }
            val ins = am.getDevices(android.media.AudioManager.GET_DEVICES_INPUTS).joinToString(",") { it.type.toString() }
            "output rate=$sr, frames/buffer=$fr, output device types=[$outs], input device types=[$ins]"
        }
        return listOf(
            "Brand: ${Build.BRAND}",
            "Manufacturer: ${Build.MANUFACTURER}",
            "Device: ${Build.MANUFACTURER} ${Build.MODEL}",
            "Product/codename: ${Build.PRODUCT} / ${Build.DEVICE}",
            "Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            "Security patch level: $patch",
            "Build: ${Build.DISPLAY}",
            "Processor: $cpu",
            "RAM: $ram",
            "ROM (storage): $rom",
            "Battery: $battery",
            "Audio: $audio",
            "Memory limit for the app: $maxMb MB"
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

    /** One line per recorder feature that was active in this recording (sources, effects, music, ducking ...). */
    fun recorderReport(ctx: Context, lines: List<String>) {
        if (!enabled) return
        append(block("RECORDER REPORT", "Recorder features", lines + deviceLines(ctx)))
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
