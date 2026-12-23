package com.multiaudio.editor.audio

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.provider.Settings
import android.view.accessibility.AccessibilityManager

/**
 * Keeps the voice of a screen reader (TalkBack, Jieshuo...) out of recordings.
 *  - Internal recording: the screen reader app and the speech engine it uses are excluded from the capture.
 *  - Microphone: with a screen reader on, the microphone uses echo cancelling (see RecorderEngine), so speech
 *    coming out of the speaker is not recorded. A headset is still the surest way.
 */
object ScreenReaderGuard {

    fun isOn(ctx: Context): Boolean {
        val am = ctx.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        return am.isEnabled && am.isTouchExplorationEnabled
    }

    fun uidsToExclude(ctx: Context): List<Int> {
        val out = linkedSetOf<Int>()
        try {
            val am = ctx.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
            val readers = am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_SPOKEN)
            for (r in readers) {
                r.resolveInfo?.serviceInfo?.applicationInfo?.uid?.let { out += it }
            }
            if (readers.isNotEmpty() || am.isTouchExplorationEnabled) {
                val engine = Settings.Secure.getString(ctx.contentResolver, "tts_default_synth")
                if (!engine.isNullOrBlank()) {
                    try {
                        out += ctx.packageManager.getApplicationInfo(engine, 0).uid
                    } catch (_: Exception) {
                    }
                }
            }
        } catch (_: Exception) {
        }
        out -= ctx.applicationInfo.uid
        return out.toList()
    }
}
