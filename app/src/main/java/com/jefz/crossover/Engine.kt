package com.jefz.crossover

import android.annotation.SuppressLint
import android.media.*
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.media.projection.MediaProjection
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.concurrent.Executors
import kotlin.math.*

object Fft {
    fun run(re: FloatArray, im: FloatArray, cosT: FloatArray, sinT: FloatArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while ((j and bit) != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { val a = re[i]; re[i] = re[j]; re[j] = a; val b = im[i]; im[i] = im[j]; im[j] = b }
        }
        var len = 2
        while (len <= n) {
            val half = len / 2; val step = n / len
            var i = 0
            while (i < n) {
                for (k in 0 until half) {
                    val wr = cosT[k * step]; val wi = -sinT[k * step]
                    val ur = re[i + k]; val ui = im[i + k]
                    val xr = re[i + k + half] * wr - im[i + k + half] * wi
                    val xi = re[i + k + half] * wi + im[i + k + half] * wr
                    re[i + k] = ur + xr; im[i + k] = ui + xi
                    re[i + k + half] = ur - xr; im[i + k + half] = ui - xi
                }
                i += len
            }
            len = len shl 1
        }
    }
}

/** Analyzer satu kanal: ring buffer -> window -> FFT -> dBFS (smoothed) + peak hold. Ukuran & window bisa diganti. */
class Analyzer(n0: Int = 8192) {
    var n = n0; private set
    private var buf = FloatArray(n); private var pos = 0; private var since = 0
    private var hop = 2048; private var hopRatio = 2f          // FFT dihitung tiap `hop` sampel (hemat CPU/baterai)
    private var re = FloatArray(n); private var im = FloatArray(n)
    private var win = FloatArray(n); private var cosT = FloatArray(n / 2); private var sinT = FloatArray(n / 2)
    private var norm = n / 4f
    @Volatile var spec = FloatArray(n / 2 + 1) { -120f }
    @Volatile var hold = FloatArray(n / 2 + 1) { -120f }

    init { configure(n0, 0) }

    @Synchronized fun configure(size: Int, window: Int) {
        n = size; buf = FloatArray(n); re = FloatArray(n); im = FloatArray(n)
        cosT = FloatArray(n / 2) { cos(2.0 * PI * it / n).toFloat() }
        sinT = FloatArray(n / 2) { sin(2.0 * PI * it / n).toFloat() }
        win = FloatArray(n) { i ->
            val x = 2.0 * PI * i / n
            (when (window) {
                0 -> 0.5 - 0.5 * cos(x)
                1 -> 0.54 - 0.46 * cos(x)
                2 -> 0.35875 - 0.48829 * cos(x) + 0.14128 * cos(2 * x) - 0.01168 * cos(3 * x)
                3 -> 0.21557895 - 0.41663158 * cos(x) + 0.277263158 * cos(2 * x) - 0.083578947 * cos(3 * x) + 0.006947368 * cos(4 * x)
                else -> 1.0
            }).toFloat()
        }
        norm = win.sum() / 2f
        spec = FloatArray(n / 2 + 1) { -120f }; hold = FloatArray(n / 2 + 1) { -120f }
        pos = 0; since = 0
        hop = min(2048, n / 2); hopRatio = hop / 1024f
    }

    @Synchronized fun push(src: FloatArray, off: Int, frames: Int, stride: Int) {
        for (k in 0 until frames) {
            buf[pos] = src[off + k * stride]; pos = (pos + 1) % n
            if (++since >= hop) { since = 0; compute() }
        }
    }
    private fun compute() {
        for (i in 0 until n) { re[i] = buf[(pos + i) % n] * win[i]; im[i] = 0f }
        Fft.run(re, im, cosT, sinT)
        val atk = 1f - (1f - Model.fftAtk).pow(hopRatio); val rel = 1f - (1f - Model.fftRel).pow(hopRatio)   // setara dengan hop 1024
        val hd = Model.holdDecay * hop / 48000f
        val sp = spec; val hl = hold
        for (k in 0..n / 2) {
            val m = sqrt(re[k] * re[k] + im[k] * im[k]) / norm
            val db = 20f * log10(m + 1e-9f)
            val o = sp[k]
            sp[k] = if (db > o) o + (db - o) * atk else o + (db - o) * rel
            hl[k] = if (sp[k] > hl[k]) sp[k] else hl[k] - hd
        }
    }
}

