package com.tweak.tuner

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

/**
 * Profil otomatis per game. Berjalan sebagai foreground service dan memantau paket di depan
 * lewat Shizuku. Saat game yang punya profil dibuka, profil itu diterapkan. Saat game ditutup,
 * profil kembali ke Harian.
 */
class AutoProfileService : Service() {

    companion object {
        const val ACTION_STOP = "com.tweak.tuner.STOP_AUTO_PROFILE"
        private const val CH = "auto_profile"
        const val KEY_ENABLED = "auto_profile"

        @Volatile var running = false

        fun start(ctx: Context) { ctx.startForegroundService(Intent(ctx, AutoProfileService::class.java)) }
        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, AutoProfileService::class.java)) }
    }

    @Volatile private var alive = false
    private var lastNotif = ""
    private var lastWait = 0L
    private val prefs by lazy { getSharedPreferences("tweak", MODE_PRIVATE) }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopSelf(); return START_NOT_STICKY }
        if (!prefs.getBoolean(KEY_ENABLED, false)) { stopSelf(); return START_NOT_STICKY }
        startFg()
        if (!alive) {
            alive = true; running = true
            DebugLog.d("auto profil: dimulai")
            Thread { loop() }.start()
        }
        return START_STICKY
    }

    private fun profileLabel(p: Int) = when (p) {
        Native.GAMING -> "Gaming"; Native.DAILY -> "Harian"; else -> "Standar"
    }

    private fun buildNotification(text: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 0,
            Intent(this, AutoProfileService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CH)
            .setSmallIcon(R.drawable.ic_speed)
            .setContentTitle("Profil otomatis aktif")
            .setContentText(text)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(0, "Matikan", stop).build())
            .setOngoing(true).build()
    }

    private fun startFg() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "Profil otomatis per game", NotificationManager.IMPORTANCE_LOW))
        val n = buildNotification("Menunggu game")
        if (Build.VERSION.SDK_INT >= 34) startForeground(2, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(2, n)
    }

    private fun notify(text: String) {
        if (text == lastNotif) return
        lastNotif = text
        try {
            getSystemService(NotificationManager::class.java).notify(2, buildNotification(text))
        } catch (e: Exception) { DebugLog.d("auto profil: notifikasi gagal ${e.message}") }
    }

    /** pkg -> profil pilihan dari prefs "game_profiles" ("pkg=1,pkg2=2"). */
    private fun loadMap(): Map<String, Int> {
        val out = hashMapOf<String, Int>()
        prefs.getString("game_profiles", "")?.split(',')?.forEach {
            val kv = it.split('=')
            val v = kv.getOrNull(1)?.toIntOrNull()
            if (kv.size == 2 && v != null && v in Native.GAMING..Native.STANDARD) out[kv[0]] = v
        }
        return out
    }

    /** Paket aplikasi yang sedang tampil di layar depan. */
    private fun fgPackage(s: IShellService): String {
        val out = try {
            s.exec("#nolog\n" +
                "dumpsys activity activities 2>/dev/null | grep -E 'mResumedActivity|topResumedActivity' | head -n 2\n" +
                "echo --\n" +
                "dumpsys window 2>/dev/null | grep -E 'mCurrentFocus|mFocusedApp' | head -n 2\n")
        } catch (e: Exception) { return "" }
        for (l in out.lineSequence()) {
            if (l.contains("mResumedActivity") || l.contains("topResumedActivity") ||
                l.contains("mCurrentFocus") || l.contains("mFocusedApp")) {
                val m = Regex("([A-Za-z][A-Za-z0-9_.]*)/[A-Za-z0-9_.$]+").find(l)
                if (m != null) return m.groupValues[1]
            }
        }
        return ""
    }

    /** Script profil: reset semua modul lalu terapkan profil. Standar = reset saja. */
    private fun buildScript(profile: Int): String? {
        val rev = try { Native.buildRevert(0) } catch (e: Throwable) { null } ?: return null
        if (profile == Native.STANDARD) return rev
        val fps = prefs.getString("fps", "120")?.trim()?.toIntOrNull() ?: 0
        val scale = prefs.getString("scale", "1.00")?.trim()?.replace(',', '.')?.toDoubleOrNull() ?: 0.0
        val games = prefs.getStringSet("games", emptySet())?.joinToString(",") ?: ""
        val rend = prefs.getString("rend", "") ?: ""
        val w = prefs.getInt("wm_w", 0); val h = prefs.getInt("wm_h", 0); val dpi = prefs.getInt("wm_dpi", 0)
        val apply = try {
            Native.buildApply(profile, 0, fps, scale, false, w, h, dpi, games, rend)
        } catch (e: Throwable) { null } ?: return null
        return rev + "\n" + apply
    }

    private fun applyProfile(s: IShellService, profile: Int): Boolean {
        val script = buildScript(profile) ?: return false
        val out = try { s.exec("#nolog\n$script") } catch (e: Exception) { return false }
        if (out.startsWith("ERR")) { DebugLog.d("auto profil exec: ${out.take(160)}"); return false }
        return true
    }

    private fun loop() {
        var activePkg: String? = null
        var activeProfile = 0          // profil yang sedang diterapkan service ini; 0 = belum ada
        while (alive) {
            if (!prefs.getBoolean(KEY_ENABLED, false)) { stopSelf(); break }
            val s = ShellHub.get(applicationContext)
            if (s == null) {
                notify("Menunggu Shizuku")
                if (System.currentTimeMillis() - lastWait > 10000) {
                    lastWait = System.currentTimeMillis(); DebugLog.d("auto profil: menunggu Shizuku")
                }
                sleep(1500); continue
            }
            try {
                val fg = fgPackage(s)
                val target = if (fg.isNotEmpty() && fg != packageName) loadMap()[fg] else null
                if (target != null) {
                    if (activePkg != fg || activeProfile != target) {
                        if (applyProfile(s, target)) {
                            activePkg = fg; activeProfile = target
                            DebugLog.d("auto profil: ${profileLabel(target)} untuk $fg")
                            notify("${profileLabel(target)} · $fg")
                        } else {
                            notify("Gagal menerapkan profil")
                        }
                    }
                } else if (activePkg != null) {
                    // Game ditinggalkan: kembali ke Harian (kecuali sudah Harian).
                    if (activeProfile == Native.DAILY || applyProfile(s, Native.DAILY)) {
                        DebugLog.d("auto profil: kembali ke Harian dari $activePkg")
                        activePkg = null; activeProfile = Native.DAILY
                        notify("Menunggu game")
                    } else {
                        notify("Gagal kembali ke Harian")
                    }
                } else {
                    notify("Menunggu game")
                }
            } catch (e: Exception) {
                DebugLog.d("auto profil loop error: ${e.javaClass.simpleName}: ${e.message}")
            }
            sleep(1500)
        }
    }

    private fun sleep(ms: Long) = try { Thread.sleep(ms) } catch (e: InterruptedException) {}

    override fun onDestroy() {
        alive = false; running = false
        DebugLog.d("auto profil: dihentikan")
        super.onDestroy()
    }
}
