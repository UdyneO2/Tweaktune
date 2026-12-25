package com.tweak.tuner

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.os.Build
import android.util.DisplayMetrics
import android.view.Display
import rikka.shizuku.Shizuku
import java.util.Locale

data class Check(val name: String, val score: Int, val note: String)

object DeviceCheck {
    const val ITEMS = 10
    const val MAX = 100
    const val PASS = 80            // batas lolos: 80 dari 100
    const val FULL = 10            // poin penuh per item
    const val PART = 8             // poin sebagian

    fun run(c: Context): List<Check> =
        listOf(androidVer(), shizuku(c), refreshRate(c), resolution(c), glEs(c), vulkan(c),
            gameMode(c), dashboard(), driver(), ram(c))

    fun total(checks: List<Check>) = checks.sumOf { it.score }

    fun verdict(total: Int) = when {
        total >= PASS -> "Siap"
        total >= 50 -> "Cukup didukung"
        else -> "Dukungan terbatas"
    }

    private fun shizukuReady(): Boolean = try {
        Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (e: Throwable) { false }

    // 1. Versi Android: 13+ = 10, 12 = 8, lebih lama = 0
    private fun androidVer(): Check {
        val sdk = Build.VERSION.SDK_INT
        val s = when { sdk >= 33 -> FULL; sdk >= 31 -> PART; else -> 0 }
        return Check("Versi Android", s, "Android ${Build.VERSION.RELEASE} (SDK $sdk)")
    }

    // 2. Shizuku: jalan + izin = 10, terpasang saja = 8, tidak ada = 0
    private fun shizuku(c: Context): Check {
        val installed = try { c.packageManager.getPackageInfo("moe.shizuku.privileged.api", 0); true } catch (e: Exception) { false }
        val running = try { Shizuku.pingBinder() } catch (e: Throwable) { false }
        val s = when {
            shizukuReady() -> FULL
            installed || running -> PART
            else -> 0
        }
        val note = when {
            shizukuReady() -> "Berjalan, izin diberikan"
            running -> "Berjalan, izin belum diberikan"
            installed -> "Terpasang, belum berjalan"
            else -> "Belum terpasang"
        }
        return Check("Shizuku", s, note)
    }

    // 3. Refresh rate maks: 120 Hz+ = 10, 90 Hz = 8, di bawah = 0
    private fun refreshRate(c: Context): Check {
        val hz = try {
            val dm = c.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            Math.round(dm.getDisplay(Display.DEFAULT_DISPLAY).supportedModes.maxOf { it.refreshRate }).toInt()
        } catch (e: Throwable) { 0 }
        val s = when { hz >= 120 -> FULL; hz >= 90 -> PART; else -> 0 }
        return Check("Refresh rate maks", s, "Layar hingga $hz Hz")
    }

    // 4. Resolusi dan DPI: terbaca = 10, terbaca tapi Shizuku belum siap = 8
    @Suppress("DEPRECATION")
    private fun resolution(c: Context): Check {
        val dm = DisplayMetrics()
        val ok = try {
            val dmr = c.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            dmr.getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(dm)
            dm.widthPixels > 0 && dm.heightPixels > 0 && dm.densityDpi > 0
        } catch (e: Throwable) { false }
        if (!ok) return Check("Resolusi dan DPI", 0, "Tidak terbaca")
        val ready = shizukuReady()
        val note = "${dm.widthPixels} x ${dm.heightPixels} · ${dm.densityDpi} dpi" +
            if (ready) " · bisa diubah lewat wm" else " · butuh Shizuku untuk ubah"
        return Check("Resolusi dan DPI", if (ready) FULL else PART, note)
    }

    // 5. OpenGL ES: 3.2+ = 10, 3.0 = 8, di bawah = 0
    private fun glEs(c: Context): Check {
        val am = c.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val gl = am.deviceConfigurationInfo.reqGlEsVersion
        val s = when { gl >= 0x30002 -> FULL; gl >= 0x30000 -> PART; else -> 0 }
        return Check("OpenGL ES", s, "OpenGL ES ${gl shr 16}.${gl and 0xffff}")
    }

    // 6. Vulkan 1.1+: ada = 10, tidak ada = 0
    private fun vulkan(c: Context): Check {
        val ok = c.packageManager.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_VERSION, 0x401000)
        return Check("Vulkan 1.1+", if (ok) FULL else 0, if (ok) "Vulkan 1.1 tersedia" else "Vulkan 1.1 tidak ada")
    }

    // 7. Game Mode: Android 13+ dengan layanan = 10, Android 12 dengan layanan = 8
    private fun gameMode(c: Context): Check {
        val sdk = Build.VERSION.SDK_INT
        val ada = sdk >= 31 && c.getSystemService("game") != null
        val s = when { ada && sdk >= 33 -> FULL; ada -> PART; else -> 0 }
        val note = when {
            ada && sdk >= 33 -> "Android ${Build.VERSION.RELEASE}: Game Mode tersedia"
            ada -> "Android ${Build.VERSION.RELEASE}: Game Mode tersedia"
            else -> "Butuh Android 12 atau lebih baru"
        }
        return Check("Game Mode", s, note)
    }

    // 8. Game Dashboard: Android 13+ = 10, selain itu = 0
    private fun dashboard(): Check {
        val ok = Build.VERSION.SDK_INT >= 33
        return Check("Game Dashboard", if (ok) FULL else 0,
            if (ok) "Tersedia (Android 13+)" else "Butuh Android 13+")
    }

    // 9. Driver GPU / ANGLE: driver game = 10, ANGLE saja = 8, tidak ada = 0
    private fun driver(): Check {
        val drv = prop("ro.gfx.driver.0")
        if (drv.isNotEmpty()) return Check("Driver GPU / ANGLE", FULL, "Driver game: $drv")
        if (prop("ro.gfx.angle.supported") == "true") return Check("Driver GPU / ANGLE", PART, "ANGLE tersedia")
        return Check("Driver GPU / ANGLE", 0, "Driver game dan ANGLE tidak terdeteksi")
    }

    private fun prop(name: String): String = try {
        val p = Runtime.getRuntime().exec(arrayOf("getprop", name))
        val out = p.inputStream.bufferedReader().use { it.readText() }.trim()
        p.waitFor()
        out
    } catch (e: Exception) { "" }

    // 10. RAM: 8 GB+ = 10, 6 GB+ = 8, di bawah = 0
    private fun ram(c: Context): Check {
        val am = c.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        val gb = info.totalMem / (1024.0 * 1024.0 * 1024.0)
        val s = when { gb >= 8.0 -> FULL; gb >= 6.0 -> PART; else -> 0 }
        return Check("RAM", s, String.format(Locale("id", "ID"), "RAM %.1f GB", gb))
    }
}
