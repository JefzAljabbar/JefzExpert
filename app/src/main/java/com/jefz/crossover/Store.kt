package com.jefz.crossover

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.min

/** Preset = titik EQ (L/R) + SEMUA pengaturan lain (Mixer, Tone, Reverb, Echo, Enhance, kalibrasi, tampilan RTA, FFT, dll.). data = null untuk preset lama (hanya titik EQ). */
class Preset(val name: String, val l: List<EqPoint>, val r: List<EqPoint>, val data: JSONObject? = null)

object Store {
    private var sp: SharedPreferences? = null
    val presets = mutableStateListOf<Preset>()
    var msg by mutableStateOf("")
    var activeName by mutableStateOf<String?>(null)     // preset yang sedang dipakai

    private var savedActive: String? = null

    fun init(ctx: Context) {
        sp = ctx.getSharedPreferences("jefz_rta", Context.MODE_PRIVATE)
        loadSettings(ctx); loadPresets()
        activeName = savedActive?.takeIf { n -> presets.any { it.name == n } }
    }

    // ------------------------------------------------ semua pengaturan (selalu disimpan otomatis)
    // Kunci SharedPreferences tetap "style" agar pengaturan RTA lama tetap terbaca.
    fun styleJson(): String {
        val o = JSONObject()
        // RTA
        o.put("cvStyle", JSONArray(Model.cvStyle.map { it.name })); o.put("cvRes", JSONArray(Model.cvRes.toList())); o.put("fftSize", Model.fftSize); o.put("fftWin", Model.fftWin)
        o.put("atk", Model.fftAtk.toDouble()); o.put("rel", Model.fftRel.toDouble()); o.put("slope", Model.slope.toDouble())
        o.put("hold", Model.peakHold); o.put("hdecay", Model.holdDecay.toDouble()); o.put("outBand", Model.outByBand)
        o.put("show", JSONArray(Model.show.toList()))
        o.put("cvColor", JSONArray(Model.cvColor.toList())); o.put("cvColor2", JSONArray(Model.cvColor2.toList())); o.put("cvGrad", JSONArray(Model.cvGrad.toList()))
        o.put("cvDash", JSONArray(Model.cvDash.toList()))
        o.put("cvW", JSONArray(Model.cvW.map { it.toDouble() }))
        o.put("eqColor", JSONArray(Model.eqColor.toList())); o.put("eqDash", JSONArray(Model.eqDash.toList()))
        o.put("eqW", JSONArray(Model.eqW.map { it.toDouble() }))
        // mixer + tone
        o.put("stereo", Model.stereo); o.put("vocalDb", Model.vocalDb.toDouble()); o.put("subDb", Model.subDb.toDouble())
        o.put("balance", Model.balance.toDouble()); o.put("pre", Model.pre.toDouble()); o.put("gain", Model.gain.toDouble())
        o.put("tone", JSONArray(Model.ch.map { c -> JSONArray(c.tone.map { it.toDouble() }) }))
        // titik EQ + kalibrasi
        o.put("ptsL", JSONArray(Model.pts[0].map { ptJson(it) })); o.put("ptsR", JSONArray(Model.pts[1].map { ptJson(it) }))
        o.put("cal", JSONArray(Model.cal.map { a -> JSONArray(a.map { it.toDouble() }) }))
        // Enhance
        o.put("enhOn", Model.enhOn); o.put("enhSub", Model.enhSub.toDouble()); o.put("enhPunch", Model.enhPunch.toDouble()); o.put("enhMud", Model.enhMud.toDouble())
        o.put("enhTak", Model.enhTak.toDouble()); o.put("enhPres", Model.enhPres.toDouble()); o.put("enhAir", Model.enhAir.toDouble())
        o.put("enhSubsonic", Model.enhSubsonic.toDouble()); o.put("enhDyn", Model.enhDyn.toDouble()); o.put("antiClip", Model.antiClip); o.put("limCeil", Model.limCeil.toDouble())
        // crossover + output
        o.put("xMode", Model.xMode); o.put("xFc", Model.xFc.toDouble()); o.put("vol", Model.vol); o.put("btOnly", Model.btOnly)
        o.put("alarmMax", Model.alarmMax); o.put("autoLoud", Model.autoLoud); o.put("autoMax", Model.autoMax.toDouble()); o.put("dly", Model.dly.toDouble())
        o.put("polMid", Model.polMid); o.put("polSub", Model.polSub); o.put("monoSrc", Model.monoSrc)
        // kunci
        o.put("lockAll", Model.lockAll)
        val lk = JSONObject(); for (k in Model.locks.keys.toList()) lk.put(k, Model.locks[k] == true); o.put("locks", lk)
        val ul = JSONObject(); for (k in Model.unlocked.keys.toList()) ul.put(k, Model.unlocked[k] == true); o.put("unlocked", ul)
        // sumber In + preset aktif
        o.put("selPkg", Model.selPkg); o.put("selName", Model.selName); o.put("active", activeName ?: "")
        return o.toString()
    }
    fun saveStyle(json: String) { sp?.edit()?.putString("style", json)?.apply() }
    /** dipanggil saat aplikasi dijeda / ditutup: tulis sekarang juga (commit) */
    fun saveNow() { val s = sp ?: return; try { s.edit().putString("style", styleJson()).commit() } catch (_: Throwable) {} }

