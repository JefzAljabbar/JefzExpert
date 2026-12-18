package com.jefz.crossover

import androidx.compose.runtime.*
import kotlin.math.*

const val FMAX = 25000f
const val CAL_N = 31
val calFreqs = FloatArray(CAL_N) { (20.0 * 10.0.pow(it / 10.0)).toFloat() }
val toneNames = listOf("Sub", "Bass", "Mid", "Treble", "High")
val BAND_EDGES = floatArrayOf(10f, 60f, 250f, 2000f, 6000f, 40000f)
const val CLIP_HI = 60f                      // batas atas dilonggarkan (anti-clip ditangani Limiter, bukan pembatas kurva)
const val CLIP_LO = -60f
fun toneBand(f: Float) = when { f < 60f -> 0; f < 250f -> 1; f < 2000f -> 2; f < 6000f -> 3; else -> 4 }
val toneLo = floatArrayOf(10f, 60f, 250f, 2000f, 6000f)
val toneHi = floatArrayOf(60f, 250f, 2000f, 6000f, 40000f)

enum class FType(val label: String) {
    PEAK("Peak band"), BANDPASS("Band pass"), HIGHPASS("High pass"),
    LOWPASS("Low pass"), LOWSHELF("Low shelf"), HIGHSHELF("High shelf")
}

enum class RStyle(val label: String) {
    LINE("Line"), AREA("Area"), GRADIENT("Gradient"), BARS("Bars"), STEP("Step"), DOTS("Dots"), STICKS("Sticks")
}

class EqPoint(var f: Float, var gain: Float = 0f, var q: Float = 0f, var type: FType = FType.PEAK)

class ChParams {
    val tone = mutableStateListOf(0f, 0f, 0f, 0f, 0f) // -100..100 %, -100 = band dilarang
}

