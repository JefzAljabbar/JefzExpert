package com.jefz.crossover

import android.content.Context
import android.media.AudioManager
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.composed
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.*

// kurva spektrum
val Cin = Color(0xFF69F0AE); val CinR = Color(0xFFE0E0E0)
val Cout = Color(0xFFFF9100); val CoutR = Color(0xFFFF4081)
// garis EQ: L kuning, R biru aqua
val CL = Color(0xFFFFEB3B); val CR = Color(0xFF00E5FF)
val PANEL_W = 380.dp
val TAB_NAMES = listOf("Mixer", "Tone", "Xover", "RTA", "Calib", "Enhance")
private val ACC = Color(0xFF4FC3F7)

@Composable
fun HideBars() {
    val v = LocalView.current
    SideEffect {
        (v.parent as? DialogWindowProvider)?.window?.let { w ->
            WindowCompat.setDecorFitsSystemWindows(w, false)
            WindowInsetsControllerCompat(w, w.decorView).hide(WindowInsetsCompat.Type.systemBars())
        }
    }
}

/** Ketuk dua kali -> onDouble. Dipasang di pass Initial dan TIDAK mengonsumsi event, jadi slider/knob tetap bekerja normal. */
fun Modifier.doubleTap(onDouble: () -> Unit): Modifier = composed {
    val cur by rememberUpdatedState(onDouble)
    pointerInput(Unit) {
        var lastUp = 0L; var lastPos = Offset.Zero
        awaitEachGesture {
            val d = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            var moved = false
            while (true) {
                val e = awaitPointerEvent(PointerEventPass.Initial)
                val c = e.changes.firstOrNull { it.id == d.id } ?: break
                if ((c.position - d.position).getDistance() > viewConfiguration.touchSlop) moved = true
                if (!c.pressed) {
                    if (!moved) {
                        if (c.uptimeMillis - lastUp < 320L && (c.position - lastPos).getDistance() < 56.dp.toPx()) { cur(); lastUp = 0L }
                        else { lastUp = c.uptimeMillis; lastPos = c.position }
                    } else lastUp = 0L
                    break
                }
            }
        }
    }
}

/**
 * Posisi navigasi kontinu: -1 = tertutup, 0..5 = indeks tab, pecahan = sedang bergeser. Mengikuti jari (drag), lepas -> menempel
 * ke posisi terdekat (memperhitungkan kecepatan lempar). Geser kanan dari tab pertama (Mixer) menutup, geser kiri dari tertutup membuka.
 */
class NavState(private val scope: CoroutineScope, private val unit: () -> Float) {
    var pos by mutableFloatStateOf(-1f)
    private var job: Job? = null
    private var start = -1f
    val open get() = pos > -0.98f
    val maxPos = (TAB_NAMES.size - 1).toFloat()
    fun panelPx() = unit() * (pos + 1f).coerceIn(0f, 1f)
    fun begin() { job?.cancel(); start = pos }
    fun drag(dx: Float) { pos = (pos - dx / unit()).coerceIn(-1f, maxPos) }
    /** Lepas jari: cukup geser ~18% lebar halaman, atau lempar ringan (> 250 px/dtk), maka pindah ke halaman berikutnya/sebelumnya. */
    fun end(vx: Float) {
        val s = start.roundToInt()
        var t = if (pos > start) floor(pos + 0.82f).toInt() else if (pos < start) ceil(pos - 0.82f).toInt() else s
        if (vx < -250f && t <= s) t = s + 1          // lempar ke kiri = berikutnya
        if (vx > 250f && t >= s) t = s - 1           // lempar ke kanan = sebelumnya
        goTo(t.coerceIn(s - 1, s + 1).coerceIn(-1, maxPos.toInt()))
    }
    fun goTo(t: Int) {
        job?.cancel()
        job = scope.launch { animate(pos, t.toFloat(), animationSpec = spring(dampingRatio = 0.92f, stiffness = 420f)) { v, _ -> pos = v } }
    }
}

@Composable
fun App(act: MainActivity) {
    MaterialTheme(colorScheme = darkColorScheme(
        primary = ACC, onPrimary = Color(0xFF00344A), primaryContainer = Color(0xFF1B4F6B), onPrimaryContainer = Color.White,
        secondary = ACC, onSecondary = Color(0xFF00344A), secondaryContainer = Color(0xFF1B4F6B), onSecondaryContainer = Color.White,
        tertiary = ACC, surfaceTint = ACC, background = Color.Black, surface = Color(0xFF12171D))) {
        val scope = rememberCoroutineScope()
        val panelPx = with(LocalDensity.current) { PANEL_W.toPx() }
        val nav = remember { NavState(scope) { panelPx } }
        val open = nav.open
        LaunchedEffect(Unit) { while (true) { try { withContext(Dispatchers.Default) { History.tick() } } catch (_: Throwable) {}; delay(400) } }   // riwayat Undo/Redo, di thread latar
        val tick = remember { mutableIntStateOf(0) }
        // gambar ulang RTA ~25x/detik hanya saat aplikasi tampil (dominasi kanal dihitung di thread Engine, bukan di sini)
        LaunchedEffect(Unit) { while (true) { if (Engine.uiVisible) { tick.intValue++; delay(40) } else delay(300) } }
        // simpan semua pengaturan otomatis bila ada perubahan (selain itu juga disimpan di onPause/onStop)
        LaunchedEffect(Unit) { var last = ""; while (true) { delay(1500); try { val j = withContext(Dispatchers.Default) { Store.styleJson() }; if (j != last) { last = j; Store.saveStyle(j) } } catch (_: Throwable) {} } }
        val panelMod = remember { Modifier.wrapContentWidth(Alignment.Start, unbounded = true).width(PANEL_W) }
        val pw = PANEL_W * (nav.pos + 1f).coerceIn(0f, 1f)          // lebar panel mengikuti jari saat dibuka/ditutup
        CompositionLocalProvider(LocalTextStyle provides LocalTextStyle.current.copy(textAlign = TextAlign.Center)) {
        // geser dari area panel (stasioner = delta akurat): tab / buka-tutup mengikuti jari. Slider/scroll yang mengambil gesture tidak terganggu.
        val panelSwipe = Modifier.pointerInput(Unit) {
            val vt = VelocityTracker()
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                if (down.position.x < size.width - nav.panelPx()) return@awaitEachGesture
                vt.resetTracking(); vt.addPosition(down.uptimeMillis, down.position)
                var drag = false; var total = 0f
                while (true) {
                    val e = awaitPointerEvent()
                    val c = e.changes.firstOrNull { it.id == down.id } ?: break
                    if (!c.pressed) { if (drag) nav.end(vt.calculateVelocity().x); break }
                    if (c.isConsumed && !drag) break
                    val dx = c.position.x - c.previousPosition.x
                    vt.addPosition(c.uptimeMillis, c.position)
                    if (!drag) {
                        total += dx
                        if (abs(total) > viewConfiguration.touchSlop) { drag = true; nav.begin(); nav.drag(total); c.consume() }
                    } else { nav.drag(dx); c.consume() }
                }
            }
        }
        Surface(Modifier.fillMaxSize().then(panelSwipe), color = Color.Black, contentColor = Color.White) {
            Row(Modifier.fillMaxSize()) {
                MediaStrip()                                              // navigasi kiri: kontrol musik (YouTube dll)
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    RtaView(tick, act, nav)
                }
                Box(Modifier.width(pw).fillMaxHeight().clipToBounds()) {
                    Panel(tick, panelMod, nav)         // panel tertutup tidak ikut digambar ulang tiap tick
                }
            }
        }
        }
    }
}

// ---------------------------------------------------------------- RTA

class VS {
    val xa = 0f; val xb = 1f; val yMin = -150f; val yMax = 0f      // tampilan tetap, tanpa zoom
    var sel by mutableStateOf<EqPoint?>(null); var selCh = 0
    var menu by mutableStateOf<EqPoint?>(null); var menuCh = 0
    var eqKey = 0                                   // cache kurva garis EQ (dihitung ulang hanya bila ada perubahan)
    val eqV = arrayOf(FloatArray(0), FloatArray(0))
}

private val TOT = ln(1f + FMAX / 50f)
private fun VS.px(f: Float, W: Float) = (ln(1f + f / 50f) / TOT - xa) / (xb - xa) * W
private fun VS.fAt(x: Float, W: Float) = 50f * (exp((xa + x / W * (xb - xa)) * TOT) - 1f)
private fun VS.py(db: Float, H: Float) = (yMax - db) / (yMax - yMin) * H
private fun chans() = if (Model.stereo) listOf(0, 1) else listOf(0)
private fun baseDb(c: Int) = -75f
private fun lineY(vs: VS, c: Int, f: Float, H: Float) = vs.py(baseDb(c) + curveDb(c, f), H)

