package com.multiaudio.editor.audio

/**
 * A stereo view of a (possibly mono) long audio where the middle part is replaced by an already processed stereo
 * region. Nothing is copied into memory, so it can be streamed to a file when the whole audio does not fit in RAM.
 */
class SplicedStereoSource(
    private val base: PcmSource,
    private val region: PcmSource,
    private val cutStart: Int,
    private val cutEnd: Int
) : PcmSource {
    private val a = cutStart.coerceIn(0, base.frames)
    private val b = cutEnd.coerceIn(a, base.frames)
    private val tail = base.frames - b
    override val sampleRate: Int = base.sampleRate
    override val channels: Int = 2
    override val frames: Int = a + region.frames + tail

    private fun baseFrame(f: Int, c: Int): Short {
        val bc = base.channels
        return base.sampleAt(f * bc + if (bc == 1) 0 else minOf(c, bc - 1))
    }

    private fun frameSample(f: Int, c: Int): Short = when {
        f < a -> baseFrame(f, c)
        f < a + region.frames -> region.sampleAt((f - a) * region.channels + minOf(c, region.channels - 1))
        else -> baseFrame(b + (f - a - region.frames), c)
    }

    override fun sampleAt(index: Int): Short = frameSample(index / 2, index % 2)

    override fun readSamples(start: Int, dst: ShortArray, count: Int) {
        for (i in 0 until count) {
            val idx = start + i
            dst[i] = frameSample(idx / 2, idx % 2)
        }
    }
}