    // arsip lama punya 4 kurva (In L, In R, Out L, Out R); sekarang 3 (In mono, Out L, Out R)
    private fun ix(a: JSONArray): IntArray = if (a.length() >= 4) intArrayOf(0, 2, 3) else intArrayOf(0, 1, 2)

    private fun loadSettings(ctx: Context) {
        val s = sp?.getString("style", null) ?: return
        try { applyJson(JSONObject(s), ctx) } catch (_: Throwable) {}
    }

    /** Terapkan JSON pengaturan ke Model (saat start & oleh Undo/Redo; ctx null = lewati pemilihan app sumber). */
    fun applyJson(o: JSONObject, ctx: Context?) {
        try {
            fun st(n: String) = try { RStyle.valueOf(n) } catch (_: Throwable) { RStyle.LINE }
            val old = st(o.optString("rStyle", "LINE")); val oldRes = o.optInt("res", 0)
            for (i in 0..2) { Model.cvStyle[i] = old; Model.cvRes[i] = oldRes }
            o.optJSONArray("cvStyle")?.let { a -> val m = ix(a); for (i in 0..2) if (m[i] < a.length()) Model.cvStyle[i] = st(a.getString(m[i])) }
            o.optJSONArray("cvRes")?.let { a -> val m = ix(a); for (i in 0..2) if (m[i] < a.length()) Model.cvRes[i] = a.getInt(m[i]) }
            Model.fftSize = o.optInt("fftSize", 8192); Model.fftWin = o.optInt("fftWin", 0)
            Model.fftAtk = o.optDouble("atk", 0.7).toFloat(); Model.fftRel = o.optDouble("rel", 0.15).toFloat()
            Model.slope = o.optDouble("slope", 0.0).toFloat(); Model.peakHold = o.optBoolean("hold", false)
            Model.holdDecay = o.optDouble("hdecay", 12.0).toFloat(); Model.outByBand = o.optBoolean("outBand", true)
            o.optJSONArray("show")?.let { a -> val m = ix(a); for (i in 0..2) if (m[i] < a.length()) Model.show[i] = a.getBoolean(m[i]) }
            o.optJSONArray("cvColor")?.let { a -> val m = ix(a); for (i in 0..2) if (m[i] < a.length()) Model.cvColor[i] = a.getInt(m[i]) }
            o.optJSONArray("cvColor2")?.let { a -> val m = ix(a); for (i in 0..2) if (m[i] < a.length()) Model.cvColor2[i] = a.getInt(m[i]) }
            o.optJSONArray("cvGrad")?.let { a -> val m = ix(a); for (i in 0..2) if (m[i] < a.length()) Model.cvGrad[i] = a.getBoolean(m[i]) }
            o.optJSONArray("cvDash")?.let { a -> val m = ix(a); for (i in 0..2) if (m[i] < a.length()) Model.cvDash[i] = a.getInt(m[i]) }
            o.optJSONArray("cvW")?.let { a -> val m = ix(a); for (i in 0..2) if (m[i] < a.length()) Model.cvW[i] = a.getDouble(m[i]).toFloat() }
            o.optJSONArray("eqColor")?.let { a -> for (i in 0 until min(a.length(), 2)) Model.eqColor[i] = a.getInt(i) }
            o.optJSONArray("eqDash")?.let { a -> for (i in 0 until min(a.length(), 2)) Model.eqDash[i] = a.getInt(i) }
            o.optJSONArray("eqW")?.let { a -> for (i in 0 until min(a.length(), 2)) Model.eqW[i] = a.getDouble(i).toFloat() }
            // mixer + tone
            Model.stereo = o.optBoolean("stereo", true)
            Model.stereo = true          // tidak ada lagi L/R: hanya dua jalur (Mid+High dan SubBass)
            Model.vocalDb = o.optDouble("vocalDb", 0.0).toFloat(); Model.subDb = o.optDouble("subDb", 0.0).toFloat()
            Model.balance = o.optDouble("balance", 0.0).toFloat(); Model.pre = o.optDouble("pre", 0.0).toFloat(); Model.gain = o.optDouble("gain", 0.0).toFloat()
            o.optJSONArray("tone")?.let { a -> for (c in 0 until min(a.length(), 2)) { val t = a.getJSONArray(c); for (i in 0 until min(t.length(), 5)) Model.ch[c].tone[i] = t.getDouble(i).toFloat() } }
            // titik EQ + kalibrasi
            fun pts(k: String, c: Int) {
                val a = o.optJSONArray(k) ?: return
                Model.pts[c].clear()
                for (i in 0 until a.length()) Model.pts[c].add(ptFrom(a.getJSONObject(i)))
                Model.pts[c].sortBy { it.f }
            }
            pts("ptsL", 0); pts("ptsR", 1)
            o.optJSONArray("cal")?.let { a -> for (c in 0 until min(a.length(), 2)) { val t = a.getJSONArray(c); for (i in 0 until min(t.length(), CAL_N)) Model.cal[c][i] = t.getDouble(i).toFloat() } }
            // Enhance
            Model.enhOn = o.optBoolean("enhOn", false); Model.enhSub = o.optDouble("enhSub", 7.0).toFloat(); Model.enhPunch = o.optDouble("enhPunch", 4.5).toFloat()
            Model.enhMud = o.optDouble("enhMud", -3.5).toFloat(); Model.enhTak = o.optDouble("enhTak", 4.0).toFloat(); Model.enhPres = o.optDouble("enhPres", 2.5).toFloat()
            Model.enhAir = o.optDouble("enhAir", 2.0).toFloat(); Model.enhSubsonic = o.optDouble("enhSubsonic", 25.0).toFloat(); Model.enhDyn = o.optDouble("enhDyn", 0.7).toFloat()
            Model.antiClip = o.optBoolean("antiClip", true); Model.limCeil = o.optDouble("limCeil", -1.0).toFloat()
            // crossover + output
            Model.xMode = o.optInt("xMode", 0).coerceIn(0, 4); Model.xFc = o.optDouble("xFc", 100.0).toFloat().coerceIn(40f, 1000f)
            Model.vol = o.optInt("vol", VOL_ZERO).coerceIn(0, VOL_STEPS); Model.btOnly = o.optBoolean("btOnly", true)
            Model.alarmMax = o.optBoolean("alarmMax", true); Model.autoLoud = o.optBoolean("autoLoud", false); Model.autoMax = o.optDouble("autoMax", 9.0).toFloat().coerceIn(0f, 18f)
            Model.dly = o.optDouble("dly", 0.0).toFloat().coerceIn(-20f, 20f)
            Model.polMid = o.optBoolean("polMid", false); Model.polSub = o.optBoolean("polSub", false); Model.monoSrc = o.optInt("monoSrc", 0).coerceIn(0, 2)
            // kunci
            Model.lockAll = o.optBoolean("lockAll", false)
            o.optJSONObject("locks")?.let { j -> j.keys().forEach { k -> Model.locks[k] = j.optBoolean(k, false) } }
            o.optJSONObject("unlocked")?.let { j -> j.keys().forEach { k -> Model.unlocked[k] = j.optBoolean(k, false) } }
            // sumber In + preset aktif
            val pkg = o.optString("selPkg", "")
            if (ctx != null && pkg.isNotEmpty()) {
                try {
                    val ai = ctx.packageManager.getApplicationInfo(pkg, 0)
                    Model.selUid = ai.uid; Model.selPkg = pkg; Model.selName = o.optString("selName", pkg)
                } catch (_: Throwable) {}
            }
            savedActive = o.optString("active", "").ifEmpty { null }
        } catch (_: Throwable) {}
    }