object Engine {
    const val SR = 48000
    val inAn = Analyzer()                         // In = MONO (L+R)
    val outAn = Array(2) { Analyzer() }
    val refAn = Array(2) { Analyzer() }
    val peak = FloatArray(2) { -100f }
    val outPeak = FloatArray(2) { -100f }          // peak level OUT (mic) untuk meter Master
    @Volatile var uiVisible = true   // UI tampil? (bila tidak, gambar RTA berhenti agar HP tidak panas)
    const val VOC_HI = 20000f        // Vocal = Mid-High (250 Hz .. 20 kHz)
    @Volatile var vocLvl = -100f
    @Volatile var subLvl = -100f
    @Volatile var vocHold = -100f                  // penanda peak-hold meter (turun pelan sebesar Model.holdDecay, sama seperti kurva)
    @Volatile var subHold = -100f
    val outHold = FloatArray(2) { -100f }
    private var meterT = 0L

    /** Haluskan level meter dengan attack/release SAMA seperti kurva (Model.fftAtk/fftRel), berbasis waktu: `dt` detik. */
    private fun follow(cur: Float, tgt: Float, dt: Float): Float {
        val k = dt * 48000f / 1024f                  // setara hop 1024 seperti Analyzer
        val a = 1f - (1f - Model.fftAtk).pow(k); val r = 1f - (1f - Model.fftRel).pow(k)
        return cur + (tgt - cur) * (if (tgt > cur) a else r)
    }

    /** puncak level pada rentang [lo,hi] hanya di frekuensi yang band Tone-nya aktif. withGain=true -> level HASIL (setelah EQ/tone/slider/pre/gain). */
    private fun tonePeak(spec: FloatArray, lo: Float, hi: Float, c: Int, withGain: Boolean): Float {
        val binHz = SR / (2f * (spec.size - 1))
        val par = if (Model.stereo) c else 0
        val i0 = (lo / binHz).toInt().coerceIn(1, spec.size - 1); val i1 = (hi / binHz).toInt().coerceIn(i0, spec.size - 1)
        val og = if (withGain) outGain(c) else 0f
        var m = -200f
        for (i in i0..i1) {
            val f = i * binHz
            if (toneAlpha(par, f) > 0.5f) {
                val v = spec[i] + (if (withGain) curveDb(c, f) + og else 0f)
                if (v > m) m = v
            }
        }
        return m
    }
    @Volatile private var run = false
    @Volatile private var inGen = 0
    private var proj: MediaProjection? = null
    val hasCapture get() = proj != null
    /** meter Vocal/SubBass dari OUT: spektrum sudah dihaluskan Analyzer (attack/release sama dengan kurva), jadi dipakai langsung tanpa filter tambahan. */
    private fun updateMeters() {
        val now = System.nanoTime(); val dt = if (meterT == 0L) 0.033f else ((now - meterT) / 1e9f).coerceIn(0.005f, 0.2f); meterT = now
        val fc = Model.xFc
        val v = max(tonePeak(outAn[0].spec, fc, VOC_HI, 0, false), tonePeak(outAn[1].spec, fc, VOC_HI, 0, false)).coerceAtLeast(-100f)
        val s = max(tonePeak(outAn[0].spec, 10f, fc, 1, false), tonePeak(outAn[1].spec, 10f, fc, 1, false)).coerceAtLeast(-100f)
        vocLvl = v; subLvl = s
        val hd = Model.holdDecay * dt
        vocHold = max(v, vocHold - hd).coerceAtLeast(-100f)
        subHold = max(s, subHold - hd).coerceAtLeast(-100f)
    }
    @Volatile private var bandGen = 0
    private fun startBands() {
        val g = ++bandGen
        Thread {
            var n = 0
            while (run && g == bandGen) {
                try { if (Model.power) { updateMeters() } else { vocLvl = -100f; subLvl = -100f; vocHold = -100f; subHold = -100f } } catch (_: Throwable) {}
                try { Thread.sleep(33) } catch (_: Throwable) {}
            }
        }.start()
    }

