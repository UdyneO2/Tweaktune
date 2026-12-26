package com.tweak.tuner

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Overlay FPS + API grafis + GPU. Jalan sebagai foreground service; pengukuran dilakukan oleh
 * script pemantau (Native.buildMonitor) yang berjalan di proses shell lewat Shizuku.
 *
 * HUD: kartu gelap transparan, angka monospasi tetap lebar (tidak bergoyang), label status
 * (LANCAR/CUKUP/BERAT/TUNGGU), baris API + GPU, dan grafik riwayat 24 sampel.
 * Geser untuk pindah posisi, ketuk untuk mode ringkas.
 */
class OverlayService : Service() {

    companion object {
        const val ACTION_STOP = "com.tweak.tuner.STOP_OVERLAY"
        const val ACTION_RELOAD = "com.tweak.tuner.RELOAD_OVERLAY"
        const val ACTION_RESET = "com.tweak.tuner.RESET_OVERLAY"
        private const val CH = "fps_overlay"
        private const val D = "/data/local/tmp"
        private const val HB = "$D/tt_fps.hb"
        private const val OUT = "$D/tt_fps.out"
        private const val STOP = "$D/tt_fps.stop"
        private const val PID = "$D/tt_fps.pid"
        private const val SCRIPT = "$D/tt_fps.sh"
        private const val HIST_MAX = 24

        // Warna HUD (latar gelap): kontras teks utama >= 4.5:1
        private const val C_TEXT = 0xFFFFFFFF.toInt()
        private const val C_MUTED = 0xFFB8BCC4.toInt()
        private const val C_GOOD = 0xFF9CCC65.toInt()
        private const val C_MID = 0xFFFFCA28.toInt()
        private const val C_BAD = 0xFFFF8A80.toInt()

        @Volatile var running = false

        fun start(ctx: Context) { ctx.startForegroundService(Intent(ctx, OverlayService::class.java)) }
        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, OverlayService::class.java)) }
        fun reload(ctx: Context) { ctx.startService(Intent(ctx, OverlayService::class.java).setAction(ACTION_RELOAD)) }
        fun resetPosition(ctx: Context) { ctx.startService(Intent(ctx, OverlayService::class.java).setAction(ACTION_RESET)) }
    }

    private lateinit var wm: WindowManager
    private lateinit var lp: WindowManager.LayoutParams
    private var box: FrameLayout? = null
    private lateinit var tvFpsNum: TextView
    private lateinit var tvFpsUnit: TextView
    private lateinit var tvTier: TextView
    private lateinit var tvSub: TextView
    private lateinit var spark: SparkView
    private lateinit var accent: View
    @Volatile private var alive = false
    private var compactMode = false
    private var lastPkg = ""
    private var hist = ArrayList<Int>()
    private var lastSig = ""
    private var lastLog = 0L
    private var lastNotif = ""
    private var noLine = 0
    private var lastWait = 0L
    private var badCount = 0
    private var diagSig = ""
    private val ui = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("tweak", MODE_PRIVATE) }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { stopSelf(); return START_NOT_STICKY }
            ACTION_RELOAD -> {
                compactMode = prefs.getBoolean("ov_compact", false)
                if (box != null) applyCompact()
                return START_NOT_STICKY
            }
            ACTION_RESET -> {
                prefs.edit().putInt("ov_x", dp(12)).putInt("ov_y", dp(48)).apply()
                if (box != null) { lp.x = dp(12); lp.y = dp(48); clampPosition(save = false) }
                return START_NOT_STICKY
            }
        }
        startFg()
        if (!Settings.canDrawOverlays(this)) { stopSelf(); return START_NOT_STICKY }
        if (box == null) addOverlay()
        if (!alive) {
            alive = true; running = true
            DebugLog.d("overlay: dimulai")
            Thread { loop() }.start()
        }
        return START_NOT_STICKY
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun buildNotification(text: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 0,
            Intent(this, OverlayService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CH)
            .setSmallIcon(R.drawable.ic_speed)
            .setContentTitle("FPS counter aktif")
            .setContentText(text)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(0, "Matikan", stop).build())
            .setOngoing(true).build()
    }

    private fun startFg() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "Penghitung FPS", NotificationManager.IMPORTANCE_LOW))
        val n = buildNotification("Ketuk untuk membuka aplikasi")
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(1, n)
    }

    private fun updateNotification(text: String) {
        if (text == lastNotif) return
        lastNotif = text
        try {
            getSystemService(NotificationManager::class.java).notify(1, buildNotification(text))
        } catch (e: Exception) { DebugLog.d("overlay: notifikasi gagal ${e.message}") }
    }

    private fun addOverlay() {
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        compactMode = prefs.getBoolean("ov_compact", false)
        val density = resources.displayMetrics.density
        val bg = GradientDrawable().apply {
            setColor(0xCC111214.toInt())
            cornerRadius = 12f * density
            setStroke(maxOf(1, density.toInt()), 0x33FFFFFF)
        }
        accent = View(this).apply { setBackgroundColor(C_MUTED) }
        tvFpsNum = TextView(this).apply {
            text = "--"; textSize = 26f; typeface = Typeface.MONOSPACE
            setTextColor(C_TEXT); gravity = Gravity.END or Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(dp(54), LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        tvFpsUnit = TextView(this).apply {
            text = "FPS"; textSize = 11f; typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.08f; setTextColor(C_MUTED)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(5) }
        }
        tvTier = TextView(this).apply {
            text = "TUNGGU"; textSize = 9f; typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.06f; setTextColor(C_MUTED); gravity = Gravity.END or Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(dp(56), LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) }
        }
        tvSub = TextView(this).apply {
            text = ""; textSize = 10f; setTextColor(C_MUTED)
            maxWidth = dp(184); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(2) }
        }
        spark = SparkView(this).apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(dp(84), dp(18)).apply { topMargin = dp(5) }
        }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(tvFpsNum); addView(tvFpsUnit); addView(tvTier)
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            addView(top); addView(tvSub); addView(spark)
        }
        val b = FrameLayout(this).apply {
            background = bg
            minimumWidth = dp(140)
            minimumHeight = dp(48)
            clipToOutline = true
            addView(accent, FrameLayout.LayoutParams(dp(4), FrameLayout.LayoutParams.MATCH_PARENT, Gravity.START))
            addView(content, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.START
            ).apply { marginStart = dp(4) })
        }
        lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = prefs.getInt("ov_x", dp(12)); y = prefs.getInt("ov_y", dp(48))
        }
        // geser dengan jari; ketuk (tanpa geser) = mode ringkas; posisi disimpan dan dijaga di dalam layar
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0; var moved = false
        b.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = lp.x; oy = lp.y; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - sx).toInt(); val dy = (e.rawY - sy).toInt()
                    if (Math.abs(dx) > slop || Math.abs(dy) > slop) moved = true
                    if (moved) {
                        lp.x = ox + dx; lp.y = oy + dy
                        clampPosition(save = false)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) clampPosition(save = true)
                    else toggleCompact()
                }
                MotionEvent.ACTION_CANCEL -> if (moved) clampPosition(save = true)
            }
            true
        }
        wm.addView(b, lp)
        box = b
        b.post { clampPosition(save = true) }
        applyCompact()
    }

    private fun screenSize(): Pair<Int, Int> {
        val m = resources.displayMetrics
        return m.widthPixels to m.heightPixels
    }

    /** Jaga HUD tetap di dalam layar dan tidak menutupi area sistem atas/bawah. */
    private fun clampPosition(save: Boolean) {
        val b = box ?: return
        if (b.width == 0 || b.height == 0) return
        val (sw, sh) = screenSize()
        val minY = dp(24)
        val maxX = maxOf(0, sw - b.width)
        val maxY = maxOf(minY, sh - b.height - dp(16))
        lp.x = lp.x.coerceIn(0, maxX)
        lp.y = lp.y.coerceIn(minY, maxY)
        try { wm.updateViewLayout(b, lp) } catch (e: Exception) {}
        if (save) prefs.edit().putInt("ov_x", lp.x).putInt("ov_y", lp.y).apply()
    }

    private fun applyCompact() {
        if (box == null) return
        tvSub.visibility = if (compactMode || tvSub.text.isEmpty()) View.GONE else View.VISIBLE
        spark.visibility = if (compactMode || hist.size < 2) View.GONE else View.VISIBLE
        box?.post { clampPosition(save = false) }
    }

    private fun toggleCompact() {
        compactMode = !compactMode
        prefs.edit().putBoolean("ov_compact", compactMode).apply()
        applyCompact()
    }

    private fun tierOf(fps: Int): Pair<String, Int> = when {
        fps >= 50 -> "LANCAR" to C_GOOD
        fps >= 30 -> "CUKUP" to C_MID
        else -> "BERAT" to C_BAD
    }

    /** Tampilkan angka FPS + status. [values] null = tanpa data (jangan tambah ke grafik). */
    private fun showFps(values: List<Int>, fps: Int?, tier: String, color: Int, sub: String) = ui.post {
        if (box == null) return@post
        tvFpsNum.text = if (fps == null) "--" else fps.toString()
        tvFpsNum.setTextColor(if (fps == null) C_MUTED else C_TEXT)
        tvTier.text = tier; tvTier.setTextColor(color)
        accent.setBackgroundColor(color)
        tvSub.text = sub; tvSub.visibility = if (compactMode || sub.isEmpty()) View.GONE else View.VISIBLE
        spark.visibility = if (compactMode || values.size < 2) View.GONE else View.VISIBLE
        spark.setData(values, color)
        box?.contentDescription = if (fps == null) "FPS belum tersedia. $tier. $sub"
            else "$fps FPS, $tier. $sub"
    }

    /** Catat ke debug log: saat paket/layer/catatan berubah, atau tiap 15 detik. */
    private fun logFps(p: List<String>) {
        val sig = "${p.getOrElse(0) { "" }}|${p.getOrElse(1) { "" }}|${p.getOrElse(4) { "" }}|${p.getOrElse(6) { "" }}"
        val now = System.currentTimeMillis()
        if (sig == lastSig && now - lastLog < 15000) return
        lastSig = sig; lastLog = now
        DebugLog.d("fps: paket=${p.getOrElse(0) { "" }.ifEmpty { "-" }} api=${p.getOrElse(1) { "-" }} fps=${p.getOrElse(2) { "0" }} " +
            "gpu=${p.getOrElse(3) { "" }} layer=${p.getOrElse(4) { "" }.ifEmpty { "-" }} sampel=${p.getOrElse(5) { "0" }} catatan=${p.getOrElse(6) { "-" }}")
    }

    /** Latar belakang: pastikan script pemantau hidup, kirim detak, baca hasil tiap detik. */
    private fun loop() {
        var started = false
        val poll = "#nolog\necho 1 > $HB\ncat $OUT 2>/dev/null\n"
        while (alive) {
            val s = ShellHub.get(applicationContext)
            if (s == null) {
                showFps(hist.toList(), null, "TUNGGU", C_MUTED, "Shizuku belum siap")
                if (System.currentTimeMillis() - lastWait > 10000) { lastWait = System.currentTimeMillis(); DebugLog.d("overlay: menunggu Shizuku/service") }
                sleep(1000); continue
            }
            try {
                if (!started) {
                    val sc = Native.buildMonitor()
                    if (sc == null) { DebugLog.d("overlay: buildMonitor null (${Native.lastError()})"); showFps(emptyList(), null, "TUNGGU", C_BAD, "Native gagal dimuat"); break }
                    val r = s.exec("#nolog\n" +
                        "echo 1 > $HB\n" +
                        "if [ -f $PID ] && kill -0 \$(cat $PID) 2>/dev/null; then echo started; else\n" +
                        "cat > $SCRIPT <<'TT_MON_EOF'\n$sc\nTT_MON_EOF\n" +
                        "rm -f $STOP\n" +
                        "S=\"\"; command -v setsid >/dev/null 2>&1 && S=setsid\n" +
                        "( \$S sh $SCRIPT </dev/null >/dev/null 2>&1 & ) </dev/null >/dev/null 2>&1\n" +
                        "echo started\nfi\n")
                    started = r.contains("started")
                    DebugLog.d("overlay: start monitor -> ${if (started) "ok" else "gagal: ${r.take(120)}"}")
                    if (!started) { showFps(hist.toList(), null, "TUNGGU", C_BAD, "Gagal memulai monitor"); sleep(2000); continue }
                    noLine = 0
                }
                val line = s.exec(poll).trim().lineSequence().firstOrNull { it.contains('|') }
                if (line == null) {
                    showFps(hist.toList(), null, "TUNGGU", C_MUTED, "Menunggu data monitor")
                    updateNotification("Menunggu data monitor")
                    if (++noLine == 4) {          // monitor belum menulis apa pun: catat diagnosis dan coba mulai ulang
                        val d = s.exec("#nolog\nls -l $D 2>&1 | grep tt_fps\n[ -f $PID ] && kill -0 \$(cat $PID) 2>&1 && echo monitor-hidup || echo monitor-mati\n")
                        DebugLog.d("overlay: tidak ada keluaran monitor\n${d.trim().take(400)}")
                        started = false; noLine = 0
                    }
                } else {
                    noLine = 0
                    val p = line.split('|')
                    logFps(p)
                    val pkgOut = p.getOrElse(0) { "" }
                    val noteOut = p.getOrElse(6) { "" }
                    if (pkgOut != lastPkg) { lastPkg = pkgOut; hist.clear() }
                    if (pkgOut.isNotEmpty() && (noteOut == "nolayer" || noteOut == "novalid")) {
                        if (++badCount == 8 && diagSig != pkgOut) { diagSig = pkgOut; diagnose(s, pkgOut, p.getOrElse(4) { "" }) }
                    } else badCount = 0
                    val api = p.getOrElse(1) { "-" }.let {
                        when (it) { "-", "", "GPU" -> "GPU"; "OpenGL ES" -> "OpenGL"; else -> it }
                    }
                    val fps = p.getOrElse(2) { "0" }.toIntOrNull() ?: 0
                    val gpu = p.getOrElse(3) { "" }
                    val ok = (noteOut == "ok" || noteOut == "timestats") && fps > 0
                    if (ok) {
                        hist.add(fps)
                        while (hist.size > HIST_MAX) hist.removeAt(0)
                        val (tier, color) = tierOf(fps)
                        val sub = listOf(api, gpu).filter { it.isNotEmpty() }.joinToString(" · ")
                        showFps(hist.toList(), fps, tier, color, sub)
                        updateNotification("$fps FPS · $api" + if (gpu.isNotEmpty()) " · $gpu" else "")
                    } else {
                        val (tier, sub, color) = when {
                            noteOut == "nofocus" -> Triple("TUNGGU", "Buka game untuk mulai mengukur", C_MUTED)
                            noteOut == "nolayer" -> Triple("TUNGGU", "Layer game belum ditemukan", C_MUTED)
                            noteOut == "novalid" -> Triple("TUNGGU", "Data frame belum tersedia", C_MUTED)
                            noteOut == "stale" -> Triple("TUNGGU", "Tidak ada frame baru", C_MUTED)
                            else -> Triple("TUNGGU", listOf(api, noteOut).filter { it.isNotEmpty() }.joinToString(" · "), C_MUTED)
                        }
                        showFps(hist.toList(), null, tier, color, sub)
                        updateNotification("Menunggu game")
                    }
                }
            } catch (e: Exception) {
                started = false
                DebugLog.d("overlay loop error: ${e.javaClass.simpleName}: ${e.message}")
            }
            sleep(1000)
        }
    }

    /** Satu kali per paket: catat apa yang dikembalikan SurfaceFlinger supaya mudah dilacak di Debug log. */
    private fun diagnose(s: IShellService, pkg: String, layer: String) {
        if (!Regex("^[A-Za-z0-9_.]+$").matches(pkg)) return
        val l = layer.replace("'", "")
        try {
            val out = s.exec("#nolog\n" +
                "echo '--- latency'; dumpsys SurfaceFlinger --latency '$l' </dev/null 2>&1 | head -n 4\n" +
                "echo '--- timestats'; dumpsys SurfaceFlinger --timestats -dump </dev/null 2>&1 | grep -E 'layerName|packageName|totalFrames' | grep -F -A2 '$pkg' | head -n 9\n" +
                "echo '--- layer'; dumpsys SurfaceFlinger --list </dev/null 2>&1 | grep -F '$pkg' | head -n 5\n")
            DebugLog.d("fps diagnosis $pkg:\n${out.trim().take(700)}")
        } catch (e: Exception) { DebugLog.d("fps diagnosis gagal: ${e.message}") }
    }

    /** Grafik riwayat FPS: garis monospasi tipis, skala minimal 60 fps. */
    private inner class SparkView(context: Context) : View(context) {
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.6f * resources.displayMetrics.density
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private var vals: List<Int> = emptyList()
        private var color = OverlayService.C_MUTED

        fun setData(v: List<Int>, c: Int) {
            vals = v; color = c; invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            if (vals.size < 2 || width == 0) return
            val w = width.toFloat(); val h = height.toFloat()
            val pad = line.strokeWidth
            val maxV = maxOf(vals.maxOrNull() ?: 1, 60).toFloat()
            val stepX = (w - 2 * pad) / (vals.size - 1)
            val path = Path()
            vals.forEachIndexed { i, v ->
                val x = pad + i * stepX
                val y = h - pad - (v.coerceAtLeast(0).toFloat() / maxV) * (h - 2 * pad)
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            line.color = color
            canvas.drawPath(path, line)
        }
    }

    private fun sleep(ms: Long) = try { Thread.sleep(ms) } catch (e: InterruptedException) {}

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        box?.post { clampPosition(save = true) }
    }

    override fun onDestroy() {
        alive = false; running = false
        DebugLog.d("overlay: dihentikan")
        box?.let { try { wm.removeView(it) } catch (e: Exception) {} }
        box = null
        val s = ShellHub.svc
        if (s != null) Thread { try { s.exec("#nolog\ntouch $STOP") } catch (e: Exception) {} }.start()
        super.onDestroy()
    }
}