private fun cands(vs: VS, pos: Offset, W: Float, H: Float, r: Float): List<Triple<Float, Int, EqPoint>> {
    val l = ArrayList<Triple<Float, Int, EqPoint>>()
    for (c in chans()) for (p in Model.pts[c]) {
        val d = (Offset(vs.px(p.f, W), lineY(vs, c, p.f, H)) - pos).getDistance()
        if (d < r) l.add(Triple(d, c, p))
    }
    l.sortBy { it.first }; return l
}

private fun touched() { Model.rev++; Eq.request() }

private suspend fun PointerInputScope.gestures(vs: VS, nav: NavState) {
    val slop = viewConfiguration.touchSlop
    var lastT = 0L; var lastPos = Offset.Zero

    fun onTap(pos: Offset, t: Long, W: Float, H: Float) {
        val locked = isLocked("pts")
        val dbl = t - lastT < 300 && (pos - lastPos).getDistance() < 40.dp.toPx()
        lastT = t; lastPos = pos
        if (dbl && !locked) {                                    // double tap di garis -> tambah titik
            val f = vs.fAt(pos.x, W)
            var best = 0; var bd: Float
            if (!Model.stereo) bd = abs(lineY(vs, 0, f, H) - pos.y)
            else {
                val yl = lineY(vs, 0, f, H); val yr = lineY(vs, 1, f, H)
                val dl = abs(yl - pos.y); val dr = abs(yr - pos.y)
                bd = min(dl, dr)
                best = if (abs(dl - dr) < 8.dp.toPx()) { if (pos.y < yl) 0 else 1 } else if (dl < dr) 0 else 1
            }
            if (bd < 44.dp.toPx()) {
                val p = EqPoint(f.coerceIn(10f, FMAX - 100f))
                Model.pts[best].add(p); Model.pts[best].sortBy { it.f }
                vs.sel = p; vs.selCh = best; touched()
            }
            lastT = 0; return
        }
        vs.sel = null                                            // tap di luar -> keluar mode titik
    }

    awaitEachGesture {
        val W = size.width.toFloat(); val H = size.height.toFloat()
        val down = awaitFirstDown(requireUnconsumed = false)
        val start = down.position
        val locked = isLocked("pts")
        val s0 = vs.sel
        if (locked || (s0 != null && !Model.pts[vs.selCh.coerceIn(0, 1)].contains(s0))) vs.sel = null
        var moved = false
        var navMode = false; var opened = false
        var allowMove = true                                     // titik baru dipilih lewat klik tidak langsung bisa digeser
        val vt = VelocityTracker()
        val list = if (locked) emptyList() else cands(vs, start, W, H, 30.dp.toPx())
        val tie = 4.dp.toPx()
        val hit: Pair<Int, EqPoint>? = if (list.isEmpty()) null else {
            val sel = list.firstOrNull { it.first - list[0].first < tie && it.third === vs.sel }
            val b = sel ?: list[0]; b.second to b.third
        }
        val hitDown = hit != null
        if (hit != null) {                                       // sentuh titik -> langsung terpilih & langsung bisa digeser
            val wasSel = hit.second === vs.sel
            vs.sel = hit.second; vs.selCh = hit.first
            if (!wasSel) allowMove = false                       // klik sekali dulu untuk memilih; baru gesekan berikutnya menggeser titik
            if (wasSel) {
                // tahan menu hanya jika jari DIAM (tidak bergerak) selama 700 ms; gerak sedikit saja = geser titik
                val r = withTimeoutOrNull(700L) {
                    var res = "move"
                    while (true) {
                        val ev = awaitPointerEvent()
                        val c = ev.changes.firstOrNull { it.id == down.id }
                        if (c == null || !c.pressed) { res = "up"; break }
                        if ((c.position - start).getDistance() > slop) { res = "move"; break }
                    }
                    res
                }
                if (r == null) {
                    vs.menu = hit.second; vs.menuCh = hit.first
                    waitForUpOrCancellation(); return@awaitEachGesture
                }
                if (r == "up") {
                    val ties = list.filter { it.first - list[0].first < tie }       // tap ulang pada titik bertumpuk -> ganti titik
                    if (ties.size > 1) {
                        val i = ties.indexOfFirst { it.third === vs.sel }
                        val n = ties[(i + 1) % ties.size]; vs.sel = n.third; vs.selCh = n.second
                    }
                    return@awaitEachGesture
                }
                moved = true
            }
        }
        while (true) {
            val ev = awaitPointerEvent()
            val ps = ev.changes.filter { it.pressed }
            if (ps.isEmpty()) break
            if (ps.size >= 2) {
                moved = true
                val z = ev.calculateZoom()
                val s = vs.sel
                if (s != null && !locked) { s.q = (s.q - ln(z) * 8f).coerceIn(-10f, 10f); touched() }   // zoom in -> Q turun
                ev.changes.forEach { it.consume() }
            } else {
                val c = ps[0]; var d = c.position - c.previousPosition
                if (!moved && (c.position - start).getDistance() > slop) {
                    moved = true; val t = c.position - start
                    navMode = vs.sel == null && abs(t.x) > abs(t.y)
                    d = t                                        // kejar jarak yang sudah ditempuh agar titik tidak tertinggal
                }
                if (moved) {
                    val s = vs.sel
                    if (navMode) {                               // tidak ada titik terpilih -> geser = buka/tutup navigasi
                        if (!opened) { opened = true; nav.begin(); vt.resetTracking() }
                        vt.addPosition(c.uptimeMillis, c.position)
                        nav.drag(d.x)
                    } else if (s != null && !locked && allowMove) {
                        s.f = vs.fAt(vs.px(s.f, W) + d.x, W).coerceIn(10f, FMAX - 100f)
                        s.gain = (s.gain - d.y / (H / (vs.yMax - vs.yMin))).coerceIn(-75f, 75f)   // bebas sampai 0 / -150 dB
                        Model.pts[vs.selCh].sortBy { it.f }; touched()
                    }
                    c.consume()
                }
            }
        }
        if (opened) nav.end(vt.calculateVelocity().x)
        if (!moved && !hitDown) onTap(start, down.uptimeMillis, W, H)
    }
}

private fun niceStep(r: Float): Float {
    val p = 10f.pow(floor(log10(r))); val m = r / p
    return p * (if (m < 1.5f) 1f else if (m < 3.5f) 2f else if (m < 7.5f) 5f else 10f)
}

private fun DrawScope.lbl(tm: TextMeasurer, s: String, o: Offset, st: TextStyle, wEst: Float = 44f) {
    val x = o.x.coerceIn(0f, max(0f, size.width - wEst)); val y = o.y.coerceIn(0f, max(0f, size.height - 20f))
    drawText(tm, s, Offset(x, y), st, softWrap = false)
}

private fun cumPower(spec: FloatArray): DoubleArray {
    val c = DoubleArray(spec.size + 1)
    for (i in spec.indices) c[i + 1] = c[i] + exp(spec[i].toDouble() * 0.2302585093)
    return c
}

private fun dashEffect(dash: Int, wp: Float): PathEffect? = when (dash) {
    1 -> PathEffect.dashPathEffect(floatArrayOf(wp * 5f, wp * 3f))
    2 -> PathEffect.dashPathEffect(floatArrayOf(0.1f, wp * 2.5f))
    else -> null
}

/** transparansi per kurva menurut band Tone: 0 = In (mono: aktif bila salah satu kanal aktif), 1 = Out L, 2 = Out R */
private fun bandAlpha(ci: Int, f: Float): Float =
    if (!Model.stereo) toneAlpha(0, f) else if (ci == 0) max(toneAlpha(0, f), toneAlpha(1, f)) else toneAlpha(ci - 1, f)

/** Gradasi horizontal satu warna kanal; alpha mengikuti knob Tone (band OFF -> transparan, transisi halus) */
private fun alphaBrush(vs: VS, W: Float, ci: Int, base: Color): Brush {
    val n = 64
    val st = Array(n + 1) { i -> val x = W * i / n; (x / W) to base.copy(alpha = bandAlpha(ci, vs.fAt(x, W).coerceAtLeast(1f))) }
    return Brush.horizontalGradient(*st, startX = 0f, endX = W)
}

// ---- warna SOLID menurut tinggi (dipakai Peak meter): putih -> biru muda -> biru -> ungu -> merah -> merah gelap (halus, 256 tingkat)
private val HSTOPS = floatArrayOf(0f, 0.10f, 0.22f, 0.34f, 0.46f, 0.56f, 0.66f, 0.76f, 0.86f, 1f)
private val HCOLS = longArrayOf(0xFFFFFFFF, 0xFFE1F0FF, 0xFFA8D4FF, 0xFF5CA8FF, 0xFF2979FF,
    0xFF2B3FE0, 0xFF7A2BC8, 0xFFC2185B, 0xFFE61919, 0xFF7F0000)