object Model {
    var stereo by mutableStateOf(true)
    var vocalDb by mutableFloatStateOf(0f)
    var subDb by mutableFloatStateOf(0f)
    var balance by mutableFloatStateOf(0f)
    var pre by mutableFloatStateOf(0f)       // PreAmp (mono, untuk kedua kanal)
    var gain by mutableFloatStateOf(0f)      // Gain (mono)
    var power by mutableStateOf(true)        // efek (EQ + FX) ON/OFF
    val ch = listOf(ChParams(), ChParams())
    val pts = listOf(mutableListOf<EqPoint>(), mutableListOf<EqPoint>())
    val cal = arrayOf(FloatArray(CAL_N), FloatArray(CAL_N))
    var rev by mutableIntStateOf(0)
    var running by mutableStateOf(false)
    var selUid by mutableIntStateOf(-1)
    var selName by mutableStateOf("All apps")
    var selPkg by mutableStateOf("")                       // paket sumber In (disimpan; uid dicari ulang saat dibuka)
    // lock
    var lockAll by mutableStateOf(false)
    val locks = mutableStateMapOf<String, Boolean>()      // master mati: true = bagian terkunci
    val unlocked = mutableStateMapOf<String, Boolean>()   // master aktif: true = bagian dibuka (pengecualian)
    // RTA style / FFT
    val cvStyle = mutableStateListOf(RStyle.LINE, RStyle.LINE, RStyle.LINE)   // per kurva: In (mono), Out L, Out R
    val cvRes = mutableStateListOf(0, 0, 0)                                    // 0 = FFT mentah, selain itu 1/N oktaf
    var fftSize by mutableIntStateOf(8192)
    var fftWin by mutableIntStateOf(0)
    var fftAtk by mutableFloatStateOf(0.7f)
    var fftRel by mutableFloatStateOf(0.15f)
    var slope by mutableFloatStateOf(0f)
    var peakHold by mutableStateOf(false)
    var holdDecay by mutableFloatStateOf(12f)
    val show = mutableStateListOf(true, true, true)   // In (mono), Out L, Out R
    // tampilan kurva (per kurva: In mono, Out L, Out R)
    val cvColor = mutableStateListOf(0xFF69F0AE.toInt(), 0xFFFF9100.toInt(), 0xFFFF4081.toInt())
    val cvColor2 = mutableStateListOf(0xFF00E5FF.toInt(), 0xFFFFEB3B.toInt(), 0xFFE040FB.toInt())
    val cvGrad = mutableStateListOf(false, false, false)
    val cvDash = mutableStateListOf(0, 0, 0)               // 0 solid, 1 garis putus, 2 dot
    val cvW = mutableStateListOf(1.6f, 1.6f, 1.6f)
    var outByBand by mutableStateOf(true)                  // warna Out mengikuti batas band knob Tone
    // garis EQ kanal (0 = L, 1 = R)
    val eqColor = mutableStateListOf(0xFFFFEB3B.toInt(), 0xFF00E5FF.toInt())
    val eqDash = mutableStateListOf(1, 0)
    val eqW = mutableStateListOf(2.5f, 2.5f)
    // generator
    var genMode by mutableIntStateOf(0)
    var genCh by mutableIntStateOf(2)
    var genF by mutableFloatStateOf(0.5f)
    var genLv by mutableFloatStateOf(-20f)
    // Enhance (kontur + punch + Limiter anti-clip; dihitung di mesin sendiri)
    var enhOn by mutableStateOf(false)
    var enhSub by mutableFloatStateOf(7f)       // dB, puncak ~42 Hz (dasar bass)
    var enhPunch by mutableFloatStateOf(4.5f)   // dB, ~85 Hz (pukulan kick / nonjok)
    var enhMud by mutableFloatStateOf(-3.5f)    // dB, ~280 Hz (potong kabur)
    var enhTak by mutableFloatStateOf(4f)       // dB, ~1 kHz (tak / serangan)
    var enhPres by mutableFloatStateOf(2.5f)    // dB, ~3.2 kHz (kejelasan)
    var enhAir by mutableFloatStateOf(2f)       // dB, shelf 9 kHz ke atas
    var enhSubsonic by mutableFloatStateOf(25f) // Hz, high-pass pembuang infrasonik (0 = mati)
    var enhDyn by mutableFloatStateOf(0.7f)     // 0..1, kekuatan kompresor multiband (attack lambat = transient lolos)
    var antiClip by mutableStateOf(true)        // limiter anti-clipping dari sisi HP
    var limCeil by mutableFloatStateOf(-1f)     // dBFS
    // Crossover + output
    var xMode by mutableIntStateOf(0)           // 0 Normal (L=MidHigh, R=Sub), 1 Swap (L=Sub, R=MidHigh), 2 Mono (L=R=penuh), 3 Senyap
    var xFc by mutableFloatStateOf(100f)        // Hz
    var vol by mutableIntStateOf(VOL_ZERO)      // volume app: 0 = mute, 1..52 = -39..+12 dB relatif volume alarm HP
    var btOnly by mutableStateOf(true)          // output hanya ke Bluetooth (berlaku setelah Stop/Start)
    var forceUnmute by mutableStateOf(false)    // darurat: tetap bunyi walau rute belum Bluetooth
    var alarmMax by mutableStateOf(true)        // volume alarm HP dinaikkan ke maksimum selama app jalan (dikembalikan saat Stop)
    var autoLoud by mutableStateOf(false)       // Auto loudness per jalur (leveler lambat, puncak ~ -3 dBFS)
    var autoMax by mutableFloatStateOf(9f)      // boost maksimum auto loudness (dB)
    var dly by mutableFloatStateOf(0f)          // ms: + = Sub ditunda, - = Mid+High ditunda (penyelaras waktu)
    var polMid by mutableStateOf(false)         // balik polaritas jalur Mid+High
    var polSub by mutableStateOf(false)         // balik polaritas jalur Sub
    var monoSrc by mutableIntStateOf(0)         // sumber mono: 0 = L+R, 1 = kiri saja, 2 = kanan saja
}

const val VOL_ZERO = 40
const val VOL_STEPS = 52
fun volDb(s: Int): Float = if (s <= 0) -99f else (s - VOL_ZERO).toFloat()
fun volGain(s: Int): Double = if (s <= 0) 0.0 else 10.0.pow(volDb(s) / 20.0)
fun volLabel(s: Int): String = if (s <= 0) "mute" else { val d = s - VOL_ZERO; (if (d > 0) "+" else "") + d + " dB" }
val X_NAMES = listOf("Normal", "Swap", "Mono", "Senyap", "Bypass")

