package com.jefz.crossover

import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRouting
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

class Biquad {
    private var b0 = 1.0; private var b1 = 0.0; private var b2 = 0.0
    private var a1 = 0.0; private var a2 = 0.0
    private var z1 = 0.0; private var z2 = 0.0

    fun lowpass(fc: Double, fs: Double) {
        val w = 2.0 * PI * fc / fs
        val c = cos(w)
        val alpha = sin(w) / (2.0 * 0.70710678)
        val a0 = 1.0 + alpha
        b0 = (1.0 - c) / 2.0 / a0
        b1 = (1.0 - c) / a0
        b2 = b0
        a1 = -2.0 * c / a0
        a2 = (1.0 - alpha) / a0
    }

    fun highpass(fc: Double, fs: Double) {
        val w = 2.0 * PI * fc / fs
        val c = cos(w)
        val alpha = sin(w) / (2.0 * 0.70710678)
        val a0 = 1.0 + alpha
        b0 = (1.0 + c) / 2.0 / a0
        b1 = -(1.0 + c) / a0
        b2 = b0
        a1 = -2.0 * c / a0
        a2 = (1.0 - alpha) / a0
    }

    fun process(x: Double): Double {
        val y = b0 * x + z1
        z1 = b1 * x - a1 * y + z2
        z2 = b2 * x - a2 * y
        return y
    }

    fun reset() { z1 = 0.0; z2 = 0.0 }
}

/**
 * Jalur audio utama: capture (mono) -> FIR per jalur (crossover keras + EQ + Tone + Enhance, konvolusi FFT) -> punch -> routing -> pre/gain/balance
 * -> volume app (relatif volume alarm HP) -> limiter (bisa diatur) -> AudioTrack stream ALARM yang dikunci ke Bluetooth A2DP.
 * Penjaga rute: output dibisukan selama rute BUKAN Bluetooth (supaya speaker HP tidak pernah bunyi), dengan perbaikan otomatis.
 */
object Xover {
    const val FS = 48000
    @Volatile var ctx: Context? = null
    var diag by mutableStateOf("-")
    var route by mutableStateOf("-")
    var repairInfo by mutableStateOf("-")
    var alarmDiag by mutableStateOf("-")
    var btInfo by mutableStateOf("-")

    private val ui = Handler(Looper.getMainLooper())
    @Volatile private var track: AudioTrack? = null
    private var routeListener: AudioRouting.OnRoutingChangedListener? = null
    private var devCb: AudioDeviceCallback? = null
    @Volatile private var muteOut = true
    @Volatile private var needRebuild = false
    @Volatile private var active = false
    private var startedAt = 0L
    private var badSince = 0L
    private var lastAttemptAt = 0L
    private var repairAttempt = 0

    // keadaan DSP
    private const val N = Eq.N
    private const val HOP = 4096                 // latensi total ~ HOP + TAPS/2 = ~170 ms (tidak masalah untuk musik)
    private val cosT = FloatArray(N / 2) { cos(2.0 * PI * it / N).toFloat() }
    private val sinT = FloatArray(N / 2) { sin(2.0 * PI * it / N).toFloat() }
    private val inHist = FloatArray(N)
    private val pend = FloatArray(HOP)
    private var pendN = 0
    private val fre = FloatArray(N)
    private val fim = FloatArray(N)
    private val midOut = FloatArray(HOP)
    private val subOut = FloatArray(HOP)
    private class FQ(val cap: Int) {
        val a = FloatArray(cap); var r = 0; var w = 0; var n = 0
        fun push(src: FloatArray, len: Int) { for (i in 0 until len) if (n < cap) { a[w] = src[i]; w = (w + 1) % cap; n++ } }
        fun pop(): Float { if (n == 0) return 0f; val v = a[r]; r = (r + 1) % cap; n--; return v }
        fun clear() { r = 0; w = 0; n = 0 }
    }
    private val qMid = FQ(HOP * 8)
    private val qSub = FQ(HOP * 8)
    @Volatile var solo = -1                       // kalibrasi: -1 = dua jalur, 0 = hanya Mid+High, 1 = hanya SubBass
    private var curG = 0.0; private var curBL = 1.0; private var curBR = 1.0
    private var ramp = 0.0
    private var envM = 0.0; private var envS = 0.0
    private val out = FloatArray(8192)
    private val limL = LookLimiter()
    private val limR = LookLimiter()
    private var pkL = 0.0; private var pkR = 0.0; private var diagCnt = 0
    private var invPending = false
    private val dBufM = DoubleArray(2048)
    private val dBufS = DoubleArray(2048)
    private var wp = 0
    private var aPkM = 0.0; private var aPkS = 0.0; private var aGM = 1.0; private var aGS = 1.0
    private var maxMs = 0.0
    private var rateT0 = 0L

