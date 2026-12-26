package com.tweak.tuner

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import rikka.shizuku.Shizuku

class SetupActivity : Activity() {

    private lateinit var tvStep1: TextView
    private lateinit var tvStep2: TextView
    private lateinit var tvProgress: TextView
    private lateinit var badge1: TextView
    private lateinit var badge2: TextView
    private lateinit var btnOpen: Button
    private lateinit var btnGrant: Button
    private lateinit var cardId: View
    private lateinit var idResult: View
    private lateinit var tvScore: TextView
    private lateinit var tvVerdict: TextView
    private lateinit var tvRows: TextView
    private lateinit var btnSkip: Button
    private lateinit var btnIdentify: Button
    private lateinit var tvBenchCpu: TextView
    private lateinit var tvBenchGpu: TextView
    private lateinit var tvBenchRam: TextView
    private lateinit var tvBenchNote: TextView
    private lateinit var btnBench: Button
    private var launched = false

    private val prefs by lazy { getSharedPreferences("tweak", Context.MODE_PRIVATE) }

    private val binderListener = Shizuku.OnBinderReceivedListener { runOnUiThread { refresh() } }
    private val deadListener = Shizuku.OnBinderDeadListener { runOnUiThread { refresh() } }
    private val permListener = Shizuku.OnRequestPermissionResultListener { _, _ -> runOnUiThread { refresh() } }

    override fun attachBaseContext(newBase: Context) {
        Night.apply(this, newBase)
        super.attachBaseContext(newBase)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_setup)
        tvStep1 = findViewById(R.id.tvStep1)
        tvStep2 = findViewById(R.id.tvStep2)
        tvProgress = findViewById(R.id.tvProgress)
        badge1 = findViewById(R.id.badge1)
        badge2 = findViewById(R.id.badge2)
        btnOpen = findViewById(R.id.btnOpen)
        btnGrant = findViewById(R.id.btnGrant)
        cardId = findViewById(R.id.cardId)
        idResult = findViewById(R.id.idResult)
        tvScore = findViewById(R.id.tvScore)
        tvVerdict = findViewById(R.id.tvVerdict)
        tvRows = findViewById(R.id.tvRows)
        btnSkip = findViewById(R.id.btnSkip)
        btnIdentify = findViewById(R.id.btnIdentify)
        tvBenchCpu = findViewById(R.id.tvBenchCpu)
        tvBenchGpu = findViewById(R.id.tvBenchGpu)
        tvBenchRam = findViewById(R.id.tvBenchRam)
        tvBenchNote = findViewById(R.id.tvBenchNote)
        btnBench = findViewById(R.id.btnBench)

        if (prefs.getBoolean("id_skip", false)) cardId.visibility = View.GONE
        btnSkip.setOnClickListener {
            prefs.edit().putBoolean("id_skip", true).apply()
            cardId.visibility = View.GONE
        }
        btnIdentify.setOnClickListener { identify() }
        btnBench.setOnClickListener { runBench() }
        showLastBench()

        btnOpen.setOnClickListener {
            val i = packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
            if (i != null) startActivity(i)
            else Toast.makeText(this, "Aplikasi Shizuku belum terpasang", Toast.LENGTH_SHORT).show()
        }
        btnGrant.setOnClickListener {
            if (Shizuku.pingBinder()) Shizuku.requestPermission(100)
        }

        listOf(R.id.hero, R.id.title, R.id.sub, R.id.tvProgress, R.id.cardId, R.id.card1, R.id.card2)
            .forEachIndexed { i, id ->
                findViewById<View>(id).apply {
                    alpha = 0f
                    translationY = 48f
                    animate().alpha(1f).translationY(0f)
                        .setStartDelay(i * 90L).setDuration(380).start()
                }
            }

        Shizuku.addBinderReceivedListenerSticky(binderListener)
        Shizuku.addBinderDeadListener(deadListener)
        Shizuku.addRequestPermissionResultListener(permListener)
        refresh()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onDestroy() {
        Shizuku.removeBinderReceivedListener(binderListener)
        Shizuku.removeBinderDeadListener(deadListener)
        Shizuku.removeRequestPermissionResultListener(permListener)
        super.onDestroy()
    }