private val HLUT: Array<Color> = Array(256) { i ->
    val t = i / 255f
    var k = 0
    while (k < HSTOPS.size - 2 && t > HSTOPS[k + 1]) k++
    val fr = ((t - HSTOPS[k]) / (HSTOPS[k + 1] - HSTOPS[k])).coerceIn(0f, 1f)
    lerp(Color(HCOLS[k]), Color(HCOLS[k + 1]), fr)
}
fun heightColorT(t: Float): Color = HLUT[(t.coerceIn(0f, 1f) * 255f).toInt()]

/** Satu kurva spektrum: style (Line/Area/Gradient/Bars/Step/Dots/Sticks), resolusi (FFT / 1/N oktaf), warna, jenis garis, tebal. */
private fun DrawScope.drawSpec(vs: VS, spec: FloatArray, ci: Int, hold: Boolean) {
    val W = size.width; val H = size.height
    val st = if (hold) RStyle.LINE else Model.cvStyle[ci]
    val res = Model.cvRes[ci]
    val octN = if (st == RStyle.BARS) (if (res == 0) 3 else res) else res
    val binHz = Engine.SR / (2f * (spec.size - 1))
    val cum = if (octN > 0) cumPower(spec) else null
    val slope = Model.slope
    val nyq = Engine.SR / 2f
    val col = Color(Model.cvColor[ci]); val col2 = Color(Model.cvColor2[ci]); val gradOn = Model.cvGrad[ci]
    val byBand = Model.outByBand                      // In & Out sama-sama transparan di band Tone yang OFF
        val wp = Model.cvW[ci].dp.toPx() * (if (hold) 0.6f else 1f)
    val dash = Model.cvDash[ci]
    val pe = dashEffect(dash, wp)
    val lineStroke = Stroke(wp, cap = if (dash == 2) StrokeCap.Round else StrokeCap.Butt, pathEffect = pe)
    val lineBrush: Brush = when {
        byBand -> alphaBrush(vs, W, ci, col)
        gradOn -> Brush.verticalGradient(listOf(col2, col), 0f, H)
        else -> SolidColor(col)
    }
    fun colAt(f: Float, y: Float): Color = when {
        byBand -> col.copy(alpha = bandAlpha(ci, f))
        gradOn -> lerp(col, col2, (1f - y / H).coerceIn(0f, 1f))
        else -> col
    }
    fun comp(f: Float) = slope * log2(max(f, 20f) / 1000f)
    fun interp(f0: Float, f1: Float): Float {
        val c = (f0 + f1) / 2f / binHz; val ia = c.toInt().coerceIn(0, spec.size - 2)
        val fr = (c - ia).coerceIn(0f, 1f); return spec[ia] * (1 - fr) + spec[ia + 1] * fr
    }
    fun level(f0: Float, f1: Float): Float {
        if (f1 - f0 < binHz) return interp(f0, f1)
        if (cum == null) {
            val b0 = (f0 / binHz).toInt().coerceIn(0, spec.size - 1); val b1 = (f1 / binHz).toInt().coerceIn(b0, spec.size - 1)
            var m = -200f; for (b in b0..b1) if (spec[b] > m) m = spec[b]; return m
        }
        val a = (f0 / binHz).roundToInt().coerceIn(0, spec.size - 1); val b = (f1 / binHz).roundToInt().coerceIn(a, spec.size - 1)
        return (10.0 * log10((cum[b + 1] - cum[a]) / (b - a + 1) + 1e-18)).toFloat()
    }
    if (st == RStyle.BARS) {
        val half = 2f.pow(1f / (2f * octN))
        var k = floor(octN * log2(20f / 1000f)).toInt()
        while (true) {
            val fc = 1000f * 2f.pow(k.toFloat() / octN); val lo = fc / half; val hi = fc * half
            if (lo >= nyq) break
            val x0 = vs.px(lo, W); val x1 = vs.px(hi, W)
            if (x1 >= 0f && x0 <= W) {
                val y = vs.py(level(lo, min(hi, nyq)) + comp(fc), H).coerceIn(0f, H)
                val bc = colAt(fc, y); drawRect(bc.copy(alpha = bc.alpha * 0.55f), Offset(x0 + 0.5f, y), Size(max(1f, x1 - x0 - 1f), H - y))
            }
            k++
        }
        return
    }
    val stepPx = if (st == RStyle.DOTS || st == RStyle.STICKS) 5f else 3f
    val path = Path(); var first = true; var x = 0f; var lastY = 0f; var firstX = 0f; var lastX = 0f
    while (x <= W) {
        val f0 = vs.fAt(x, W); val f1 = vs.fAt(x + stepPx, W)
        if (f0 > nyq) break
        val fc = sqrt(max(f0, 1f) * max(f1, 1f))
        var lo = f0; var hi = f1
        if (octN > 0) { val h = 2f.pow(1f / (2f * octN)); lo = min(f0, fc / h); hi = max(f1, fc * h) }
        val y = vs.py(level(lo, min(hi, nyq)) + comp(fc), H).coerceIn(-50f, H + 50f)
        when (st) {
            RStyle.DOTS -> drawCircle(colAt(fc, y), max(1.2.dp.toPx(), wp * 0.8f), Offset(x, y))
            RStyle.STICKS -> { val sc = colAt(fc, y); drawLine(sc.copy(alpha = sc.alpha * 0.85f), Offset(x, H), Offset(x, y), max(1.dp.toPx(), wp * 1.3f)) }
            RStyle.STEP -> if (first) path.moveTo(x, y) else { path.lineTo(x, lastY); path.lineTo(x, y) }
            else -> if (first) path.moveTo(x, y) else path.lineTo(x, y)
        }
        if (first) firstX = x
        first = false; lastY = y; lastX = x; x += stepPx
    }
    if (first) return
    val a = if (hold) 0.55f else 1f
    when (st) {
        RStyle.DOTS, RStyle.STICKS -> {}
        RStyle.AREA, RStyle.GRADIENT -> {
            val fill = Path(); fill.addPath(path); fill.lineTo(lastX, H); fill.lineTo(firstX, H); fill.close()
            if (byBand) drawPath(fill, lineBrush, alpha = if (st == RStyle.AREA) 0.25f else 0.35f)
            else if (st == RStyle.AREA) drawPath(fill, if (gradOn) Brush.verticalGradient(listOf(col2.copy(alpha = 0.5f), col.copy(alpha = 0.05f)), 0f, H) else SolidColor(col.copy(alpha = 0.25f)))
            else drawPath(fill, Brush.verticalGradient(listOf((if (gradOn) col2 else col).copy(alpha = 0.7f), col.copy(alpha = 0.02f)), 0f, H))
            drawPath(path, lineBrush, alpha = a, style = lineStroke)
        }
        else -> drawPath(path, lineBrush, alpha = a, style = lineStroke)
    }
}

private fun fmtF(f: Float): String =
    if (f >= 1000f) { val k = f / 1000f; (if (abs(k - k.roundToInt()) < 0.05f) k.roundToInt().toString() else "%.1f".format(k)) + "k" }
    else "${f.roundToInt()}"

private val FLINES = listOf(0f, 20f, 50f, 100f, 200f, 500f, 1000f, 2000f, 5000f, 10000f, 20000f, 25000f)
private val CLIPCOL = Color(0xFFFF1744)

