package com.multiaudio.editor.audio

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/** One built-in stereo sound effect. It is generated the first time it is needed and then kept in memory. */
class SoundFx(
    val category: String, val name: String,
    internal val build: () -> Pair<FloatArray, FloatArray> = { FloatArray(0) to FloatArray(0) },
    /** a real recording (file): decoded when it is needed */
    internal val loader: (() -> PcmAudio)? = null
) { val isReal: Boolean get() = loader != null }

/**
 * Built-in Sound Effects library (real recordings in assets/soundfx, about 60 categories), every category and every effect in alphabetical order.
 * The sounds are synthesized inside the app (no download, no licence problem, works offline) and are always stereo.
 */
object SoundFxLibrary {
    const val RATE = 44100
    private val cache = HashMap<String, PcmAudio>()

    private val synthetic: List<SoundFx> by lazy { buildAll() }
    @Volatile private var real: List<SoundFx> = emptyList()
    /** changes when the real recordings were (re)loaded, so the screens refresh */
    var version by androidx.compose.runtime.mutableIntStateOf(0)
        private set

    /**
     * A category with real recordings shows ONLY them. The built-in generated sounds are just a fallback for
     * categories that have no recording yet.
     */
    private fun visible(): List<SoundFx> =
        real.sortedWith(compareBy({ it.category.lowercase() }, { it.name.lowercase() }))
    val categories: List<String> get() { version; return visible().map { it.category }.distinct() }
    fun effects(category: String): List<SoundFx> { version; return visible().filter { it.category == category } }

    private val AUDIO_EXT = setOf("wav", "mp3", "ogg", "oga", "opus", "m4a", "aac", "flac", "3gp", "amr")

    private fun pretty(n: String): String {
        var b = n.substringBeforeLast('.')
        // freesound names look like 554592__author__walk_indoor: only the sound name is shown
        Regex("^\\d+__[^_]+__(.+)$").find(b)?.let { b = it.groupValues[1] }
        return b.replace('_', ' ').replace('-', ' ').trim()
            .replaceFirstChar { it.uppercase() }
    }