    fun start(p: MediaProjection?) {
        stop(); run = true; proj = p
        Model.running = true
        Xover.start()
        Eq.init()
        restartIn(); startOut(); startBands()
    }

    fun stop() {
        run = false; inGen++; bandGen++
        Gen.stop()
        try { proj?.stop() } catch (_: Throwable) {}
        proj = null
        Eq.release(); Xover.stop(); Xover.solo = -1
        Model.running = false
    }

    fun applyFft() { inAn.configure(Model.fftSize, Model.fftWin); for (a in outAn) a.configure(Model.fftSize, Model.fftWin); for (a in refAn) a.configure(Model.fftSize, Model.fftWin) }

    fun restartIn() { inGen++; if (run) startIn() }

    @SuppressLint("MissingPermission")
    private fun startIn() {
        val p = proj ?: return
        val gen = inGen
        Thread {
            try { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO) } catch (_: Throwable) {}
            var rec: AudioRecord? = null
            try {
                val b = AudioPlaybackCaptureConfiguration.Builder(p)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                if (Model.selUid >= 0) b.addMatchingUid(Model.selUid) else b.excludeUid(android.os.Process.myUid())   // jangan tangkap suara efek sendiri
                val fmt = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setSampleRate(SR).setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build()
                val bs = maxOf(AudioRecord.getMinBufferSize(SR, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_FLOAT) * 4, 262144)   // ~0,5 dtk: tahan lonjakan CPU tanpa menjatuhkan sampel
                rec = AudioRecord.Builder().setAudioFormat(fmt).setBufferSizeInBytes(bs)
                    .setAudioPlaybackCaptureConfig(b.build()).build()
                rec.startRecording()
                val buf = FloatArray(2048); val mono = FloatArray(1024)
                Xover.beginStream()
                while (run && gen == inGen) {
                    val n = rec.read(buf, 0, buf.size, AudioRecord.READ_BLOCKING)
                    if (n <= 0) continue
                    val fr = n / 2
                    if (Gen.mode != 0) Gen.fill(buf, fr)         // generator menggantikan sumber (untuk kalibrasi)
                    Xover.process(buf, fr)                      // mono -> crossover -> routing -> volume -> output (selalu jalan; Power OFF hanya mem-bypass EQ/analisis)
                    if (!Model.power) { peak[0] = -100f; peak[1] = -100f; continue }
                    for (k in 0 until fr) mono[k] = (buf[2 * k] + buf[2 * k + 1]) * 0.5f     // kurva In = mono
                    inAn.push(mono, 0, fr, 1)
                    for (c in 0..1) {
                        var m = 0f
                        for (k in 0 until fr) m = max(m, abs(buf[k * 2 + c]))
                        peak[c] = follow(peak[c], 20f * log10(m + 1e-6f), fr / 48000f).coerceAtLeast(-100f)
                    }
                }
            } catch (_: Throwable) {
            } finally { try { rec?.stop(); rec?.release() } catch (_: Throwable) {} }
        }.start()
    }

    @SuppressLint("MissingPermission")
    private fun startOut() {
        Thread {
            var rec: AudioRecord? = null
            var ch = 2
            loop@ for (src in intArrayOf(MediaRecorder.AudioSource.UNPROCESSED, MediaRecorder.AudioSource.MIC)) {
                for (mask in intArrayOf(AudioFormat.CHANNEL_IN_STEREO, AudioFormat.CHANNEL_IN_MONO)) {
                    try {
                        val bs = AudioRecord.getMinBufferSize(SR, mask, AudioFormat.ENCODING_PCM_FLOAT)
                        if (bs <= 0) continue
                        val r = AudioRecord.Builder().setAudioSource(src)
                            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                                .setSampleRate(SR).setChannelMask(mask).build())
                            .setBufferSizeInBytes(bs * 4).build()
                        if (r.state == AudioRecord.STATE_INITIALIZED) {
                            rec = r; ch = if (mask == AudioFormat.CHANNEL_IN_STEREO) 2 else 1; break@loop
                        } else r.release()
                    } catch (_: Throwable) {}
                }
            }
            val r = rec ?: return@Thread
            try {
                r.startRecording()
                val buf = FloatArray(2048)
                while (run) {
                    val n = r.read(buf, 0, buf.size, AudioRecord.READ_BLOCKING)
                    if (n <= 0) continue
                    val fr = n / ch
                    if (!Model.power) { for (c in 0..1) { outPeak[c] = -100f; outHold[c] = -100f }; continue }
                    outAn[0].push(buf, 0, fr, ch)
                    outAn[1].push(buf, if (ch == 2) 1 else 0, fr, ch)
                    for (c in 0..1) {
                        val cc = if (ch == 2) c else 0
                        var m = 0f
                        for (k in 0 until fr) m = max(m, abs(buf[k * ch + cc]))
                        val dt = fr / 48000f
                        outPeak[c] = follow(outPeak[c], 20f * log10(m + 1e-6f), dt).coerceAtLeast(-100f)
                        outHold[c] = max(outPeak[c], outHold[c] - Model.holdDecay * dt).coerceAtLeast(-100f)
                    }
                }
            } catch (_: Throwable) {
            } finally { try { r.stop(); r.release() } catch (_: Throwable) {} }
        }.start()
    }
}