private fun smooth(x: Float): Float { val t = x.coerceIn(0f, 1f); return t * t * (3 - 2 * t) }
fun bandW(lo: Float, hi: Float, f: Float): Float =
    smooth(log2(f / lo) + 0.5f) * (1f - smooth(log2(f / hi) + 0.5f))
private fun toneW(i: Int, f: Float): Float =
    smooth(log2(f / toneLo[i]) + 0.5f) * (1f - smooth(log2(f / toneHi[i]) + 0.5f))

fun ChParams.toneDb(f: Float): Float {
    var s = 0f
    for (i in 0..4) { val t = tone[i]; s += (if (t <= -99.5f) -60f else t * 0.12f) * toneW(i, f) }
    return s
}

/** Q standar dari "Q range -10..10": lebar = setengah jarak titik sebelum..sesudah, dikali 1.2^-q */
fun stdQ(list: List<EqPoint>, p: EqPoint): Float {
    val i = list.indexOf(p)
    val lo = if (i > 0) list[i - 1].f else 10f
    val hi = if (i in 0 until list.size - 1) list[i + 1].f else FMAX
    val span = log2(hi / lo).coerceAtLeast(0.2f)
    val bw = (span * 0.5f * 1.2f.pow(-p.q)).coerceIn(0.05f, 10f)
    return (1f / (2f * sinh(ln(2f) * bw / 2f))).coerceIn(0.05f, 60f)
}

fun biquadDb(t: FType, f0: Float, gDb: Float, q: Float, f: Float, fs: Float = 48000f): Float {
    if (f >= fs / 2) return 0f
    val w0 = 2.0 * PI * f0 / fs; val cw = cos(w0); val al = sin(w0) / (2.0 * q)
    val A = 10.0.pow(gDb / 40.0); val sA = sqrt(A)
    val c = when (t) {
        FType.PEAK -> doubleArrayOf(1 + al * A, -2 * cw, 1 - al * A, 1 + al / A, -2 * cw, 1 - al / A)
        FType.BANDPASS -> doubleArrayOf(al, 0.0, -al, 1 + al, -2 * cw, 1 - al)
        FType.HIGHPASS -> doubleArrayOf((1 + cw) / 2, -(1 + cw), (1 + cw) / 2, 1 + al, -2 * cw, 1 - al)
        FType.LOWPASS -> doubleArrayOf((1 - cw) / 2, 1 - cw, (1 - cw) / 2, 1 + al, -2 * cw, 1 - al)
        FType.LOWSHELF -> doubleArrayOf(
            A * ((A + 1) - (A - 1) * cw + 2 * sA * al), 2 * A * ((A - 1) - (A + 1) * cw),
            A * ((A + 1) - (A - 1) * cw - 2 * sA * al), (A + 1) + (A - 1) * cw + 2 * sA * al,
            -2 * ((A - 1) + (A + 1) * cw), (A + 1) + (A - 1) * cw - 2 * sA * al)
        FType.HIGHSHELF -> doubleArrayOf(
            A * ((A + 1) + (A - 1) * cw + 2 * sA * al), -2 * A * ((A - 1) + (A + 1) * cw),
            A * ((A + 1) + (A - 1) * cw - 2 * sA * al), (A + 1) - (A - 1) * cw + 2 * sA * al,
            2 * ((A - 1) - (A + 1) * cw), (A + 1) - (A - 1) * cw - 2 * sA * al)
    }
    val w = 2.0 * PI * f / fs
    val c1 = cos(w); val s1 = sin(w); val c2 = cos(2 * w); val s2 = sin(2 * w)
    val nr = c[0] + c[1] * c1 + c[2] * c2; val ni = -(c[1] * s1 + c[2] * s2)
    val dr = c[3] + c[4] * c1 + c[5] * c2; val di = -(c[4] * s1 + c[5] * s2)
    val mag = sqrt((nr * nr + ni * ni) / (dr * dr + di * di))
    return (20 * log10(max(mag, 1e-3))).toFloat().coerceAtLeast(-60f)
}

