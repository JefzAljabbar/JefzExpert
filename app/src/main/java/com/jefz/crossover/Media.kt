package com.jefz.crossover

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Wajib ada agar app bisa diberi "Akses notifikasi" -> syarat Android untuk membaca & mengontrol sesi media (YouTube, dll). */
class MediaListener : NotificationListenerService()

object MediaCtl {
    var hasAccess by mutableStateOf(false)
    var hasSession by mutableStateOf(false)
    var title by mutableStateOf("")
    var artist by mutableStateOf("")
    var playing by mutableStateOf(false)
    var posMs by mutableLongStateOf(0L)
    var durMs by mutableLongStateOf(0L)
    private var ctl: MediaController? = null
    private var holdUntil = 0L                       // setelah seek, abaikan posisi lama sebentar agar slider tidak loncat balik

    private fun listenerOn(ctx: Context) = NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)

    fun openAccessSettings(ctx: Context) {
        try { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Throwable) {}
    }

    private fun clear() { ctl = null; hasSession = false; title = ""; artist = ""; playing = false; posMs = 0L; durMs = 0L }

    fun refresh(ctx: Context) {
        hasAccess = listenerOn(ctx)
        if (!hasAccess) { clear(); return }
        try {
            val msm = ctx.getSystemService(MediaSessionManager::class.java)
            val list = msm.getActiveSessions(ComponentName(ctx, MediaListener::class.java))
            val pick = list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
                ?: list.firstOrNull { it.sessionToken == ctl?.sessionToken } ?: list.firstOrNull()
            ctl = pick
            if (pick == null) { clear(); return }
            hasSession = true
            val md = pick.metadata
            title = md?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: ""
            artist = md?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: md?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST) ?: ""
            durMs = (md?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L).coerceAtLeast(0L)
            val ps = pick.playbackState
            playing = ps != null && (ps.state == PlaybackState.STATE_PLAYING || ps.state == PlaybackState.STATE_BUFFERING)
            if (SystemClock.elapsedRealtime() >= holdUntil) {
                var p = ps?.position ?: 0L
                if (p < 0L) p = 0L
                if (ps != null && ps.state == PlaybackState.STATE_PLAYING) p += ((SystemClock.elapsedRealtime() - ps.lastPositionUpdateTime) * ps.playbackSpeed).toLong()
                posMs = if (durMs > 0) p.coerceIn(0L, durMs) else p.coerceAtLeast(0L)
            }
        } catch (_: SecurityException) { hasAccess = false; clear() } catch (_: Throwable) {}
    }

    fun playPause() { val c = ctl ?: return; if (playing) c.transportControls.pause() else c.transportControls.play(); playing = !playing }
    fun next() { ctl?.transportControls?.skipToNext() }
    fun prev() { ctl?.transportControls?.skipToPrevious() }
    fun seekFrac(f: Float) {
        val c = ctl ?: return; if (durMs <= 0) return
        val t = (f.coerceIn(0f, 1f) * durMs).toLong()
        c.transportControls.seekTo(t); posMs = t; holdUntil = SystemClock.elapsedRealtime() + 900L
    }
}

private val MACC = Color(0xFF4FC3F7)

private fun fmt(ms: Long): String { val s = (ms / 1000).toInt(); return "%d:%02d".format(s / 60, s % 60) }

/** Teks vertikal (dibaca dari bawah ke atas), dipotong "…" bila lebih panjang dari tinggi yang tersedia. */
private fun Modifier.vertical() = layout { m, c ->
    val p = m.measure(Constraints(minWidth = c.minHeight, maxWidth = c.maxHeight, minHeight = c.minWidth, maxHeight = c.maxWidth))
    layout(p.height, p.width) { p.place(-(p.width / 2 - p.height / 2), -(p.height / 2 - p.width / 2)) }
}

private enum class MB { PREV, PLAY, PAUSE, NEXT }