/** Generator sine / pink noise lewat AudioTrack. mask: bit0=L, bit1=R */
object Gen {
    @Volatile var mode = 0          // 0 mati, 1 sinus, 2 pink noise
    @Volatile var mask = 3          // bit 1 = jalur Mid+High, bit 2 = jalur SubBass
    @Volatile var freq = 1000f
    @Volatile var levelDb = -20f
    private var ph = 0.0
    private var b0 = 0f; private var b1 = 0f; private var b2 = 0f; private var b3 = 0f; private var b4 = 0f; private var b5 = 0f; private var b6 = 0f
    private val rnd = java.util.Random()
    private val mono = FloatArray(1024)

    private fun applySolo() { Xover.solo = when (mask) { 1 -> 0; 2 -> 1; else -> -1 } }
    fun start(m: Int) { applySolo(); mode = m }
    fun stop() { mode = 0; Xover.solo = -1 }

    /** Menggantikan isi buffer capture dengan sinyal generator (mono, masuk ke crossover + EQ + output). Dipanggil dari thread capture. */
    fun fill(buf: FloatArray, fr: Int) {
        val n = minOf(fr, mono.size)
        val sr = Engine.SR
        val amp = 10f.pow(levelDb / 20f)
        for (i in 0 until n) {
            val s: Float
            if (mode == 1) {
                ph += 2.0 * PI * freq / sr; if (ph > 2 * PI) ph -= 2 * PI
                s = sin(ph).toFloat()
            } else {
                val w = rnd.nextFloat() * 2f - 1f
                b0 = 0.99886f * b0 + w * 0.0555179f; b1 = 0.99332f * b1 + w * 0.0750759f
                b2 = 0.96900f * b2 + w * 0.1538520f; b3 = 0.86650f * b3 + w * 0.3104856f
                b4 = 0.55000f * b4 + w * 0.5329522f; b5 = -0.7616f * b5 - w * 0.0168980f
                s = (b0 + b1 + b2 + b3 + b4 + b5 + b6 + w * 0.5362f) * 0.11f
                b6 = w * 0.115926f
            }
            val v = s * amp
            buf[2 * i] = v; buf[2 * i + 1] = v; mono[i] = v
        }
        Engine.refAn[0].push(mono, 0, n, 1); Engine.refAn[1].push(mono, 0, n, 1)
    }
}