    private fun identify() {
        val r = DeviceCheck.run(this)
        val total = DeviceCheck.total(r)
        tvScore.text = "$total/${DeviceCheck.MAX}"
        tvVerdict.text = DeviceCheck.verdict(total)
        tvRows.text = r.joinToString("\n\n") { "${it.name}: ${it.score}/${DeviceCheck.FULL}\n${it.note}" }
        idResult.visibility = View.VISIBLE
        btnIdentify.text = "Recheck"
        btnSkip.text = "Tutup"
    }

    // ───── Benchmark CPU / GPU / RAM ─────
    private fun showLastBench() {
        val last = Bench.load(this)
        if (last == null) {
            tvBenchCpu.text = "CPU  –"
            tvBenchGpu.text = "GPU  –"
            tvBenchRam.text = "RAM  –"
            tvBenchNote.text = "Belum ada hasil"
            return
        }
        tvBenchCpu.text = "CPU  ${Bench.cpuPct(last.cpu).toInt()}%"
        tvBenchGpu.text = "GPU  ${Bench.gpuPct(last.gpu).toInt()}%"
        tvBenchRam.text = "RAM  ${Bench.ramPct(last.ram).toInt()}%"
        tvBenchNote.text = "Cek terakhir: ${Bench.fmtTime(last.at)}"
    }

    private fun runBench() {
        btnBench.isEnabled = false
        btnBench.text = "Menguji…"
        tvBenchNote.text = "Sedang menguji CPU, GPU, dan RAM (30 detik)…"
        Thread {
            val v = try { Bench.run() } catch (e: Throwable) {
                DebugLog.d("benchmark gagal: ${e.javaClass.simpleName}: ${e.message}")
                Bench.Values(0, 0, 0)
            }
            val cmp = Bench.compareAndSave(this, v)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                btnBench.isEnabled = true
                btnBench.text = "Uji sekarang"
                tvBenchCpu.text = "CPU  ${Bench.cpuPct(v.cpu).toInt()}%  ${cmp.cpu}"
                tvBenchGpu.text = "GPU  ${Bench.gpuPct(v.gpu).toInt()}%  ${cmp.gpu}"
                tvBenchRam.text = "RAM  ${Bench.ramPct(v.ram).toInt()}%  ${cmp.ram}"
                tvBenchNote.text = "Cek terakhir: ${Bench.fmtTime(cmp.at)}"
            }
        }.start()
    }

    private fun setBadge(v: TextView, n: String, ok: Boolean) {
        v.text = if (ok) "✔" else n
        v.setBackgroundResource(if (ok) R.drawable.bg_badge_ok else R.drawable.bg_badge)
        v.setTextColor(getColor(if (ok) R.color.t_on_ok else R.color.t_on_primary))
    }

    private fun refresh() {
        val running = Shizuku.pingBinder()
        val granted = running && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED

        setBadge(badge1, "1", running)
        setBadge(badge2, "2", granted)

        tvStep1.text = if (running) "Shizuku berjalan" else "Belum berjalan. Buka Shizuku lalu mulai layanannya."
        tvStep2.text = when {
            granted -> "Izin diberikan"
            running -> "Izinkan Tweak Tuner memakai Shizuku."
            else -> "Menunggu Shizuku berjalan."
        }
        tvProgress.text = when {
            granted -> "Siap"
            running -> "Langkah 2 dari 2"
            else -> "Langkah 1 dari 2"
        }
        btnOpen.visibility = if (running) View.GONE else View.VISIBLE
        btnGrant.visibility = if (granted) View.GONE else View.VISIBLE
        btnGrant.isEnabled = running && !granted

        if (granted && !launched) {
            val checks = try { DeviceCheck.run(this) } catch (e: Throwable) { emptyList() }
            val total = DeviceCheck.total(checks)
            if (checks.isNotEmpty() && total < DeviceCheck.PASS) {
                tvProgress.text = "Perangkat belum didukung ($total/${DeviceCheck.MAX})"
                if (idResult.visibility != View.VISIBLE) identify()
                return
            }
            launched = true
            tvProgress.postDelayed({
                startActivity(Intent(this, MainActivity::class.java))
                finish()
            }, 600)
        }
    }
}