fun calAt(par: Int, f: Float): Float {
    val x = (log10(f / 20f) * 10f).coerceIn(0f, CAL_N - 1f)
    val i = x.toInt().coerceAtMost(CAL_N - 2); val fr = x - i
    return Model.cal[par][i] * (1 - fr) + Model.cal[par][i + 1] * fr
}

/** Lebar transisi crossover (oktaf). Di luar transisi: jalur MATI TOTAL (gain 0), tidak bisa dibuka oleh EQ. */
const val XW = 0.5f

/** Gain amplitudo jalur c (0 = Mid+High, 1 = SubBass) pada f Hz: 1 di passband, 0 total di luar, transisi cos^2 (Mid + Sub = 1, rata). */
fun xMask(c: Int, f: Float): Float {
    val t = (log2(f / Model.xFc) / XW + 0.5f).coerceIn(0f, 1f)
    val h = (PI / 2 * t).toFloat()
    return if (c == 0) sin(h) * sin(h) else cos(h) * cos(h)
}

/** Band Tone i relevan untuk jalur c? (jalur Sub: band di bawah crossover, jalur Mid+High: band di atas crossover) */
fun toneRelevant(c: Int, i: Int): Boolean {
    val fc = Model.xFc
    return if (c == 0) toneHi[i] > fc / 1.19f else toneLo[i] < fc * 1.19f
}

/** Respon EQ jalur c (0 = Mid+High, 1 = SubBass) TANPA crossover: Tone + titik EQ + gain jalur + kalibrasi. */
fun eqDb(c: Int, f: Float, withCal: Boolean = true): Float {
    val par = if (Model.stereo) c else 0
    var s = Model.ch[par].toneDb(f)
    val l = Model.pts[par]
    for (p in l) s += biquadDb(p.type, p.f, p.gain, stdQ(l, p), f)
    s += if (c == 0) Model.vocalDb else Model.subDb
    if (withCal) s += calAt(par, f)
    return s
}

/** Total respon jalur c (dB) = EQ x crossover. Di luar passband = -75 (mati total) berapa pun EQ-nya. */
fun curveDb(c: Int, f: Float, withCal: Boolean = true): Float {
    val m = xMask(c, f)
    if (m < 1e-4f) return -75f
    return (eqDb(c, f, withCal) + 20f * log10(m)).coerceIn(-75f, 75f)
}

/** Kontur Enhance (dB) untuk kanal c pada f Hz. Band Tone yang dimatikan (-100%) kanal itu tidak ikut di-enhance. */
fun enhDb(c: Int, f: Float): Float {
    if (!Model.enhOn) return 0f
    val par = if (Model.stereo) c else 0
    var s = biquadDb(FType.PEAK, 42f, Model.enhSub, 0.9f, f)
    s += biquadDb(FType.PEAK, 85f, Model.enhPunch, 1.3f, f)
    s += biquadDb(FType.PEAK, 280f, Model.enhMud, 1.1f, f)
    s += biquadDb(FType.PEAK, 1000f, Model.enhTak, 1.5f, f)
    s += biquadDb(FType.PEAK, 3200f, Model.enhPres, 1.0f, f)
    s += biquadDb(FType.HIGHSHELF, 9000f, Model.enhAir, 0.7f, f)
    s *= toneAlpha(par, f)
    if (Model.enhSubsonic >= 8f) s += biquadDb(FType.HIGHPASS, Model.enhSubsonic, 0f, 0.7f, f)
    return s
}

fun outGain(c: Int): Float = (Model.pre + Model.gain).coerceIn(-80f, 20f)

/** Aturan kunci: master aktif -> semua bagian terkunci kecuali yang dibuka satu-satu; master mati -> kunci per bagian. */
fun isLocked(key: String) = if (Model.lockAll) Model.unlocked[key] != true else Model.locks[key] == true
fun isOverride(key: String) = Model.lockAll && Model.unlocked[key] == true
fun toggleLock(key: String) {
    if (Model.lockAll) Model.unlocked[key] = Model.unlocked[key] != true
    else Model.locks[key] = Model.locks[key] != true
}
fun setMaster(on: Boolean) { Model.lockAll = on; Model.unlocked.clear() }

