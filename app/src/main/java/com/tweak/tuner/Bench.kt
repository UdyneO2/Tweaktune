package com.tweak.tuner

import android.content.Context
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20
import android.os.SystemClock
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Date
import java.util.Locale
import java.text.SimpleDateFormat
import kotlin.math.roundToInt

/** Benchmark CPU/GPU/RAM. Hasil dibandingkan dengan cek terakhir. */
object Bench {
    data class Values(val cpu: Long, val gpu: Int, val ram: Long)
    data class Saved(val cpu: Long, val gpu: Int, val ram: Long, val at: Long)
    data class Compare(val cpu: String, val gpu: String, val ram: String, val at: Long)

    private const val P = "tweak"

    // Batas atas acuan untuk mengubah skor mentah menjadi persentase (maks 100%).
    const val CPU_MAX = 6000L
    const val GPU_MAX = 120
    const val RAM_MAX = 30000L

    fun cpuPct(v: Long) = (v.toFloat() / CPU_MAX * 100f).coerceIn(0f, 100f)
    fun gpuPct(v: Int) = (v.toFloat() / GPU_MAX * 100f).coerceIn(0f, 100f)
    fun ramPct(v: Long) = (v.toFloat() / RAM_MAX * 100f).coerceIn(0f, 100f)

    private const val DURATION_MS = 30_000L

    /** Jalankan benchmark 30 detik. Hasil = rata-rata semua sampel. Panggil di thread latar (bukan UI). */
    fun run(): Values {
        val gpuOut = IntArray(1)
        val gpuThread = Thread {
            gpuOut[0] = try { gpuFps(DURATION_MS) } catch (e: Throwable) { 0 }
        }
        gpuThread.start()
        val end = SystemClock.elapsedRealtime() + DURATION_MS
        var cpuSum = 0.0; var cpuN = 0
        var ramSum = 0.0; var ramN = 0
        while (SystemClock.elapsedRealtime() < end) {
            try { val c = Native.benchCpu(); if (c > 0L) { cpuSum += c; cpuN++ } } catch (e: Throwable) { }
            try { val r = Native.benchRam(); if (r > 0L) { ramSum += r; ramN++ } } catch (e: Throwable) { }
        }
        try { gpuThread.join(5000) } catch (e: InterruptedException) { }
        val cpu = if (cpuN > 0) Math.round(cpuSum / cpuN) else 0L
        val ram = if (ramN > 0) Math.round(ramSum / ramN) else 0L
        return Values(cpu, gpuOut[0], ram)
    }

    fun load(c: Context): Saved? {
        val p = c.getSharedPreferences(P, Context.MODE_PRIVATE)
        val at = p.getLong("bench_at", 0L)
        if (at <= 0L) return null
        return Saved(p.getLong("bench_cpu", 0), p.getInt("bench_gpu", 0), p.getLong("bench_ram", 0), at)
    }

    /** Bandingkan dengan hasil terakhir, lalu simpan hasil baru. */
    fun compareAndSave(c: Context, v: Values): Compare {
        val old = load(c)
        val now = System.currentTimeMillis()
        val cmp = Compare(
            delta(old != null, old?.cpu ?: 0L, v.cpu),
            delta(old != null, (old?.gpu ?: 0).toLong(), v.gpu.toLong()),
            delta(old != null, old?.ram ?: 0L, v.ram),
            now
        )
        c.getSharedPreferences(P, Context.MODE_PRIVATE).edit()
            .putLong("bench_cpu", v.cpu).putInt("bench_gpu", v.gpu)
            .putLong("bench_ram", v.ram).putLong("bench_at", now).apply()
        return cmp
    }

    private fun delta(firstExist: Boolean, old: Long, new: Long): String {
        if (!firstExist) return "pertama kali"
        if (old <= 0L || new <= 0L) return "–"
        val pct = ((new - old) * 100.0 / old).roundToInt()
        if (pct == 0) return "sama dengan cek lalu"
        return if (pct > 0) "▲ +$pct% dari cek lalu" else "▼ $pct% dari cek lalu"
    }

    fun fmtTime(at: Long) = SimpleDateFormat("d MMM, HH:mm", Locale("id", "ID")).format(Date(at))