/**
 * Mesin EQ per JALUR (bukan per kanal): jalur 0 = Mid+High, jalur 1 = SubBass. Respon tiap jalur (Tone + titik EQ + Enhance + crossover)
 * dirancang menjadi FIR fase-linear 8191 tap di thread latar, lalu dikonvolusikan dengan FFT di Xover.process.
 * Crossover bersifat KERAS: di luar passband gain = 0 persis, EQ tidak bisa membukanya lagi.
 */
object Eq {
    const val N = 16384
    const val TAPS = 8191
    class Spec(val re: FloatArray, val im: FloatArray)
    @Volatile var spec = Spec(FloatArray(N), FloatArray(N))
    var status by mutableStateOf("EQ: belum dirancang")
    var enhStatus by mutableStateOf("Enhance memakai mesin sendiri (kontur, subsonic, punch, limiter).")
    var boostTxt by mutableStateOf("")
    private val cosT = FloatArray(N / 2) { cos(2.0 * PI * it / N).toFloat() }
    private val sinT = FloatArray(N / 2) { sin(2.0 * PI * it / N).toFloat() }
    private val pending = java.util.concurrent.atomic.AtomicBoolean(false)
    private val ex = Executors.newSingleThreadExecutor { r -> Thread(r, "eq-design").also { it.isDaemon = true } }

    fun init() { request() }
    fun release() {}
    fun applyPower() { request() }
    fun push() { request() }
    fun request() {
        if (pending.compareAndSet(false, true)) ex.execute {
            try { Thread.sleep(40) } catch (_: Throwable) {}
            pending.set(false)
            try { design() } catch (t: Throwable) { status = "EQ gagal: " + t.message }
        }
    }

    private fun totalDb(c: Int, f: Float): Float {
        var s = if (Model.power) eqDb(c, f) + enhDb(c, f) else 0f
        if (c == 1) s += 2f * biquadDb(FType.HIGHPASS, 22f, 0f, 0.7071f, f)      // pelindung infrasonik bawaan jalur Sub (4th order), selalu aktif
        return s.coerceIn(-75f, 75f)
    }

    private fun design() {
        val g = 720
        val lnR = ln(2400f)
        val gf = FloatArray(g) { 10f * exp(lnR * it / (g - 1f)) }          // grid log 10 Hz .. 24 kHz
        val binHz = Engine.SR.toFloat() / N
        val hr = arrayOfNulls<FloatArray>(2); val hi = arrayOfNulls<FloatArray>(2)
        val boost = FloatArray(2)
        for (c in 0..1) {
            val gd = FloatArray(g) { totalDb(c, gf[it]) }
            var mx = -99f
            for (i in 0 until g) if (xMask(c, gf[i]) > 0.5f) mx = max(mx, gd[i])
            boost[c] = mx
            val a = FloatArray(N); val ai = FloatArray(N)
            for (k in 1..N / 2) {
                val f = k * binHz
                val m = xMask(c, f)
                var mag = 0f
                if (m > 1e-4f) {                                          // di luar passband: 0 persis
                    val x = (ln(f / 10f) / lnR * (g - 1)).coerceIn(0f, g - 1f)
                    val i = x.toInt().coerceAtMost(g - 2); val fr = x - i
                    mag = 10f.pow((gd[i] * (1 - fr) + gd[i + 1] * fr) / 20f) * m
                }
                a[k] = mag; if (k < N / 2) a[N - k] = mag
            }
            Fft.run(a, ai, cosT, sinT)                                   // spektrum genap-nyata -> respon impuls fase-nol (x N)
            val tap = FloatArray(N); val inv = 1f / N; val half = TAPS / 2
            val tp = 2f * PI.toFloat()
            for (i in 0 until TAPS) {
                val w = 0.42f - 0.5f * cos(tp * i / (TAPS - 1)) + 0.08f * cos(2f * tp * i / (TAPS - 1))
                tap[i] = a[(i - half + N) % N] * inv * w
            }
            val ti = FloatArray(N)
            Fft.run(tap, ti, cosT, sinT)
            hr[c] = tap; hi[c] = ti
        }
        val re = FloatArray(N); val im = FloatArray(N)
        val h0r = hr[0]!!; val h0i = hi[0]!!; val h1r = hr[1]!!; val h1i = hi[1]!!
        for (k in 0 until N) { re[k] = h0r[k] - h1i[k]; im[k] = h0i[k] + h1r[k] }   // Hc = H_mid + j*H_sub (satu IFFT untuk dua jalur)
        spec = Spec(re, im)
        boostTxt = "Boost EQ + gain jalur (maks, di passband): Mid+High %+.0f dB · Sub %+.0f dB.  Di atas 0 dB = melewati batas digital (clipping bila limiter OFF, atau limiter memotong keras bila ON).".format(boost[0], boost[1])
        status = "EQ: FIR 2 jalur aktif · crossover ${Model.xFc.roundToInt()} Hz"
    }
}