    // ------------------------------------------------ preset titik EQ
    private fun ptJson(p: EqPoint) = JSONObject().put("f", p.f.toDouble()).put("g", p.gain.toDouble()).put("q", p.q.toDouble()).put("t", p.type.name)
    private fun ptFrom(o: JSONObject) = EqPoint(
        o.getDouble("f").toFloat(), o.optDouble("g", 0.0).toFloat(), o.optDouble("q", 0.0).toFloat(),
        try { FType.valueOf(o.optString("t", "PEAK")) } catch (_: Throwable) { FType.PEAK })
    // yang TIDAK ikut preset: kunci, sumber audio In, dan nama preset aktif (bukan pengaturan suara)
    private val PRESET_EXCL = listOf("lockAll", "locks", "unlocked", "selPkg", "selName", "active", "vol", "btOnly", "alarmMax")
    private fun fullSnapshot(): JSONObject = JSONObject(styleJson()).also { o -> PRESET_EXCL.forEach { o.remove(it) } }
    private fun presetJson(p: Preset) = JSONObject().put("app", "JefzRTAStereo").put("version", 2).put("name", p.name)
        .put("L", JSONArray(p.l.map { ptJson(it) })).put("R", JSONArray(p.r.map { ptJson(it) }))
        .also { j -> p.data?.let { j.put("settings", it) } }
    private fun presetFrom(o: JSONObject): Preset {
        fun arr(k: String): List<EqPoint> { val a = o.optJSONArray(k) ?: return emptyList(); return (0 until a.length()).map { ptFrom(a.getJSONObject(it)) } }
        val st = o.optJSONObject("settings")?.also { d -> PRESET_EXCL.forEach { d.remove(it) } }
        return Preset(o.optString("name", "Preset"), arr("L"), arr("R"), st)
    }
    private fun savePresets() { sp?.edit()?.putString("presets", JSONArray(presets.map { presetJson(it) }).toString())?.apply() }
    private fun loadPresets() {
        val s = sp?.getString("presets", null) ?: return
        try { val a = JSONArray(s); presets.clear(); for (i in 0 until a.length()) presets.add(presetFrom(a.getJSONObject(i))) } catch (_: Throwable) {}
    }
    private fun uniqueName(n: String): String {
        var name = n; var i = 2
        while (presets.any { it.name == name }) { name = "$n ($i)"; i++ }
        return name
    }