/** transparansi Out: 1 bila band Tone aktif, 0 bila Tone -100% (off); transisi halus (gradasi) di batas band */
fun toneAlpha(par: Int, f: Float): Float {
    var a = 0f
    for (i in 0..4) if (Model.ch[par].tone[i] > -99.5f) a += toneW(i, f)
    return a.coerceIn(0f, 1f)
}

fun resetMixer() { Model.vocalDb = 0f; Model.subDb = 0f; Eq.request() }
fun resetToneCh(c: Int) { for (i in 0..4) Model.ch[c].tone[i] = 0f; Model.rev++; Eq.request() }
fun resetLevel() { Model.pre = 0f; Model.gain = 0f; Model.balance = 0f; Eq.request() }
fun resetStereo() { Model.stereo = true; Model.rev++; Eq.request() }
fun resetEnhance() {
    Model.enhOn = false; Model.enhSub = 7f; Model.enhPunch = 4.5f; Model.enhMud = -3.5f; Model.enhTak = 4f; Model.enhPres = 2.5f
    Model.enhAir = 2f; Model.enhSubsonic = 25f; Model.enhDyn = 0.7f; Model.antiClip = true; Model.limCeil = -1f; Eq.request()
}
fun resetTone() { resetLevel(); resetToneCh(0); resetToneCh(1) }
fun setPower(on: Boolean) { Model.power = on; Eq.applyPower(); if (!on) { Gen.stop(); Model.genMode = 0 } }
fun resetXover() { Model.xMode = 0; Model.xFc = 100f; Model.btOnly = true; Model.forceUnmute = false; Model.autoLoud = false; Model.autoMax = 9f; Model.dly = 0f; Model.polMid = false; Model.polSub = false; Model.monoSrc = 0; Model.rev++; Eq.request() }
fun resetGen() { Gen.stop(); Model.genMode = 0; Model.genCh = 2; Model.genF = 0.5f; Model.genLv = -20f }
fun resetCalib() { Cal.reset(); resetGen() }
fun resetRtaStyle() { for (i in 0..2) { Model.cvStyle[i] = RStyle.LINE; Model.cvRes[i] = 0; Model.show[i] = true } }
fun resetFft() {
    Model.fftSize = 8192; Model.fftWin = 0; Model.fftAtk = 0.7f; Model.fftRel = 0.15f
    Model.slope = 0f; Model.peakHold = false; Model.holdDecay = 12f; Engine.applyFft()
}
fun resetCurveLook() {
    val c = intArrayOf(0xFF69F0AE.toInt(), 0xFFFF9100.toInt(), 0xFFFF4081.toInt())
    val c2 = intArrayOf(0xFF00E5FF.toInt(), 0xFFFFEB3B.toInt(), 0xFFE040FB.toInt())
    for (i in 0..2) { Model.cvColor[i] = c[i]; Model.cvColor2[i] = c2[i]; Model.cvGrad[i] = false; Model.cvDash[i] = 0; Model.cvW[i] = 1.6f }
    Model.outByBand = true
}
fun resetEqLine() {
    Model.eqColor[0] = 0xFFFFEB3B.toInt(); Model.eqColor[1] = 0xFF00E5FF.toInt()
    Model.eqDash[0] = 1; Model.eqDash[1] = 0; Model.eqW[0] = 2.5f; Model.eqW[1] = 2.5f
}
fun resetRta() { resetRtaStyle(); resetFft(); resetCurveLook(); resetEqLine() }
fun resetPts() { Model.pts.forEach { it.clear() }; Store.activeName = null; Model.rev++; Eq.request() }
/** Reset master: semua kecuali pengaturan RTA (style/FFT/warna/garis) */
fun resetAll() { resetMixer(); resetTone(); resetStereo(); resetXover(); resetEnhance(); resetCalib(); resetPts(); setPower(true) }
