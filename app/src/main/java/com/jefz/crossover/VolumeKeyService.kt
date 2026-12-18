package com.jefz.crossover

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.min
import kotlin.math.sin

/**
 * Layanan Aksesibilitas: hanya membaca tombol volume fisik. Saat engine jalan, tombol mengatur VOLUME APP
 * dan memunculkan panel kaca di tepi kanan (panah = tampilkan/sembunyikan slider volume lain).
 */
class VolumeKeyService : AccessibilityService() {

    companion object {
        @Volatile var connected = false
        @Volatile var instance: VolumeKeyService? = null
        fun onVolChanged() { instance?.h?.post { instance?.panel?.refreshApp() } }
    }

    val h = Handler(Looper.getMainLooper())
    var panel: GlassPanel? = null
    private var expanded = false
    private val hide = Runnable { removePanel() }

    override fun onServiceConnected() { connected = true; instance = this; super.onServiceConnected() }
    override fun onUnbind(intent: Intent?): Boolean { connected = false; instance = null; removePanel(); return super.onUnbind(intent) }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (!Model.running) return false
        val code = event.keyCode
        if (code != KeyEvent.KEYCODE_VOLUME_UP && code != KeyEvent.KEYCODE_VOLUME_DOWN) return false
        val am = getSystemService(AudioManager::class.java)
        if (am.mode != AudioManager.MODE_NORMAL) return false          // saat telepon: biarkan sistem
        if (event.action == KeyEvent.ACTION_DOWN) {
            val up = code == KeyEvent.KEYCODE_VOLUME_UP
            VolCtl.keys++; VolCtl.last = if (up) "naik" else "turun"
            VolCtl.step(if (up) 1 else -1)
            showPanel()
        }
        return true
    }

    private fun showPanel() {
        try {
            if (panel == null) createPanel()
            panel?.refreshAll()
            scheduleHide()
        } catch (_: Throwable) {}
    }

    private fun scheduleHide() { h.removeCallbacks(hide); h.postDelayed(hide, if (expanded) 7000L else 2500L) }

    private fun createPanel() {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val p = GlassPanel(this, { scheduleHide() }, { expanded = !expanded; panel?.setExpanded(expanded); scheduleHide() })
        p.setExpanded(expanded)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT)
        lp.gravity = Gravity.END or Gravity.CENTER_VERTICAL
        lp.x = (6 * resources.displayMetrics.density).toInt()
        wm.addView(p, lp)
        panel = p
    }

    private fun removePanel() {
        h.removeCallbacks(hide)
        try { panel?.let { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it) } } catch (_: Throwable) {}
        panel = null
    }
}

/** Slider vertikal bergaya air: isi bergelombang, pegangan kaca. */
class GlassSlider(ctx: Context) : View(ctx) {
    var max = 100
    var value = 0
        set(v) { field = v.coerceIn(0, max); invalidate() }
    var zeroAt = -1
    var onUser: ((Int) -> Unit)? = null
    private val d = ctx.resources.displayMetrics.density
    private var phase = 0f
    private val pTrack = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x33FFFFFF }
    private val pFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pThumb = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.2f * d; color = 0xCCFFFFFF.toInt() }
    private val pTick = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xAAFFFFFF.toInt(); strokeWidth = 1.5f * d }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val tw = 10f * d; val cx = w / 2
        val top = 8f * d; val bot = h - 8f * d; val th = bot - top
        val tr = RectF(cx - tw / 2, top, cx + tw / 2, bot)
        c.drawRoundRect(tr, tw / 2, tw / 2, pTrack)
        val frac = if (max > 0) value.toFloat() / max else 0f
        val y = bot - th * frac
        // isi air bergelombang, dipotong mengikuti bentuk trek
        val clip = Path().apply { addRoundRect(tr, tw / 2, tw / 2, Path.Direction.CW) }
        c.save(); c.clipPath(clip)
        pFill.shader = LinearGradient(0f, top, 0f, bot, 0xEE9BE7FF.toInt(), 0xEE1E88E5.toInt(), Shader.TileMode.CLAMP)
        val wave = Path()
        wave.moveTo(tr.left, bot); wave.lineTo(tr.left, y)
        var x = tr.left
        while (x <= tr.right) { wave.lineTo(x, y + sin((x * 0.9f + phase).toDouble()).toFloat() * 1.8f * d); x += 2f }
        wave.lineTo(tr.right, bot); wave.close()
        c.drawPath(wave, pFill)
        c.restore()
        if (zeroAt in 1 until max) {
            val zy = bot - th * zeroAt / max
            c.drawLine(cx - tw, zy, cx + tw, zy, pTick)
        }
        // pegangan kaca
        val r = 11f * d
        pThumb.shader = RadialGradient(cx - r * 0.3f, y - r * 0.3f, r * 1.4f, intArrayOf(0xFFFFFFFF.toInt(), 0x99BFEFFF.toInt(), 0x66409CFF), floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(cx, y, r, pThumb)
        c.drawCircle(cx, y, r, pStroke)
        phase += 0.14f
        postInvalidateOnAnimation()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val top = 8f * d; val bot = height - 8f * d
                val f = 1f - ((e.y - top) / (bot - top)).coerceIn(0f, 1f)
                val v = Math.round(f * max)
                if (v != value) { value = v; onUser?.invoke(v) } else onUser?.invoke(v)
                return true
            }
        }
        return true
    }
}

