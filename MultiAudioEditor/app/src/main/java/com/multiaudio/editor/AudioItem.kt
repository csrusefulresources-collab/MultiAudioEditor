package com.multiaudio.editor

import android.net.Uri
import com.multiaudio.editor.audio.PcmAudio

data class AudioItem(
    val id: Long,
    val uri: Uri,
    val name: String,
    val pcm: PcmAudio,
    val startMs: Long,
    val endMs: Long,
    val edited: Boolean = false,
    /** True once the user has chosen a part (markers / All): the part can be saved without editing. */
    val selTouched: Boolean = false
) {
    val durationMs: Long get() = pcm.durationMs
}

enum class PlayMode(val label: String, val shortLabel: String) {
    CONTINUE("Continue Playing (from the End Marker)", "Continue"),
    SELECTION("Selection", "Selection"),
    BEGINNING("Beginning", "Beginning"),
    NORMAL("Play Normal Audio (ignores the selection)", "Play Normal Audio")
}

enum class MixScope(val label: String) {
    WHOLE("Whole audio: music plays from its beginning and the audio starts at the Start Marker"),
    SELECTION("Selected part only: music is added only inside the selected part")
}

enum class SaveScope { FULL, SELECTION, SPLIT }

/** A part collected with "Add to Split" (the audio is immutable, so the reference stays valid after later edits). */
class SplitPart(val name: String, val pcm: com.multiaudio.editor.audio.PcmAudio, val startMs: Long, val endMs: Long, val srcUri: Uri? = null)

enum class MarkerMode(val label: String) {
    CUT_PREVIOUS("Cut Previous Music"),
    KEEP("Set Music Start Marker")
}

enum class CopySource(val label: String) {
    SELECTION("Current Selection"),
    START("Start of Audio (from the beginning to the Start Marker)"),
    END("End of Audio (from the End Marker to the end)"),
    FULL("Full Audio")
}

enum class PasteTarget(val label: String) {
    REPLACE("Replace"),
    AS_SELECTION("Paste as Selection"),
    START("Start of Audio"),
    END("End of Audio")
}

enum class SelectionMode(val label: String) {
    TYPING("Typing"),
    MARKER("Marker")
}

/** Fine-tuning presets: 1 ms ... 30 minutes */
val StepPresets: List<Long> = listOf(
    1L, 5L, 10L, 50L, 100L, 500L,
    1_000L, 5_000L, 10_000L, 30_000L,
    60_000L, 300_000L, 600_000L, 1_800_000L
)

fun stepLabel(ms: Long): String = when {
    ms < 1_000L -> "$ms ms"
    ms < 60_000L -> (ms / 1000).let { if (it == 1L) "1 second" else "$it seconds" }
    else -> (ms / 60_000).let { if (it == 1L) "1 minute" else "$it minutes" }
}

/** An Echo/Reverb chosen in the Effects panel, waiting for Preview / Apply. */
class PendingEffect(
    val name: String,
    /** Parameters as text, written to the APK error log / editing report. */
    val details: String = "",
    /** Preview the LAST 10 seconds of the selected part (Fade Out) instead of the first 10 seconds. */
    val previewFromEnd: Boolean = false,
    /** True when the result is longer/shorter than the selected part (Add Loop in Audio): the part is replaced, not overwritten. */
    val lengthChanging: Boolean = false,
    /** Receives the selected region only (stereo) and returns the processed region (same length). */
    val transform: (com.multiaudio.editor.audio.PcmAudio) -> com.multiaudio.editor.audio.PcmAudio
)
