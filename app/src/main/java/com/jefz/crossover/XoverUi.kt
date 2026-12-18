package com.jefz.crossover

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** Peran kanal pada judul Tone, mengikuti mode crossover. */
fun chRole(c: Int): String = when (Model.xMode) {
    0 -> if (c == 0) " (Mid+)" else " (Sub)"
    1 -> if (c == 0) " (Sub)" else " (Mid+)"
    else -> ""
}

@Composable
fun XoverTab() {
    val ctx = LocalContext.current
    var t by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(500); t++ } }       // diagnosa diperbarui ~2x/detik
    val lk = isLocked("xover"); val lo = isLocked("xout")
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
        if (t < 0) return@Column
        SecHdr("Crossover", "xover") { resetXover() }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            X_NAMES.forEachIndexed { i, n ->
                FilterChip(selected = Model.xMode == i, onClick = { if (!isLocked("xover")) Model.xMode = i }, label = { Text(n, fontSize = 12.sp) })
            }
        }
        Text("Normal: L = Mid+High, R = Sub.  Swap: kebalikannya.  Mono: kedua jalur dijumlah ke L dan R.  Senyap: tes bocor.  " +
            "Bypass: mono penuh tanpa filter (hanya untuk membandingkan kualitas suara).\n" +
            "Sumber di-mono-kan dulu, lalu dipisah KERAS di frekuensi crossover: tiap jalur hanya berisi bandnya sendiri, EQ tidak bisa membukanya lagi.", fontSize = 10.sp, color = Color.Gray)
        LSlider("Frekuensi crossover (Hz)", Model.xFc, 40f..1000f, "%.0f", lk, def = 100f) { Model.xFc = it; Model.rev++; Eq.request() }
        LSlider("Penyelaras waktu (ms)  + Sub ditunda, - Mid+High ditunda", Model.dly, -20f..20f, "%.1f", lk, def = 0f) { Model.dly = it }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            FilterChip(selected = Model.polMid, onClick = { if (!isLocked("xover")) Model.polMid = !Model.polMid }, label = { Text("Balik polaritas Mid+High", fontSize = 12.sp) })
            FilterChip(selected = Model.polSub, onClick = { if (!isLocked("xover")) Model.polSub = !Model.polSub }, label = { Text("Balik polaritas Sub", fontSize = 12.sp) })
        }
        Text("Kalau suara terasa berlubang/tipis di sekitar frekuensi crossover (kurang berisi): geser penyelaras waktu atau balik polaritas satu jalur, pilih yang paling berisi. Coba juga crossover 150-250 Hz.", fontSize = 10.sp, color = Color.Gray)
        Text("Sumber mono:", fontSize = 11.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf("L+R", "Kiri saja", "Kanan saja").forEachIndexed { i, n ->
                FilterChip(selected = Model.monoSrc == i, onClick = { if (!isLocked("xover")) Model.monoSrc = i }, label = { Text(n, fontSize = 12.sp) })
            }
        }

        SecHdr("Output & volume", "xout") { Model.btOnly = true; Model.forceUnmute = false; VolCtl.set(VOL_ZERO) }
        Text("Volume app: ${volLabel(Model.vol)}   (0 dB = sama dengan level volume alarm HP)", fontSize = 11.sp)
        Slider(Model.vol.toFloat(), { if (!lo) VolCtl.set(it.roundToInt()) }, valueRange = 0f..VOL_STEPS.toFloat(),
            modifier = Modifier.height(28.dp).doubleTap { if (!lo) VolCtl.set(VOL_ZERO) }, enabled = !lo)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            FilterChip(selected = Model.btOnly, onClick = { if (!isLocked("xout")) Model.btOnly = !Model.btOnly },
                label = { Text(if (Model.btOnly) "Hanya Bluetooth" else "Output bebas", fontSize = 12.sp) })
            FilterChip(selected = Model.forceUnmute, onClick = { if (!isLocked("xout")) Model.forceUnmute = !Model.forceUnmute },
                label = { Text("Paksa bunyi", fontSize = 12.sp) })
        }
        FilterChip(selected = Model.antiClip, onClick = { if (!isLocked("xout")) { Model.antiClip = !Model.antiClip; Eq.request() } },
            label = { Text(if (Model.antiClip) "Limiter ON" else "Limiter OFF", fontSize = 12.sp) })
        LSlider("Limiter ceiling (dBFS)", Model.limCeil, -6f..0f, "%.1f", lo, def = -1f) { Model.limCeil = it; Eq.request() }
        FilterChip(selected = Model.autoLoud, onClick = { if (!isLocked("xout")) Model.autoLoud = !Model.autoLoud },
            label = { Text(if (Model.autoLoud) "Auto loudness ON" else "Auto loudness OFF", fontSize = 12.sp) })
        LSlider("Auto loudness: boost maksimum (dB)", Model.autoMax, 0f..18f, "%.0f", lo, def = 9f) { Model.autoMax = it }
        Text("Auto loudness menaikkan Mid+High dan Sub sendiri-sendiri sampai puncaknya ~ -3 dBFS (pelan, tanpa memampatkan keras). Volume app lalu mengatur sisanya.", fontSize = 10.sp, color = Color.Gray)
        FilterChip(selected = Model.alarmMax, onClick = { if (!isLocked("xout")) { Model.alarmMax = !Model.alarmMax; if (Model.running) Xover.setAlarmMax(Model.alarmMax) } },
            label = { Text(if (Model.alarmMax) "Volume alarm HP otomatis MAKS saat app jalan" else "Volume alarm HP dibiarkan", fontSize = 12.sp) })
        Text("Alarm HP dinaikkan ke maksimum selama app jalan agar output sekeras stream Media, lalu dikembalikan saat Stop. Panggilan telepon tidak terpengaruh. Alarm jam yang berbunyi saat app jalan ikut keras.", fontSize = 10.sp, color = Color.Gray)
        Button({
            Model.alarmMax = true; Model.autoLoud = true; Model.autoMax = 12f; Model.antiClip = true; Model.limCeil = -0.5f
            if (Model.running) Xover.setAlarmMax(true)
            VolCtl.set(VOL_ZERO + 3); Eq.request()
        }, contentPadding = PaddingValues(horizontal = 10.dp)) { Text("Mode Lantang (satu ketuk)", fontSize = 12.sp) }
        Text("\"Hanya Bluetooth\" berlaku setelah Stop/Start. Selama rute bukan Bluetooth, output dibisukan agar speaker HP tidak bunyi. " +
            "\"Paksa bunyi\" hanya untuk darurat.", fontSize = 10.sp, color = Color.Gray)

        SecHdr("Diagnosa", "xdiag") { }
        Text(Eq.boostTxt, fontSize = 11.sp, color = Color(0xFFFFB74D))
        Text("Rute output: ${Xover.route}\nPerbaikan rute: ${Xover.repairInfo}\n${Xover.btInfo}\n${Xover.alarmDiag}\n${Xover.diag}", fontSize = 11.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Button({ LevelTest.run() }, contentPadding = PaddingValues(horizontal = 10.dp)) { Text("Uji level stream (mic)", fontSize = 12.sp) }
        }
        Text(LevelTest.result, fontSize = 11.sp)
        Text("Tombol volume fisik: " + (if (VolumeKeyService.connected) "AKTIF" else "NONAKTIF (aktifkan lewat Aksesibilitas)") +
            ", ditekan=${VolCtl.keys}, terakhir=${VolCtl.last}", fontSize = 11.sp, color = if (VolumeKeyService.connected) Color(0xFF69F0AE) else Color(0xFFFFB74D))
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Button({ Xover.repair() }, contentPadding = PaddingValues(horizontal = 10.dp)) { Text("Perbaiki rute", fontSize = 12.sp) }
            Button({ try { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Throwable) {} },
                contentPadding = PaddingValues(horizontal = 10.dp)) { Text("Aksesibilitas", fontSize = 12.sp) }
            Button({ try { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Throwable) {} },
                contentPadding = PaddingValues(horizontal = 10.dp)) { Text("Opsi Developer", fontSize = 12.sp) }
        }
        Text("Cara pakai: Opsi Developer > matikan volume absolut, sambung ulang BT. Volume MEDIA = 0 (suara asli senyap), " +
            "volume ALARM HP = level acuan. Tekan Start. Kalau In senyap, pause lalu play ulang YouTube setelah Start.", fontSize = 10.sp, color = Color.Gray)
    }
}