class SliderColumn(ctx: Context, title: String) : LinearLayout(ctx) {
    val titleTv = TextView(ctx)
    val slider = GlassSlider(ctx)
    val valueTv = TextView(ctx)
    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        val d = ctx.resources.displayMetrics.density
        for (tv in listOf(titleTv, valueTv)) {
            tv.setTextColor(Color.WHITE); tv.textSize = 11f; tv.gravity = Gravity.CENTER
            tv.setShadowLayer(3f, 0f, 1f, 0x88000000.toInt())
        }
        titleTv.text = title
        val hpx = min(150f * d, ctx.resources.displayMetrics.heightPixels * 0.36f).toInt()
        addView(titleTv, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        addView(slider, LayoutParams((46f * d).toInt(), hpx))
        addView(valueTv, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
    }
}

/** Panah tampil/sembunyi. */
class ArrowView(ctx: Context, private val isOpen: () -> Boolean) : View(ctx) {
    private val d = ctx.resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.6f * d; color = Color.WHITE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x33FFFFFF }
    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        c.drawRoundRect(RectF(2f * d, 2f * d, w - 2f * d, h - 2f * d), 12f * d, 12f * d, bg)
        val cx = w / 2; val cy = h / 2; val s = 5f * d
        val path = Path()
        if (isOpen()) { path.moveTo(cx - s / 2, cy - s); path.lineTo(cx + s / 2, cy); path.lineTo(cx - s / 2, cy + s) }   // > sembunyikan
        else { path.moveTo(cx + s / 2, cy - s); path.lineTo(cx - s / 2, cy); path.lineTo(cx + s / 2, cy + s) }              // < tampilkan
        c.drawPath(path, p)
    }
}