    /** Volume alarm HP -> maksimum selama app jalan (stream Alarm dipakai untuk output). Nilai semula disimpan dan dikembalikan saat Stop. */
    fun setAlarmMax(on: Boolean) {
        try {
            val c = ctx ?: return
            val a = am() ?: return
            val p = c.getSharedPreferences("cfg", Context.MODE_PRIVATE)
            if (on) {
                val max = a.getStreamMaxVolume(AudioManager.STREAM_ALARM)
                val cur = a.getStreamVolume(AudioManager.STREAM_ALARM)
                if (!p.contains("alarmBackup")) p.edit().putInt("alarmBackup", cur).apply()
                if (cur < max) a.setStreamVolume(AudioManager.STREAM_ALARM, max, 0)
            } else restoreAlarm()
        } catch (_: Throwable) {}
    }

    private fun restoreAlarm() {
        try {
            val c = ctx ?: return
            val p = c.getSharedPreferences("cfg", Context.MODE_PRIVATE)
            val b = p.getInt("alarmBackup", -1)
            if (b >= 0) { am()?.setStreamVolume(AudioManager.STREAM_ALARM, b, 0); p.edit().remove("alarmBackup").apply() }
        } catch (_: Throwable) {}
    }

    /** dipanggil saat app dibuka: kalau sesi sebelumnya berhenti tak wajar, kembalikan volume alarm semula */
    fun cleanupStale() { if (!Model.running) restoreAlarm() }

    fun sessionId(): Int = track?.audioSessionId ?: 0

    private fun am(): AudioManager? = ctx?.getSystemService(AudioManager::class.java)

