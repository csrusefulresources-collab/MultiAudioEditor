package com.multiaudio.editor.audio

/**
 * Add Loop in Audio: the selected part is played once and then repeated [repeats] more times
 * (repeats = 1 gives two plays in total). Output is longer than the input.
 */
object LoopEffect {
    const val MAX_REPEATS = 99

    fun process(region: PcmAudio, repeats: Int): PcmAudio {
        val r = repeats.coerceIn(1, MAX_REPEATS)
        val n = region.samples.size
        if (n == 0) throw IllegalStateException("The selected part is empty.")
        val total = n.toLong() * (r + 1)
        if (total > 400_000_000L) throw IllegalStateException("The loop would be too large. Use fewer repeats or a shorter selection.")
        val out = ShortArray(total.toInt())
        for (k in 0..r) System.arraycopy(region.samples, 0, out, k * n, n)
        return PcmAudio(region.sampleRate, region.channels, out)
    }
}
