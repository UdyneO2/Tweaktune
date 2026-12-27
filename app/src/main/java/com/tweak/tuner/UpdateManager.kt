package com.tweak.tuner

import android.Manifest
import android.app.DownloadManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Pembaruan dalam aplikasi lewat GitHub Release: cek rilis terbaru, kirim notifikasi,
 * unduh APK, lalu pasang lewat notifikasi.
 */
object UpdateManager {
    private const val API = "https://api.github.com/repos/UdyneO2/Tweaktune/releases/latest"
    private const val CHANNEL = "pembaruan"
    private const val NOTIF_UPDATE = 41
    private const val NOTIF_INSTALL = 42
    private const val NOTIF_FAILED = 43
    private const val PREFS = "tweak"
    const val EXTRA_SHOW_UPDATE = "update_show"
    const val EXTRA_INSTALL_UPDATE = "update_install"

    data class Release(
        val tag: String,
        val notes: String,
        val pageUrl: String,
        val apkUrl: String?
    )

    @Volatile private var last: Release? = null
    @Volatile private var activeReceiver: BroadcastReceiver? = null

    fun currentVersion(c: Context): String = try {
        c.packageManager.getPackageInfo(c.packageName, 0).versionName ?: "0"
    } catch (e: Exception) { "0" }