private fun DrawScope.drawAll(vs: VS, tm: TextMeasurer, tick: Int) {
    if (tick < 0) return
    val W = size.width; val H = size.height
    val grid = Color(0x33FFFFFF); val lab = TextStyle(color = Color(0xCCFFFFFF), fontSize = 10.sp)
    drawRect(Color(0xFF0B0F14))
    val step = niceStep((vs.yMax - vs.yMin) / 8f)
    val dbs = ArrayList<Float>()
    var d = ceil(vs.yMin / step) * step
    while (d <= vs.yMax + 0.01f) {
        dbs.add(d); val y = vs.py(d, H)
        drawLine(if (d == 0f) Color(0x77FFFFFF) else grid, Offset(0f, y), Offset(W, y)); d += step
    }
    for (f in FLINES) { val x = vs.px(f, W); if (x in 0f..W) drawLine(grid, Offset(x, 0f), Offset(x, H)) }
    val ans = listOf(Engine.inAn, Engine.outAn[0], Engine.outAn[1])      // In (mono), Out L, Out R
    for (i in 0..2) if (Model.show[i]) {
        drawSpec(vs, ans[i].spec, i, false)
        if (Model.peakHold) drawSpec(vs, ans[i].hold, i, true)
    }
    var selInfo: Pair<EqPoint, Offset>? = null
    // kurva garis EQ di-cache: dihitung ulang hanya bila ada yang berubah (hemat CPU)
    val nx = (W / 4f).toInt() + 1
    val key = java.util.Objects.hash(Model.rev, Model.xFc, Model.vocalDb, Model.subDb, Model.power, W)
    if (key != vs.eqKey || vs.eqV[0].size != nx) {
        for (c in 0..1) { val arr = FloatArray(nx); for (i in 0 until nx) arr[i] = curveDb(c, vs.fAt(i * 4f, W)); vs.eqV[c] = arr }
        vs.eqKey = key
    }
    for (c in (if (Model.stereo) listOf(1, 0) else listOf(0))) {       // R dulu, L di atas (ditumpuk)
        val col = Color(Model.eqColor[c]); val ewp = Model.eqW[c].dp.toPx(); val edash = Model.eqDash[c]
        val by = vs.py(baseDb(c), H)
        drawLine(col.copy(alpha = 0.25f), Offset(0f, by), Offset(W, by), 1.dp.toPx())
        val path = Path(); val cp = Path(); var inRun = false
        val ev = vs.eqV[c]
        for (i in 0 until nx) {
            val x = i * 4f; val v = ev[i]; val y = vs.py(baseDb(c) + v, H)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            if (v > CLIP_HI || (v < CLIP_LO && v > -74.5f)) { if (!inRun) { cp.moveTo(x, y); inRun = true } else cp.lineTo(x, y) } else inRun = false
        }
        drawPath(path, col, style = Stroke(ewp, cap = if (edash == 2) StrokeCap.Round else StrokeCap.Butt, pathEffect = dashEffect(edash, ewp)))
        drawPath(cp, CLIPCOL, style = Stroke(ewp + 1.dp.toPx(), cap = StrokeCap.Round))                 // melewati batas clipping -> merah
        for (p in Model.pts[c]) {
            val v = curveDb(c, p.f)
            val pos = Offset(vs.px(p.f, W), vs.py(baseDb(c) + v, H))
            val pc = if (v > CLIP_HI || v < CLIP_LO) CLIPCOL else col
            val isSel = p === vs.sel
            drawLine(pc.copy(alpha = if (isSel) 0.95f else 0.6f), Offset(pos.x, 0f), Offset(pos.x, H), 1.5.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f)))
            lbl(tm, fmtF(p.f) + "Hz", Offset(pos.x + 3f, H - 38.dp.toPx()), TextStyle(color = pc, fontSize = 11.sp), 60f)
            drawCircle(pc, if (isSel) 11.dp.toPx() else 8.dp.toPx(), pos)
            if (isSel) { drawCircle(Color.White, 14.dp.toPx(), pos, style = Stroke(2.dp.toPx())); selInfo = p to pos }
        }
    }
    drawRect(Color(0xCC0B0F14), Offset(0f, H - 18.dp.toPx()), Size(W, 18.dp.toPx()))
    for (f in FLINES) { val x = vs.px(f, W); if (x in 0f..W) lbl(tm, fmtF(f), Offset(x + 2f, H - 16.dp.toPx()), lab) }
    for (v in dbs) lbl(tm, "${v.toInt()} dB", Offset(2f, vs.py(v, H) - 12f), lab, 50f)
    selInfo?.let { (p, pos) ->
        lbl(tm, "${p.f.toInt()} Hz  ${"%.1f".format(p.gain)} dB  Q ${"%.1f".format(p.q)}  [${p.type.label}]",
            Offset(pos.x - 80.dp.toPx(), pos.y - 34.dp.toPx()), TextStyle(color = Color.White, fontSize = 11.sp), 230f)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RtaView(tick: IntState, act: MainActivity, nav: NavState) {
    val vs = remember { VS() }
    val tm = rememberTextMeasurer()
    var picker by remember { mutableStateOf(false) }
    var presetDlg by remember { mutableStateOf(false) }
    var clearDlg by remember { mutableStateOf(false) }
    var delPoint by remember { mutableStateOf<EqPoint?>(null) }
    val ptsLocked = isLocked("pts"); val ptsOv = isOverride("pts")
    Box(Modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize().pointerInput(Unit) { gestures(vs, nav) }) { drawAll(vs, tm, tick.intValue + Model.rev) }      // tick dibaca di fase gambar saja -> tidak memicu recomposition 25x/detik
        // tombol di sisi kanan; ikut bergeser/menyesuaikan saat navigasi tampil
        FlowRow(Modifier.align(Alignment.TopEnd).fillMaxWidth().padding(6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            PBtn(if (Model.running) "■ Stop" else "▶ Start", active = Model.running) { if (Model.running) act.stopAll() else act.startAll() }
            PBtn(if (Model.power) "⏻ ON" else "⏻ OFF", active = Model.power) { setPower(!Model.power) }               // OFF = bypass total (EQ, limiter, FX, analisis)
            PBtn("X: " + X_NAMES[Model.xMode.coerceIn(0, 4)], active = Model.xMode != 3) { if (!isLocked("xover")) Model.xMode = (Model.xMode + 1) % X_NAMES.size }
            PBtn(if (ptsLocked) "🔒" else "🔓", dim = ptsOv) { toggleLock("pts") }
            PBtn("↶", dim = ptsLocked || !History.can("pts", -1)) { if (!isLocked("pts")) History.move("pts", -1) }
            PBtn("↷", dim = ptsLocked || !History.can("pts", 1)) { if (!isLocked("pts")) History.move("pts", 1) }
            PBtn("↺", dim = ptsLocked) { if (!isLocked("pts")) clearDlg = true }
            PBtn("Preset") { presetDlg = true }
            PBtn("In: ${Model.selName}") { picker = true }
        }
    }
    if (picker) AppPicker { picker = false }
    if (presetDlg) PresetDialog { presetDlg = false }
    if (clearDlg) AlertDialog(onDismissRequest = { clearDlg = false },
        title = { Text("Hapus semua titik EQ?") }, text = { HideBars(); Text("Titik di kanal L dan R akan dihapus.") },
        confirmButton = { TextButton({ resetPts(); vs.sel = null; clearDlg = false }) { Text("Hapus") } },
        dismissButton = { TextButton({ clearDlg = false }) { Text("Batal") } })
    vs.menu?.let { p ->
        AlertDialog(onDismissRequest = { vs.menu = null },
            title = { Text("${p.f.toInt()} Hz") },
            text = { HideBars(); Row { FType.values().toList().chunked(3).forEach { col -> Column { col.forEach { t ->
                TextButton({ p.type = t; touched() }) { Text((if (p.type == t) "● " else "") + t.label, fontSize = 13.sp) } } } } } },
            confirmButton = { TextButton({ delPoint = p; vs.menu = null }) { Text("Delete") } },
            dismissButton = { TextButton({ vs.menu = null }) { Text("Close") } })
    }
    delPoint?.let { p ->
        AlertDialog(onDismissRequest = { delPoint = null },
            title = { Text("Hapus titik ${p.f.toInt()} Hz?") }, text = { HideBars(); Text("Titik EQ ini akan dihapus.") },
            confirmButton = { TextButton({ for (c in 0..1) Model.pts[c].remove(p); if (vs.sel === p) vs.sel = null; delPoint = null; touched() }) { Text("Hapus") } },
            dismissButton = { TextButton({ delPoint = null }) { Text("Batal") } })
    }
}

@Composable
fun PBtn(text: String, active: Boolean = false, dim: Boolean = false, onClick: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    Box(Modifier.height(32.dp).alpha(if (dim) 0.55f else 1f).background(Color(0xEE12171D), shape)
        .border(1.dp, if (active) ACC else Color(0x554FC3F7), shape).clickable { onClick() }.padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center) {
        Text(text, fontSize = 13.sp, color = if (active) ACC else Color.White, maxLines = 1, textAlign = TextAlign.Center)
    }
}

@Composable
fun PresetDialog(onDismiss: () -> Unit) {
    val act = LocalContext.current as? MainActivity
    var name by remember { mutableStateOf("Preset ${Store.presets.size + 1}") }
    var del by remember { mutableStateOf<Preset?>(null) }
    val locked = isLocked("pts")
    val list = Store.presets.toList(); val msg = Store.msg
    val maxH = (LocalConfiguration.current.screenHeightDp * 0.5f).dp
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text("Preset (semua pengaturan)") },
        confirmButton = { TextButton(onDismiss) { Text("Close") } },
        text = {
            HideBars()
            // seluruh isi (form + daftar preset) ada di satu LazyColumn: bisa di-scroll berapa pun jumlah preset
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = maxH)) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Nama preset") }, modifier = Modifier.weight(1f))
                        Spacer(Modifier.width(6.dp))
                        Button({ Store.addPreset(name.ifBlank { "Preset ${Store.presets.size + 1}" }); name = "Preset ${Store.presets.size + 1}" },
                            contentPadding = PaddingValues(horizontal = 12.dp)) { Text("Simpan") }
                    }
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 4.dp)) {
                        OutlinedButton({ act?.importPreset() }, contentPadding = PaddingValues(horizontal = 10.dp)) { Text("Import", fontSize = 12.sp) }
                        OutlinedButton({ if (Store.presets.isNotEmpty()) act?.exportPreset("JefzRTA_semua_preset", Store.exportJson(Store.presets.toList())) },
                            contentPadding = PaddingValues(horizontal = 10.dp)) { Text("Export semua", fontSize = 12.sp) }
                    }
                }
                if (msg.isNotEmpty()) item { Text(msg, fontSize = 11.sp, color = ACC) }
                if (locked) item { Text("Titik EQ terkunci - Load dinonaktifkan.", fontSize = 11.sp, color = Color.Gray) }
                if (list.isEmpty()) item { Text("Belum ada preset.", fontSize = 12.sp, color = Color.Gray) }
                items(list, key = { it.name }) { p ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("${p.name}  (${p.l.size}/${p.r.size})", fontSize = 12.sp, modifier = Modifier.weight(1f), maxLines = 1)
                        TextButton({ if (!isLocked("pts")) Store.applyPreset(p) }, enabled = !locked, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("Load", fontSize = 12.sp) }
                        TextButton({ act?.exportPreset(p.name, Store.exportJson(listOf(p))) }, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("Export", fontSize = 12.sp) }
                        TextButton({ del = p }, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("🗑", fontSize = 14.sp) }
                    }
                }
            }
        })
    del?.let { p ->
        AlertDialog(onDismissRequest = { del = null },
            title = { Text("Hapus preset?") }, text = { HideBars(); Text("Preset '${p.name}' akan dihapus permanen.") },
            confirmButton = { TextButton({ Store.deletePreset(p); del = null }) { Text("Hapus") } },
            dismissButton = { TextButton({ del = null }) { Text("Batal") } })
    }
}