/** Panel volume bergaya kaca air (frosted). Android 10 tidak punya blur latar sungguhan, jadi efeknya dibuat dari gradasi transparan + kilau + tetes air. */
class GlassPanel(ctx: Context, private val onActivity: () -> Unit, private val onToggle: () -> Unit) : LinearLayout(ctx) {
    private val d = ctx.resources.displayMetrics.density
    private val am = ctx.getSystemService(AudioManager::class.java)
    private val extra = LinearLayout(ctx)
    private val appCol = SliderColumn(ctx, "App")
    private val arrow: ArrowView
    private var shown = false
    private val streams = listOf("Media" to AudioManager.STREAM_MUSIC, "Alarm" to AudioManager.STREAM_ALARM,
        "Dering" to AudioManager.STREAM_RING, "Notif" to AudioManager.STREAM_NOTIFICATION, "Sistem" to AudioManager.STREAM_SYSTEM)
    private val cols = streams.map { SliderColumn(ctx, it.first) }
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glossPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.3f * d; color = 0xAAFFFFFF.toInt() }
    private val edge2 = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f * d; color = 0x22000000 }
    private val drop = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dropEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f * d; color = 0x99FFFFFF.toInt() }
    private val dropHi = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCCFFFFFF.toInt() }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setWillNotDraw(false)
        val pad = (10f * d).toInt()
        setPadding(pad, pad, pad, pad)

        extra.orientation = HORIZONTAL
        cols.forEachIndexed { i, col ->
            val (_, stream) = streams[i]
            col.slider.onUser = { v ->
                try { am.setStreamVolume(stream, v, 0) } catch (_: Throwable) {}
                col.valueTv.text = v.toString()
                onActivity()
            }
            extra.addView(col, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginEnd = (4f * d).toInt() })
        }
        addView(extra, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))

        val main = LinearLayout(ctx)
        main.orientation = VERTICAL
        main.gravity = Gravity.CENTER_HORIZONTAL
        appCol.titleTv.text = "App"
        appCol.slider.max = VOL_STEPS
        appCol.slider.zeroAt = VOL_ZERO
        appCol.slider.onUser = { v -> VolCtl.set(v); appCol.valueTv.text = volLabel(v); onActivity() }
        main.addView(appCol, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        arrow = ArrowView(ctx) { shown }
        arrow.setOnClickListener { onToggle() }
        main.addView(arrow, LayoutParams((40f * d).toInt(), (30f * d).toInt()).apply { topMargin = (4f * d).toInt() })
        addView(main, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
    }

    fun setExpanded(e: Boolean) {
        shown = e
        extra.visibility = if (e) VISIBLE else GONE
        arrow.invalidate()
        if (e) refreshStreams()
    }

    fun refreshApp() {
        appCol.slider.max = VOL_STEPS
        appCol.slider.value = Model.vol
        appCol.valueTv.text = volLabel(Model.vol)
    }

    private fun refreshStreams() {
        streams.forEachIndexed { i, (_, st) ->
            try {
                cols[i].slider.max = am.getStreamMaxVolume(st)
                cols[i].slider.value = am.getStreamVolume(st)
                cols[i].valueTv.text = am.getStreamVolume(st).toString()
            } catch (_: Throwable) {}
        }
    }

    fun refreshAll() { refreshApp(); if (shown) refreshStreams() }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean { onActivity(); return super.dispatchTouchEvent(ev) }

    private fun dropAt(c: Canvas, x: Float, y: Float, r: Float) {
        drop.shader = RadialGradient(x, y, r, intArrayOf(0x00FFFFFF, 0x22FFFFFF, 0x55FFFFFF), floatArrayOf(0f, 0.7f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(x, y, r, drop)
        c.drawCircle(x, y, r, dropEdge)
        c.drawCircle(x - r * 0.35f, y - r * 0.35f, r * 0.25f, dropHi)
    }

    override fun dispatchDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val rad = 26f * d
        val rect = RectF(1.5f * d, 1.5f * d, w - 1.5f * d, h - 1.5f * d)
        // badan kaca: gradasi transparan putih-aqua-biru
        bgPaint.shader = LinearGradient(0f, 0f, w * 0.6f, h, intArrayOf(0x66FFFFFF, 0x4468C8F0, 0x66176FBF), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        c.drawRoundRect(rect, rad, rad, bgPaint)
        // kilau atas
        glossPaint.shader = LinearGradient(0f, 0f, 0f, h * 0.45f, 0x66FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP)
        c.drawRoundRect(RectF(rect.left + 4f * d, rect.top + 4f * d, rect.right - 4f * d, rect.top + h * 0.42f), rad - 4f * d, rad - 4f * d, glossPaint)
        c.drawRoundRect(rect, rad, rad, edge2)
        c.drawRoundRect(rect, rad, rad, edge)
        // tetes air
        dropAt(c, w * 0.18f, h * 0.10f, 5f * d)
        dropAt(c, w * 0.82f, h * 0.30f, 3f * d)
        dropAt(c, w * 0.30f, h * 0.58f, 4f * d)
        dropAt(c, w * 0.86f, h * 0.82f, 6f * d)
        dropAt(c, w * 0.12f, h * 0.90f, 2.5f * d)
        super.dispatchDraw(c)
    }
}
