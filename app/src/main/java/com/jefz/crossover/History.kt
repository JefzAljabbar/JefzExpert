package com.jefz.crossover

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

/**
 * Undo / Redo. Riwayat master = seluruh pengaturan; tiap bagian (Mixer, Tone L/R, Reverb, dst.) punya riwayat sendiri
 * yang hanya mengubah nilai bagian itu. Perubahan dicatat setelah nilai diam ±0,5 dtk (satu geseran slider = satu langkah).
 */
object History {
    var ver by mutableIntStateOf(0)                  // naik tiap riwayat berubah -> tombol diperbarui

    private class Track { val vals = ArrayList<String>(); var idx = -1
        fun cur() = vals.getOrNull(idx)
        fun push(v: String) {
            if (v == cur()) return
            while (vals.size > idx + 1) vals.removeAt(vals.size - 1)
            vals.add(v); idx = vals.size - 1
            if (vals.size > 100) { vals.removeAt(0); idx-- }
        }
        /** setelah undo/redo dari tempat lain: cari entri yang sama, kalau tidak ada tambahkan */
        fun sync(v: String) {
            if (v == cur()) return
            var i = idx - 1; var j = idx + 1
            while (i >= 0 || j < vals.size) {
                if (i >= 0 && vals[i] == v) { idx = i; return }
                if (j < vals.size && vals[j] == v) { idx = j; return }
                i--; j++
            }
            push(v)
        }
    }

    private val EXCL = listOf("lockAll", "locks", "unlocked", "selPkg", "selName", "active", "vol", "btOnly", "alarmMax")
    // bagian -> daftar (kunci JSON, indeks array atau -1)
    private val SEC: Map<String, List<Pair<String, Int>>> = mapOf(
        "mix" to listOf("vocalDb" to -1, "subDb" to -1),
        "level" to listOf("balance" to -1, "pre" to -1, "gain" to -1),
        "tone0" to listOf("tone" to 0),
        "tone1" to listOf("tone" to 1),
        "xover" to listOf("xMode" to -1, "xFc" to -1),
        "enh" to listOf("enhOn", "enhSub", "enhPunch", "enhMud", "enhTak", "enhPres", "enhAir", "enhSubsonic", "enhDyn", "antiClip", "limCeil").map { it to -1 },
        "autocal" to listOf("cal" to -1),
        "pts" to listOf("ptsL" to -1, "ptsR" to -1),
        "rstyle" to listOf("cvStyle" to -1, "cvRes" to -1),
        "look" to listOf("cvColor", "cvColor2", "cvGrad", "cvDash", "cvW").map { it to -1 },
        "eqline" to listOf("eqColor" to -1, "eqDash" to -1, "eqW" to -1),
        "fft" to listOf("fftSize", "fftWin", "atk", "rel", "slope", "hold", "hdecay", "outBand").map { it to -1 }
    )
    private val master = Track()
    private val tracks = SEC.keys.associateWith { Track() }
    private var lastSeen = ""; private var seenAt = 0L

    fun has(key: String) = SEC.containsKey(key)

    private fun snapshot(): JSONObject = JSONObject(Store.styleJson()).also { o -> EXCL.forEach { o.remove(it) } }

    private fun part(o: JSONObject, key: String): String {
        val p = JSONObject()
        for ((k, i) in SEC[key] ?: return "") {
            val v: Any? = if (i < 0) o.opt(k) else o.optJSONArray(k)?.opt(i)
            p.put("$k#$i", v ?: JSONObject.NULL)
        }
        return p.toString()
    }

    private fun setPart(target: JSONObject, key: String, partStr: String) {
        val p = JSONObject(partStr)
        for ((k, i) in SEC[key] ?: return) {
            val v = p.opt("$k#$i") ?: continue
            if (i < 0) target.put(k, v) else target.optJSONArray(k)?.put(i, v)
        }
    }

    /** dipanggil rutin (±4x/dtk) dari UI */
    @Synchronized fun tick(now: Long = System.currentTimeMillis()) {
        val cur = snapshot(); val s = cur.toString()
        if (master.cur() == null) { commit(cur, s, false); lastSeen = s; return }
        if (s != lastSeen) { lastSeen = s; seenAt = now; return }
        if (s == master.cur() || now - seenAt < 500L) return
        commit(cur, s, true)
    }

    private fun commit(cur: JSONObject, s: String, bump: Boolean) {
        master.push(s)
        for ((k, t) in tracks) t.push(part(cur, k))
        if (bump) ver++
    }

    private fun applyTarget(target: JSONObject) {
        Store.applyJson(target, null)
        Model.rev++; Eq.request(); Engine.applyFft()
    }

    private fun trackFor(key: String?): Track? = if (key == null) master else tracks[key]

    @Synchronized fun can(key: String?, dir: Int): Boolean {
        @Suppress("UNUSED_VARIABLE") val v = ver
        val t = trackFor(key) ?: return false
        return if (dir < 0) t.idx > 0 else t.idx in 0 until t.vals.size - 1
    }

    /** key = null -> master (semua). dir = -1 undo, +1 redo. */
    @Synchronized fun move(key: String?, dir: Int) {
        tick()                                       // simpan perubahan yang belum tercatat dulu
        val t = trackFor(key) ?: return
        val ni = t.idx + dir
        if (ni < 0 || ni >= t.vals.size) return
        t.idx = ni
        val target = JSONObject(Store.styleJson())   // keadaan sekarang (termasuk kunci/sumber), lalu timpa
        if (key == null) {
            val snap = JSONObject(t.vals[t.idx]); for (k in snap.keys()) target.put(k, snap.get(k))
        } else setPart(target, key, t.vals[t.idx])
        applyTarget(target)
        val after = snapshot(); val s = after.toString()
        if (key == null) { for ((k, tr) in tracks) tr.sync(part(after, k)) }
        else { master.push(s); for ((k, tr) in tracks) if (k != key) tr.sync(part(after, k)) }
        lastSeen = s; seenAt = System.currentTimeMillis(); ver++
    }
}