@Composable
fun AppPicker(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val apps = remember {
        val pm = ctx.packageManager
        pm.getInstalledApplications(0).filter { pm.getLaunchIntentForPackage(it.packageName) != null }
            .map { Triple(pm.getApplicationLabel(it).toString(), it.uid, it.packageName) }.sortedBy { it.first.lowercase() }
    }
    fun pick(uid: Int, name: String, pkg: String) { Model.selUid = uid; Model.selName = name; Model.selPkg = pkg; if (Model.running) Engine.restartIn(); onDismiss() }
    AlertDialog(onDismissRequest = onDismiss, confirmButton = {}, dismissButton = { TextButton(onDismiss) { Text("Close") } },
        title = { Text("Sumber In (internal audio)") },
        text = { HideBars(); LazyColumn(Modifier.heightIn(max = 220.dp)) {
            item { TextButton({ pick(-1, "All apps", "") }) { Text("All apps") } }
            items(apps) { a -> TextButton({ pick(a.second, a.first, a.third) }) { Text(a.first, maxLines = 1) } }
        } })
}

// ---------------------------------------------------------------- PANEL


private val ACC_DARK = Color(0xFF2B6A8A)

@Composable
fun LockBtn(locked: Boolean, dim: Boolean, onClick: () -> Unit) {
    Text(if (locked) "🔒" else "🔓", Modifier.alpha(if (dim) 0.5f else 1f).clickable { onClick() }.padding(horizontal = 6.dp, vertical = 2.dp), fontSize = 15.sp)
}
@Composable
fun ResetBtn(enabled: Boolean = true, onClick: () -> Unit) {
    Text("↺", Modifier.clickable { onClick() }.padding(horizontal = 6.dp, vertical = 2.dp), fontSize = 17.sp,
        color = if (enabled) ACC else Color.DarkGray)
}
/** Judul bagian + kunci + reset untuk seluruh bagian itu, dengan garis pembatas tipis di atasnya. */
/** Undo / Redo untuk satu bagian (key) atau master (key = null). */
@Composable
fun HistBtn(redo: Boolean, key: String?, locked: Boolean = false) {
    val ok = !locked && History.can(key, if (redo) 1 else -1)
    Text(if (redo) "↷" else "↶", Modifier.clickable(enabled = ok) { History.move(key, if (redo) 1 else -1) }.padding(horizontal = 5.dp, vertical = 2.dp),
        fontSize = 17.sp, color = if (ok) Color.White else Color(0x55FFFFFF))
}

@Composable
fun SecHdr(title: String, key: String, onReset: () -> Unit) {
    val locked = isLocked(key); val ov = isOverride(key)
    var ask by remember { mutableStateOf(false) }
    HorizontalDivider(Modifier.padding(top = 8.dp), thickness = 0.5.dp, color = Color(0x4D4FC3F7))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        LockBtn(locked, ov) { toggleLock(key) }
        Text(title, fontSize = 13.sp, color = if (ov) ACC_DARK else ACC, modifier = Modifier.weight(1f, fill = false).padding(horizontal = 4.dp),
            maxLines = 1, textAlign = TextAlign.Center)
        if (History.has(key)) { HistBtn(false, key, locked); HistBtn(true, key, locked) }
        ResetBtn(!locked) { if (!isLocked(key)) ask = true }
    }
    if (ask) AlertDialog(onDismissRequest = { ask = false },
        title = { Text("Reset $title?") }, text = { HideBars(); Text("Pengaturan bagian ini dikembalikan ke nilai awal.") },
        confirmButton = { TextButton({ ask = false; if (!isLocked(key)) onReset() }) { Text("Reset") } },
        dismissButton = { TextButton({ ask = false }) { Text("Batal") } })
}

@Composable
fun Panel(tick: IntState, modifier: Modifier, nav: NavState) {
    var confirm by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    val sel = nav.pos.roundToInt().coerceIn(0, TAB_NAMES.size - 1)
    Column(modifier.fillMaxHeight().background(Color(0xFF12171D))) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            TAB_NAMES.forEachIndexed { i, t ->       // enam tombol sama lebar
                TextButton({ nav.goTo(i) }, Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 2.dp)) {
                    Text(t, fontSize = 12.sp, maxLines = 1, textAlign = TextAlign.Center, color = if (sel == i) Color.White else Color.Gray) } }
        }
        Canvas(Modifier.fillMaxWidth().height(2.dp)) {                  // garis penanda tab ikut bergeser mengikuti jari
            val w = size.width / TAB_NAMES.size
            drawRect(ACC, Offset(nav.pos.coerceIn(0f, nav.maxPos) * w, 0f), Size(w, size.height))
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            LockBtn(Model.lockAll, false) { setMaster(!Model.lockAll) }
            Text("MASTER", fontSize = 12.sp, color = Color.White, textAlign = TextAlign.Center)
            HistBtn(false, null, Model.lockAll); HistBtn(true, null, Model.lockAll)
            ResetBtn(!Model.lockAll) { if (!Model.lockAll) confirm = true }
            if (Model.lockAll) Text("· buka kunci per bagian", fontSize = 10.sp, color = Color.Gray, textAlign = TextAlign.Center)
        }
        Box(Modifier.weight(1f).fillMaxWidth().clipToBounds().padding(8.dp)) {
            // dua halaman bersebelahan bergeser bersama jari (pager); key = state halaman ikut terbawa saat berganti urutan
            val p = nav.pos.coerceIn(0f, nav.maxPos); val i0 = floor(p).toInt(); val fr = p - i0
            val idx = if (fr > 0.001f && i0 < TAB_NAMES.size - 1) listOf(i0, i0 + 1) else listOf(i0)
            for (i in idx) key(i) {
                Box(Modifier.fillMaxSize().graphicsLayer { translationX = (i - p) * size.width }) {
                    when (i) { 0 -> MixTab(tick, nav.open); 1 -> ToneTab(); 2 -> XoverTab(); 3 -> RtaTab(); 4 -> CalTab(); else -> EnhanceTab() }
                }
            }
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false },
        title = { Text("Reset semua?") },
        text = { HideBars(); Text("Mixer, Tone, Crossover, kalibrasi dan titik EQ dikembalikan ke awal. Pengaturan RTA (style, FFT, warna, garis) tidak ikut direset.") },
        confirmButton = { TextButton({ resetAll(); confirm = false }) { Text("Reset") } },
        dismissButton = { TextButton({ confirm = false }) { Text("Batal") } })
}