object Cal {
    var status by mutableStateOf("Idle")
    @Volatile private var busy = false

    private fun bandDb(spec: FloatArray, b: Int): Double {
        val binHz = Engine.SR / (2.0 * (spec.size - 1))
        val f = calFreqs[b]; val k = 2f.pow(1f / 6f)
        val i0 = ((f / k) / binHz).roundToInt().coerceIn(0, spec.size - 1)
        val i1 = max(i0, ((f * k) / binHz).roundToInt()).coerceAtMost(spec.size - 1)
        var p = 0.0
        for (i in i0..i1) p += 10.0.pow(spec[i] / 10.0)
        return 10 * log10(p / (i1 - i0 + 1) + 1e-12)
    }

    fun reset() { for (c in 0..1) Model.cal[c].fill(0f); Model.rev++; Eq.request(); status = "Kalibrasi direset" }

    fun run() {
        if (busy) return
        if (!Model.running) { status = "Tekan Start dulu (mic harus aktif)"; return }
        busy = true
        Thread {
            try {
                for (c in 0..1) Model.cal[c].fill(0f)
                Eq.push(); Thread.sleep(300)
                for (c in 0..1) {
                    status = "Mengukur jalur ${if (c == 0) "Mid+High" else "SubBass"} ..."
                    Gen.mask = 1 shl c
                    Gen.levelDb = -20f; Gen.start(2)
                    Thread.sleep(2500)
                    val sum = DoubleArray(CAL_N); val n = 30
                    for (k in 0 until n) {
                        Thread.sleep(100)
                        for (b in 0 until CAL_N) {
                            val ref = bandDb(Engine.refAn[c].spec, b) + curveDb(c, calFreqs[b], false)
                            sum[b] += ref - bandDb(Engine.outAn[0].spec, b)
                        }
                    }
                    Gen.stop(); Thread.sleep(300)
                    val allowed = BooleanArray(CAL_N) { b ->
                        val ti = when { calFreqs[b] < 60 -> 0; calFreqs[b] < 250 -> 1; calFreqs[b] < 2000 -> 2; calFreqs[b] < 6000 -> 3; else -> 4 }
                        Model.ch[c].tone[ti] > -99.5f && xMask(c, calFreqs[b]) > 0.98f
                    }
                    var mean = 0.0; var cnt = 0
                    for (b in 0 until CAL_N) if (allowed[b]) { mean += sum[b] / n; cnt++ }
                    if (cnt > 0) mean /= cnt
                    for (b in 0 until CAL_N)
                        Model.cal[c][b] = if (allowed[b]) (((sum[b] / n - mean) * 0.8).toFloat()).coerceIn(-12f, 12f) else 0f
                }
                Model.rev++; Eq.push()
                status = "Selesai: koreksi diterapkan"
            } catch (t: Throwable) { status = "Gagal: ${t.message}"; Gen.stop() }
            busy = false
        }.start()
    }
}
