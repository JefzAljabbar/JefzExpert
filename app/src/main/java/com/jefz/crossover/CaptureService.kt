package com.jefz.crossover

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper

class CaptureService : Service() {
    companion object { @Volatile var instance: CaptureService? = null }
    fun refreshNow() { try { refresh(true) } catch (_: Throwable) {} }
    private val handler = Handler(Looper.getMainLooper())
    private var lastText = ""
    private val ticker = object : Runnable { override fun run() { refresh(false); handler.postDelayed(this, 1000) } }
    override fun onBind(i: Intent?): IBinder? = null

    private fun pi(action: String, req: Int) = PendingIntent.getService(this, req,
        Intent(this, CaptureService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun infoText(): String {
        if (!Model.running) return "OFF: semua proses berhenti (rekam layar, crossover, EQ). Ketuk Nyalakan untuk memulai lagi."
        return "EQ ${if (Model.power) "ON" else "OFF (bypass)"} · X: ${X_NAMES[Model.xMode.coerceIn(0, 4)]} · Volume app ${volLabel(Model.vol)} · Rute: ${Xover.route} · Preset: ${Store.activeName ?: "-"}"
    }

    private fun build(text: String): Notification {
        val open = PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        fun act(icon: Int, title: String, a: String, r: Int) =
            Notification.Action.Builder(Icon.createWithResource(this, icon), title, pi(a, r)).build()
        return Notification.Builder(this, "rta").setContentTitle("Jefz Crossover").setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setSmallIcon(android.R.drawable.ic_media_play).setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
            .addAction(
                if (Model.running) act(android.R.drawable.ic_lock_power_off, "Matikan", "toggle", 1)
                else Notification.Action.Builder(Icon.createWithResource(this, android.R.drawable.ic_lock_power_off), "Nyalakan",   // perlu izin rekam layar baru -> buka app & mulai otomatis
                    PendingIntent.getActivity(this, 4, Intent(this, MainActivity::class.java).putExtra("autostart", true)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build())
            .addAction(act(android.R.drawable.ic_media_previous, "Vol -", "voldown", 2))
            .addAction(act(android.R.drawable.ic_media_next, "Vol +", "volup", 3))
            .build()
    }

    private fun refresh(force: Boolean) {
        val t = infoText()
        if (force || t != lastText) { lastText = t; getSystemService(NotificationManager::class.java).notify(1, build(t)) }
    }

    @Suppress("DEPRECATION")
    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        when (i?.action) {
            "toggle" -> { if (Model.running) stopEngineKeepNotif(); return START_NOT_STICKY }
            "volup", "voldown" -> { VolCtl.step(if (i?.action == "volup") 1 else -1); return START_NOT_STICKY }
        }
        val data = i?.getParcelableExtra<Intent>("data")
        val code = i?.getIntExtra("code", 0) ?: 0
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("rta", "RTA", NotificationManager.IMPORTANCE_LOW))
        lastText = infoText()
        var type = if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else ServiceInfo.FOREGROUND_SERVICE_TYPE_MANIFEST
        if (data != null) type = (if (Build.VERSION.SDK_INT >= 30) type else 0) or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        startForeground(1, build(lastText), type)
        var proj: MediaProjection? = null
        if (data != null) {
            val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            proj = mpm.getMediaProjection(code, data)
            proj.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { Engine.stop() }
            }, null)
        }
        Xover.ctx = applicationContext
        instance = this
        Engine.start(proj)
        handler.removeCallbacks(ticker); handler.postDelayed(ticker, 1000)
        return START_NOT_STICKY
    }
    /** Off dari notifikasi: hentikan SEMUA (rekam layar/MediaProjection, mic, EQ-limiter sistem, FX, generator) tapi notifikasi tetap ada untuk Nyalakan lagi. */
    private fun stopEngineKeepNotif() {
        handler.removeCallbacks(ticker)
        try { Store.saveNow(); Engine.stop() } catch (_: Throwable) {}
        try { stopForeground(STOP_FOREGROUND_DETACH) } catch (_: Throwable) {}      // lepas status foreground (indikator rekam layar/mic hilang), notifikasi tetap
        lastText = infoText()
        getSystemService(NotificationManager::class.java).notify(1, build(lastText))
    }

    override fun onDestroy() {
        instance = null
        handler.removeCallbacks(ticker); Engine.stop()
        try { getSystemService(NotificationManager::class.java).cancel(1) } catch (_: Throwable) {}
        super.onDestroy()
    }

    /** Dihapus dari Recent Apps (Close all): matikan SEMUA (capture, EQ/limiter sistem, FX, generator, notifikasi) lalu akhiri proses. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        try { handler.removeCallbacks(ticker); Store.saveNow(); Engine.stop() } catch (_: Throwable) {}
        try { getSystemService(NotificationManager::class.java).cancel(1) } catch (_: Throwable) {}
        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Throwable) {}
        stopSelf()
        android.os.Process.killProcess(android.os.Process.myPid())
    }
}
