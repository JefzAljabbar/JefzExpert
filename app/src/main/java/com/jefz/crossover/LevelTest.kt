package com.jefz.crossover

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.sin

/**
 * Uji level stream: memutar nada 1 kHz -12 dBFS lewat beberapa stream ke Bluetooth yang sama, lalu mengukur hasilnya dengan MIC HP.
 * Selisih antar stream menunjukkan redaman yang dikenakan Android pada tiap stream (stream Alarm yang dipakai app vs stream Media yang dipakai JefzRTA).
 */
object LevelTest {
    var result by mutableStateOf("Belum diuji. Start dulu, jeda musik, dan naikkan volume MEDIA HP ke 100% sebelum menekan tombol.")
    @Volatile private var busy = false

    private fun measure(usage: Int): Float {
        val fs = 48000
        val n = fs * 2
        val data = FloatArray(n * 2)
        for (i in 0 until n) { val v = (0.25 * sin(2.0 * PI * 1000.0 * i / fs)).toFloat(); data[2 * i] = v; data[2 * i + 1] = v }
        val fmt = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(fs).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()
        val attrs = AudioAttributes.Builder().setUsage(usage).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
        val t = AudioTrack.Builder().setAudioAttributes(attrs).setAudioFormat(fmt)
            .setBufferSizeInBytes(data.size * 4).setTransferMode(AudioTrack.MODE_STATIC).build()
        t.write(data, 0, data.size, AudioTrack.WRITE_BLOCKING)
        Xover.a2dpDevice()?.let { t.setPreferredDevice(it) }
        var best = -100f
        try {
            t.play()
            Thread.sleep(700)
            val t0 = System.currentTimeMillis()
            while (System.currentTimeMillis() - t0 < 900) {
                best = max(best, max(Engine.outPeak[0], Engine.outPeak[1]))
                Thread.sleep(30)
            }
        } finally {
            try { t.stop() } catch (_: Throwable) {}
            try { t.release() } catch (_: Throwable) {}
        }
        Thread.sleep(600)
        return best
    }

    private fun idle(): Float {
        var best = -100f
        val t0 = System.currentTimeMillis()
        while (System.currentTimeMillis() - t0 < 800) { best = max(best, max(Engine.outPeak[0], Engine.outPeak[1])); Thread.sleep(30) }
        return best
    }

    fun run() {
        if (busy) return
        if (!Model.running || !Model.power) { result = "Tekan Start dulu dan pastikan tombol ON menyala, supaya mic aktif."; return }
        busy = true
        Thread {
            try {
                result = "Mengukur... jangan ada suara lain (jeda musik). Sekitar 12 detik."
                val noise = idle()
                val alarm = measure(AudioAttributes.USAGE_ALARM)
                val media = measure(AudioAttributes.USAGE_MEDIA)
                val acc = measure(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                val sys = measure(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                val sb = StringBuilder()
                sb.append("Level mic (dBFS) dengan nada yang sama (-12 dBFS), makin mendekati 0 makin keras:\n")
                sb.append("Derau latar: %.1f\n".format(noise))
                sb.append("Stream ALARM (dipakai app ini): %.1f\n".format(alarm))
                sb.append("Stream MEDIA (dipakai JefzRTA): %.1f  (selisih Media - Alarm: %+.1f dB)\n".format(media, media - alarm))
                sb.append("Stream ACCESSIBILITY: %.1f  (%+.1f dB)\n".format(acc, acc - alarm))
                sb.append("Stream SISTEM: %.1f  (%+.1f dB)\n".format(sys, sys - alarm))
                if (media < noise + 4f) sb.append("Media hampir senyap: volume MEDIA HP kemungkinan 0, naikkan ke 100% lalu ulangi.\n")
                result = sb.toString()
            } catch (e: Throwable) {
                result = "Uji gagal: " + e.message
            } finally { busy = false }
        }.start()
    }
}