@Composable
fun VSlider(v: Float, min: Float, max: Float, locked: Boolean, onChange: (Float) -> Unit, mod: Modifier, def: Float? = null) {
    val oc by rememberUpdatedState(onChange); val lkd by rememberUpdatedState(locked)
    Canvas(mod.doubleTap { if (!lkd && def != null) oc(def) }.pointerInput(Unit) {
        awaitEachGesture {
            fun upd(y: Float) { if (!lkd) oc(min + (1f - (y / size.height).coerceIn(0f, 1f)) * (max - min)) }
            val d = awaitFirstDown(); upd(d.position.y)
            do { val e = awaitPointerEvent(); e.changes.firstOrNull()?.let { if (it.pressed) upd(it.position.y); it.consume() } } while (e.changes.any { it.pressed })
        }
    }) {
        val cx = size.width / 2; val on = if (locked) Color(0xFF607D8B) else ACC
        drawLine(Color(0xFF333B45), Offset(cx, 0f), Offset(cx, size.height), 6.dp.toPx(), StrokeCap.Round)
        val y = size.height * (1f - (v - min) / (max - min))
        drawLine(on, Offset(cx, size.height), Offset(cx, y), 6.dp.toPx(), StrokeCap.Round)
        val z = size.height * (1f - (0f - min) / (max - min))
        drawLine(Color(0x88FFFFFF), Offset(cx - 14.dp.toPx(), z), Offset(cx + 14.dp.toPx(), z))
        drawRoundRect(if (locked) Color.Gray else Color.White, Offset(cx - 16.dp.toPx(), y - 6.dp.toPx()), Size(32.dp.toPx(), 12.dp.toPx()), CornerRadius(4.dp.toPx()))
    }
}

@Composable
fun PeakMeter(peak: Float, hold: Float, tick: Int, mod: Modifier, lo: Float = -80f, hi: Float = 0f) {
    Canvas(mod) {
        if (tick < 0) return@Canvas
        drawRect(Color(0xFF1E252D))
        val fr = ((peak - lo) / (hi - lo)).coerceIn(0f, 1f)
        // warna SOLID per irisan, berubah halus sesuai tinggi: putih -> biru muda -> biru -> ungu -> merah -> merah gelap
        val H = size.height; val sh = 2.dp.toPx(); var y = H
        val top = H * (1f - fr)
        while (y > top) {
            val y0 = max(top, y - sh)
            drawRect(heightColorT(1f - (y - sh / 2f) / H), Offset(0f, y0), Size(size.width, y - y0 + 0.5f))
            y = y0
        }
        // penanda peak-hold: garis tipis, berwarna sesuai tinggi, turun pelan seperti hold kurva
        val hf = ((hold - lo) / (hi - lo)).coerceIn(0f, 1f)
        if (hf > 0.005f) {
            val hy = (H * (1f - hf)).coerceIn(0f, H - 2.dp.toPx())
            drawRect(heightColorT(hf), Offset(0f, hy), Size(size.width, 2.dp.toPx()))
        }
    }
}

@Composable
fun Strip(name: String, caption: String, value: Float, min: Float, max: Float, valueText: String, peak: Float, hold: Float, tick: Int,
          locked: Boolean, mlo: Float = -80f, mhi: Float = 0f, def: Float? = null, onChange: (Float) -> Unit) {
    Column(Modifier.fillMaxHeight().width(92.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(name, fontSize = 14.sp, color = Color.White)
        Text(caption, fontSize = 10.sp, color = ACC, maxLines = 1)
        Row(Modifier.weight(1f).padding(vertical = 6.dp)) {
            VSlider(value, min, max, locked, onChange, Modifier.width(44.dp).fillMaxHeight(), def)
            Spacer(Modifier.width(4.dp))
            PeakMeter(peak, hold, tick, Modifier.width(14.dp).fillMaxHeight(), mlo, mhi)
        }
        Text(valueText, fontSize = 11.sp, color = Color.White)
    }
}


@Composable
fun MixTab(tickState: IntState, live: Boolean) {
    val tick = if (live) tickState.intValue else 0          // hanya halaman Mixer yang ikut diperbarui, dan hanya saat panel terbuka
    val lock = isLocked("mix")
    val masterLvl = max(Engine.outPeak[0], Engine.outPeak[1])      // level hasil diambil dari OUT (mic)
    val masterHold = max(Engine.outHold[0], Engine.outHold[1])
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        SecHdr("Mixer", "mix") { resetMixer() }
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            Strip("Mid+High", "gain · > " + Model.xFc.roundToInt() + " Hz", Model.vocalDb, -24f, 24f, "%.1f dB".format(Model.vocalDb), Engine.vocLvl, Engine.vocHold, tick, lock, mlo = -90f, mhi = -30f, def = 0f) { Model.vocalDb = it; Eq.request() }
            Strip("SubBass", "gain · < " + Model.xFc.roundToInt() + " Hz", Model.subDb, -24f, 24f, "%.1f dB".format(Model.subDb), Engine.subLvl, Engine.subHold, tick, lock, mlo = -90f, mhi = -30f, def = 0f) { Model.subDb = it; Eq.request() }
            Strip("Master", "volume app", Model.vol.toFloat(), 0f, VOL_STEPS.toFloat(), volLabel(Model.vol), masterLvl, masterHold, tick, lock, mlo = -70f, mhi = -5f, def = VOL_ZERO.toFloat()) {
                VolCtl.set(it.roundToInt()) }
        }
    }
}

@Composable
fun Knob(v: Float, min: Float, max: Float, locked: Boolean, knobSize: Dp = 54.dp, onChange: (Float) -> Unit) {
    val cur by rememberUpdatedState(v); val oc by rememberUpdatedState(onChange); val lkd by rememberUpdatedState(locked)
    Canvas(Modifier.size(knobSize)
        .pointerInput(Unit) { detectTapGestures(onDoubleTap = { if (!lkd) oc(0f.coerceIn(min, max)) }) }
        .pointerInput(Unit) { detectVerticalDragGestures { c, d -> c.consume(); if (!lkd) oc((cur - d * (max - min) / 220f).coerceIn(min, max)) } }) {
        val st = 6.dp.toPx(); val s = size.minDimension - st
        val frac = (v - min) / (max - min)
        val on = if (locked) Color(0xFF607D8B) else ACC
        drawArc(Color(0xFF333B45), 135f, 270f, false, Offset(st / 2, st / 2), Size(s, s), style = Stroke(st, cap = StrokeCap.Round))
        drawArc(on, 135f, 270f * frac, false, Offset(st / 2, st / 2), Size(s, s), style = Stroke(st, cap = StrokeCap.Round))
        val ang = Math.toRadians((135f + 270f * frac).toDouble())
        val c = Offset(size.width / 2, size.height / 2); val r = s / 2
        val dx = cos(ang).toFloat(); val dy = sin(ang).toFloat()
        drawLine(Color.White, Offset(c.x + dx * r * 0.2f, c.y + dy * r * 0.2f), Offset(c.x + dx * r * 0.78f, c.y + dy * r * 0.78f), 3.dp.toPx(), StrokeCap.Round)
        drawCircle(Color(0xFF8899A6), 3.5.dp.toPx(), c)
    }
}

private fun knobTxt(v: Float, unit: String) = if (unit == "%" && v <= -99.5f) "OFF" else "${"%.0f".format(v)}$unit"

/** knob dengan label di bawah (untuk baris horizontal); lebar kolom sama rata agar knob lurus */
@Composable
fun KnobCell(label: String, v: Float, min: Float, max: Float, unit: String, locked: Boolean, size: Dp = 46.dp, mod: Modifier = Modifier, onChange: (Float) -> Unit) {
    Column(mod, horizontalAlignment = Alignment.CenterHorizontally) {
        Knob(v, min, max, locked, size, onChange)
        Text(label, fontSize = 11.sp, maxLines = 1)
        Text(knobTxt(v, unit), fontSize = 11.sp, color = if (unit == "%" && v <= -99.5f) Color.Red else Color.Gray, maxLines = 1)
    }
}

/** knob dengan label di kiri & nilai di kanan: tiga kolom lebar tetap (label | knob | nilai) sehingga semua knob tersusun lurus */
@Composable
fun KnobRow(label: String, v: Float, min: Float, max: Float, unit: String, locked: Boolean, size: Dp, onChange: (Float) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(44.dp), fontSize = 12.sp, textAlign = TextAlign.End, maxLines = 1)
        Spacer(Modifier.width(6.dp))
        Knob(v, min, max, locked, size, onChange)
        Spacer(Modifier.width(6.dp))
        Text(knobTxt(v, unit), Modifier.width(40.dp), fontSize = 11.sp, textAlign = TextAlign.Start, maxLines = 1,
            color = if (unit == "%" && v <= -99.5f) Color.Red else Color.Gray)
    }
}