    /**
     * Real sound effects. Put audio files in folders named after the category in
     *  - the app (app/src/main/assets/soundfx/<Category>/<file>), or
     *  - Music/Multi Audio Editor/Sound Effects/<Category>/<file> on the phone, or
     *  - the app's own folder (Android/data/<app>/files/Sound Effects/<Category>/<file>).
     * They keep their stereo / sample rate and are listed A-Z.
     */
    fun refreshReal(ctx: android.content.Context) {
        val found = ArrayList<SoundFx>()
        try {
            for (cat in ctx.assets.list("soundfx") ?: emptyArray()) {
                for (f in ctx.assets.list("soundfx/$cat") ?: emptyArray()) {
                    if (f.substringAfterLast('.', "").lowercase() !in AUDIO_EXT) continue
                    found += SoundFx(pretty(cat), pretty(f), loader = {
                        val tmp = java.io.File(ctx.cacheDir, "sfx_${cat}_$f")
                        if (!tmp.exists()) ctx.assets.open("soundfx/$cat/$f").use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
                        AudioDecoder.decode(ctx, android.net.Uri.fromFile(tmp), 60L * 1024 * 1024)
                    })
                }
            }
        } catch (_: Throwable) {
        }
        val roots = ArrayList<java.io.File>()
        try { roots += java.io.File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_MUSIC), "Multi Audio Editor/Sound Effects") } catch (_: Throwable) {}
        try { ctx.getExternalFilesDir("Sound Effects")?.let { roots += it } } catch (_: Throwable) {}
        for (root in roots) {
            try {
                val top = root.listFiles() ?: continue
                for (e in top) {
                    if (e.isDirectory) {
                        for (f in e.listFiles() ?: emptyArray()) addFile(found, ctx, pretty(e.name), f)
                    } else addFile(found, ctx, "My Sound Effects", e)
                }
            } catch (_: Throwable) {
            }
        }
        real = found.distinctBy { it.category.lowercase() + "/" + it.name.lowercase() }
        synchronized(cache) { cache.clear() }
        version++
    }

    private fun addFile(list: ArrayList<SoundFx>, ctx: android.content.Context, cat: String, f: java.io.File) {
        if (!f.isFile || f.name.startsWith(".") || f.extension.lowercase() !in AUDIO_EXT) return
        list += SoundFx(cat, pretty(f.name), loader = { AudioDecoder.decode(ctx, android.net.Uri.fromFile(f), 60L * 1024 * 1024) })
    }

    @Synchronized
    fun get(fx: SoundFx): PcmAudio = cache.getOrPut(fx.category + "/" + fx.name) {
        fx.loader?.let { return@getOrPut it() }
        val (l, r) = fx.build()
        var peak = 1e-6f
        for (v in l) peak = max(peak, abs(v))
        for (v in r) peak = max(peak, abs(v))
        val g = 0.85f * 32767f / peak
        val out = ShortArray(l.size * 2)
        for (i in l.indices) {
            out[i * 2] = (l[i] * g).toInt().coerceIn(-32768, 32767).toShort()
            out[i * 2 + 1] = (r[i] * g).toInt().coerceIn(-32768, 32767).toShort()
        }
        PcmAudio(RATE, 2, out)
    }

    // ------------------------------------------------------------------ synthesis helpers
    private fun n(sec: Float) = (sec * RATE).toInt()
    private fun noise(len: Int, seed: Long): FloatArray { val r = Random(seed); return FloatArray(len) { r.nextFloat() * 2f - 1f } }

    private fun lowpass(x: FloatArray, fc: Float): FloatArray {
        val a = (1.0 - exp(-2.0 * PI * fc / RATE)).toFloat()
        var y = 0f
        return FloatArray(x.size) { y += a * (x[it] - y); y }
    }
    private fun highpass(x: FloatArray, fc: Float): FloatArray {
        val lp = lowpass(x, fc)
        return FloatArray(x.size) { x[it] - lp[it] }
    }
    private fun band(x: FloatArray, lo: Float, hi: Float) = highpass(lowpass(x, hi), lo)

    private fun gain(x: FloatArray, g: Float): FloatArray = FloatArray(x.size) { x[it] * g }
    private fun mul(x: FloatArray, e: FloatArray): FloatArray = FloatArray(x.size) { x[it] * e[min(it, e.size - 1)] }
    private fun add(vararg xs: FloatArray): FloatArray {
        val len = xs.maxOf { it.size }
        val o = FloatArray(len)
        for (x in xs) for (i in x.indices) o[i] += x[i]
        return o
    }
    /** Envelope: fast attack (sec) then exponential decay with time constant tau (sec). */
    private fun envDecay(len: Int, atk: Float, tau: Float): FloatArray {
        val a = max(1, n(atk))
        return FloatArray(len) { i -> (if (i < a) i / a.toFloat() else 1f) * exp(-i / (tau * RATE)).toFloat() }
    }
    private fun envFade(len: Int, inS: Float, outS: Float): FloatArray {
        val a = max(1, n(inS)); val b = max(1, n(outS))
        return FloatArray(len) { i -> min(1f, min(i / a.toFloat(), (len - i) / b.toFloat())) }
    }
    private fun tone(len: Int, f: Float, vol: Float = 1f, harm: Int = 1): FloatArray {
        val o = FloatArray(len)
        for (h in 1..harm) {
            val fh = f * h
            if (fh > RATE * 0.45f) break
            val amp = vol / h
            for (i in 0 until len) o[i] += (amp * sin(2.0 * PI * fh * i / RATE)).toFloat()
        }
        return o
    }
    /** Frequency glide from f0 to f1 (Hz); wave shape: 0 = sine, 1 = soft square. */
    private fun sweep(len: Int, f0: Float, f1: Float, shape: Int = 0): FloatArray {
        var ph = 0.0
        return FloatArray(len) { i ->
            val t = i / max(1f, (len - 1).toFloat())
            val f = f0 + (f1 - f0) * t
            ph += 2.0 * PI * f / RATE
            val s = sin(ph).toFloat()
            if (shape == 1) tanh(s * 4f) else s
        }
    }
    /** Slowly varying frequency (siren wail etc.): freq(t) in Hz. */
    private fun fm(len: Int, f: (Float) -> Float, shape: Int = 0): FloatArray {
        var ph = 0.0
        return FloatArray(len) { i ->
            ph += 2.0 * PI * f(i / RATE.toFloat()) / RATE
            val s = sin(ph).toFloat()
            if (shape == 1) tanh(s * 3f) else s
        }
    }
    private fun place(dst: FloatArray, src: FloatArray, at: Int, g: Float = 1f) {
        for (i in src.indices) { val j = at + i; if (j in dst.indices) dst[j] += src[i] * g }
    }
    private fun slow(len: Int, seed: Long, rate: Float): FloatArray {
        // smooth random control signal 0..1 changing about [rate] times per second
        val r = Random(seed)
        val pts = FloatArray((len / (RATE / rate)).toInt() + 3) { r.nextFloat() }
        return FloatArray(len) { i ->
            val p = i / (RATE / rate); val k = p.toInt(); val f = p - k
            val s = f * f * (3 - 2 * f)
            pts[k] * (1 - s) + pts[k + 1] * s
        }
    }
    private fun pan(x: FloatArray, p: Float): Pair<FloatArray, FloatArray> {
        // p: -1 left .. +1 right (constant power)
        val a = ((p + 1f) * 0.25f * PI).toFloat()
        return gain(x, kotlin.math.cos(a)) to gain(x, sin(a))
    }
    /** Source moving from [p0] to [p1] across the stereo field. */
    private fun moving(x: FloatArray, p0: Float, p1: Float): Pair<FloatArray, FloatArray> {
        val l = FloatArray(x.size); val r = FloatArray(x.size)
        for (i in x.indices) {
            val p = p0 + (p1 - p0) * i / max(1, x.size - 1)
            val a = ((p + 1f) * 0.25f * PI).toFloat()
            l[i] = x[i] * kotlin.math.cos(a); r[i] = x[i] * sin(a)
        }
        return l to r
    }
    /** Wide stereo from one mono signal: small Haas delay on the right channel. */
    private fun wide(x: FloatArray, delayMs: Float = 12f): Pair<FloatArray, FloatArray> {
        val d = n(delayMs / 1000f)
        val r = FloatArray(x.size) { if (it >= d) x[it - d] else 0f }
        return x to r
    }
    private fun two(a: FloatArray, b: FloatArray) = a to b
    private fun st(x: FloatArray) = wide(x)

    private fun fx(cat: String, name: String, b: () -> Pair<FloatArray, FloatArray>) = SoundFx(cat, name, b)

    // ------------------------------------------------------------------ the library
    private fun buildAll(): List<SoundFx> = buildList {
        // ===== Alarms and Sirens
        val A = "Alarms and Sirens"
        add(fx(A, "Air Raid Siren") { st(mul(fm(n(6f), { t -> 380f + 320f * (0.5f - 0.5f * kotlin.math.cos(2 * PI.toFloat() * t / 5f)) }, 1), envFade(n(6f), 0.5f, 1f))) })
        add(fx(A, "Ambulance Siren (Two Tone)") { st(mul(fm(n(4f), { t -> if ((t * 1.5f).toInt() % 2 == 0) 960f else 770f }, 1), envFade(n(4f), 0.05f, 0.1f))) })
        add(fx(A, "Fire Alarm Bell") {
            val o = FloatArray(n(4f))
            var t = 0f
            while (t < 3.9f) { place(o, mul(add(tone(n(0.12f), 1850f), tone(n(0.12f), 2780f, 0.5f)), envDecay(n(0.12f), 0.001f, 0.05f)), n(t)); t += 0.14f }
            pan(o, -0.3f)
        })
        add(fx(A, "Police Siren (Wail)") { st(mul(fm(n(6f), { t -> 700f + 500f * (0.5f - 0.5f * kotlin.math.cos(2 * PI.toFloat() * t / 3f)) }, 1), envFade(n(6f), 0.3f, 0.6f))) })
        add(fx(A, "Police Siren (Yelp)") { st(mul(fm(n(4f), { t -> 700f + 500f * (0.5f - 0.5f * kotlin.math.cos(2 * PI.toFloat() * t / 0.4f)) }, 1), envFade(n(4f), 0.1f, 0.3f))) })
        add(fx(A, "Smoke Detector Beeps") {
            val o = FloatArray(n(4f))
            for (k in 0 until 3) { val b = mul(tone(n(0.45f), 3100f), envFade(n(0.45f), 0.005f, 0.01f)); place(o, b, n(0.3f + k * 0.85f)) }
            wide(o)
        })

        // ===== Animals and Birds
        val B = "Animals and Birds"
        add(fx(B, "Bee Buzz") {
            val len = n(4f)
            val f = fm(len, { t -> 220f + 12f * sin(2 * PI.toFloat() * 6f * t) }, 1)
            moving(mul(add(f, gain(band(noise(len, 3), 800f, 3000f), 0.15f)), envFade(len, 0.4f, 0.6f)), -0.8f, 0.8f)
        })
        add(fx(B, "Birds Chirping") {
            val len = n(6f); val l = FloatArray(len); val r = FloatArray(len); val rnd = Random(11)
            var t = 0.2f
            while (t < 5.5f) {
                val f0 = 2500f + rnd.nextFloat() * 2500f
                val chirps = 2 + rnd.nextInt(4)
                val p = rnd.nextFloat() * 1.6f - 0.8f
                for (c in 0 until chirps) {
                    val ch = mul(sweep(n(0.07f), f0, f0 * (1.2f + rnd.nextFloat() * 0.5f)), envFade(n(0.07f), 0.01f, 0.03f))
                    val (cl, cr) = pan(ch, p)
                    place(l, cl, n(t + c * 0.1f), 0.6f); place(r, cr, n(t + c * 0.1f), 0.6f)
                }
                t += 0.4f + rnd.nextFloat() * 0.9f
            }
            l to r
        })
        add(fx(B, "Crickets at Night") {
            val len = n(6f); val o = FloatArray(len)
            val chirp = FloatArray(n(0.5f))
            for (k in 0 until 4) place(chirp, mul(tone(n(0.04f), 4300f), envFade(n(0.04f), 0.008f, 0.012f)), n(k * 0.07f))
            var t = 0f
            while (t < 5.5f) { place(o, chirp, n(t)); t += 0.45f }
            val o2 = FloatArray(len); t = 0.17f
            while (t < 5.5f) { place(o2, chirp, n(t), 0.7f); t += 0.52f }
            o to o2
        })
        add(fx(B, "Frog Croak") {
            val len = n(4f); val o = FloatArray(len)
            for (k in 0 until 5) { val d = n(0.18f); place(o, mul(add(fm(d, { t -> 180f + 40f * sin(2 * PI.toFloat() * 30f * t) }, 1), gain(band(noise(d, 20L + k), 200f, 900f), 0.3f)), envDecay(d, 0.01f, 0.08f)), n(0.3f + k * 0.5f)) }
            wide(o, 18f)
        })
        add(fx(B, "Rooster-like Crow") {
            val len = n(2.5f)
            val f = fm(len, { t -> if (t < 0.25f) 500f + 700f * t / 0.25f else if (t < 0.6f) 1200f - 300f * (t - 0.25f) / 0.35f else if (t < 1.4f) 900f - 400f * (t - 0.6f) else 500f - 150f * (t - 1.4f) }, 1)
            st(mul(add(f, gain(band(noise(len, 5), 600f, 3000f), 0.1f)), envFade(len, 0.03f, 0.4f)))
        })

        // ===== Bells and Chimes
        val C = "Bells and Chimes"
        fun bell(f: Float, sec: Float, tau: Float): FloatArray {
            val len = n(sec)
            return mul(add(tone(len, f), tone(len, f * 2.76f, 0.5f), tone(len, f * 5.4f, 0.25f), tone(len, f * 8.9f, 0.1f)), envDecay(len, 0.002f, tau))
        }
        add(fx(C, "Church Bell") { val o = FloatArray(n(7f)); for (k in 0 until 3) place(o, bell(196f, 4f, 1.6f), n(k * 1.6f)); wide(o, 20f) })
        add(fx(C, "Door Chime (Ding Dong)") { val o = FloatArray(n(3f)); place(o, bell(659f, 1.6f, 0.5f), 0); place(o, bell(523f, 2f, 0.7f), n(0.8f)); wide(o) })
        add(fx(C, "Service Bell (Ding)") { wide(bell(2200f, 2.5f, 0.6f)) })
        add(fx(C, "Wind Chimes") {
            val len = n(6f); val l = FloatArray(len); val r = FloatArray(len); val rnd = Random(4)
            val notes = floatArrayOf(784f, 988f, 1175f, 1319f, 1568f, 1976f)
            var t = 0f
            while (t < 4.8f) { val f = notes[rnd.nextInt(notes.size)]; val (a, b) = pan(bell(f, 1.6f, 0.45f), rnd.nextFloat() * 1.6f - 0.8f); place(l, a, n(t), 0.6f); place(r, b, n(t), 0.6f); t += 0.15f + rnd.nextFloat() * 0.6f }
            l to r
        })

        // ===== Clocks and Time
        val D = "Clocks and Time"
        add(fx(D, "Alarm Clock Ring") {
            val o = FloatArray(n(5f)); var t = 0f
            while (t < 4.6f) { for (k in 0 until 4) place(o, mul(tone(n(0.06f), 2300f), envFade(n(0.06f), 0.003f, 0.01f)), n(t + k * 0.1f)); t += 0.65f }
            wide(o)
        })
        add(fx(D, "Clock Tick Tock") {
            val o = FloatArray(n(6f)); val l = FloatArray(n(6f))
            var t = 0f; var k = 0
            while (t < 5.8f) { val c = mul(band(noise(n(0.03f), 40L + k), 800f, 4000f), envDecay(n(0.03f), 0.0005f, 0.006f)); place(if (k % 2 == 0) o else l, gain(c, if (k % 2 == 0) 1f else 0.7f), n(t)); t += 0.5f; k++ }
            o to l
        })
        add(fx(D, "Cuckoo Call") {
            val o = FloatArray(n(4f))
            for (k in 0 until 3) { place(o, mul(sweep(n(0.18f), 760f, 640f), envFade(n(0.18f), 0.02f, 0.04f)), n(0.2f + k * 0.7f)); place(o, mul(sweep(n(0.28f), 640f, 560f), envFade(n(0.28f), 0.02f, 0.08f)), n(0.4f + k * 0.7f)) }
            wide(o)
        })
        add(fx(D, "Stopwatch Ticking") {
            val o = FloatArray(n(5f)); var t = 0f; var k = 0
            while (t < 4.9f) { place(o, mul(band(noise(n(0.02f), 70L + k), 1500f, 6000f), envDecay(n(0.02f), 0.0003f, 0.004f)), n(t)); t += 0.25f; k++ }
            wide(o, 8f)
        })
        add(fx(D, "Timer Beeps") {
            val o = FloatArray(n(4f)); for (k in 0 until 5) place(o, mul(tone(n(0.15f), 1500f), envFade(n(0.15f), 0.005f, 0.01f)), n(0.1f + k * 0.4f)); wide(o)
        })

        // ===== Crowd and Applause
        val E = "Crowd and Applause"
        add(fx(E, "Applause") {
            val len = n(6f); val l = FloatArray(len); val r = FloatArray(len); val rnd = Random(9)
            val swell = envFade(len, 0.6f, 1.2f)
            for (k in 0 until 700) {
                val t = rnd.nextFloat() * 5.8f
                val (a, b) = pan(mul(band(noise(n(0.02f), 200L + k), 1000f, 6000f), envDecay(n(0.02f), 0.0005f, 0.005f)), rnd.nextFloat() * 1.8f - 0.9f)
                val g = swell[min(len - 1, n(t))] * (0.4f + rnd.nextFloat() * 0.6f)
                place(l, a, n(t), g); place(r, b, n(t), g)
            }
            l to r
        })
        add(fx(E, "Cheering Crowd") {
            val len = n(5f)
            val a = band(noise(len, 61), 400f, 2500f)
            val b = band(noise(len, 62), 400f, 2500f)
            val m = add(fm(len, { t -> 300f + 60f * sin(2 * PI.toFloat() * 3f * t) }), fm(len, { t -> 450f + 80f * sin(2 * PI.toFloat() * 2f * t) }))
            val e = envFade(len, 0.8f, 1.0f)
            mul(add(a, gain(m, 0.15f)), e) to mul(add(b, gain(m, 0.15f)), e)
        })
        add(fx(E, "Crowd Murmur") {
            val len = n(6f)
            val m1 = mul(band(noise(len, 71), 200f, 1800f), slow(len, 1, 3f)); val m2 = mul(band(noise(len, 72), 200f, 1800f), slow(len, 2, 3f))
            gain(m1, 1f) to gain(m2, 1f)
        })
        add(fx(E, "Hand Clapping") {
            val len = n(4f); val o = FloatArray(len); val rnd = Random(12)
            var t = 0.1f
            while (t < 3.7f) { place(o, mul(band(noise(n(0.05f), (300 + (t * 100).toInt()).toLong()), 800f, 5000f), envDecay(n(0.05f), 0.0005f, 0.01f)), n(t)); t += 0.28f + rnd.nextFloat() * 0.05f }
            wide(o, 10f)
        })

        // ===== Doors and Household
        val F = "Doors and Household"
        add(fx(F, "Door Bell (Buzzer)") { val o = FloatArray(n(2f)); place(o, mul(add(tone(n(0.8f), 440f, 1f, 5), tone(n(0.8f), 445f, 1f, 5)), envFade(n(0.8f), 0.01f, 0.05f)), n(0.1f)); wide(o) })
        add(fx(F, "Door Creak") {
            val len = n(2.5f); val f = fm(len, { t -> 300f + 250f * sin(2 * PI.toFloat() * 1.3f * t) + 200f * t }, 1)
            st(mul(add(f, gain(band(noise(len, 81), 500f, 2500f), 0.25f)), envFade(len, 0.1f, 0.3f)))
        })
        add(fx(F, "Door Knock") {
            val o = FloatArray(n(3f)); val ts = floatArrayOf(0.2f, 0.6f, 0.95f)
            for (t in ts) place(o, mul(add(tone(n(0.15f), 140f), gain(band(noise(n(0.15f), 90L), 100f, 900f), 0.5f)), envDecay(n(0.15f), 0.001f, 0.035f)), n(t))
            wide(o, 6f)
        })
        add(fx(F, "Door Slam") {
            val len = n(2.5f)
            st(mul(add(tone(len, 70f, 1f, 3), gain(band(noise(len, 95), 60f, 1200f), 1.2f)), envDecay(len, 0.001f, 0.12f)))
        })
        add(fx(F, "Keys Jingle") {
            val len = n(3f); val o = FloatArray(len); val rnd = Random(13)
            for (k in 0 until 24) { val f = 2500f + rnd.nextFloat() * 4500f; place(o, mul(tone(n(0.12f), f, 1f, 2), envDecay(n(0.12f), 0.0005f, 0.03f)), n(0.1f + rnd.nextFloat() * 1.6f), 0.5f) }
            wide(o, 9f)
        })
        add(fx(F, "Light Switch Click") { val o = FloatArray(n(1f)); place(o, mul(band(noise(n(0.02f), 5), 1500f, 6000f), envDecay(n(0.02f), 0.0003f, 0.004f)), n(0.1f)); place(o, mul(band(noise(n(0.02f), 6), 800f, 4000f), envDecay(n(0.02f), 0.0003f, 0.005f)), n(0.5f)); wide(o, 5f) })

        // ===== Electronic and Sci-Fi
        val G = "Electronic and Sci-Fi"
        add(fx(G, "Computer Beeps") {
            val o = FloatArray(n(3f)); val rnd = Random(14)
            for (k in 0 until 10) place(o, mul(tone(n(0.07f), 800f + rnd.nextInt(8) * 250f), envFade(n(0.07f), 0.004f, 0.01f)), n(0.1f + k * 0.12f + rnd.nextFloat() * 0.05f))
            wide(o, 15f)
        })
        add(fx(G, "Laser Shot") { st(mul(sweep(n(0.45f), 3200f, 180f, 1), envDecay(n(0.45f), 0.002f, 0.2f))) })
        add(fx(G, "Notification Pop") { st(mul(add(sweep(n(0.18f), 500f, 1200f), tone(n(0.18f), 1800f, 0.2f)), envDecay(n(0.18f), 0.004f, 0.06f))) })
        add(fx(G, "Power Down") { st(mul(sweep(n(1.5f), 900f, 50f, 1), envFade(n(1.5f), 0.01f, 0.6f))) })
        add(fx(G, "Power Up") { st(mul(sweep(n(1.5f), 80f, 1400f, 1), envFade(n(1.5f), 0.1f, 0.2f))) })
        add(fx(G, "Warp Whoosh") { val len = n(2.5f); moving(mul(band(noise(len, 33), 200f, 6000f), envFade(len, 1.2f, 1.2f)), -1f, 1f) })

        // ===== Fire and Explosions
        val H = "Fire and Explosions"
        add(fx(H, "Explosion") {
            val len = n(4f)
            st(mul(add(gain(lowpass(noise(len, 101), 900f), 1f), tone(len, 45f, 1.2f, 2)), add(envDecay(len, 0.001f, 0.7f))))
        })
        add(fx(H, "Fire Crackle") {
            val len = n(6f); val l = FloatArray(len); val r = FloatArray(len); val rnd = Random(15)
            place(l, gain(lowpass(noise(len, 111), 500f), 0.25f), 0); place(r, gain(lowpass(noise(len, 112), 500f), 0.25f), 0)
            for (k in 0 until 120) { val (a, b) = pan(mul(band(noise(n(0.015f), 500L + k), 1500f, 7000f), envDecay(n(0.015f), 0.0002f, 0.003f)), rnd.nextFloat() * 1.6f - 0.8f); val t = n(rnd.nextFloat() * 5.9f); val g = 0.3f + rnd.nextFloat(); place(l, a, t, g); place(r, b, t, g) }
            l to r
        })
        add(fx(H, "Firework Burst") {
            val len = n(4f); val o = FloatArray(len)
            place(o, mul(sweep(n(0.9f), 400f, 2200f), envFade(n(0.9f), 0.05f, 0.1f)), 0, 0.3f)
            place(o, mul(add(lowpass(noise(n(2.5f), 121), 1200f), tone(n(2.5f), 60f, 0.8f)), envDecay(n(2.5f), 0.001f, 0.4f)), n(0.9f))
            for (k in 0 until 40) place(o, mul(band(noise(n(0.02f), 600L + k), 3000f, 8000f), envDecay(n(0.02f), 0.0003f, 0.004f)), n(1.2f + k * 0.04f), 0.3f)
            wide(o, 22f)
        })

        // ===== Footsteps and Walking
        val I = "Footsteps and Walking"
        fun steps(count: Int, gap: Float, lo: Float, hi: Float, tau: Float, thump: Float, seed: Long, speed: Float = 0f): Pair<FloatArray, FloatArray> {
            val len = n(count * gap + 0.8f); val l = FloatArray(len); val r = FloatArray(len); val rnd = Random(seed)
            for (k in 0 until count) {
                val d = n(0.18f)
                val s = mul(add(band(noise(d, seed * 100 + k), lo, hi), tone(d, 90f + rnd.nextInt(30), thump)), envDecay(d, 0.001f, tau))
                val (a, b) = moving(s, -0.7f + 1.4f * k / max(1, count - 1), -0.7f + 1.4f * k / max(1, count - 1))
                val t = n(0.2f + k * gap + (rnd.nextFloat() - 0.5f) * 0.04f + (if (k % 2 == 1) speed else 0f))
                place(l, a, t, 0.7f + 0.3f * rnd.nextFloat()); place(r, b, t, 0.7f + 0.3f * rnd.nextFloat())
            }
            return l to r
        }
        add(fx(I, "Running on Pavement") { steps(12, 0.26f, 300f, 3500f, 0.03f, 0.5f, 3) })
        add(fx(I, "Walking on Concrete") { steps(8, 0.55f, 400f, 4000f, 0.04f, 0.6f, 1) })
        add(fx(I, "Walking on Grass") { steps(8, 0.6f, 200f, 1800f, 0.07f, 0.2f, 5) })
        add(fx(I, "Walking on Gravel") {
            val (l, r) = steps(8, 0.6f, 800f, 7000f, 0.1f, 0.1f, 7)
            val len = l.size
            val g1 = mul(band(noise(len, 151), 1500f, 7000f), envDecay(len, 0f, 100f)); val g2 = band(noise(len, 152), 1500f, 7000f)
            val m = FloatArray(len); for (i in 0 until len) m[i] = min(1f, abs(l[i]) * 3f)
            add(l, mul(g1, lowpass(m, 12f))) to add(r, mul(g2, lowpass(m, 12f)))
        })
        add(fx(I, "Walking on Wooden Floor") { steps(8, 0.58f, 250f, 2500f, 0.06f, 1.0f, 9) })

        // ===== Hospital and Medical
        val J = "Hospital and Medical"
        add(fx(J, "Ambulance Siren") { st(mul(fm(n(5f), { t -> if ((t * 1.2f).toInt() % 2 == 0) 960f else 770f }, 1), envFade(n(5f), 0.05f, 0.2f))) })
        add(fx(J, "Flatline Tone") { st(mul(tone(n(5f), 1000f), envFade(n(5f), 0.02f, 0.05f))) })
        add(fx(J, "Heart Monitor Beeps") {
            val o = FloatArray(n(6f)); var t = 0.1f
            while (t < 5.6f) { place(o, mul(tone(n(0.12f), 1000f), envFade(n(0.12f), 0.004f, 0.02f)), n(t)); t += 0.85f }
            wide(o)
        })
        add(fx(J, "Heartbeat") {
            val o = FloatArray(n(6f)); var t = 0.1f
            while (t < 5.4f) {
                place(o, mul(add(tone(n(0.2f), 55f), gain(lowpass(noise(n(0.2f), 161), 150f), 0.5f)), envDecay(n(0.2f), 0.005f, 0.05f)), n(t))
                place(o, mul(add(tone(n(0.18f), 48f), gain(lowpass(noise(n(0.18f), 162), 130f), 0.4f)), envDecay(n(0.18f), 0.005f, 0.045f)), n(t + 0.32f), 0.7f)
                t += 0.9f
            }
            wide(o, 5f)
        })
        add(fx(J, "Hospital Call Bell") {
            val o = FloatArray(n(3f)); for (k in 0 until 2) { place(o, mul(tone(n(0.5f), 880f, 1f, 3), envDecay(n(0.5f), 0.003f, 0.2f)), n(0.1f + k * 0.7f)); place(o, mul(tone(n(0.7f), 660f, 1f, 3), envDecay(n(0.7f), 0.003f, 0.3f)), n(0.45f + k * 0.7f)) }
            wide(o)
        })
        add(fx(J, "Ventilator Breathing") {
            val len = n(8f)
            val br = FloatArray(len); var t = 0.2f
            while (t < 7f) { place(br, mul(band(noise(n(1.4f), 171L + (t * 10).toLong()), 200f, 1800f), envFade(n(1.4f), 0.7f, 0.7f)), n(t), 0.8f); t += 2.6f }
            wide(add(br, mul(tone(len, 90f, 0.05f), envFade(len, 0.2f, 0.2f))), 14f)
        })

        // ===== Impacts and Hits
        val K = "Impacts and Hits"
        add(fx(K, "Cartoon Boing") { st(mul(add(fm(n(0.9f), { t -> 250f + 500f * exp(-3f * t) * kotlin.math.cos(2 * PI.toFloat() * 9f * t) + 100f }, 0)), envDecay(n(0.9f), 0.005f, 0.3f))) })
        add(fx(K, "Glass Breaking") {
            val len = n(2.5f); val o = FloatArray(len)
            place(o, mul(band(noise(n(0.12f), 181), 2000f, 9000f), envDecay(n(0.12f), 0.0003f, 0.03f)), 0)
            val rnd = Random(16); for (k in 0 until 30) place(o, mul(tone(n(0.15f), 3000f + rnd.nextFloat() * 5000f), envDecay(n(0.15f), 0.0003f, 0.04f)), n(0.05f + rnd.nextFloat() * 1.2f), 0.3f)
            wide(o, 11f)
        })
        add(fx(K, "Heavy Thud") { st(mul(add(tone(n(1f), 60f, 1.2f), gain(lowpass(noise(n(1f), 191), 300f), 0.6f)), envDecay(n(1f), 0.001f, 0.12f))) })
        add(fx(K, "Whoosh") { val len = n(1.6f); moving(mul(band(noise(len, 195), 300f, 5000f), envFade(len, 0.7f, 0.7f)), -0.9f, 0.9f) })
        add(fx(K, "Wood Hit") { st(mul(add(tone(n(0.4f), 220f, 1f, 3), gain(band(noise(n(0.4f), 196), 300f, 2500f), 0.6f)), envDecay(n(0.4f), 0.0005f, 0.05f))) })

        // ===== Machines and Tools
        val L = "Machines and Tools"
        add(fx(L, "Air Conditioner Hum") { val len = n(6f); add(gain(lowpass(noise(len, 201), 400f), 0.7f), tone(len, 100f, 0.15f, 3)) to add(gain(lowpass(noise(len, 202), 400f), 0.7f), tone(len, 100f, 0.15f, 3)) })
        add(fx(L, "Electric Drill") { val len = n(3f); st(mul(add(fm(len, { t -> 260f + 30f * min(1f, t * 4f) }, 1), gain(band(noise(len, 211), 400f, 4000f), 0.3f)), envFade(len, 0.1f, 0.3f))) })
        add(fx(L, "Keyboard Typing") {
            val len = n(5f); val l = FloatArray(len); val r = FloatArray(len); val rnd = Random(17); var t = 0.1f
            while (t < 4.8f) { val (a, b) = pan(mul(add(band(noise(n(0.04f), 800L + (t * 1000).toLong()), 1200f, 6000f), tone(n(0.04f), 180f, 0.4f)), envDecay(n(0.04f), 0.0003f, 0.007f)), rnd.nextFloat() * 0.8f - 0.4f); place(l, a, n(t)); place(r, b, n(t)); t += 0.05f + rnd.nextFloat() * 0.22f }
            l to r
        })
        add(fx(L, "Washing Machine") { val len = n(6f); val w = slow(len, 3, 0.5f); st(add(gain(lowpass(noise(len, 221), 600f), 0.4f), mul(tone(len, 70f, 0.4f, 2), FloatArray(len) { 0.5f + 0.5f * sin(2 * PI.toFloat() * 1.8f * it / RATE) * w[it] }))) })
        add(fx(L, "Fan Whirr") { val len = n(6f); add(gain(band(noise(len, 231), 150f, 2000f), 0.5f), tone(len, 120f, 0.1f)) to add(gain(band(noise(len, 232), 150f, 2000f), 0.5f), tone(len, 120f, 0.1f)) })

        // ===== Nature and Weather
        val M = "Nature and Weather"
        add(fx(M, "Forest Ambience") {
            val len = n(8f); val l = FloatArray(len); val r = FloatArray(len); val rnd = Random(18)
            val wind = mul(lowpass(noise(len, 241), 500f), slow(len, 4, 0.4f))
            for (i in 0 until len) { l[i] = wind[i] * 0.6f; r[i] = wind[(i + 700) % len] * 0.6f }
            var t = 0.5f
            while (t < 7f) { val f0 = 2500f + rnd.nextFloat() * 2000f; val (a, b) = pan(mul(sweep(n(0.09f), f0, f0 * 1.4f), envFade(n(0.09f), 0.01f, 0.04f)), rnd.nextFloat() * 1.8f - 0.9f); place(l, a, n(t), 0.25f); place(r, b, n(t), 0.25f); t += 0.5f + rnd.nextFloat() * 1.2f }
            l to r
        })
        add(fx(M, "Thunder") {
            val len = n(8f); val l = FloatArray(len); val r = FloatArray(len)
            place(l, mul(lowpass(noise(n(7f), 251), 220f), envDecay(n(7f), 0.3f, 1.8f)), n(0.4f), 3f)
            place(r, mul(lowpass(noise(n(7f), 252), 220f), envDecay(n(7f), 0.4f, 1.8f)), n(0.5f), 3f)
            val rum = mul(lowpass(noise(len, 253), 120f), slow(len, 9, 1.5f))
            for (i in 0 until len) { l[i] += rum[i] * 1.2f; r[i] += rum[i] * 1.2f }
            l to r
        })
        add(fx(M, "Wind Gust") { val len = n(6f); mul(band(noise(len, 261), 150f, 1500f), add(slow(len, 5, 0.5f))) to mul(band(noise(len, 262), 150f, 1500f), slow(len, 6, 0.5f)) })
        add(fx(M, "Wind Howl") { val len = n(7f); val f = fm(len, { t -> 420f + 120f * sin(2 * PI.toFloat() * 0.3f * t) }); val w = slow(len, 7, 0.6f); st(add(mul(f, gain(w, 0.25f)), gain(mul(band(noise(len, 271), 200f, 2000f), w), 0.3f))) })

        // ===== Phone and Office
        val N = "Phone and Office"
        add(fx(N, "Busy Tone") { val o = FloatArray(n(4f)); var t = 0f; while (t < 3.6f) { place(o, mul(add(tone(n(0.5f), 480f), tone(n(0.5f), 620f)), envFade(n(0.5f), 0.01f, 0.01f)), n(t)); t += 1f }; wide(o) })
        add(fx(N, "Dial Tone") { st(mul(add(tone(n(4f), 350f), tone(n(4f), 440f)), envFade(n(4f), 0.02f, 0.05f))) })
        add(fx(N, "Message Alert") { val o = FloatArray(n(1.5f)); place(o, mul(tone(n(0.18f), 1318f, 1f, 2), envDecay(n(0.18f), 0.003f, 0.07f)), n(0.05f)); place(o, mul(tone(n(0.3f), 1760f, 1f, 2), envDecay(n(0.3f), 0.003f, 0.12f)), n(0.25f)); wide(o) })
        add(fx(N, "Phone Ringing") {
            val o = FloatArray(n(6f)); var t = 0.1f
            while (t < 5f) { val ring = mul(add(mul(tone(n(0.9f), 1400f), tone(n(0.9f), 22f)), mul(tone(n(0.9f), 1700f), tone(n(0.9f), 22f))), envFade(n(0.9f), 0.01f, 0.02f)); place(o, ring, n(t)); t += 2.2f }
            wide(o)
        })
        add(fx(N, "Phone Vibrate Buzz") { val o = FloatArray(n(4f)); var t = 0.1f; while (t < 3.5f) { place(o, mul(add(tone(n(0.4f), 170f, 1f, 3), gain(band(noise(n(0.4f), 281), 100f, 800f), 0.3f)), envFade(n(0.4f), 0.01f, 0.02f)), n(t)); t += 0.8f }; wide(o, 4f) })

        // ===== Rain and Storm
        val O = "Rain and Storm"
        fun rain(sec: Float, density: Int, bright: Float, seed: Long): Pair<FloatArray, FloatArray> {
            val len = n(sec); val l = FloatArray(len); val r = FloatArray(len); val rnd = Random(seed)
            val base1 = gain(band(noise(len, seed + 1), 800f, bright), 0.35f); val base2 = gain(band(noise(len, seed + 2), 800f, bright), 0.35f)
            for (i in 0 until len) { l[i] = base1[i]; r[i] = base2[i] }
            for (k in 0 until (density * sec).toInt()) { val (a, b) = pan(mul(band(noise(n(0.012f), seed * 7 + k), 2500f, 9000f), envDecay(n(0.012f), 0.0002f, 0.003f)), rnd.nextFloat() * 1.8f - 0.9f); val t = n(rnd.nextFloat() * (sec - 0.1f)); val g = 0.2f + rnd.nextFloat() * 0.5f; place(l, a, t, g); place(r, b, t, g) }
            return l to r
        }
        add(fx(O, "Drizzle") { rain(6f, 60, 6000f, 301) })
        add(fx(O, "Heavy Rain") { rain(6f, 500, 9000f, 302) })
        add(fx(O, "Light Rain") { rain(6f, 150, 7000f, 303) })
        add(fx(O, "Rain on a Roof") {
            val (l, r) = rain(6f, 250, 8000f, 304); val rnd = Random(21)
            for (k in 0 until 120) { val d = n(0.06f); val t = n(rnd.nextFloat() * 5.8f); val tk = mul(tone(d, 600f + rnd.nextFloat() * 500f, 1f, 2), envDecay(d, 0.0005f, 0.012f)); val (a, b) = pan(tk, rnd.nextFloat() * 1.6f - 0.8f); place(l, a, t, 0.25f); place(r, b, t, 0.25f) }
            l to r
        })
        add(fx(O, "Rain with Thunder") {
            val (l, r) = rain(8f, 350, 8500f, 305)
            place(l, mul(lowpass(noise(n(5f), 311), 200f), envDecay(n(5f), 0.3f, 1.5f)), n(2.5f), 3f); place(r, mul(lowpass(noise(n(5f), 312), 200f), envDecay(n(5f), 0.4f, 1.5f)), n(2.6f), 3f)
            l to r
        })

        // ===== Vehicles
        val P = "Vehicles"
        fun engine(len: Int, f: Float, rough: Float, seed: Long): FloatArray {
            val w = slow(len, seed, 3f)
            val x = fm(len, { t -> f * (1f + 0.02f * sin(2 * PI.toFloat() * 3f * t)) }, 1)
            return add(gain(x, 0.6f), gain(tone(len, f * 0.5f, 0.5f, 4), 1f), gain(mul(lowpass(noise(len, seed + 1), 600f), w), rough))
        }
        add(fx(P, "Airplane Fly-By") { val len = n(8f); val o = mul(add(gain(band(noise(len, 321), 150f, 3500f), 0.8f), tone(len, 110f, 0.4f, 4)), envFade(len, 3.5f, 3.5f)); moving(o, -1f, 1f) })
        add(fx(P, "Boat Motor") { val len = n(6f); wide(mul(engine(len, 85f, 0.5f, 331), envFade(len, 0.3f, 0.5f)), 16f) })
        add(fx(P, "Car Engine Idle") { val len = n(6f); wide(engine(len, 38f, 0.3f, 341)) })
        add(fx(P, "Car Horn") { val len = n(1.4f); st(mul(add(tone(len, 440f, 1f, 4), tone(len, 554f, 1f, 4)), envFade(len, 0.02f, 0.05f))) })
        add(fx(P, "Car Passing By") {
            val len = n(6f)
            val e = fm(len, { t -> (95f + 40f * (0.5f - 0.5f * kotlin.math.tanh((t - 3f) * 1.2f)) * 1f + 20f) }, 1)
            val o = mul(add(gain(e, 0.7f), gain(band(noise(len, 351), 100f, 2500f), 0.5f)), envFade(len, 2.8f, 2.8f)); moving(o, -1f, 1f)
        })
        add(fx(P, "Helicopter") { val len = n(6f); val rot = FloatArray(len) { 0.5f + 0.5f * sin(2 * PI.toFloat() * 11f * it / RATE).let { v -> v * v } }; st(mul(add(gain(band(noise(len, 361), 80f, 1200f), 1f), tone(len, 70f, 0.4f, 3)), rot)) })
        add(fx(P, "Motorcycle Passing By") { val len = n(5f); val e = fm(len, { t -> 120f + 140f * (0.5f - 0.5f * tanh((t - 2.5f) * 1.4f)) + 40f }, 1); moving(mul(add(gain(e, 0.8f), gain(band(noise(len, 371), 200f, 3000f), 0.4f)), envFade(len, 2.2f, 2.2f)), -1f, 1f) })
        add(fx(P, "Train Horn") { val len = n(3f); st(mul(add(tone(len, 311f, 1f, 5), tone(len, 370f, 1f, 5), tone(len, 466f, 0.8f, 4)), envFade(len, 0.1f, 0.5f))) })
        add(fx(P, "Train Passing By") {
            val len = n(9f); val clack = FloatArray(len); var t = 0f
            while (t < 8.7f) { place(clack, mul(add(band(noise(n(0.05f), 380L + (t * 100).toLong()), 300f, 3000f), tone(n(0.05f), 90f, 0.5f)), envDecay(n(0.05f), 0.0005f, 0.01f)), n(t)); t += 0.22f }
            moving(mul(add(clack, gain(lowpass(noise(len, 381), 400f), 0.5f)), envFade(len, 3.5f, 3.5f)), -1f, 1f)
        })

        // ===== Water
        val Q = "Water"
        add(fx(Q, "Bubbling Water") {
            val len = n(5f); val l = FloatArray(len); val r = FloatArray(len); val rnd = Random(19)
            for (k in 0 until 70) { val f0 = 300f + rnd.nextFloat() * 700f; val (a, b) = pan(mul(sweep(n(0.08f), f0, f0 * 2.2f), envDecay(n(0.08f), 0.004f, 0.025f)), rnd.nextFloat() * 1.4f - 0.7f); val t = n(rnd.nextFloat() * 4.8f); place(l, a, t, 0.6f); place(r, b, t, 0.6f) }
            l to r
        })
        add(fx(Q, "Ocean Waves") {
            val len = n(10f); val sw = FloatArray(len) { val v = 0.5f - 0.5f * kotlin.math.cos(2 * PI.toFloat() * it / (RATE * 5f)); v * v + 0.1f }
            mul(band(noise(len, 401), 150f, 2500f), sw) to mul(band(noise(len, 402), 150f, 2500f), FloatArray(len) { sw[(it + RATE / 3) % len] })
        })
        add(fx(Q, "Pouring Water") { val len = n(4f); val w = slow(len, 8, 6f); mul(band(noise(len, 411), 600f, 6000f), FloatArray(len) { 0.6f + 0.4f * w[it] }).let { st(mul(it, envFade(len, 0.2f, 0.3f))) } })
        add(fx(Q, "Splash") { val len = n(2f); st(add(mul(band(noise(len, 421), 400f, 7000f), envDecay(len, 0.002f, 0.25f)), mul(lowpass(noise(len, 422), 300f), envDecay(len, 0.002f, 0.08f)))) })
        add(fx(Q, "Stream Flowing") { val len = n(8f); val w1 = slow(len, 10, 8f); val w2 = slow(len, 11, 8f); mul(band(noise(len, 431), 500f, 5000f), FloatArray(len) { 0.5f + 0.5f * w1[it] }) to mul(band(noise(len, 432), 500f, 5000f), FloatArray(len) { 0.5f + 0.5f * w2[it] }) })
        add(fx(Q, "Water Dripping") {
            val o = FloatArray(n(5f)); var t = 0.1f; var k = 0
            while (t < 4.6f) { val f0 = 900f + (k % 3) * 120f; place(o, mul(sweep(n(0.09f), f0, f0 * 1.9f), envDecay(n(0.09f), 0.002f, 0.03f)), n(t)); t += 0.9f + (k % 2) * 0.25f; k++ }
            wide(o, 25f)
        })
        add(fx(Q, "Waterfall") { val len = n(8f); gain(band(noise(len, 441), 200f, 8000f), 1f) to gain(band(noise(len, 442), 200f, 8000f), 1f) })
    }
}