    fun addPreset(name: String) {
        fun cp(l: List<EqPoint>) = l.map { EqPoint(it.f, it.gain, it.q, it.type) }
        presets.add(Preset(uniqueName(name), cp(Model.pts[0]), cp(Model.pts[1]), fullSnapshot())); savePresets()
        activeName = presets.last().name; msg = "Preset disimpan"
    }
    fun applyPreset(p: Preset) {
        val d = p.data
        if (d != null) {                                   // preset lengkap: timpa semua pengaturan yang ada di preset (yang tidak ada tetap)
            val target = JSONObject(styleJson())
            for (k in d.keys()) target.put(k, d.get(k))
            applyJson(target, null)
            Model.rev++; Eq.request(); Engine.applyFft()
        } else {                                           // preset lama: hanya titik EQ
            for (c in 0..1) {
                Model.pts[c].clear()
                Model.pts[c].addAll((if (c == 0) p.l else p.r).map { EqPoint(it.f, it.gain, it.q, it.type) })
                Model.pts[c].sortBy { it.f }
            }
            Model.rev++; Eq.request()
        }
        activeName = p.name; msg = "Preset '${p.name}' dimuat"
    }
    fun deletePreset(p: Preset) { if (activeName == p.name) activeName = null; presets.remove(p); savePresets(); msg = "Preset dihapus" }
    fun exportJson(list: List<Preset>): String =
        if (list.size == 1) presetJson(list[0]).toString(2)
        else JSONObject().put("app", "JefzRTAStereo").put("presets", JSONArray(list.map { presetJson(it) })).toString(2)

    fun importJson(text: String): Int {
        return try {
            val o = JSONObject(text.trim()); var n = 0
            val arr = o.optJSONArray("presets")
            if (arr != null) for (i in 0 until arr.length()) { val p = presetFrom(arr.getJSONObject(i)); presets.add(Preset(uniqueName(p.name), p.l, p.r, p.data)); n++ }
            else { val p = presetFrom(o); presets.add(Preset(uniqueName(p.name), p.l, p.r, p.data)); n = 1 }
            savePresets(); msg = "Import berhasil: $n preset"; n
        } catch (t: Throwable) { msg = "File tidak valid"; 0 }
    }
}