@Composable
private fun MBtn(kind: MB, enabled: Boolean, onClick: () -> Unit) {
    Canvas(Modifier.size(width = 48.dp, height = 42.dp).alpha(if (enabled) 1f else 0.35f).clickable(enabled = enabled) { onClick() }) {
        val w = size.width; val h = size.height; val c = Color.White
        fun tri(x1: Float, x2: Float) = Path().apply {
            moveTo(w * x1, h * 0.26f); lineTo(w * x1, h * 0.74f); lineTo(w * x2, h * 0.5f); close() }
        when (kind) {
            MB.PLAY -> drawPath(tri(0.36f, 0.70f), c)
            MB.PAUSE -> { drawRect(c, Offset(w * 0.34f, h * 0.26f), Size(w * 0.11f, h * 0.48f)); drawRect(c, Offset(w * 0.55f, h * 0.26f), Size(w * 0.11f, h * 0.48f)) }
            MB.NEXT -> { drawPath(tri(0.28f, 0.60f), c); drawRect(c, Offset(w * 0.64f, h * 0.26f), Size(w * 0.08f, h * 0.48f)) }
            MB.PREV -> {
                drawPath(Path().apply { moveTo(w * 0.72f, h * 0.26f); lineTo(w * 0.72f, h * 0.74f); lineTo(w * 0.40f, h * 0.5f); close() }, c)
                drawRect(c, Offset(w * 0.28f, h * 0.26f), Size(w * 0.08f, h * 0.48f))
            }
        }
    }
}

/** Slider waktu vertikal: bawah = awal lagu, atas = akhir. Lepas jari -> seek. */
@Composable
private fun TimeSlider(frac: Float, enabled: Boolean, onSeek: (Float) -> Unit, mod: Modifier) {
    var drag by remember { mutableStateOf<Float?>(null) }
    val oc by rememberUpdatedState(onSeek); val en by rememberUpdatedState(enabled)
    Canvas(mod.pointerInput(Unit) {
        awaitEachGesture {
            fun f(y: Float) = 1f - (y / size.height).coerceIn(0f, 1f)
            val d = awaitFirstDown()
            if (!en) return@awaitEachGesture
            drag = f(d.position.y)
            do { val e = awaitPointerEvent(); e.changes.firstOrNull()?.let { drag = f(it.position.y); it.consume() } } while (e.changes.any { it.pressed })
            val v = drag; drag = null
            if (v != null) oc(v)
        }
    }) {
        val fr = (drag ?: frac).coerceIn(0f, 1f)
        val cx = size.width / 2; val on = if (enabled) MACC else Color(0xFF607D8B)
        drawLine(Color(0xFF333B45), Offset(cx, 0f), Offset(cx, size.height), 6.dp.toPx(), StrokeCap.Round)
        val y = size.height * (1f - fr)
        drawLine(on, Offset(cx, size.height), Offset(cx, y), 6.dp.toPx(), StrokeCap.Round)
        drawRoundRect(if (enabled) Color.White else Color.Gray, Offset(cx - 11.dp.toPx(), y - 5.dp.toPx()), Size(22.dp.toPx(), 10.dp.toPx()), CornerRadius(4.dp.toPx()))
    }
}

/** Navigasi kiri: prev / play-pause / next, slider waktu vertikal, judul vertikal. */
@Composable
fun MediaStrip() {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) {
        while (true) {
            if (Engine.uiVisible) { withContext(Dispatchers.IO) { MediaCtl.refresh(ctx) }; delay(400) } else delay(1500)
        }
    }
    val has = MediaCtl.hasSession
    val canSeek = has && MediaCtl.durMs > 0
    Column(Modifier.width(60.dp).fillMaxHeight().background(Color(0xFF12171D)).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        MBtn(MB.PREV, has) { MediaCtl.prev() }
        MBtn(if (MediaCtl.playing) MB.PAUSE else MB.PLAY, has) { MediaCtl.playPause() }
        MBtn(MB.NEXT, has) { MediaCtl.next() }
        Spacer(Modifier.height(4.dp))
        Text(if (canSeek) fmt(MediaCtl.durMs) else "--:--", fontSize = 9.sp, color = Color.Gray, maxLines = 1)
        Row(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp)) {
            TimeSlider(if (canSeek) MediaCtl.posMs.toFloat() / MediaCtl.durMs else 0f, canSeek, { MediaCtl.seekFrac(it) },
                Modifier.width(26.dp).fillMaxHeight())
            val label = when {
                !MediaCtl.hasAccess -> "Ketuk: izinkan akses notifikasi"
                !has -> "Tidak ada media"
                MediaCtl.artist.isNotBlank() -> MediaCtl.title + " · " + MediaCtl.artist
                else -> MediaCtl.title
            }
            Box(Modifier.weight(1f).fillMaxHeight().clipToBounds()
                .then(if (!MediaCtl.hasAccess) Modifier.clickable { MediaCtl.openAccessSettings(ctx) } else Modifier),
                contentAlignment = Alignment.Center) {
                Text(label, Modifier.vertical().rotate(-90f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Start, color = if (has) Color.White else Color.Gray)
            }
        }
        Text(if (has) fmt(MediaCtl.posMs) else "0:00", fontSize = 9.sp, color = MACC, maxLines = 1)
    }
}