@Composable
fun ToneTab() {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // ukuran knob menyesuaikan LEBAR navigasi; kalau konten lebih tinggi, tinggal scroll ke bawah
        val colW = if (Model.stereo) (maxWidth - 6.dp) / 2 else maxWidth
        val ks = (colW * 0.3f).coerceIn(30.dp, 56.dp)
        val ls = (maxWidth * 0.14f).coerceIn(36.dp, 56.dp)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
            val ll = isLocked("level")
            SecHdr("PreAmp · Balance · Gain", "level") { resetLevel() }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.Top) {
                KnobCell("PreAmp", Model.pre, -24f, 24f, "dB", ll, ls, Modifier.weight(1f)) { Model.pre = it; Eq.request() }
                KnobCell("Balance", Model.balance, -100f, 100f, "%", ll, ls, Modifier.weight(1f)) { Model.balance = it; Eq.request() }
                KnobCell("Gain", Model.gain, -24f, 24f, "dB", ll, ls, Modifier.weight(1f)) { Model.gain = it; Eq.request() }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                chans().forEach { c ->
                    val p = Model.ch[c]; val key = "tone$c"; val lc = isLocked(key)
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        SecHdr(if (c == 0) "Mid+High" else "SubBass", key) { resetToneCh(c) }
                        Text(if (c == 0) "hanya di atas ${Model.xFc.roundToInt()} Hz" else "hanya di bawah ${Model.xFc.roundToInt()} Hz", fontSize = 10.sp, color = Color.Gray)
                        listOf(4 to "High", 3 to "Treble", 2 to "Mid", 1 to "Bass", 0 to "Sub").forEach { (i, n) ->     // High di atas
                            if (toneRelevant(c, i)) KnobRow(n, p.tone[i], -100f, 100f, "%", lc, ks) { p.tone[i] = it; touched() }
                        }
                    }
                }
            }
            Text("Double-tap knob = nol. -100% = band dilarang. Di luar frekuensi crossover, jalur itu mati total dan tidak bisa dibuka oleh EQ/Tone/Enhance.", fontSize = 10.sp, color = Color.Gray)
        }
    }
}

@Composable
fun LSlider(label: String, v: Float, range: ClosedFloatingPointRange<Float>, fmt: String, locked: Boolean, def: Float? = null, onChange: (Float) -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text("$label: ${fmt.format(v)}", fontSize = 11.sp)
        Slider(v, { if (!locked) onChange(it) }, valueRange = range, modifier = Modifier.height(28.dp).doubleTap { if (!locked && def != null) onChange(def) }, enabled = !locked)
    }
}

private fun amp(db: Float) = 10f.pow(db / 20f)

@Composable
fun CalTab() {
    fun refresh() {
        Gen.freq = 20f * 1000f.pow(Model.genF); Gen.levelDb = Model.genLv
        Gen.mask = when (Model.genCh) { 0 -> 1; 1 -> 2; else -> 3 }
        if (Model.genMode == 0) Gen.stop() else Gen.start(Model.genMode)
    }
    val lg = isLocked("gen"); val la = isLocked("autocal")
    @Composable fun Seg(items: List<String>, sel: Int, on: (Int) -> Unit) = Row {
        items.forEachIndexed { i, t -> TextButton({ if (!isLocked("gen")) { on(i); refresh() } }) { Text(t, color = if (i == sel) ACC else Color.Gray) } }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
        SecHdr("Generator", "gen") { resetGen() }
        Text("Mode", fontSize = 11.sp, color = Color.Gray)
        Seg(listOf("Off", "Sine", "Pink noise"), Model.genMode) { Model.genMode = it }
        Text("Output channel", fontSize = 11.sp, color = Color.Gray)
        Seg(listOf("Mid+High", "SubBass", "Keduanya"), Model.genCh) { Model.genCh = it }
        Text("Frequency: ${"%.0f".format(20f * 1000f.pow(Model.genF))} Hz", fontSize = 11.sp)
        Slider(Model.genF, { if (!lg) { Model.genF = it; refresh() } }, modifier = Modifier.height(28.dp).doubleTap { if (!lg) { Model.genF = 0.5f; refresh() } }, enabled = !lg)
        LSlider("Level (dB)", Model.genLv, -60f..0f, "%.0f", lg, def = -20f) { Model.genLv = it; refresh() }
        SecHdr("Auto calibration", "autocal") { Cal.reset() }
        Text("Pink noise dikirim ke tiap channel, spektrum Mic (Out) dibandingkan dengan referensi, lalu koreksi 1/3-oktaf ditambahkan ke EQ. Band yang Tone-nya -100% dilewati.", fontSize = 10.sp, color = Color.Gray)
        Button({ if (!isLocked("autocal")) Cal.run() }, enabled = !la) { Text("Auto Calibrate") }
        Text(Cal.status, fontSize = 12.sp)
    }
}

val PALETTE = listOf(0xFF00E5FF, 0xFF69F0AE, 0xFFC6FF00, 0xFFFFEB3B, 0xFFFF9100, 0xFFFF5252,
    0xFFFF4081, 0xFFE040FB, 0xFF448AFF, 0xFFE0E0E0, 0xFF1DE9B6, 0xFFFFC107).map { it.toInt() }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> Chips(items: List<Pair<String, T>>, sel: T, locked: Boolean, onSel: (T) -> Unit) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally)) {
        items.forEach { (n, v) ->
            FilterChip(selected = sel == v, onClick = { if (!locked) onSel(v) }, label = { Text(n, fontSize = 11.sp) })
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Swatches(sel: Int, locked: Boolean, onPick: (Int) -> Unit) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        PALETTE.forEach { c ->
            Box(Modifier.size(26.dp).alpha(if (locked) 0.4f else 1f).background(Color(c), CircleShape)
                .border(if (c == sel) 2.dp else 0.dp, Color.White, CircleShape)
                .clickable { if (!locked) onPick(c) })
        }
    }
}

@Composable
fun RtaTab() {
    var ci by remember { mutableIntStateOf(3) }       // 0 = In (mono), 1 = Out L, 2 = Out R ; 3 = semua kurva
    var li by remember { mutableIntStateOf(0) }
    fun targets() = if (ci == 3) 0..2 else ci..ci
    val cc = if (ci == 3) 1 else ci
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Kurva yang diatur", fontSize = 11.sp, color = Color.Gray)
        Chips(listOf("In (mono)" to 0, "Out L" to 1, "Out R" to 2, "Semua" to 3), ci, false) { ci = it }

        val l1 = isLocked("rstyle")
        SecHdr("Curve style", "rstyle") { resetRtaStyle() }
        Chips(RStyle.values().map { it.label to it }, Model.cvStyle[cc], l1) { v -> for (i in targets()) Model.cvStyle[i] = v }
        Text("Resolution (smoothing)", fontSize = 11.sp, color = Color.Gray)
        Chips(listOf("FFT" to 0, "1/1 oct" to 1, "1/3 oct" to 3, "1/6 oct" to 6, "1/12 oct" to 12, "1/24 oct" to 24), Model.cvRes[cc], l1) { v -> for (i in targets()) Model.cvRes[i] = v }
        Text("Show curves", fontSize = 11.sp, color = Color.Gray)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf("In", "Out L", "Out R").forEachIndexed { i, n ->
                FilterChip(Model.show[i], { if (!isLocked("rstyle")) Model.show[i] = !Model.show[i] }, label = { Text(n, fontSize = 11.sp, color = Color(Model.cvColor[i])) })
            }
        }

        val l2 = isLocked("look")
        SecHdr("Curve appearance", "look") { resetCurveLook() }
        Text("Color", fontSize = 11.sp, color = Color.Gray)
        Swatches(Model.cvColor[cc], l2) { v -> for (i in targets()) Model.cvColor[i] = v }
        Text("Color mode", fontSize = 11.sp, color = Color.Gray)
        Chips(listOf("Solid" to false, "Gradient" to true), Model.cvGrad[cc], l2) { v -> for (i in targets()) Model.cvGrad[i] = v }
        if (Model.cvGrad[cc]) { Text("Color 2 (gradasi)", fontSize = 11.sp, color = Color.Gray); Swatches(Model.cvColor2[cc], l2) { v -> for (i in targets()) Model.cvColor2[i] = v } }
        Text("Line type", fontSize = 11.sp, color = Color.Gray)
        Chips(listOf("Solid" to 0, "Dashed" to 1, "Dot" to 2), Model.cvDash[cc], l2) { v -> for (i in targets()) Model.cvDash[i] = v }
        LSlider("Thickness (dp)", Model.cvW[cc], 0.5f..6f, "%.1f", l2, def = 1.6f) { v -> for (i in targets()) Model.cvW[i] = v }
        TextButton({ if (!isLocked("look")) {                                  // In (mono) disamakan dengan Out L
            Model.cvStyle[0] = Model.cvStyle[1]; Model.cvRes[0] = Model.cvRes[1]; Model.cvGrad[0] = Model.cvGrad[1]
            Model.cvDash[0] = Model.cvDash[1]; Model.cvW[0] = Model.cvW[1]; Model.cvColor[0] = Model.cvColor[1]; Model.cvColor2[0] = Model.cvColor2[1] } }) { Text("Samakan In dengan Out (style, garis, tebal)") }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Text("In & Out transparan di band Tone OFF", fontSize = 12.sp, modifier = Modifier.weight(1f, fill = false), textAlign = TextAlign.Center)
            Spacer(Modifier.width(8.dp))
            FilterChip(Model.outByBand, { if (!isLocked("look")) Model.outByBand = !Model.outByBand }, label = { Text(if (Model.outByBand) "ON" else "OFF") })
        }
        Text("Kurva In memakai transparansi Tone yang sama dengan Out, sehingga frekuensi Out yang berbeda dari In mudah dibandingkan.", fontSize = 10.sp, color = Color.Gray)

        val l3 = isLocked("eqline")
        SecHdr("EQ line", "eqline") { resetEqLine() }
        Chips(if (Model.stereo) listOf("Line Mid+High" to 0, "Line SubBass" to 1) else listOf("Line L+R" to 0), li.coerceAtMost(if (Model.stereo) 1 else 0), false) { li = it }
        val lx = li.coerceAtMost(if (Model.stereo) 1 else 0)
        Text("Color", fontSize = 11.sp, color = Color.Gray)
        Swatches(Model.eqColor[lx], l3) { Model.eqColor[lx] = it }
        Text("Line type", fontSize = 11.sp, color = Color.Gray)
        Chips(listOf("Solid" to 0, "Dashed" to 1, "Dot" to 2), Model.eqDash[lx], l3) { Model.eqDash[lx] = it }
        LSlider("Thickness (dp)", Model.eqW[lx], 0.5f..8f, "%.1f", l3, def = 2.5f) { Model.eqW[lx] = it }

        val l4 = isLocked("fft")
        SecHdr("FFT", "fft") { resetFft() }
        Text("Size", fontSize = 11.sp, color = Color.Gray)
        Chips(listOf("2048" to 2048, "4096" to 4096, "8192" to 8192, "16384" to 16384), Model.fftSize, l4) { Model.fftSize = it; Engine.applyFft() }
        Text("Window", fontSize = 11.sp, color = Color.Gray)
        Chips(listOf("Hann" to 0, "Hamming" to 1, "Blackman-Harris" to 2, "Flat-top" to 3, "Rectangular" to 4), Model.fftWin, l4) { Model.fftWin = it; Engine.applyFft() }
        LSlider("Attack", Model.fftAtk, 0.05f..1f, "%.2f", l4, def = 0.7f) { Model.fftAtk = it }
        LSlider("Release", Model.fftRel, 0.02f..1f, "%.2f", l4, def = 0.15f) { Model.fftRel = it }
        Text("Slope compensation (dB/oct)", fontSize = 11.sp, color = Color.Gray)
        Chips(listOf("0" to 0f, "3 (pink)" to 3f, "4.5" to 4.5f, "6" to 6f), Model.slope, l4) { Model.slope = it }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Text("Peak hold", fontSize = 12.sp, textAlign = TextAlign.Center)
            Spacer(Modifier.width(8.dp))
            FilterChip(Model.peakHold, { if (!isLocked("fft")) Model.peakHold = !Model.peakHold }, label = { Text(if (Model.peakHold) "ON" else "OFF") })
        }
        LSlider("Hold decay (dB/s)", Model.holdDecay, 1f..60f, "%.0f", l4, def = 12f) { Model.holdDecay = it }
        Text("Pengaturan tab ini tersimpan otomatis.", fontSize = 10.sp, color = Color.Gray, modifier = Modifier.padding(top = 6.dp))
    }
}