    fun a2dpDevice(): AudioDeviceInfo? = try {
        am()?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)?.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }
    } catch (_: Throwable) { null }

    private fun btName(d: AudioDeviceInfo): String = try {
        val addr = d.address
        val n = BluetoothAdapter.getDefaultAdapter()?.bondedDevices?.firstOrNull { it.address == addr }?.name
        (n ?: d.productName.toString()) + " (" + addr + ")"
    } catch (_: Throwable) { d.productName.toString() }

    private fun buildTrack(): AudioTrack {
        val fmt = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
            .setSampleRate(FS).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()
        val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
        val min = AudioTrack.getMinBufferSize(FS, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT)
        return AudioTrack.Builder().setAudioAttributes(attrs).setAudioFormat(fmt)
            .setBufferSizeInBytes(maxOf(min * 4, 49152)).setTransferMode(AudioTrack.MODE_STREAM).build()
    }

    private fun attach(t: AudioTrack) {
        if (Model.btOnly) a2dpDevice()?.let { t.setPreferredDevice(it) }
        val rl = routeListener ?: AudioRouting.OnRoutingChangedListener { ui.post { onRoute() } }
        routeListener = rl
        t.addOnRoutingChangedListener(rl, ui)
    }

    fun start() {
        val a = am() ?: return
        active = true
        if (Model.alarmMax) setAlarmMax(true)
        muteOut = Model.btOnly && !Model.forceUnmute
        needRebuild = false; badSince = 0L; lastAttemptAt = 0L; repairAttempt = 0
        repairInfo = "-"; route = "-"
        startedAt = SystemClock.elapsedRealtime()
        val t = buildTrack(); track = t
        attach(t)
        val bt = if (Model.btOnly) a2dpDevice() else null
        btInfo = if (!Model.btOnly) "output default (tanpa kunci BT)" else if (bt == null) "menunggu Bluetooth A2DP" else "BT: " + btName(bt)
        if (Model.btOnly) registerDeviceCallback(a)
        resetDsp()
        try { t.play() } catch (_: Throwable) {}
        ui.post { onRoute() }
    }

    fun stop() {
        active = false
        restoreAlarm()
        ui.removeCallbacksAndMessages(null)
        try { devCb?.let { am()?.unregisterAudioDeviceCallback(it) } } catch (_: Throwable) {}
        val t = track; track = null
        try { routeListener?.let { t?.removeOnRoutingChangedListener(it) } } catch (_: Throwable) {}
        try { t?.stop() } catch (_: Throwable) {}
        try { t?.release() } catch (_: Throwable) {}
        devCb = null; routeListener = null
        route = "-"; alarmDiag = "-"; repairInfo = "-"; btInfo = "-"
    }

    private fun registerDeviceCallback(a: AudioManager) {
        val cb = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) { ui.post { deviceChanged() } }
            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) { ui.post { deviceChanged() } }
        }
        a.registerAudioDeviceCallback(cb, ui)
        devCb = cb
    }

    private fun deviceChanged() {
        if (!active) return
        repairAttempt = 0; badSince = 0L; lastAttemptAt = 0L
        try { a2dpDevice()?.let { track?.setPreferredDevice(it) } } catch (_: Throwable) {}
        onRoute()
    }

    /** tombol "Perbaiki rute" */
    fun repair() {
        ui.post { repairAttempt = 0; badSince = 0L; lastAttemptAt = 0L; repairInfo = "perbaikan manual dimulai"; onRoute() }
    }

    private fun doRepair() {
        repairAttempt++
        lastAttemptAt = SystemClock.elapsedRealtime()
        when (repairAttempt) {
            1 -> {
                repairInfo = "percobaan 1: set ulang perangkat BT"
                track?.setPreferredDevice(null)
                a2dpDevice()?.let { track?.setPreferredDevice(it) }
            }
            2 -> { repairInfo = "percobaan 2: bangun ulang output"; needRebuild = true }
            3 -> {
                repairInfo = "percobaan 3: segarkan rute sistem + bangun ulang"
                try { val a = am(); a?.isSpeakerphoneOn = true; a?.isSpeakerphoneOn = false } catch (_: Throwable) {}
                needRebuild = true
            }
            else -> repairInfo = "gagal setelah 3 percobaan: putus-sambung Bluetooth diperlukan"
        }
    }

    private fun onRoute() {
        val t = track ?: return
        if (!active) return
        try {
            val a = am() ?: return
            val d = t.routedDevice
            val isBt = d != null && d.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
            route = when {
                d == null -> "belum ada rute (kemungkinan ganda: speaker + BT)"
                isBt -> "Bluetooth A2DP"
                d.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "SPEAKER HP"
                else -> "tipe " + d.type
            }
            if (Model.btOnly) {
                if (isBt) {
                    muteOut = false; badSince = 0L
                    if (repairAttempt > 0) repairInfo = "rute BT OK setelah $repairAttempt percobaan"
                } else {
                    muteOut = !Model.forceUnmute
                    val now = SystemClock.elapsedRealtime()
                    if (badSince == 0L) badSince = now
                    if (now - badSince > 1500 && now - lastAttemptAt > 2500 && repairAttempt < 4) doRepair()
                }
            } else muteOut = false
            alarmDiag = "Volume alarm HP: " + a.getStreamVolume(AudioManager.STREAM_ALARM) + " / " + a.getStreamMaxVolume(AudioManager.STREAM_ALARM)
        } catch (_: Throwable) {}
    }

    private fun resetDsp() {
        java.util.Arrays.fill(inHist, 0f); pendN = 0
        qMid.clear(); qSub.clear()
        val z = FloatArray(HOP); qMid.push(z, HOP); qSub.push(z, HOP)       // isi awal senyap = latensi tetap
        curG = 0.0; curBL = 1.0; curBR = 1.0; ramp = 0.0; envM = 0.0; envS = 0.0
        limL.configure(0); limR.configure(0)
        pkL = 0.0; pkR = 0.0; diagCnt = 0; invPending = false; maxMs = 0.0; rateT0 = System.nanoTime()
        java.util.Arrays.fill(dBufM, 0.0); java.util.Arrays.fill(dBufS, 0.0); wp = 0
        aPkM = 0.0; aPkS = 0.0; aGM = 1.0; aGS = 1.0
        Eq.request()
    }

    @Synchronized fun beginStream() { resetDsp(); try { track?.play() } catch (_: Throwable) {} }

    private fun rebuild() {
        try {
            val old = track; track = null
            try { routeListener?.let { old?.removeOnRoutingChangedListener(it) } } catch (_: Throwable) {}
            try { old?.stop() } catch (_: Throwable) {}
            try { old?.release() } catch (_: Throwable) {}
            val t = buildTrack()
            attach(t)
            t.play()
            track = t
        } catch (e: Throwable) { repairInfo = "bangun ulang gagal: " + e.message }
    }

    /** tahap 1 overlap-save: jendela N sampel mono -> FFT -> kali spektrum filter (Mid + j*Sub) -> disimpan untuk IFFT */
    private fun fwdHop() {
        System.arraycopy(inHist, HOP, inHist, 0, N - HOP)
        System.arraycopy(pend, 0, inHist, N - HOP, HOP)
        System.arraycopy(inHist, 0, fre, 0, N)
        java.util.Arrays.fill(fim, 0f)
        Fft.run(fre, fim, cosT, sinT)
        val sp = Eq.spec; val hr = sp.re; val hi = sp.im
        for (k in 0 until N) {
            val xr = fre[k]; val xi = fim[k]
            fre[k] = xr * hr[k] - xi * hi[k]
            fim[k] = -(xr * hi[k] + xi * hr[k])          // konjugat untuk IFFT lewat FFT
        }
        invPending = true
    }

    /** tahap 2: IFFT -> HOP sampel baru tiap jalur (dijalankan di panggilan berikutnya agar beban CPU tidak menumpuk) */
    private fun invHop() {
        if (!invPending) return
        invPending = false
        Fft.run(fre, fim, cosT, sinT)
        val sc = 1f / N
        for (i in 0 until HOP) { midOut[i] = fre[N - HOP + i] * sc; subOut[i] = -fim[N - HOP + i] * sc }
        qMid.push(midOut, HOP); qSub.push(subOut, HOP)
    }

    private fun monoOf(b: FloatArray, k: Int, src: Int): Float = when (src) { 1 -> b[2 * k]; 2 -> b[2 * k + 1]; else -> (b[2 * k] + b[2 * k + 1]) * 0.5f }

    /** buf = stereo float interleaved hasil capture (tidak diubah). Hasil olahan ditulis ke AudioTrack. */
    @Synchronized fun process(buf: FloatArray, fr: Int) {
        if (!active) return
        if (needRebuild) { needRebuild = false; rebuild() }
        val t = track ?: return
        val t0 = System.nanoTime()
        val n = min(fr, out.size / 2)
        val msrc = Model.monoSrc
        invHop()
        for (k in 0 until n) {                                        // mono dulu: tidak ada suara yang hilang
            pend[pendN++] = monoOf(buf, k, msrc)
            if (pendN == HOP) { invHop(); fwdHop(); pendN = 0 }
        }
        val m = Model.xMode
        val pw = Model.power
        val so = solo
        val pg = if (pw) 10.0.pow(outGain(0) / 20.0) else 1.0
        val bal = if (pw) Model.balance else 0f
        val bL = 10.0.pow(-(max(0f, bal) * 0.6f) / 20.0); val bR = 10.0.pow(-(max(0f, -bal) * 0.6f) / 20.0)
        val tg = volGain(Model.vol) * pg
        val rampInc = 1.0 / (FS * 2.0)                                // soft start 2 detik
        val dyn = pw && Model.enhOn && Model.enhDyn > 0.01f
        val ratio = 1.0 + 2.5 * Model.enhDyn; val thr = -18.0; val mk = 2.5 * Model.enhDyn
        val aAtk = 1.0 - exp(-1.0 / (0.025 * FS)); val aRel = 1.0 - exp(-1.0 / (0.16 * FS))
        val limOn = Model.antiClip                                    // limiter HANYA yang bisa diatur dari aplikasi (ON/OFF + ceiling)
        val lc = 10.0.pow(Model.limCeil / 20.0)
        val relCoef = 1.0 / (FS * 0.12)
        val dl = Model.dly
        val dS = if (dl > 0f) (dl * FS / 1000f).toInt().coerceIn(0, 1500) else 0
        val dM = if (dl < 0f) (-dl * FS / 1000f).toInt().coerceIn(0, 1500) else 0
        val pM = Model.polMid; val pS = Model.polSub
        val auto = Model.autoLoud
        val autoMaxLin = 10.0.pow(Model.autoMax / 20.0)
        val aAtk2 = 1.0 - exp(-1.0 / (0.02 * FS)); val aRel2 = 1.0 - exp(-1.0 / (1.5 * FS)); val aGrel = 1.0 - exp(-1.0 / (1.0 * FS))
        val aTarget = 0.7                                             // puncak jalur dinaikkan sampai ~ -3 dBFS, sisanya diatur Volume app
        val upMul = 10.0.pow(24.0 / 20.0 / FS)                        // kenaikan gain maks 24 dB/detik, penurunan langsung
        // limiter per kanal (TIDAK terhubung): bass tidak boleh menurunkan gain Mid+High. Lookahead: Mid+High 2 ms, Sub 6 ms (gelombang bass tidak terpotong).
        when (m) { 0 -> { limL.configure(96); limR.configure(288) } 1 -> { limL.configure(288); limR.configure(96) } else -> { limL.configure(288); limR.configure(288) } }
        for (k in 0 until n) {
            var ym = qMid.pop().toDouble(); var ys = qSub.pop().toDouble()
            if (so == 1) ym = 0.0
            if (so == 0) ys = 0.0
            dBufM[wp] = ym; dBufS[wp] = ys                            // penyelaras waktu antar jalur (cegah lubang/pembatalan di frekuensi crossover)
            ym = dBufM[(wp - dM) and 2047]; ys = dBufS[(wp - dS) and 2047]
            wp = (wp + 1) and 2047
            if (pM) ym = -ym
            if (pS) ys = -ys
            if (dyn) {                                                // Punch: kompresor per jalur, serangan lambat
                val am = abs(ym); envM += (am - envM) * (if (am > envM) aAtk else aRel)
                val dm = 20.0 * log10(envM + 1e-9) - thr
                ym *= 10.0.pow((mk - (if (dm > 0) dm * (1.0 - 1.0 / ratio) else 0.0)) / 20.0)
                val asb = abs(ys); envS += (asb - envS) * (if (asb > envS) aAtk else aRel)
                val ds = 20.0 * log10(envS + 1e-9) - thr
                ys *= 10.0.pow((mk - (if (ds > 0) ds * (1.0 - 1.0 / ratio) else 0.0)) / 20.0)
            }
            if (auto) {                                               // Auto loudness: tiap jalur dinaikkan sendiri-sendiri (leveler lambat, bukan kompresor cepat)
                val apM = abs(ym); aPkM += (apM - aPkM) * (if (apM > aPkM) aAtk2 else aRel2)
                val tM = min(autoMaxLin, aTarget / (aPkM + 1e-5)); aGM = if (tM < aGM) tM else aGM + (tM - aGM) * aGrel
                ym *= aGM
                val apS = abs(ys); aPkS += (apS - aPkS) * (if (apS > aPkS) aAtk2 else aRel2)
                val tS = min(autoMaxLin, aTarget / (aPkS + 1e-5)); aGS = if (tS < aGS) tS else aGS + (tS - aGS) * aGrel
                ys *= aGS
            }
            val oL: Double; val oR: Double
            when (m) {                                                // routing jalur -> output fisik kiri/kanan
                0 -> { oL = ym; oR = ys }
                1 -> { oL = ys; oR = ym }
                2 -> { oL = ym + ys; oR = oL }
                4 -> { val raw = monoOf(buf, k, msrc).toDouble(); oL = raw; oR = raw }     // Bypass: mono penuh tanpa FIR/crossover (tes banding)
                else -> { oL = 0.0; oR = 0.0 }
            }
            if (tg > curG) curG = min(curG + (tg - curG) * 0.0007, max(curG, 1e-3) * upMul) else curG += (tg - curG) * 0.0007
            curBL += (bL - curBL) * 0.0007; curBR += (bR - curBR) * 0.0007
            if (ramp < 1.0) ramp = min(1.0, ramp + rampInc)
            val g = curG * ramp
            var l = oL * g * curBL; var r = oR * g * curBR
            val al = abs(l); val ar = abs(r)
            if (al > pkL) pkL = al
            if (ar > pkR) pkR = ar
            if (limOn) { l = limL.process(l, lc, relCoef); r = limR.process(r, lc, relCoef) }
            out[2 * k] = l.toFloat(); out[2 * k + 1] = r.toFloat()
        }
        if (muteOut) java.util.Arrays.fill(out, 0, n * 2, 0f)
        val ms = (System.nanoTime() - t0) / 1e6
        if (ms > maxMs) maxMs = ms
        try { t.write(out, 0, n * 2, AudioTrack.WRITE_BLOCKING) } catch (_: Throwable) {}
        diagCnt += n
        if (diagCnt >= FS) {
            val under = try { t.underrunCount } catch (_: Throwable) { 0 }
            val el = (System.nanoTime() - rateT0) / 1e9
            diag = "Puncak sebelum limiter L/R: %.1f / %.1f dBFS · reduksi limiter maks L/R: %.1f / %.1f dB · gain total: %+.1f dB\nLaju capture: %.0f fps (normal 48000) · waktu proses maks: %.1f ms (batas ~21) · underrun output: %d".format(
                20.0 * log10(pkL + 1e-9), 20.0 * log10(pkR + 1e-9), limL.minReductionDb(), limR.minReductionDb(),
                20.0 * log10(curG * ramp + 1e-9), diagCnt / max(el, 1e-3), maxMs, under)
            pkL = 0.0; pkR = 0.0; limL.resetMin(); limR.resetMin(); diagCnt = 0; maxMs = 0.0; rateT0 = System.nanoTime()
        }
    }
}