    /** true bila [latest] (misal v2.0) lebih baru dari [current] (misal 1.9). */
    fun isNewer(latest: String, current: String): Boolean {
        fun parts(v: String) = v.trim().lowercase().removePrefix("v").substringBefore('-')
            .split('.').map { it.toIntOrNull() ?: 0 }
        val a = parts(latest)
        val b = parts(current)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    private fun fetchLatest(): Release? {
        val conn = (URL(API).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 8000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "TweakTuner")
        }
        return try {
            if (conn.responseCode !in 200..299) return null
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val o = JSONObject(body)
            var apk: String? = null
            val assets = o.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val a = assets.getJSONObject(i)
                    if (a.optString("name").endsWith(".apk", ignoreCase = true)) {
                        apk = a.optString("browser_download_url")
                        break
                    }
                }
            }
            val tag = o.optString("tag_name").trim()
            if (tag.isEmpty()) null else Release(
                tag = tag,
                notes = o.optString("body").trim(),
                pageUrl = o.optString("html_url"),
                apkUrl = apk?.takeIf { it.isNotBlank() }
            )
        } catch (e: Exception) {
            DebugLog.d("update: gagal cek rilis (${e.javaClass.simpleName}: ${e.message})")
            null
        } finally {
            conn.disconnect()
        }
    }

    private fun cache(app: Context, r: Release) {
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("update_tag", r.tag)
            .putString("update_notes", r.notes)
            .putString("update_page", r.pageUrl)
            .putString("update_apk", r.apkUrl ?: "")
            .apply()
    }

    private fun cached(c: Context): Release? {
        val p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val tag = p.getString("update_tag", null) ?: return null
        return Release(
            tag = tag,
            notes = p.getString("update_notes", "").orEmpty(),
            pageUrl = p.getString("update_page", "").orEmpty(),
            apkUrl = p.getString("update_apk", null)?.takeIf { it.isNotBlank() }
        )
    }

    /** Rilis yang lebih baru dari versi terpasang, atau null. */
    fun release(c: Context): Release? {
        val r = last ?: cached(c)?.also { last = it } ?: return null
        return r.takeIf { isNewer(it.tag, currentVersion(c)) }
    }

    /** Cek rilis di latar belakang. [cb] dipanggil di UI thread dengan rilis baru, atau null. */
    fun check(context: Context, force: Boolean, cb: ((Release?) -> Unit)?) {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (!force && now - prefs.getLong("update_check_at", 0L) < 6L * 3600L * 1000L) {
            Handler(Looper.getMainLooper()).post { cb?.invoke(release(app)) }
            return
        }
        Thread {
            val r = fetchLatest()
            if (r != null) prefs.edit().putLong("update_check_at", now).apply()
            val newer = r?.takeIf { isNewer(it.tag, currentVersion(app)) }
            if (newer != null) {
                last = newer
                cache(app, newer)
                notifyUpdate(app, newer)
            }
            Handler(Looper.getMainLooper()).post { cb?.invoke(newer) }
        }.start()
    }

    /** Unduh APK rilis. Setelah selesai, notifikasi pemasangan muncul. */
    fun download(context: Context, r: Release) {
        val app = context.applicationContext
        val url = r.apkUrl ?: run { openPage(context, r); return }
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val dm = app.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val safeTag = r.tag.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val req = DownloadManager.Request(Uri.parse(url))
            .setTitle("Tweak Tuner ${r.tag}")
            .setDescription("Mengunduh pembaruan")
            .setMimeType("application/vnd.android.package-archive")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalFilesDir(app, Environment.DIRECTORY_DOWNLOADS, "TweakTuner-$safeTag.apk")
        val id = try {
            dm.enqueue(req)
        } catch (e: Exception) {
            DebugLog.d("update: unduh gagal mulai (${e.message})")
            notifyPlain(app, NOTIF_FAILED, "Unduhan gagal", "Buka aplikasi untuk mencoba lagi.")
            return
        }
        val filter = IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE)
        val rc = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                val doneId = i.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
                if (doneId != id) return
                try { app.unregisterReceiver(this) } catch (e: Exception) { }; if (activeReceiver === this) activeReceiver = null
                if (!isDownloadOk(dm, id)) {
                    DebugLog.d("update: unduhan gagal")
                    notifyPlain(app, NOTIF_FAILED, "Unduhan gagal", "Buka aplikasi untuk mencoba lagi.")
                    return
                }
                val uri = dm.getUriForDownloadedFile(id)
                if (uri == null) {
                    notifyPlain(app, NOTIF_FAILED, "Unduhan tidak ditemukan", "Buka aplikasi untuk mencoba lagi.")
                    return
                }
                prefs.edit()
                    .putString("update_apk_uri", uri.toString())
                    .putBoolean("update_install_pending", true)
                    .apply()
                notifyInstall(app, r)
            }
        }
        try {
            activeReceiver?.let { try { app.unregisterReceiver(it) } catch (_: Exception) {} }
            activeReceiver = rc
            if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(rc, filter, Context.RECEIVER_EXPORTED)
            else app.registerReceiver(rc, filter)
        } catch (e: Exception) {
            DebugLog.d("update: daftar penerima gagal (${e.message})")
        }
    }

    private fun isDownloadOk(dm: DownloadManager, id: Long): Boolean = try {
        dm.query(DownloadManager.Query().setFilterById(id))?.use { c ->
            c.moveToFirst() &&
                c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) == DownloadManager.STATUS_SUCCESSFUL
        } ?: false
    } catch (e: Exception) { false }

    fun openPage(context: Context, r: Release) {
        if (r.pageUrl.isBlank()) return
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(r.pageUrl))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            DebugLog.d("update: gagal buka halaman rilis (${e.message})")
        }
    }

    private fun manager(c: Context) = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private fun channel(c: Context): String {
        if (Build.VERSION.SDK_INT >= 26) {
            manager(c).createNotificationChannel(
                NotificationChannel(CHANNEL, "Pembaruan aplikasi", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Info rilis baru dan unduhan pembaruan Tweak Tuner"
                }
            )
        }
        return CHANNEL
    }

    private fun canNotify(c: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun activityIntent(c: Context, extra: String): PendingIntent {
        val i = Intent(c, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(extra, true)
        return PendingIntent.getActivity(
            c, extra.hashCode(), i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun notifyUpdate(c: Context, r: Release) {
        if (!canNotify(c)) return
        val n = Notification.Builder(c, channel(c))
            .setSmallIcon(R.drawable.ic_update)
            .setContentTitle("Tweak Tuner ${r.tag} tersedia")
            .setContentText("Ketuk untuk melihat detail pembaruan")
            .setContentIntent(activityIntent(c, EXTRA_SHOW_UPDATE))
            .setAutoCancel(true)
            .build()
        try { manager(c).notify(NOTIF_UPDATE, n) } catch (e: Exception) { }
    }

    private fun notifyInstall(c: Context, r: Release) {
        if (!canNotify(c)) return
        val n = Notification.Builder(c, channel(c))
            .setSmallIcon(R.drawable.ic_update)
            .setContentTitle("Pembaruan ${r.tag} siap dipasang")
            .setContentText("Ketuk untuk memasang")
            .setContentIntent(activityIntent(c, EXTRA_INSTALL_UPDATE))
            .setAutoCancel(true)
            .build()
        try { manager(c).notify(NOTIF_INSTALL, n) } catch (e: Exception) { }
    }

    private fun notifyPlain(c: Context, id: Int, title: String, text: String) {
        if (!canNotify(c)) return
        val i = Intent(c, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pi = PendingIntent.getActivity(
            c, id, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(c, channel(c))
            .setSmallIcon(R.drawable.ic_update)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        try { manager(c).notify(id, n) } catch (e: Exception) { }
    }
}