@Composable
fun EnhanceTab() {
    val lk = isLocked("enh")
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Kontur frekuensi + kompresor multiband (attack lambat = awal pukulan lolos, bass nonjok) + limiter anti-clipping dari sisi HP. " +
            "Enhance bekerja per jalur (Mid+High / SubBass) dan dibatasi frekuensi crossover: di luar passband jalur itu mati total. Band Tone yang dimatikan tidak di-enhance. ${Eq.enhStatus}", fontSize = 10.sp, color = Color.Gray)
        SecHdr("Enhance", "enh") { resetEnhance() }
        FilterChip(selected = Model.enhOn, onClick = { if (!isLocked("enh")) { Model.enhOn = !Model.enhOn; Eq.request() } },
            label = { Text(if (Model.enhOn) "Enhance ON" else "Enhance OFF") })
        Canvas(Modifier.fillMaxWidth().height(110.dp).background(Color(0xFF0B0F14))) {
            val W = size.width; val H = size.height; val lo = -15f; val hi = 22f
            fun X(f: Float) = ln(f / 20f) / ln(1000f) * W
            fun Y(d: Float) = (hi - d.coerceIn(lo, hi)) / (hi - lo) * H
            drawLine(Color(0xFF2A333D), Offset(0f, Y(0f)), Offset(W, Y(0f)), 1f)
            for (f in floatArrayOf(100f, 1000f, 10000f)) drawLine(Color(0xFF2A333D), Offset(X(f), 0f), Offset(X(f), H), 1f)
            for (c in chans()) {
                val pa = Path(); var first = true
                var x = 0f
                while (x <= W) {
                    val f = 20f * 1000f.pow(x / W); val y = Y(enhDb(c, f))
                    if (first) { pa.moveTo(x, y); first = false } else pa.lineTo(x, y); x += 3f
                }
                drawPath(pa, Color(Model.eqColor[c]), style = Stroke(2.dp.toPx()))
            }
        }
        LSlider("Sub ~42 Hz (dB)", Model.enhSub, -12f..18f, "%.1f", lk, def = 7f) { Model.enhSub = it; Eq.request() }
        LSlider("Punch / kick ~85 Hz (dB)", Model.enhPunch, -12f..18f, "%.1f", lk, def = 4.5f) { Model.enhPunch = it; Eq.request() }
        LSlider("Mud cut ~280 Hz (dB)", Model.enhMud, -12f..6f, "%.1f", lk, def = -3.5f) { Model.enhMud = it; Eq.request() }
        LSlider("Tak ~1 kHz (dB)", Model.enhTak, -12f..12f, "%.1f", lk, def = 4f) { Model.enhTak = it; Eq.request() }
        LSlider("Presence ~3.2 kHz (dB)", Model.enhPres, -12f..12f, "%.1f", lk, def = 2.5f) { Model.enhPres = it; Eq.request() }
        LSlider("Air >9 kHz (dB)", Model.enhAir, -12f..12f, "%.1f", lk, def = 2f) { Model.enhAir = it; Eq.request() }
        LSlider("Subsonic filter (Hz, 0 = mati)", Model.enhSubsonic, 0f..40f, "%.0f", lk, def = 25f) { Model.enhSubsonic = if (it < 8f) 0f else it; Eq.request() }
        LSlider("Punch dynamics (kompresor multiband)", Model.enhDyn, 0f..1f, "%.2f", lk, def = 0.7f) { Model.enhDyn = it; Eq.request() }
        FilterChip(selected = Model.antiClip, onClick = { if (!isLocked("enh")) { Model.antiClip = !Model.antiClip; Eq.request() } },
            label = { Text(if (Model.antiClip) "Limiter anti-clip ON" else "Limiter anti-clip OFF") })
        LSlider("Limiter ceiling (dBFS)", Model.limCeil, -6f..0f, "%.1f", lk, def = -1f) { Model.limCeil = it; Eq.request() }
    }
}


/** Pad XY (Diffusion = x, Density = y), 0..100. Double-tap = reset. */
@Composable
fun XYPad(xv: Float, yv: Float, locked: Boolean, onChange: (Float, Float) -> Unit, onReset: () -> Unit, mod: Modifier) {
    val oc by rememberUpdatedState(onChange); val lk by rememberUpdatedState(locked)
    Canvas(mod.background(Color(0xFF0B0F14)).doubleTap { if (!lk) onReset() }.pointerInput(Unit) {
        awaitEachGesture {
            fun upd(o: Offset) { if (!lk) oc((o.x / size.width * 100f).coerceIn(0f, 100f), (100f - o.y / size.height * 100f).coerceIn(0f, 100f)) }
            val d = awaitFirstDown(); upd(d.position)
            do { val e = awaitPointerEvent(); e.changes.firstOrNull()?.let { upd(it.position); it.consume() } } while (e.changes.any { it.pressed })
        }
    }) {
        val W = size.width; val H = size.height
        for (i in 1..3) {
            drawLine(Color(0xFF2A333D), Offset(W * i / 4f, 0f), Offset(W * i / 4f, H), 1f)
            drawLine(Color(0xFF2A333D), Offset(0f, H * i / 4f), Offset(W, H * i / 4f), 1f)
        }
        val c = Offset(xv / 100f * W, (1f - yv / 100f) * H)
        drawLine(Color(0x664FC3F7), Offset(c.x, 0f), Offset(c.x, H), 1f); drawLine(Color(0x664FC3F7), Offset(0f, c.y), Offset(W, c.y), 1f)
        drawCircle(if (locked) Color.Gray else ACC, 9.dp.toPx(), c); drawCircle(Color.White, 9.dp.toPx(), c, style = Stroke(2.dp.toPx()))
    }
}
