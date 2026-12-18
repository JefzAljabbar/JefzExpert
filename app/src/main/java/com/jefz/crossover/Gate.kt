package com.jefz.crossover

import android.content.ContentUris
import android.content.Context
import android.content.SharedPreferences
import android.provider.MediaStore
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.security.MessageDigest

/**
 * Password hanya di install PERTAMA. Penanda "sudah dibuka" hanya di data aplikasi (SharedPreferences): bertahan saat UPDATE,
 * hilang saat HAPUS DATA atau uninstall -> password diminta lagi. Tidak ada file yang bisa dipindah ke HP lain, dan backup otomatis dimatikan.
 * Update dari versi lama (sudah punya data pengaturan) otomatis dianggap sudah dibuka. Password & kode reset hanya disimpan sebagai hash.
 */
object Gate {
    private const val PW = "1f0083433fddd2a3c6e5202b941f23d6252219de679a3956bd12c26b39930b31"
    private const val RC = "76c9aed5d77d391213137aa56a5d35c74578d79a606d414387a0424cf9a88bef"
    private const val OLD_FILE = "jefz_rta_unlock.txt"          // penanda lama (v11) -> dihapus

    var unlocked by mutableStateOf(false)
    private var sp: SharedPreferences? = null
    private var fails = 0
    private var until = 0L
    fun lockedUntil() = until

    private fun sha(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    fun init(ctx: Context) {
        val p = ctx.getSharedPreferences("gate", Context.MODE_PRIVATE); sp = p
        fails = p.getInt("fails", 0); until = p.getLong("until", 0L)
        if (!p.contains("init")) {                          // peluncuran pertama versi ini: data pengaturan lama = update, bukan install baru
            val upgrade = ctx.getSharedPreferences("jefz_rta", Context.MODE_PRIVATE).all.isNotEmpty()
            p.edit().putBoolean("init", true).apply()
            if (upgrade) p.edit().putBoolean("ok", true).apply()
        }
        unlocked = p.getBoolean("ok", false)
        val app = ctx.applicationContext
        Thread { removeOldMarker(app) }.apply { isDaemon = true }.start()
    }

    private fun removeOldMarker(ctx: Context) {
        try {
            val uri = MediaStore.Files.getContentUri("external")
            ctx.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns._ID), "${MediaStore.MediaColumns.DISPLAY_NAME}=?", arrayOf(OLD_FILE), null)?.use { c ->
                while (c.moveToNext()) ctx.contentResolver.delete(ContentUris.withAppendedId(uri, c.getLong(0)), null, null)
            }
        } catch (_: Throwable) {}
    }

    private fun fail() {
        fails++
        if (fails >= 5) until = System.currentTimeMillis() + 30_000L * (1L shl minOf(fails - 5, 6))     // 30 dtk, 60, 120, ... makin lama
        sp?.edit()?.putInt("fails", fails)?.putLong("until", until)?.apply()
    }

    private fun grant(ctx: Context) {
        fails = 0; until = 0L
        sp?.edit()?.putInt("fails", 0)?.putLong("until", 0L)?.apply()
        sp?.edit()?.putBoolean("ok", true)?.apply(); unlocked = true
    }

    fun submitPassword(ctx: Context, input: String): Boolean {
        if (System.currentTimeMillis() < until) return false
        val t = input.trim()
        // kode reset boleh langsung diketik di kolom password -> langsung masuk
        return if (sha("JefzRTA|pw|" + t) == PW || sha("JefzRTA|rc|" + t.uppercase()) == RC) { grant(ctx); true } else { fail(); false }
    }

    /** Kode reset (pemulihan): membuka aplikasi dan menghapus penguncian akibat salah password. */
    fun submitReset(ctx: Context, input: String): Boolean =
        if (sha("JefzRTA|rc|" + input.trim().uppercase()) == RC) { grant(ctx); true } else { fail(); false }
}

@Composable
fun GateScreen() {
    val ctx = LocalContext.current
    var text by remember { mutableStateOf("") }
    var reset by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf("") }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(500) } }
    val wait = ((Gate.lockedUntil() - now) / 1000L + 1L).coerceAtLeast(0L).let { if (Gate.lockedUntil() <= now) 0L else it }
    fun submit() {
        if (wait > 0L || text.isEmpty()) return
        val ok = if (reset) Gate.submitReset(ctx, text) else Gate.submitPassword(ctx, text)
        if (!ok) { err = if (reset) "Kode reset salah" else "Password salah"; text = "" }
    }
    Column(Modifier.fillMaxSize().background(Color.Black).imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text("JefzRTAStereo", fontSize = 22.sp, color = Color.White)
        Spacer(Modifier.height(16.dp))
        Text(if (reset) "Masukkan kode reset" else "Masukkan password", fontSize = 14.sp, color = Color.Gray)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(text, { text = it; err = "" }, singleLine = true, enabled = wait == 0L, modifier = Modifier.width(300.dp),
            visualTransformation = if (reset) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = if (reset) KeyboardType.Ascii else KeyboardType.Password, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { submit() }))
        if (err.isNotEmpty() && wait == 0L) Text(err, fontSize = 12.sp, color = Color(0xFFFF5252), modifier = Modifier.padding(top = 6.dp))
        if (wait > 0L) Text("Terlalu banyak percobaan. Coba lagi dalam ${wait} detik.", fontSize = 12.sp, color = Color(0xFFFFB74D), modifier = Modifier.padding(top = 6.dp))
        Spacer(Modifier.height(12.dp))
        Button(onClick = { submit() }, enabled = wait == 0L && text.isNotEmpty()) { Text("Buka") }
        TextButton({ reset = !reset; text = ""; err = "" }) { Text(if (reset) "Kembali ke password" else "Lupa password? Pakai kode reset", fontSize = 12.sp) }
    }
}