    /** GPU: gambar segitiga ke permukaan di luar layar, rata-rata fps tiap detik selama [durationMs]. */
    private fun gpuFps(durationMs: Long): Int {
        val dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (dpy == EGL14.EGL_NO_DISPLAY) return 0
        val ver = IntArray(2)
        if (!EGL14.eglInitialize(dpy, ver, 0, ver, 1)) return 0
        try {
            val cfgAttr = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val n = IntArray(1)
            if (!EGL14.eglChooseConfig(dpy, cfgAttr, 0, configs, 0, 1, n, 0) || n[0] <= 0) return 0
            val cfg = configs[0] ?: return 0
            val surfAttr = intArrayOf(EGL14.EGL_WIDTH, 256, EGL14.EGL_HEIGHT, 256, EGL14.EGL_NONE)
            val surf = EGL14.eglCreatePbufferSurface(dpy, cfg, surfAttr, 0)
            if (surf == null || surf == EGL14.EGL_NO_SURFACE) return 0
            val ctxAttr = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
            val ctx = EGL14.eglCreateContext(dpy, cfg, EGL14.EGL_NO_CONTEXT, ctxAttr, 0)
            if (ctx == null || ctx == EGL14.EGL_NO_CONTEXT) {
                EGL14.eglDestroySurface(dpy, surf)
                return 0
            }
            if (!EGL14.eglMakeCurrent(dpy, surf, surf, ctx)) {
                EGL14.eglDestroyContext(dpy, ctx)
                EGL14.eglDestroySurface(dpy, surf)
                return 0
            }
            var prog = 0
            val vbo = IntArray(1)
            try {
                val vs = "attribute vec2 p; void main() { gl_Position = vec4(p, 0.0, 1.0); }"
                val fs = "precision mediump float; void main() { gl_FragColor = vec4(0.78, 0.95, 0.21, 1.0); }"
                prog = program(vs, fs) ?: return 0
                val count = 4096
                val buf = ByteBuffer.allocateDirect(count * 2 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
                var i = 0
                while (i < count) {
                    buf.put((((i * 73) % 200) / 100f) - 1f)
                    buf.put((((i * 151) % 200) / 100f) - 1f)
                    i++
                }
                buf.position(0)
                GLES20.glGenBuffers(1, vbo, 0)
                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo[0])
                GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, count * 2 * 4, buf, GLES20.GL_STATIC_DRAW)
                val loc = GLES20.glGetAttribLocation(prog, "p")
                GLES20.glEnableVertexAttribArray(loc)
                GLES20.glVertexAttribPointer(loc, 2, GLES20.GL_FLOAT, false, 8, 0)
                GLES20.glViewport(0, 0, 256, 256)
                GLES20.glUseProgram(prog)
                GLES20.glClearColor(0f, 0f, 0f, 1f)
                val t0 = SystemClock.elapsedRealtime()
                var frames = 0
                var total = 0L
                var winStart = t0
                var winSum = 0.0
                var winN = 0
                while (true) {
                    GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                    GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, count)
                    GLES20.glFinish()
                    frames++
                    total++
                    val now = SystemClock.elapsedRealtime()
                    if (now - winStart >= 1000) {
                        winSum += frames * 1000.0 / (now - winStart)
                        winN++
                        frames = 0
                        winStart = now
                    }
                    if (now - t0 >= durationMs) break
                }
                val dt = SystemClock.elapsedRealtime() - t0
                return if (winN > 0) Math.round(winSum / winN).toInt()
                else if (dt > 0) (total * 1000L / dt).toInt() else 0
            } finally {
                if (vbo[0] != 0) try { GLES20.glDeleteBuffers(1, vbo, 0) } catch (_: Throwable) {}
                if (prog != 0) try { GLES20.glDeleteProgram(prog) } catch (_: Throwable) {}
                EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                EGL14.eglDestroyContext(dpy, ctx)
                EGL14.eglDestroySurface(dpy, surf)
            }
        } finally {
            EGL14.eglTerminate(dpy)
        }
    }

    private fun program(vs: String, fs: String): Int? {
        fun sh(type: Int, src: String): Int {
            val s = GLES20.glCreateShader(type)
            GLES20.glShaderSource(s, src)
            GLES20.glCompileShader(s)
            val ok = IntArray(1)
            GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
            if (ok[0] == 0) { GLES20.glDeleteShader(s); return 0 }
            return s
        }
        val v = sh(GLES20.GL_VERTEX_SHADER, vs)
        val f = sh(GLES20.GL_FRAGMENT_SHADER, fs)
        if (v == 0 || f == 0) return null
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, v)
        GLES20.glAttachShader(p, f)
        GLES20.glLinkProgram(p)
        GLES20.glDeleteShader(v)
        GLES20.glDeleteShader(f)
        val ok = IntArray(1)
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) { GLES20.glDeleteProgram(p); return null }
        return p
    }
}