/** Limiter lookahead (anti distorsi): gain dihitung dari jendela masa depan lalu dihaluskan, jadi puncak tidak pernah dipotong mendadak. */
private class LookLimiter {
    private var a = 0
    private var xr = DoubleArray(1)
    private var g0 = DoubleArray(1)
    private var mr = DoubleArray(1)
    private var pos = 0
    private var sum = 0.0
    private var env = 1.0
    private var minEnv = 1.0

    fun configure(newA: Int) {
        if (newA == a) return
        a = newA
        val n = a + 1
        xr = DoubleArray(n); g0 = DoubleArray(n) { 1.0 }; mr = DoubleArray(n) { 1.0 }
        pos = 0; sum = n.toDouble(); env = 1.0
    }
    fun resetMin() { minEnv = 1.0 }
    fun minReductionDb(): Double = -20.0 * log10(minEnv)

    fun process(x: Double, ceil: Double, relCoef: Double): Double {
        if (a == 0) return x
        val n = a + 1
        xr[pos] = x
        val ax = abs(x)
        g0[pos] = if (ax > ceil) ceil / ax else 1.0
        var mn = 1.0
        for (i in 0 until n) { val v = g0[i]; if (v < mn) mn = v }        // minimum jendela a+1 sampel terakhir
        sum += mn - mr[pos]; mr[pos] = mn
        val avg = sum / n                                                // rata-rata bergerak: transisi gain halus
        env = if (avg < env) avg else env + (avg - env) * relCoef        // serang langsung (sudah terhaluskan), lepas pelan
        if (env < minEnv) minEnv = env
        val delayed = xr[(pos + 1) % n]
        pos = (pos + 1) % n
        return delayed * env
    }
}

/** Kontrol volume app (dari slider, tombol fisik, notifikasi, panel kaca). */
object VolCtl {
    @Volatile var keys = 0
    @Volatile var last = "-"
    private val ui = Handler(Looper.getMainLooper())
    private val saveRun = Runnable { try { Store.saveStyle(Store.styleJson()) } catch (_: Throwable) {} }

    fun set(v: Int) {
        Model.vol = v.coerceIn(0, VOL_STEPS)
        ui.removeCallbacks(saveRun); ui.postDelayed(saveRun, 800)
        CaptureService.instance?.refreshNow()
        VolumeKeyService.onVolChanged()
    }
    fun step(d: Int) = set(Model.vol + d)
}
