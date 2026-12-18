package com.jefz.crossover

import android.Manifest
import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.graphics.drawable.Icon
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Bundle
import android.os.IBinder
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.*
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

class MainActivity : ComponentActivity() {
    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projLauncher.launch(mpm.createScreenCaptureIntent())
    }
    private val projLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val i = Intent(this, CaptureService::class.java)
        if (r.resultCode == RESULT_OK && r.data != null) {
            i.putExtra("code", r.resultCode); i.putExtra("data", r.data)
        }
        ContextCompat.startForegroundService(this, i)
    }

    private fun hideBars() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }
    override fun onWindowFocusChanged(hasFocus: Boolean) { super.onWindowFocusChanged(hasFocus); if (hasFocus) hideBars() }
    override fun onResume() { super.onResume(); hideBars() }
    override fun onStart() { super.onStart(); Engine.uiVisible = true; handleAutostart(intent) }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); handleAutostart(intent) }
    /** "Nyalakan" dari notifikasi: mulai lagi (muncul dialog izin rekam layar). */
    private fun handleAutostart(i: Intent?) {
        if (i?.getBooleanExtra("autostart", false) == true) { i.removeExtra("autostart"); window.decorView.post { if (Gate.unlocked && !Model.running) startAll() } }
    }

    /** Aplikasi dibuang dari Recent Apps (Close all) -> activity selesai: matikan SEMUA lalu akhiri proses. */
    override fun onDestroy() {
        val closing = isFinishing && !isChangingConfigurations
        super.onDestroy()
        if (closing) {
            try { Store.saveNow(); Engine.stop() } catch (_: Throwable) {}
            try { stopService(Intent(this, CaptureService::class.java)) } catch (_: Throwable) {}
            try { getSystemService(NotificationManager::class.java).cancel(1) } catch (_: Throwable) {}
            android.os.Process.killProcess(android.os.Process.myPid())
        }
    }
    // simpan semua pengaturan sebelum aplikasi dijeda / ditutup
    override fun onPause() { super.onPause(); Store.saveNow() }
    override fun onStop() { super.onStop(); Engine.uiVisible = false; Store.saveNow() }

    private var pendingExport: String? = null
    private val exportLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            try { contentResolver.openOutputStream(uri)?.use { it.write((pendingExport ?: "").toByteArray()) }; Store.msg = "Export berhasil" }
            catch (t: Throwable) { Store.msg = "Export gagal" }
        }
        pendingExport = null
    }
    private val importLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try { val txt = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }; if (txt != null) Store.importJson(txt) }
            catch (t: Throwable) { Store.msg = "Import gagal" }
        }
    }
    fun exportPreset(fileName: String, json: String) { pendingExport = json; exportLauncher.launch("$fileName.json") }
    fun importPreset() { importLauncher.launch(arrayOf("*/*")) }

    fun startAll() = permLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS))
    fun stopAll() { stopService(Intent(this, CaptureService::class.java)) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val cf = java.io.File(filesDir, "crash.txt")
        Thread.setDefaultUncaughtExceptionHandler { _, e ->
            try { cf.writeText(android.util.Log.getStackTraceString(e)) } catch (_: Throwable) {}
            android.os.Process.killProcess(android.os.Process.myPid()); System.exit(10)
        }
        if (cf.exists()) {
            val tv = TextView(this).apply { text = cf.readText(); setTextIsSelectable(true); textSize = 11f; setTextColor(Color.WHITE) }
            val btn = Button(this).apply { text = "Lanjut (hapus log)"; setOnClickListener { cf.delete(); recreate() } }
            val ll = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.BLACK); addView(btn)
                addView(ScrollView(this@MainActivity).apply { addView(tv) },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            }
            setContentView(ll); return
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.attributes.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        Xover.ctx = applicationContext
        Xover.cleanupStale()
        Gate.init(this); Store.init(this); Engine.applyFft()
        ViewCompat.setOnApplyWindowInsetsListener(window.decorView) { v, insets ->
            val r = ViewCompat.onApplyWindowInsets(v, insets)
            if (insets.isVisible(WindowInsetsCompat.Type.statusBars())) v.post { hideBars() }
            r
        }
        setContent { if (Gate.unlocked) App(this) else GateScreen() }
    }
}
