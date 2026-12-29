package com.tweak.tuner

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.graphics.RenderEffect
import android.graphics.Shader
import android.view.Display
import android.view.MotionEvent
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.net.Uri
import android.provider.Settings
import android.widget.BaseAdapter
import android.widget.ImageView
import java.util.concurrent.ConcurrentHashMap
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import rikka.shizuku.Shizuku
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val DIR = "/sdcard/tweak"
private const val LIVE = "/data/local/tmp/tt_live"

class MainActivity : Activity() {

    private data class App(val pkg: String, val label: String)

    // ───── View ─────
    private lateinit var list: ListView
    private lateinit var tvLog: TextView
    private lateinit var tvLogState: TextView
    private lateinit var logDot: View
    private lateinit var logPanel: View
    private lateinit var rowStatus: View
    private lateinit var tvShizuku: TextView
    private lateinit var tvProfile: TextView
    private lateinit var tvProfSub: TextView
    private lateinit var tvSelBig: TextView
    private lateinit var tvSelOf: TextView
    private lateinit var tvCount: TextView
    private var profile = Native.STANDARD            // profil aktif (dibaca dari perangkat saat dibuka)
    private var activeMods: List<String> = emptyList()
    // Info layar aktif (fisik = panel asli, active = nilai wm saat ini)
    private var physW = 0; private var physH = 0; private var physDpi = 0
    private var activeW = 0; private var activeH = 0; private var activeDpi = 0
    private var refreshRates: List<Int> = emptyList()
    private lateinit var pbSel: ProgressBar
    private lateinit var etFps: EditText
    private lateinit var etScale: EditText
    private lateinit var etSize: EditText
    private lateinit var etDpi: EditText
    private lateinit var llModules: LinearLayout
    private lateinit var tvHomeBenchCpu: GaugeView
    private lateinit var tvHomeBenchGpu: GaugeView
    private lateinit var tvHomeBenchRam: GaugeView
    private lateinit var tvHomeBenchCpuDelta: TextView
    private lateinit var tvHomeBenchGpuDelta: TextView
    private lateinit var tvHomeBenchRamDelta: TextView
    private lateinit var tvHomeBenchNote: TextView
    private lateinit var btnHomeBench: Button
    private lateinit var tvUpdateState: TextView
    private lateinit var btnCheckUpdate: Button
    private lateinit var navBar: View
    private lateinit var fabRoot: View
    private lateinit var fabPanel: View
    private lateinit var fabScrim: View
    private lateinit var fabPulse: View
    private lateinit var fabIcon: View
    private lateinit var fabApplyGames: View
    private lateinit var fabQuickFps: View
    private lateinit var fabQuickOverlay: View
    private lateinit var fabQuickTweak: View
    private lateinit var fabQuickDisplay: View
    private lateinit var fabQuickSize: View
    private lateinit var fabResetAll: View
    private var fabOpen = false
    private var fabPulseAnim: ObjectAnimator? = null
    private var llRend: LinearLayout? = null
    private lateinit var swAll: Switch
    private lateinit var adapter: GameAdapter
    private val icons = ConcurrentHashMap<String, Drawable>()
    private var swFps: Switch? = null
    private var tvFpsState: TextView? = null
    private var swFpsCompact: Switch? = null
    private var btnFpsReset: Button? = null
    private var syncingFps = false
    private var swAutoProfile: Switch? = null
    private var tvAutoState: TextView? = null

    // ───── State ─────
    private var items: List<App> = emptyList()
    private val selected = linkedSetOf<String>()
    private var svc: IShellService? = null
    private var binding = false
    private var bindAt = 0L
    private var bindTries = 0
    private var who = ""
    private var mode = "-"            // "service" atau "process"
    private var lastBindErr = ""
    private var lastState = ""
    @Volatile private var liveRunning = false

    // ───── Renderer ─────
    private var rdMask = 3                 // default + native selalu ada
    private var rdDetected = false
    @Volatile private var rdBusy = false
    private val rdKv = hashMapOf<String, String>()
    private val rend = linkedMapOf<String, Int>()   // pkg -> renderer pilihan eksplisit
    private val gameProfiles = linkedMapOf<String, Int>()   // pkg -> profil saat game dibuka

    private val handler = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("tweak", Context.MODE_PRIVATE) }

    private val watcher = object : Runnable {
        override fun run() {
            refreshState()
            handler.postDelayed(this, 2000)
        }
    }

    // Pengganti service lokal: dipakai kalau UserService Shizuku tidak tersambung
    private val local = object : IShellService.Stub() {
        override fun exec(script: String): String = ShellProc.exec(script)
        override fun destroy() {}
    }

    // ───── Shizuku ─────
    private val binderListener = Shizuku.OnBinderReceivedListener { runOnUiThread { refreshState() } }
    private val deadListener = Shizuku.OnBinderDeadListener { svc = null; binding = false; runOnUiThread { refreshState() } }
    private val permListener = Shizuku.OnRequestPermissionResultListener { _, _ -> runOnUiThread { refreshState() } }

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            svc = IShellService.Stub.asInterface(binder)
            ShellHub.svc = svc
            binding = false; mode = "service"
            DebugLog.d("service tersambung")
            detectWho()
        }
        override fun onServiceDisconnected(name: ComponentName) {
            svc = null; binding = false; who = ""; bindTries = 0; mode = "-"
            DebugLog.d("service terputus")
        }
    }

    private val userServiceArgs by lazy {
        val stamp = try {
            (packageManager.getPackageInfo(packageName, 0).lastUpdateTime / 1000L).toInt()
        } catch (e: Exception) { 3 }
        Shizuku.UserServiceArgs(ComponentName(packageName, ShellService::class.java.name))
            .daemon(false).processNameSuffix("shell").debuggable(false).version(stamp)
    }

    override fun attachBaseContext(newBase: Context) {
        Night.apply(this, newBase)
        super.attachBaseContext(newBase)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val oldHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            prefs.edit().putString("last_crash", android.util.Log.getStackTraceString(e)).commit()
            oldHandler?.uncaughtException(t, e)
        }
        DebugLog.d("Aplikasi dibuka")
        DebugLog.d("ABI: ${Build.SUPPORTED_ABIS.joinToString()}")
        try {
            Native.lastError()
            DebugLog.d("native tweakcore dimuat")
        } catch (e: Throwable) {
            DebugLog.d("native GAGAL: ${e.javaClass.simpleName}: ${e.message}")
        }

        list = findViewById(R.id.list)
        list.itemsCanFocus = true          // supaya EditText di header bisa fokus dan keyboard stabil
        tvLog = findViewById(R.id.tvLog)
        tvLogState = findViewById(R.id.tvLogState)
        logDot = findViewById(R.id.logDot)
        logPanel = findViewById(R.id.logPanel)
        findViewById<TextView>(R.id.tvDate).text =
            SimpleDateFormat("EEEE, d MMM", Locale("id", "ID")).format(Date())
        findViewById<Button>(R.id.btnCloseLog).setOnClickListener {
            stopLogAnim()
            logPanel.visibility = View.GONE
        }

        val header = LayoutInflater.from(this).inflate(R.layout.header, list, false)
        list.addHeaderView(header, null, false)
        val footer = LayoutInflater.from(this).inflate(R.layout.footer_game, list, false)
        list.addFooterView(footer, null, false)
        rowStatus = header.findViewById(R.id.rowStatus)
        tvShizuku = header.findViewById(R.id.tvShizuku)
        ObjectAnimator.ofFloat(header.findViewById<View>(R.id.dot), "alpha", 1f, 0.3f).apply {
            duration = 900
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
        }.start()

        tvProfile = header.findViewById(R.id.tvProfile)
        tvProfSub = header.findViewById(R.id.tvProfSub)
        tvSelBig = header.findViewById(R.id.tvSelBig)
        tvSelOf = header.findViewById(R.id.tvSelOf)
        tvCount = header.findViewById(R.id.tvCount)
        pbSel = header.findViewById(R.id.pbSel)
        etFps = header.findViewById(R.id.etFps)
        etScale = header.findViewById(R.id.etScale)
        etSize = header.findViewById(R.id.etSize)
        etDpi = header.findViewById(R.id.etDpi)
        // FPS, skala, ukuran, DPI diubah lewat daftar pilihan, bukan ketik manual
        etFps.isFocusable = false; etFps.isClickable = true; etFps.keyListener = null
        etScale.isFocusable = false; etScale.isClickable = true; etScale.keyListener = null
        etSize.isFocusable = false; etSize.isClickable = true; etSize.keyListener = null
        etDpi.isFocusable = false; etDpi.isClickable = true; etDpi.keyListener = null
        etFps.setOnClickListener { showFpsDialog() }
        etScale.setOnClickListener { showScaleDialog() }
        etSize.setOnClickListener { showSizeDialog() }
        etDpi.setOnClickListener { showDpiDialog() }
        header.findViewById<View>(R.id.cardProfile).setOnClickListener { showProfileDialog() }
        // Aksi cepat: FAB + panel speed dial (fungsi sama seperti kartu lama)
        navBar = findViewById(R.id.navBar)
        fabRoot = findViewById(R.id.fabRoot)
        fabPanel = findViewById(R.id.fabPanel)
        fabScrim = findViewById(R.id.fabScrim)
        fabPulse = findViewById(R.id.fabPulse)
        fabIcon = findViewById(R.id.fabIcon)
        fabApplyGames = findViewById(R.id.fabApplyGames)
        fabQuickFps = findViewById(R.id.fabQuickFps)
        fabQuickOverlay = findViewById(R.id.fabQuickOverlay)
        fabQuickTweak = findViewById(R.id.fabQuickTweak)
        fabQuickDisplay = findViewById(R.id.fabQuickDisplay)
        fabQuickSize = findViewById(R.id.fabQuickSize)
        fabResetAll = findViewById(R.id.fabResetAll)
        fabRoot.setOnClickListener { toggleFab() }
        fabScrim.setOnClickListener { closeFab() }
        fabApplyGames.setOnClickListener { fabAction { applyGames() } }
        fabQuickFps.setOnClickListener { fabAction { applyForGames(Native.M_FPS) } }
        fabQuickOverlay.setOnClickListener { fabAction { applyForGames(Native.M_OVERLAY) } }
        fabQuickTweak.setOnClickListener { fabAction { applyModule(Native.M_TWEAK) } }
        fabQuickDisplay.setOnClickListener { fabAction { applyModule(Native.M_DISPLAY) } }
        fabQuickSize.setOnClickListener { fabAction { applyModule(Native.M_WM) } }
        fabResetAll.setOnClickListener { fabAction { resetAll() } }
        pressScale(fabRoot)
        listOf(fabApplyGames, fabQuickFps, fabQuickOverlay, fabQuickTweak,
            fabQuickDisplay, fabQuickSize, fabResetAll).forEach { pressScale(it) }
        llModules = header.findViewById(R.id.llModules)
        swAll = header.findViewById(R.id.swAll)
        tvHomeBenchCpu = header.findViewById(R.id.tvHomeBenchCpu)
        tvHomeBenchGpu = header.findViewById(R.id.tvHomeBenchGpu)
        tvHomeBenchRam = header.findViewById(R.id.tvHomeBenchRam)
        tvHomeBenchCpuDelta = header.findViewById(R.id.tvHomeBenchCpuDelta)
        tvHomeBenchGpuDelta = header.findViewById(R.id.tvHomeBenchGpuDelta)
        tvHomeBenchRamDelta = header.findViewById(R.id.tvHomeBenchRamDelta)
        tvHomeBenchNote = header.findViewById(R.id.tvHomeBenchNote)
        btnHomeBench = header.findViewById(R.id.btnHomeBench)
        tvHomeBenchCpu.label = "CPU"
        tvHomeBenchGpu.label = "GPU"
        tvHomeBenchRam.label = "RAM"
        tvHomeBenchCpu.accent = getColor(R.color.fab_peach)
        tvHomeBenchGpu.accent = getColor(R.color.fab_peach)
        tvHomeBenchRam.accent = getColor(R.color.bench_ram)
        btnHomeBench.setOnClickListener { runHomeBench() }
        pressScale(btnHomeBench)
        showHomeBench()

        // Daftar game bergaya Pengaturan Apps: ikon, nama, paket, kotak centang
        adapter = GameAdapter()
        list.adapter = adapter
        list.setOnItemClickListener { _, _, pos, _ ->
            val i = pos - list.headerViewsCount
            if (i in items.indices) {
                val pkg = items[i].pkg
                if (!selected.add(pkg)) selected.remove(pkg)
                adapter.notifyDataSetChanged()
                updateSummary()
            }
        }

        loadPrefs()
        fillWmFromDisplay()
        fillFpsFromDisplay()

        footer.findViewById<Button>(R.id.btnAll).setOnClickListener { selected.addAll(items.map { it.pkg }); applyChecks() }
        footer.findViewById<Button>(R.id.btnNone).setOnClickListener { selected.clear(); applyChecks() }
        footer.findViewById<Button>(R.id.btnApplyGames).setOnClickListener { applyGames() }
        swAll.setOnCheckedChangeListener { _, _ -> reload() }
        buildModuleCards()
        list.setOnItemLongClickListener { _, _, pos, _ ->
            val i = pos - list.headerViewsCount
            if (i in items.indices) showGameMenu(items[i].pkg, items[i].label)
            true
        }

        val tw = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { updateSummary() }
        }
        etFps.addTextChangedListener(tw)
        etScale.addTextChangedListener(tw)

        // Tombol "Selesai" di keyboard: tutup keyboard dan lepas fokus
        val done = TextView.OnEditorActionListener { v, id, _ ->
            if (id == EditorInfo.IME_ACTION_DONE) {
                v.clearFocus()
                (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                    .hideSoftInputFromWindow(v.windowToken, 0)
            }
            false
        }
        etDpi.setOnEditorActionListener(done)
        etSize.setOnEditorActionListener(done)

        tvUpdateState = findViewById(R.id.tvUpdateState)
        btnCheckUpdate = findViewById(R.id.btnCheckUpdate)
        btnCheckUpdate.setOnClickListener { checkForUpdate(true) }
        setupPages()
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 8)
        } else {
            UpdateManager.check(this, false, null)
        }
        handleUpdateIntent(intent)

        Shizuku.addBinderReceivedListenerSticky(binderListener)
        Shizuku.addBinderDeadListener(deadListener)
        Shizuku.addRequestPermissionResultListener(permListener)
        reload()
        refreshState()
        updateSummary()
    }

    override fun onResume() {
        super.onResume()
        swFps?.let { syncingFps = true; it.isChecked = OverlayService.running; syncingFps = false }
        updateFpsSettingsUi()
        if (prefs.getBoolean(AutoProfileService.KEY_ENABLED, false) && !AutoProfileService.running) {
            try { AutoProfileService.start(this) } catch (e: Exception) { }
        }
        updateAutoProfileUi()
        handler.postDelayed({ updateAutoProfileUi() }, 500)
        showHomeBench()
        if (prefs.getBoolean("update_install_pending", false) &&
            (Build.VERSION.SDK_INT < 26 || packageManager.canRequestPackageInstalls())) {
            installDownloaded()
        }
        handler.post(watcher)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleUpdateIntent(intent)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 8) UpdateManager.check(this, false, null)
    }

    override fun onPause() {
        handler.removeCallbacks(watcher)
        super.onPause()
    }

    override fun onDestroy() {
        Shizuku.removeBinderReceivedListener(binderListener)
        Shizuku.removeBinderDeadListener(deadListener)
        Shizuku.removeRequestPermissionResultListener(permListener)
        super.onDestroy()
    }

    // ───── Ringkasan di header ─────
    private fun updateSummary() {
        val p = profile
        tvProfile.text = when (p) { Native.GAMING -> "Gaming"; Native.DAILY -> "Harian"; else -> "Standar" }
        val status = when (p) {
            Native.GAMING -> "Aktif · ${etFps.text.toString().ifBlank { "-" }} FPS · skala ${etScale.text.toString().ifBlank { "-" }}"
            Native.DAILY -> "Aktif · hemat baterai"
            else -> if (activeMods.isEmpty()) "Bawaan sistem" else "Modul aktif: ${activeMods.joinToString(", ")}"
        }
        tvProfSub.text = "$status\nKetuk untuk ganti"
        tvSelBig.text = selected.size.toString()
        tvSelOf.text = " dari ${items.size}"
        pbSel.max = maxOf(items.size, 1)
        pbSel.progress = minOf(selected.size, pbSel.max)
        tvCount.text = selected.size.toString()
    }

    // ───── Profil aktif ─────
    private fun profileName(p: Int) = when (p) { Native.GAMING -> "Gaming"; Native.DAILY -> "Harian"; else -> "Standar (bawaan sistem)" }
    private fun profileShort(p: Int) = when (p) { Native.GAMING -> "Gaming"; Native.DAILY -> "Harian"; else -> "Standar" }

    private fun showProfileDialog() {
        val ps = listOf(Native.GAMING, Native.DAILY, Native.STANDARD)
        val labels = ps.map { (if (it == profile) "●  " else "     ") + profileName(it) }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Pilih profil (langsung aktif)")
            .setItems(labels) { _, i -> activateProfile(ps[i]) }
            .setNegativeButton("Batal", null).show()
    }

    /** Memilih profil = reset semua modul dulu, lalu terapkan tweak profil baru. Standar = cukup reset semua. */
    private fun activateProfile(p: Int) {
        if (liveRunning) return toast("Masih ada proses yang berjalan")
        if (p != Native.STANDARD && !gate()) return
        val apply = buildApply(0, p) ?: return
        // Reset semua modul supaya tweak profil lama (termasuk modul bersama) tidak tertinggal.
        val revert = if (p == Native.STANDARD) null else try { Native.buildRevert(0) } catch (e: Throwable) { null }
        val s = if (revert != null) revert + "\n" + apply else apply
        savePrefs()
        DebugLog.d("aktifkan profil ${profileName(p)}")
        runLive(s, p != Native.STANDARD, p != Native.STANDARD && wmInput())
    }

    /** Baca profil aktif dari perangkat (penanda + nilai tweak + backup modul). Dipanggil saat dibuka dan setelah tiap proses. */
    private fun checkStatus() {
        val s = svc ?: ShellHub.svc ?: return
        Thread {
            val script = try { Native.buildStatus() } catch (e: Throwable) { null } ?: return@Thread
            val out = try { s.exec("#nolog\n$script") } catch (e: Exception) {
                DebugLog.d("cek status gagal: ${e.message}"); return@Thread
            }
            var p = Native.STANDARD
            val mods = mutableListOf<String>()
            out.lines().forEach { l ->
                when {
                    l.startsWith("PROFILE ") -> p = when (l.substringAfter(' ').trim()) {
                        "gaming" -> Native.GAMING; "daily" -> Native.DAILY; else -> Native.STANDARD
                    }
                    l.startsWith("MOD ") && l.endsWith("=1") -> mods += l.substring(4, l.length - 2)
                }
            }
            DebugLog.d("status: profil aktif=${profileName(p)}, modul=$mods | ${out.trim().replace("\n", " / ").take(300)}")
            runOnUiThread { profile = p; activeMods = mods; savePrefs(); updateSummary() }
        }.start()
    }

    // ───── Menu ─────
    private fun box(vararg v: View) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(48, 16, 48, 0)
        v.forEach { addView(it) }
    }

    private fun saveProfile() {
        val script = buildApply() ?: return
        val et = EditText(this).apply { hint = "Nama profil"; setSingleLine() }
        AlertDialog.Builder(this).setTitle("Simpan profil").setView(box(et))
            .setNegativeButton("Batal", null)
            .setPositiveButton("Simpan") { _, _ ->
                val name = et.text.toString().trim().replace(Regex("[^A-Za-z0-9_-]"), "_").ifEmpty { "profil" }
                val body = scriptMeta(name, "Profil ${profileName(profile)}") + script.removePrefix("#!/system/bin/sh\n") + "\n"
                run("mkdir -p $DIR\ncat > $DIR/$name.sh <<'TWEAK_EOF'\n$body\nTWEAK_EOF\necho \"Tersimpan: $DIR/$name.sh\"\n")
                handler.postDelayed({ if (page == 1) loadScripts() }, 2500)
            }.show()
    }

    /** Simpan satu file .sh per modul + satu file reset, supaya bisa dijalankan terpisah. */
    private fun saveModules() {
        val et = EditText(this).apply { hint = "Awalan nama file"; setSingleLine() }
        AlertDialog.Builder(this).setTitle("Simpan script per modul").setView(box(et))
            .setNegativeButton("Batal", null)
            .setPositiveButton("Simpan") { _, _ ->
                val name = et.text.toString().trim().replace(Regex("[^A-Za-z0-9_-]"), "_").ifEmpty { "tweak" }
                val prof = currentProfile().let { if (it == Native.STANDARD) Native.GAMING else it }
                val sb = StringBuilder("mkdir -p $DIR\n")
                val files = mutableListOf<String>()
                fun add(file: String, body: String) {
                    sb.append("cat > $DIR/$file <<'TWEAK_EOF'\n$body\nTWEAK_EOF\n")
                    files += file
                }
                for ((bit, mod) in MODULES) {
                    val s = buildApply(bit, prof) ?: return@setPositiveButton
                    add("${name}_$mod.sh", scriptMeta("${name}_$mod", "Modul $mod") + s.removePrefix("#!/system/bin/sh\n"))
                }
                Native.buildRevert(0)?.let { add("${name}_reset.sh", scriptMeta("${name}_reset", "Reset semua modul") + it.removePrefix("#!/system/bin/sh\n")) }
                sb.append("echo \"Tersimpan di $DIR:\"\nls -1 $DIR/${name}_*.sh\n")
                run(sb.toString())
                handler.postDelayed({ if (page == 1) loadScripts() }, 2500)
            }.show()
    }

    private fun scriptCmd(f: String) =
        "F=\"$f\"\n" +
        "T=/data/local/tmp/tt_custom.sh\n" +
        "if [ ! -r \"\$F\" ]; then echo \"Tidak bisa membaca \$F\"; ls -l \"\$F\" 2>&1; exit 1; fi\n" +
        "tr -d '\\r' < \"\$F\" > \$T || { echo 'Gagal menyalin script'; exit 1; }\n" +
        "echo \"Menjalankan \$F\"\n" +
        "sh \$T </dev/null 2>&1\n" +
        "echo \"[selesai, kode keluar \$?]\"\n"

    // ───── Debug ─────
    private fun showDebug() {
        val tv = TextView(this).apply {
            typeface = Typeface.MONOSPACE; textSize = 11f
            setTextIsSelectable(true); setPadding(0, 16, 0, 0)
        }
        val sv = ScrollView(this).apply { addView(tv) }
        val clear = Button(this, null, 0, R.style.Tweak_Button_Tonal).apply { text = "Hapus log" }
        val b = box(clear, sv)
        val h = (420 * resources.displayMetrics.density).toInt()
        sv.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, h)

        var report = ""
        fun load() {
            tv.text = "Memuat…"
            buildReport { r ->
                report = r
                runOnUiThread { tv.text = r; sv.post { sv.fullScroll(View.FOCUS_DOWN) } }
            }
        }

        val dlg = AlertDialog.Builder(this).setTitle("Debug log").setView(b)
            .setPositiveButton("Ekspor", null)
            .setNeutralButton("Muat ulang", null)
            .setNegativeButton("Tutup", null).show()
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { exportDebug(report) }
        dlg.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { load() }
        clear.setOnClickListener { clearLogs { load() } }
        load()
    }

    private fun buildReport(cb: (String) -> Unit) {
        val granted = Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        val crash = prefs.getString("last_crash", null)
        val head = buildString {
            appendLine("== Info ==")
            appendLine("Aplikasi: ${try { packageManager.getPackageInfo(packageName, 0).versionName } catch (e: Exception) { "?" }}")
            appendLine("Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
            appendLine("Perangkat: ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("ABI: ${Build.SUPPORTED_ABIS.joinToString()}")
            appendLine("Shizuku berjalan: ${Shizuku.pingBinder()}")
            appendLine("Versi Shizuku: ${try { Shizuku.getVersion() } catch (e: Throwable) { "?" }}")
            appendLine("Izin: $granted")
            appendLine("Service tersambung: ${svc != null} $who")
            appendLine("Mode eksekusi: $mode")
            if (lastBindErr.isNotEmpty()) appendLine("Error bind terakhir: $lastBindErr")
            if (crash != null) { appendLine(); appendLine("== Crash terakhir =="); appendLine(crash) }
            appendLine()
            appendLine("== Log aplikasi ==")
            appendLine(DebugLog.dump())
            appendLine()
            appendLine("== Log service Shizuku ==")
        }
        val s = svc
        if (s == null || mode == "process") {
            cb(head + "(tidak ada proses service di mode ini, log service tidak tersedia)\n")
            return
        }
        Thread {
            val sl = try { s.exec("#nolog\ntail -c 20000 $SVLOG 2>&1") } catch (e: Exception) { "ERR: ${e.message}" }
            cb(head + sl.ifBlank { "(kosong)" } + "\n")
        }.start()
    }

    private fun clearLogs(done: () -> Unit) {
        DebugLog.clear()
        prefs.edit().remove("last_crash").apply()
        val s = svc
        if (s == null) { done(); return }
        Thread {
            try { s.exec("#nolog\n: > $SVLOG") } catch (e: Exception) { }
            runOnUiThread { done() }
        }.start()
    }

    private fun exportDebug(report: String) {
        if (report.isEmpty()) return toast("Log belum dimuat")
        val name = "debug_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".txt"
        val s = svc
        if (s != null) {
            Thread {
                val out = try {
                    s.exec("#nolog\nmkdir -p $DIR\ncat > $DIR/$name <<'TT_DBG_EOF'\n$report\nTT_DBG_EOF\nls -l $DIR/$name 2>&1")
                } catch (e: Exception) { "ERR: ${e.message}" }
                val ok = out.contains(name) && !out.contains("No such")
                runOnUiThread { toast(if (ok) "Diekspor: $DIR/$name" else "Gagal ekspor: ${out.take(120)}") }
            }.start()
        } else {
            try {
                val dir = getExternalFilesDir(null) ?: filesDir
                val f = java.io.File(dir, name)
                f.writeText(report)
                toast("Diekspor: ${f.absolutePath}")
            } catch (e: Exception) {
                toast("Gagal ekspor: ${e.message}")
            }
        }
    }

    // ───── Shizuku: sambungan service ─────
    private fun detectWho() = Thread {
        val u = try { svc?.exec("#nolog\nid -u")?.trim() } catch (e: Exception) { null }
        who = when (u) { "0" -> "root"; "2000" -> "shell"; else -> "" }
        DebugLog.d("akses: ${who.ifEmpty { "?" }} (mode $mode)")
        runOnUiThread { refreshState(); checkStatus(); if (!rdDetected) detectRenderers(true); loadWmInfo() }
    }.start()

    private fun useFallback(why: String) {
        if (svc != null) return
        svc = local; ShellHub.svc = local; binding = false; mode = "process"
        DebugLog.d("fallback ke Shizuku.newProcess: $why")
        detectWho()
    }

    private fun ensureBind() {
        if (svc != null || !Shizuku.pingBinder() ||
            Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) return

        val lama = try { Shizuku.isPreV11() || Shizuku.getVersion() < 10 } catch (e: Throwable) { false }
        if (lama) { useFallback("Shizuku terlalu lama untuk UserService"); return }

        if (binding && System.currentTimeMillis() - bindAt < 5000) return   // tunggu callback
        if (bindTries >= 1) { useFallback("bind tidak tersambung dalam 5 detik"); return }

        binding = true
        bindAt = System.currentTimeMillis()
        bindTries++
        DebugLog.d("bindUserService dipanggil")
        try {
            Shizuku.bindUserService(userServiceArgs, conn)
        } catch (e: Throwable) {
            lastBindErr = e.message ?: e.javaClass.simpleName
            DebugLog.d("bind error: $lastBindErr")
            useFallback("bind error")
        }
    }

    private fun refreshState() {
        val running = Shizuku.pingBinder()
        val granted = running && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED

        val st = "berjalan=$running izin=$granted service=${svc != null}"
        if (st != lastState) { lastState = st; DebugLog.d("status: $st") }

        if (!running || (svc != null && svc?.asBinder()?.pingBinder() != true)) {
            svc = null; binding = false; who = ""; bindTries = 0; mode = "-"
        }

        rowStatus.visibility = if (running) View.VISIBLE else View.GONE
        tvShizuku.text = when {
            !granted -> "Shizuku aktif, izin belum diberikan"
            svc == null -> "Shizuku aktif · menghubungkan layanan…"
            who.isNotEmpty() -> "Shizuku aktif · $who"
            else -> "Shizuku aktif"
        }
        if (granted) ensureBind()
    }

    /** Jalankan block setelah service siap; menunggu sampai 10 detik. */
    private fun withService(block: (IShellService) -> Unit) {
        svc?.let { block(it); return }
        if (!Shizuku.pingBinder()) return toast("Shizuku tidak berjalan")
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED)
            return toast("Izin Shizuku belum diberikan")
        logStart()
        ensureBind()
        val t0 = System.currentTimeMillis()
        handler.post(object : Runnable {
            override fun run() {
                val s = svc
                when {
                    s != null -> block(s)
                    System.currentTimeMillis() - t0 > 10000 -> { DebugLog.d("timeout menunggu service"); log(diag()) }
                    else -> { ensureBind(); handler.postDelayed(this, 300) }
                }
            }
        })
    }

    private fun diag(): String = buildString {
        appendLine("Service Shizuku tidak tersambung.")
        appendLine("Shizuku berjalan: ${Shizuku.pingBinder()}")
        appendLine("Izin: ${Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED}")
        appendLine("Versi Shizuku: ${try { Shizuku.getVersion() } catch (e: Throwable) { "?" }}")
        if (lastBindErr.isNotEmpty()) appendLine("Error bind: $lastBindErr")
        append("Tanyakan ke udyne @https://t.me/mnrdnn")
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    /** Gate sebelum tweak: Shizuku berjalan, izin ada, dan perangkat cukup didukung. */
    private fun gate(): Boolean {
        val running = try { Shizuku.pingBinder() } catch (e: Throwable) { false }
        val granted = running && try {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (e: Throwable) { false }
        if (!running || !granted) {
            val msg = if (!running) "Shizuku belum berjalan." else "Izin Shizuku belum diberikan."
            AlertDialog.Builder(this).setTitle("Setup belum selesai")
                .setMessage("$msg Jalankan setup dulu sebelum menerapkan tweak.")
                .setPositiveButton("Buka setup") { _, _ -> startActivity(Intent(this, SetupActivity::class.java)) }
                .setNegativeButton("Batal", null).show()
            return false
        }
        val checks = try { DeviceCheck.run(this) } catch (e: Throwable) {
            DebugLog.d("device check gagal: ${e.javaClass.simpleName}: ${e.message}")
            toast("Cek perangkat gagal")
            return false
        }
        val total = DeviceCheck.total(checks)
        if (total < DeviceCheck.PASS) {
            val detail = checks.joinToString("\n") { "• ${it.name}: ${it.score}/${DeviceCheck.FULL}, ${it.note}" }
            AlertDialog.Builder(this).setTitle("Perangkat belum didukung")
                .setMessage("Nilai dukungan $total/${DeviceCheck.MAX}. Tweak tidak diterapkan.\n\n$detail")
                .setPositiveButton("Mengerti", null).show()
            return false
        }
        return true
    }

    // ───── Panel log ─────
    private var typer: ValueAnimator? = null
    private var pulse: ObjectAnimator? = null

    private fun stopLogAnim() {
        typer?.cancel()
        pulse?.cancel()
        logDot.alpha = 1f
    }

    private fun setState(s: String, running: Boolean) {
        tvLogState.text = s
        pulse?.cancel()
        if (running) {
            pulse = ObjectAnimator.ofFloat(logDot, "alpha", 1f, 0.25f).apply {
                duration = 700
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
                start()
            }
        } else logDot.alpha = 1f
    }

    /** Perintah mulai: panel terbuka, lampu berkedip. */
    private fun logStart() {
        stopLogAnim()
        logPanel.visibility = View.VISIBLE
        tvLog.text = ""
        setState("Menjalankan…", true)
    }

    /** Output yang masuk saat proses masih berjalan (live). */
    private fun logLive(text: String) {
        tvLog.text = text
        (tvLog.parent as? ScrollView)?.let { sv -> sv.post { sv.fullScroll(View.FOCUS_DOWN) } }
    }

    private fun logEnd(state: String) = setState(state, false)

    /** Hasil akhir perintah singkat: diketik pelan. */
    private fun log(s: String) {
        stopLogAnim()
        logPanel.visibility = View.VISIBLE
        setState(if (s.startsWith("ERR")) "Gagal" else "Selesai", false)
        if (s.length > 4000) { tvLog.text = s; return }
        val sv = tvLog.parent as? ScrollView
        typer = ValueAnimator.ofInt(0, s.length).apply {
            duration = (s.length * 6L).coerceIn(300L, 1800L)
            addUpdateListener {
                val n = it.animatedValue as Int
                tvLog.text = if (n < s.length) s.substring(0, n) + "▌" else s
                sv?.fullScroll(View.FOCUS_DOWN)
            }
            start()
        }
    }

    // ───── Eksekusi ─────
    /** Perintah singkat: satu panggilan, hasil diketik. */
    private fun run(script: String) = withService { s ->
        logStart()
        DebugLog.d("run: script ${script.length} karakter")
        Thread {
            val out = try { s.exec(script) } catch (e: Exception) { "ERR: ${e.message}" }
            DebugLog.d("selesai: output ${out.length} karakter" + if (out.startsWith("ERR")) " ($out)" else "")
            runOnUiThread { log(out.ifBlank { "(tanpa output)" }) }
        }.start()
    }

    /** Proses panjang: jalan di latar belakang, log dibaca tiap 0,5 detik dan tampil langsung. */
    private fun runLive(script: String, rollbackOnFail: Boolean = false, wmGuard: Boolean = false) {
        if (liveRunning) return toast("Masih ada proses yang berjalan")
        withService { s ->
            liveRunning = true
            logStart()
            DebugLog.d("runLive: script ${script.length} karakter")
            val start = "#nolog\n" +
                "cat > $LIVE.sh <<'TT_EOF'\n$script\nTT_EOF\n" +
                "rm -f $LIVE.log $LIVE.done\n" +
                "( sh $LIVE.sh </dev/null > $LIVE.log 2>&1; echo \$? > $LIVE.done ) </dev/null >/dev/null 2>&1 &\n" +
                "echo started\n"
            val poll = "#nolog\n" +
                "tail -c 20000 $LIVE.log 2>/dev/null\n" +
                "[ -f $LIVE.done ] && printf '\\n__DONE__%s' \"\$(cat $LIVE.done)\"\n"
            Thread {
                try {
                    val first = s.exec(start)
                    if (!first.contains("started")) {
                        DebugLog.d("runLive gagal mulai: ${first.take(200)}")
                        runOnUiThread { logLive("Gagal memulai:\n$first"); logEnd("Gagal") }
                        return@Thread
                    }
                    var last = ""
                    var n = 0
                    while (n++ < 1200) {
                        Thread.sleep(500)
                        val r = s.exec(poll)
                        val m = Regex("__DONE__(-?\\d+)\\s*$").find(r)
                        val text = (if (m != null) r.substring(0, m.range.first) else r).trimEnd()
                        if (text != last) { last = text; runOnUiThread { logLive(text) } }
                        if (m != null) {
                            val code = m.groupValues[1]
                            DebugLog.d("runLive selesai, kode $code")
                            if (code != "0" && rollbackOnFail) {
                                // Terapkan gagal: kembalikan semua modul dari backup supaya layar tidak terkunci.
                                val revOut = try {
                                    val rev = Native.buildRevert(0)
                                    if (rev != null) s.exec("#nolog\n$rev") else "(script reset kosong)"
                                } catch (e: Exception) { "ERR: ${e.message}" }
                                DebugLog.d("apply gagal (kode $code), reset semua dijalankan")
                                val msg = (text + "\n\nTerapkan gagal (kode $code). Mengembalikan semua modul ke bawaan...\n" + revOut).trim()
                                runOnUiThread { logLive(msg); logEnd("Dikembalikan") }
                            } else {
                                runOnUiThread {
                                    logEnd(if (code == "0") "Selesai ✔" else "Selesai · kode $code")
                                    if (code == "0" && wmGuard) wmConfirm()
                                }
                            }
                            checkStatus()
                            loadWmInfo()
                            return@Thread
                        }
                    }
                    runOnUiThread { logEnd("Masih berjalan di latar belakang") }
                } catch (e: Exception) {
                    DebugLog.d("runLive error: ${e.message}")
                    runOnUiThread { logLive("ERR: ${e.message}"); logEnd("Gagal") }
                } finally {
                    liveRunning = false
                }
            }.start()
        }
    }

    private fun currentProfile() = profile

    /** Pilihan eksplisit (jika masih tersedia di perangkat), selain itu bawaan sistem. */
    private fun rendererOf(pkg: String): Int {
        val r = rend[pkg] ?: return Native.R_DEFAULT
        return if (rdMask and (1 shl r) != 0) r else Native.R_DEFAULT
    }

    /** Hanya game yang dipilih eksplisit lewat tekan lama; game lain tidak disentuh. */
    private fun rendererArg() = rend.keys.joinToString(",") { "$it=${Native.RENDERER_NAMES[rendererOf(it)]}" }

    /** modules 0 = bawaan sesuai mode; selain itu hanya modul tersebut. */
    private fun buildApply(modules: Int = 0, profile: Int = currentProfile()): String? {
        val fps = etFps.text.toString().trim().toIntOrNull() ?: 0
        val scale = etScale.text.toString().trim().replace(',', '.').toDoubleOrNull() ?: 0.0
        // Hanya kirim nilai yang berbeda dari layar aktif, supaya wm tidak diubah sia-sia
        val selDpi = etDpi.text.toString().trim().toIntOrNull() ?: 0
        val dpi = if (selDpi > 0 && selDpi != activeDpi) selDpi else 0
        var w = 0; var h = 0
        val size = etSize.text.toString().trim()
        if (size.isNotEmpty()) {
            val m = Regex("""^(\d{3,4})[xX](\d{3,4})$""").matchEntire(size)
                ?: run { toast("Format ukuran: 1080x2400"); return null }
            val sw = m.groupValues[1].toInt(); val sh = m.groupValues[2].toInt()
            if (activeW > 0 && (sw != activeW || sh != activeH)) { w = sw; h = sh }
        }
        return try {
            Native.buildApply(profile, modules, fps, scale, false, w, h, dpi, selected.joinToString(","), rendererArg())
                ?: run { toast(Native.lastError()); null }
        } catch (e: Throwable) {
            DebugLog.d("buildApply gagal: ${e.javaClass.simpleName}: ${e.message}")
            toast("Library native gagal dimuat (cek ABI)")
            null
        }
    }

    // ───── Modul: kartu dengan Terapkan / Reset sendiri ─────
    private val MODULES = listOf(
        Native.M_TWEAK to "tweak", Native.M_OVERLAY to "overlay", Native.M_FPS to "fps",
        Native.M_DISPLAY to "display", Native.M_WM to "wm", Native.M_RENDERER to "renderer",
        Native.M_ANIM to "anim", Native.M_PERF to "perf", Native.M_GOS to "gos",
        Native.M_REFRESH to "refresh", Native.M_SAMSUNG to "samsung"
    )

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun applyModule(mask: Int) {
        val prof = if (profile == Native.STANDARD) Native.GAMING else profile
        if (!gate()) return
        val wmGuard = (mask and Native.M_WM) != 0 && wmInput()
        buildApply(mask, prof)?.let { savePrefs(); runLive(it, true, wmGuard) }
    }

    /** Apakah ukuran atau DPI diisi (dipakai untuk konfirmasi wm). */
    private fun wmInput(): Boolean {
        val curSize = etSize.text.toString().trim()
        val curDpi = etDpi.text.toString().trim().toIntOrNull() ?: 0
        val sizeChanged = curSize.isNotEmpty() && (activeW == 0 || curSize != "${activeW}x${activeH}")
        val dpiChanged = curDpi > 0 && (activeDpi == 0 || curDpi != activeDpi)
        return sizeChanged || dpiChanged
    }

    private fun fillWmFromDisplay() {
        val dm = resources.displayMetrics
        if (activeW == 0) { activeW = dm.widthPixels; activeH = dm.heightPixels }
        if (activeDpi == 0) activeDpi = dm.densityDpi
        if (physW == 0) { physW = activeW; physH = activeH }
        if (physDpi == 0) physDpi = activeDpi
        if (etSize.text.isBlank()) etSize.setText("${activeW}x${activeH}")
        if (etDpi.text.isBlank()) etDpi.setText(activeDpi.toString())
    }

    /** Baca refresh rate yang didukung layar aktif (dibatasi 30-240 Hz). */
    private fun loadRefreshInfo() {
        val dm = getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        val d = dm?.getDisplay(Display.DEFAULT_DISPLAY)
        val rates = sortedSetOf<Int>()
        d?.supportedModes?.forEach {
            val hz = Math.round(it.refreshRate).toInt()
            if (hz in 30..240) rates += hz
        }
        val curHz = d?.refreshRate?.let { Math.round(it).toInt() } ?: 0
        if (curHz in 30..240) rates += curHz
        if (rates.isEmpty()) {
            @Suppress("DEPRECATION")
            val legacy = (getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager)
                .defaultDisplay.refreshRate
            val hz = Math.round(legacy).toInt().coerceIn(60, 240)
            rates += hz
        }
        refreshRates = rates.toList()
    }

    /** FPS awal mengikuti refresh rate maksimum layar aktif. */
    private fun fillFpsFromDisplay() {
        if (refreshRates.isEmpty()) loadRefreshInfo()
        val max = refreshRates.maxOrNull() ?: 60
        val cur = etFps.text.toString().trim().toIntOrNull()
        if (cur == null || cur < 30 || cur > max) etFps.setText(max.toString())
        val sc = etScale.text.toString().trim().replace(',', '.').toDoubleOrNull()
        if (sc == null || sc < 0.30 || sc > 1.00) etScale.setText("1.00")
    }

    private fun showFpsDialog() {
        if (refreshRates.isEmpty()) loadRefreshInfo()
        val vals = refreshRates.toMutableList()
        val max = vals.maxOrNull() ?: 60
        val cur = etFps.text.toString().trim().toIntOrNull() ?: max
        if (cur in 30..max && cur !in vals) { vals += cur; vals.sort() }
        val opts = vals.map { hz ->
            val note = when {
                hz == max -> " · maks layar"
                hz == 60 -> " · hemat baterai"
                else -> ""
            }
            "$hz Hz$note"
        }
        val idx = vals.indexOf(cur).let { if (it < 0) vals.size - 1 else it }
        AlertDialog.Builder(this).setTitle("Pilih FPS maks")
            .setSingleChoiceItems(opts.toTypedArray(), idx) { d, i ->
                etFps.setText(vals[i].toString()); d.dismiss()
            }
            .setNegativeButton("Batal", null).show()
    }

    private fun showScaleDialog() {
        val pcts = listOf(100, 90, 80, 75, 67, 60, 50, 40, 30)
        val vals = pcts.map { String.format(Locale.US, "%.2f", it / 100.0) }
        val opts = pcts.mapIndexed { i, pct ->
            val note = when (pct) {
                100 -> " · resolusi asli"
                50 -> " · paling ringan"
                else -> ""
            }
            "$pct% (${vals[i]})$note"
        }
        val cur = etScale.text.toString().trim().replace(',', '.')
        val idx = vals.indexOf(cur).let { if (it < 0) 0 else it }
        AlertDialog.Builder(this).setTitle("Pilih skala resolusi")
            .setSingleChoiceItems(opts.toTypedArray(), idx) { d, i ->
                etScale.setText(vals[i]); d.dismiss()
            }
            .setNegativeButton("Batal", null).show()
    }

    private fun parseWmSize(s: String): Pair<Int, Int>? {
        val m = Regex("""^(\d+)x(\d+)$""").matchEntire(s.trim())
        return m?.let { it.groupValues[1].toInt() to it.groupValues[2].toInt() }
    }

    private fun loadWmInfo() {
        val s = svc ?: return
        Thread {
            val out = try { s.exec("#nolog\nwm size\nwm density") } catch (e: Exception) { "" }
            var pW = 0; var pH = 0; var aW = 0; var aH = 0; var pD = 0; var aD = 0
            for (line in out.lines()) {
                val t = line.trim()
                when {
                    t.startsWith("Physical size:") -> parseWmSize(t.substringAfter(':'))?.let { (w, h) -> pW = w; pH = h }
                    t.startsWith("Override size:") -> parseWmSize(t.substringAfter(':'))?.let { (w, h) -> aW = w; aH = h }
                    t.startsWith("Physical density:") -> t.substringAfter(':').trim().toIntOrNull()?.let { pD = it }
                    t.startsWith("Override density:") -> t.substringAfter(':').trim().toIntOrNull()?.let { aD = it }
                }
            }
            if (pW == 0) { pW = aW; pH = aH }
            if (aW == 0) { aW = pW; aH = pH }
            if (pD == 0) { pD = aD }
            if (aD == 0) { aD = pD }
            runOnUiThread {
                physW = pW; physH = pH; physDpi = pD
                activeW = aW; activeH = aH; activeDpi = aD
                if (etSize.text.isBlank()) etSize.setText("${activeW}x${activeH}")
                if (etDpi.text.isBlank()) etDpi.setText(activeDpi.toString())
            }
        }.start()
    }

    private fun showSizeDialog() {
        if (physW == 0 || physH == 0) { loadWmInfo(); toast("Memuat info layar…"); return }
        val shortSide = minOf(physW, physH)
        val longSide = maxOf(physW, physH)
        val portrait = physH >= physW
        val standards = listOf("WQHD+" to 1440, "FHD" to 1080, "HD" to 720, "SD" to 480)
        val opts = mutableListOf<String>()
        val vals = mutableListOf<Pair<Int, Int>>()
        opts += "Asli · ${physW}x${physH}"; vals += physW to physH
        for ((name, ts) in standards) {
            // Jangan lebih dari 150% panel (batas aman wm), dan jangan duplikat pilihan lain.
            if (ts * 100 > shortSide * 150) continue
            val ls = (longSide * ts / shortSide).let { if (it % 2 == 1) it + 1 else it }
            val (w, h) = if (portrait) ts to ls else ls to ts
            if (vals.any { it.first == w && it.second == h }) continue
            opts += "$name · ${w}x${h}"; vals += w to h
        }
        val cur = etSize.text.toString().trim()
        val idx = vals.indexOfFirst { "${it.first}x${it.second}" == cur }.let { if (it < 0) 0 else it }
        AlertDialog.Builder(this).setTitle("Pilih ukuran layar")
            .setSingleChoiceItems(opts.toTypedArray(), idx) { d, i ->
                val (w, h) = vals[i]
                etSize.setText("${w}x${h}")
                val newDpi = (physDpi * minOf(w, h) / shortSide).coerceIn(120, 800)
                etDpi.setText(newDpi.toString())
                d.dismiss()
            }
            .setNegativeButton("Batal", null).show()
    }

    private fun showDpiDialog() {
        if (physDpi == 0) { loadWmInfo(); toast("Memuat info layar…"); return }
        // DPI acuan mengikuti ukuran layar yang dipilih, supaya tidak terlalu kecil/ekstrem.
        val physShort = minOf(physW, physH)
        val selShort = parseWmSize(etSize.text.toString())?.let { minOf(it.first, it.second) } ?: physShort
        val baseDpi = if (physShort > 0) (physDpi * selShort / physShort).coerceIn(120, 800) else physDpi
        val pcts = listOf(100, 90, 80, 75, 67, 50)
        val opts = pcts.map { pct -> "${(baseDpi * pct / 100).coerceIn(120, 800)} dpi (${pct}%)" }
        val vals = pcts.map { (baseDpi * it / 100).coerceIn(120, 800) }
        val cur = etDpi.text.toString().trim().toIntOrNull() ?: baseDpi
        val idx = vals.indexOf(cur).let { if (it < 0) 0 else it }
        AlertDialog.Builder(this).setTitle("Pilih DPI")
            .setSingleChoiceItems(opts.toTypedArray(), idx) { d, i ->
                etDpi.setText(vals[i].toString()); d.dismiss()
            }
            .setNegativeButton("Batal", null).show()
    }

    /** Konfirmasi ukuran/DPI baru. Tanpa konfirmasi, wm dikembalikan otomatis setelah 15 detik. */
    private fun wmConfirm() {
        val msg = TextView(this).apply { setPadding(dp(20), dp(12), dp(20), 0); textSize = 15f }
        var left = 15
        fun render(n: Int) {
            msg.text = "Ukuran/DPI baru sudah diterapkan.\n\nTekan Simpan untuk memakai nilai ini. " +
                "Tanpa konfirmasi, ukuran dan DPI dikembalikan otomatis dalam $n detik."
        }
        render(left)
        val dlg = AlertDialog.Builder(this)
            .setTitle("Simpan ukuran layar?")
            .setView(msg)
            .setPositiveButton("Simpan", null)
            .setNegativeButton("Kembalikan sekarang", null)
            .setCancelable(false)
            .create()
        val tick = object : Runnable {
            override fun run() {
                left--
                if (left <= 0) {
                    dlg.dismiss()
                    toast("Ukuran/DPI dikembalikan otomatis")
                    return
                }
                render(left)
                handler.postDelayed(this, 1000)
            }
        }
        dlg.setOnShowListener {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                handler.removeCallbacks(tick)
                withService { s ->
                    Thread {
                        try { s.exec("touch /data/local/tmp/tt_wm.keep") } catch (e: Exception) {
                            DebugLog.d("wm keep gagal: ${e.message}")
                        }
                    }.start()
                }
                dlg.dismiss()
                toast("Ukuran/DPI disimpan")
            }
            dlg.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
                handler.removeCallbacks(tick)
                dlg.dismiss()
                resetModule(Native.M_WM)
            }
            handler.postDelayed(tick, 1000)
        }
        dlg.setOnDismissListener { handler.removeCallbacks(tick) }
        dlg.show()
    }

    /** Terapkan overlay + kunci FPS hanya untuk game yang dipilih di daftar. */
    private fun applyGames() {
        if (selected.isEmpty()) return toast("Pilih game dulu")
        val prof = if (profile == Native.STANDARD) Native.GAMING else profile
        if (!gate()) return
        buildApply(Native.M_OVERLAY or Native.M_FPS, prof)?.let { savePrefs(); runLive(it, true) }
    }

    /** Darurat: satu tombol untuk mengembalikan semua modul ke bawaan, selalu bisa dipakai. */
    private fun resetAll() {
        val script = try { Native.buildRevert(0) } catch (e: Throwable) {
            DebugLog.d("buildRevert gagal: ${e.javaClass.simpleName}: ${e.message}")
            toast("Library native gagal dimuat (cek ABI)"); return
        } ?: return toast("Gagal membuat script reset")
        withService { s ->
            logStart()
            DebugLog.d("reset semua")
            Thread {
                val out = try { s.exec(script) } catch (e: Exception) { "ERR: ${e.message}" }
                DebugLog.d("reset semua selesai: ${out.length} karakter")
                runOnUiThread { log(out.ifBlank { "(tanpa output)" }); checkStatus(); loadWmInfo() }
            }.start()
        }
    }

    private fun resetModule(mask: Int) {
        val s = try { Native.buildRevert(mask) } catch (e: Throwable) {
            DebugLog.d("buildRevert gagal: ${e.javaClass.simpleName}: ${e.message}")
            toast("Library native gagal dimuat (cek ABI)"); null
        }
        s?.let { runLive(it) }
    }

    private fun newCard(title: String, desc: String): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_card)
            setPadding(dp(12), dp(12), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        card.addView(TextView(this).apply {
            text = title; textSize = 15f; typeface = Typeface.DEFAULT_BOLD
            setTextColor(getColor(R.color.t_on_surface))
        })
        card.addView(TextView(this).apply {
            text = desc; textSize = 12f; setPadding(0, dp(2), 0, dp(4))
            setTextColor(getColor(R.color.t_on_variant))
        })
        return card
    }

    // ───── Aksi cepat: FAB + panel speed dial ─────
    private fun toggleFab() {
        if (fabOpen) closeFab() else openFab()
    }

    private fun openFab() {
        if (fabOpen) return
        fabOpen = true
        fabScrim.animate().cancel()
        fabScrim.alpha = 0f
        fabScrim.visibility = View.VISIBLE
        fabScrim.animate().alpha(1f).setDuration(200).start()
        setContentBlur(true)

        fabPanel.animate().cancel()
        fabPanel.alpha = 1f
        fabPanel.visibility = View.VISIBLE

        // Pill muncul bergantian dari bawah ke atas (staggered spring)
        val btns = listOf(fabResetAll, fabQuickSize, fabQuickDisplay, fabQuickTweak,
            fabQuickOverlay, fabQuickFps, fabApplyGames)
        btns.forEachIndexed { i, v ->
            v.animate().cancel()
            v.alpha = 0f
            v.translationY = dp(18).toFloat()
            v.scaleX = 0.9f
            v.scaleY = 0.9f
            v.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
                .setStartDelay(40L * i).setDuration(260)
                .setInterpolator(OvershootInterpolator(1.2f)).start()
        }

        // Ikon + berputar 45° menjadi ×
        fabIcon.animate().cancel()
        fabIcon.animate().rotation(45f).setDuration(320)
            .setInterpolator(OvershootInterpolator(2.2f)).start()
        startFabPulse()
    }

    private fun closeFab() {
        if (!fabOpen) return
        fabOpen = false
        stopFabPulse()
        setContentBlur(false)
        fabScrim.animate().cancel()
        fabScrim.animate().alpha(0f).setDuration(180).withEndAction {
            if (!fabOpen) fabScrim.visibility = View.GONE
        }.start()
        fabPanel.animate().cancel()
        fabPanel.animate().alpha(0f).setDuration(120).withEndAction {
            if (!fabOpen) {
                fabPanel.visibility = View.GONE
                fabPanel.alpha = 1f
            }
        }.start()
        fabIcon.animate().cancel()
        fabIcon.animate().rotation(0f).setDuration(260)
            .setInterpolator(OvershootInterpolator(1.6f)).start()
    }

    /** Blur konten di belakang panel pada Android 12+; versi lama memakai scrim alpha. */
    private fun setContentBlur(on: Boolean) {
        if (Build.VERSION.SDK_INT < 31) return
        val fx = if (on) RenderEffect.createBlurEffect(18f, 18f, Shader.TileMode.CLAMP) else null
        list.setRenderEffect(fx)
        navBar.setRenderEffect(fx)
    }

    /** Efek tekan halus: skala turun ke 0.95 lalu kembali. */
    private fun pressScale(v: View) {
        v.setOnTouchListener { view, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    view.animate().cancel()
                    view.animate().scaleX(0.95f).scaleY(0.95f).setDuration(90).start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    view.animate().cancel()
                    view.animate().scaleX(1f).scaleY(1f).setDuration(140).start()
                }
            }
            false
        }
    }

    /** Tutup panel dulu, lalu jalankan aksi yang sama seperti sebelumnya. */
    private fun fabAction(click: () -> Unit) {
        closeFab()
        click()
    }

    private fun startFabPulse() {
        stopFabPulse()
        fabPulse.scaleX = 1f
        fabPulse.scaleY = 1f
        fabPulse.alpha = 0.5f
        fabPulseAnim = ObjectAnimator.ofPropertyValuesHolder(fabPulse,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.7f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.7f),
            PropertyValuesHolder.ofFloat(View.ALPHA, 0.5f, 0f)).apply {
            duration = 1100
            repeatCount = ValueAnimator.INFINITE
            interpolator = DecelerateInterpolator()
            start()
        }
    }

    private fun stopFabPulse() {
        fabPulseAnim?.cancel()
        fabPulseAnim = null
        if (::fabPulse.isInitialized) {
            fabPulse.alpha = 0f
            fabPulse.scaleX = 1f
            fabPulse.scaleY = 1f
        }
    }

    // ───── Benchmark CPU / GPU / RAM di menu utama ─────


    private fun setDeltaBadge(tv: TextView, old: Long, new: Long, hadOld: Boolean) {
        if (!hadOld || old <= 0L || new <= 0L) {
            tv.text = "0%"
            tv.setTextColor(getColor(R.color.bench_neutral))
            return
        }
        val p = (new - old) * 100.0 / old
        val r = String.format(Locale("id", "ID"), "%.1f", kotlin.math.abs(p))
        when {
            p > 0.05 -> { tv.text = "▲ +$r%"; tv.setTextColor(getColor(R.color.bench_up)) }
            p < -0.05 -> { tv.text = "▼ -$r%"; tv.setTextColor(getColor(R.color.bench_down)) }
            else -> { tv.text = "0%"; tv.setTextColor(getColor(R.color.bench_neutral)) }
        }
    }

    private fun showHomeBench() {
        if (!::tvHomeBenchCpu.isInitialized) return
        val last = Bench.load(this)
        setDeltaBadge(tvHomeBenchCpuDelta, 0L, 0L, false)
        setDeltaBadge(tvHomeBenchGpuDelta, 0L, 0L, false)
        setDeltaBadge(tvHomeBenchRamDelta, 0L, 0L, false)
        if (last == null) {
            tvHomeBenchCpu.valueText = "–"; tvHomeBenchCpu.setProgress(0f, false)
            tvHomeBenchGpu.valueText = "–"; tvHomeBenchGpu.setProgress(0f, false)
            tvHomeBenchRam.valueText = "–"; tvHomeBenchRam.setProgress(0f, false)
            tvHomeBenchNote.text = "Belum ada hasil"
            return
        }
        val cpuPct = Bench.cpuPct(last.cpu)
        val gpuPct = Bench.gpuPct(last.gpu)
        val ramPct = Bench.ramPct(last.ram)
        tvHomeBenchCpu.valueText = if (last.cpu > 0) "${cpuPct.toInt()}%" else "–"
        tvHomeBenchCpu.setProgress(cpuPct / 100f, false)
        tvHomeBenchGpu.valueText = if (last.gpu > 0) "${gpuPct.toInt()}%" else "–"
        tvHomeBenchGpu.setProgress(gpuPct / 100f, false)
        tvHomeBenchRam.valueText = if (last.ram > 0) "${ramPct.toInt()}%" else "–"
        tvHomeBenchRam.setProgress(ramPct / 100f, false)
        tvHomeBenchNote.text = "Cek terakhir: ${Bench.fmtTime(last.at)}"
    }

    private fun runHomeBench() {
        btnHomeBench.isEnabled = false
        btnHomeBench.text = "Menguji…"
        tvHomeBenchNote.text = "Sedang menguji CPU, GPU, dan RAM (30 detik)…"
        Thread {
            val v = try { Bench.run() } catch (e: Throwable) {
                DebugLog.d("benchmark gagal: ${e.javaClass.simpleName}: ${e.message}")
                Bench.Values(0, 0, 0)
            }
            val old = Bench.load(this)
            val cmp = Bench.compareAndSave(this, v)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                btnHomeBench.isEnabled = true
                btnHomeBench.text = "Uji sekarang"
                val cpuPct = Bench.cpuPct(v.cpu)
                val gpuPct = Bench.gpuPct(v.gpu)
                val ramPct = Bench.ramPct(v.ram)
                tvHomeBenchCpu.valueText = if (v.cpu > 0) "${cpuPct.toInt()}%" else "–"
                tvHomeBenchCpu.setProgress(cpuPct / 100f, true)
                tvHomeBenchGpu.valueText = if (v.gpu > 0) "${gpuPct.toInt()}%" else "–"
                tvHomeBenchGpu.setProgress(gpuPct / 100f, true)
                tvHomeBenchRam.valueText = if (v.ram > 0) "${ramPct.toInt()}%" else "–"
                tvHomeBenchRam.setProgress(ramPct / 100f, true)
                setDeltaBadge(tvHomeBenchCpuDelta, old?.cpu ?: 0L, v.cpu, old != null)
                setDeltaBadge(tvHomeBenchGpuDelta, (old?.gpu ?: 0).toLong(), v.gpu.toLong(), old != null)
                setDeltaBadge(tvHomeBenchRamDelta, old?.ram ?: 0L, v.ram, old != null)
                tvHomeBenchNote.text = "Cek terakhir: ${Bench.fmtTime(cmp.at)}"
            }
        }.start()
    }

    /** Terapkan modul yang butuh game terpilih (FPS / overlay). */
    private fun applyForGames(mask: Int) {
        if (selected.isEmpty()) return toast("Pilih game dulu")
        applyModule(mask)
    }

    private fun buildModuleCards() {
        // Ukuran layar & DPI ada di FAB; kartu di daftar tinggal info renderer.
        fun btn(label: String, style: Int, click: () -> Unit) = Button(this, null, 0, style).apply {
            text = label
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                .apply { marginEnd = dp(4); marginStart = dp(4) }
            setOnClickListener { click() }
        }
        val rcard = newCard("Renderer per game",
            "Info driver grafis. Tekan lama sebuah game di daftar untuk memilih renderer-nya (langsung diterapkan).")
        llRend = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, dp(8)) }
        rcard.addView(llRend)
        updateRendererCard()
        rcard.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(btn("Deteksi ulang", R.style.Tweak_Button_Tonal) { detectRenderers(false) })
            addView(btn("Reset", R.style.Tweak_Button_Tonal) {
                resetModule(Native.M_RENDERER); rend.clear(); savePrefs(); refreshRows()
            })
        })
        llModules.addView(rcard)
    }

    private fun startOverlay() {
        fun off() { syncingFps = true; swFps?.isChecked = false; syncingFps = false }
        if (!Settings.canDrawOverlays(this)) {
            off()
            toast("Izinkan \"Tampil di atas aplikasi lain\" lalu nyalakan lagi")
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        if (!ShellHub.ready()) { off(); return toast("Shizuku belum siap / izin belum diberikan") }
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 7)
        try { OverlayService.start(this) } catch (e: Exception) {
            off(); toast("Gagal memulai overlay: ${e.message}")
        }
    }

    private fun infoRow(key: String, value: String) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(0, dp(4), 0, dp(4))
        addView(TextView(this@MainActivity).apply {
            text = key; textSize = 13f
            setTextColor(getColor(R.color.t_on_variant))
            layoutParams = LinearLayout.LayoutParams(dp(92), LinearLayout.LayoutParams.WRAP_CONTENT)
        })
        addView(TextView(this@MainActivity).apply {
            text = value; textSize = 13f; typeface = Typeface.DEFAULT_BOLD
            setTextColor(getColor(R.color.t_on_surface))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
    }

    /** Hanya yang tersedia, rata dua kolom: OpenGL ES, Vulkan, GPU, renderer. */
    private fun updateRendererCard() {
        val box = llRend ?: return
        box.removeAllViews()
        if (!rdDetected) {
            box.addView(TextView(this).apply {
                text = "Belum terdeteksi (perlu Shizuku)"; textSize = 13f
                setTextColor(getColor(R.color.t_on_variant))
            })
            return
        }
        val gl = rdKv["glstr"].orEmpty().removePrefix("OpenGL ES ").ifBlank { rdKv["gles"].orEmpty() }
        if (gl.isNotBlank()) box.addView(infoRow("OpenGL ES", gl))
        if (rdMask and Native.DETECT_VULKAN != 0) {
            val v = listOf(rdKv["vulkan"].orEmpty(), rdKv["vkhw"].orEmpty()).filter { it.isNotBlank() }.joinToString(" · ")
            box.addView(infoRow("Vulkan", v.ifBlank { "tersedia" }))
        }
        rdKv["gpu"]?.takeIf { it.isNotBlank() }?.let { box.addView(infoRow("GPU", it)) }
        val short = listOf("", "Native", "ANGLE", "Driver game", "Prarilis")
        val rs = (1 until short.size).filter { rdMask and (1 shl it) != 0 }.joinToString(", ") { short[it] }
        if (rs.isNotEmpty()) box.addView(infoRow("Renderer", rs))
    }

    /** Jalankan script deteksi lewat service lalu simpan renderer yang tersedia. */
    private fun detectRenderers(quiet: Boolean, after: (() -> Unit)? = null) {
        if (rdBusy) return
        val go = { s: IShellService ->
            rdBusy = true
            Thread {
                try {
                    val script = try { Native.buildDetect() } catch (e: Throwable) { null }
                    val out = if (script == null) "" else
                        try { s.exec("#nolog\n$script") } catch (e: Exception) { "" }
                    if (out.isNotEmpty()) {
                        rdMask = try { Native.parseRenderers(out) } catch (e: Throwable) { 3 }
                        rdKv.clear()
                        out.lines().filter { it.startsWith("INFO ") }.forEach {
                            val kv = it.removePrefix("INFO ").split("=", limit = 2)
                            if (kv.size == 2) rdKv[kv[0]] = kv[1].trim()
                        }
                        rdDetected = true
                        DebugLog.d("renderer terdeteksi, mask=$rdMask")
                    }
                } finally { rdBusy = false }
                runOnUiThread { updateRendererCard(); after?.invoke() }
            }.start()
        }
        val s = svc
        if (s != null) go(s) else if (!quiet) withService { go(it) }
    }

    /** Tekan lama game: pilih renderer atau profil otomatis untuk game itu. */
    private fun showGameMenu(pkg: String, label: String) {
        val r = rend[pkg]?.let { Native.RENDERER_LABELS.getOrNull(it) } ?: "Bawaan sistem"
        val gp = gameProfiles[pkg]?.let { profileShort(it) } ?: "Tidak diatur"
        val menu = arrayOf("Renderer · $r", "Profil otomatis · $gp")
        AlertDialog.Builder(this).setTitle(label)
            .setItems(menu) { _, which ->
                if (which == 0) pickRenderer(listOf(pkg), label) else pickGameProfile(pkg, label)
            }
            .setNegativeButton("Tutup", null).show()
    }

    /** Profil yang diterapkan saat game dibuka. Hapus = game tidak diatur. */
    private fun pickGameProfile(pkg: String, label: String) {
        val ps = listOf(Native.GAMING, Native.DAILY, Native.STANDARD)
        val cur = gameProfiles[pkg]
        val labels = ps.map { (if (it == cur) "●  " else "     ") + profileShort(it) }
        AlertDialog.Builder(this).setTitle("Profil saat dibuka: $label")
            .setItems(labels.toTypedArray()) { _, i ->
                gameProfiles[pkg] = ps[i]
                savePrefs(); refreshRows(); updateAutoProfileUi()
                toast("${profileShort(ps[i])} untuk $label")
            }
            .setNeutralButton("Hapus") { _, _ ->
                gameProfiles.remove(pkg)
                savePrefs(); refreshRows(); updateAutoProfileUi()
            }
            .setNegativeButton("Batal", null).show()
    }

    /** Dialog pilih renderer untuk satu game (tahan lama) atau banyak game (tombol Atur). */
    private fun pickRenderer(pkgs: List<String>, title: String) {
        if (!rdDetected) { detectRenderers(false) { if (rdDetected) pickRenderer(pkgs, title) }; return }
        val ids = (0 until Native.RENDERER_LABELS.size).filter { rdMask and (1 shl it) != 0 }
        val cur = if (pkgs.size == 1) ids.indexOf(rendererOf(pkgs[0])).coerceAtLeast(0) else -1
        var sel = cur
        AlertDialog.Builder(this).setTitle("Renderer: $title")
            .setSingleChoiceItems(ids.map { Native.RENDERER_LABELS[it] }.toTypedArray(), cur) { _, which -> sel = which }
            .setNegativeButton("Batal", null)
            .setPositiveButton("Terapkan") { _, _ ->
                if (sel < 0) return@setPositiveButton
                pkgs.forEach { rend[it] = ids[sel] }
                savePrefs(); refreshRows()
                applyModule(Native.M_RENDERER)
            }.show()
    }

    // ───── Daftar game ─────
    private fun isGame(a: ApplicationInfo): Boolean =
        a.category == ApplicationInfo.CATEGORY_GAME || (a.flags and ApplicationInfo.FLAG_IS_GAME) != 0

    private fun reload() {
        val showAll = swAll.isChecked
        Thread {
            val pm = packageManager
            val r = pm.getInstalledApplications(0)
                .filter { it.packageName != packageName && (it.flags and ApplicationInfo.FLAG_SYSTEM) == 0 }
                .filter { showAll || isGame(it) }
                .map { App(it.packageName, pm.getApplicationLabel(it).toString()) }
                .sortedBy { it.label.lowercase() }
            runOnUiThread {
                items = r
                adapter.notifyDataSetChanged()
                updateSummary()
                loadIcons(r)
            }
        }.start()
    }

    private fun refreshRows() = adapter.notifyDataSetChanged()

    private fun applyChecks() {
        adapter.notifyDataSetChanged()
        updateSummary()
    }

    /** Ikon dimuat di latar belakang supaya daftar langsung tampil. */
    private fun loadIcons(apps: List<App>) {
        Thread {
            val pm = packageManager
            apps.forEach { a ->
                if (!icons.containsKey(a.pkg)) try { icons[a.pkg] = pm.getApplicationIcon(a.pkg) } catch (e: Exception) { }
            }
            runOnUiThread { adapter.notifyDataSetChanged() }
        }.start()
    }

    /** Baris menyatu dengan kepala dan kaki card; antar baris dipisah garis tipis. */
    private inner class GameAdapter : BaseAdapter() {
        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val v = convertView ?: LayoutInflater.from(this@MainActivity).inflate(R.layout.item_game, parent, false)
            val a = items[position]
            val sel = a.pkg in selected
            v.findViewById<View>(R.id.row).background = GradientDrawable().apply {
                setColor(getColor(if (sel) R.color.t_container else R.color.t_card))
            }
            v.findViewById<View>(R.id.divider).visibility = if (position == items.size - 1) View.GONE else View.VISIBLE
            v.findViewById<TextView>(R.id.title).text = a.label
            val r = rend[a.pkg]
            val tags = mutableListOf<String>()
            if (r != null) tags += Native.RENDERER_LABELS[r]
            gameProfiles[a.pkg]?.let { tags += "Auto " + profileShort(it) }
            if (sel) tags += "Overlay + FPS"
            v.findViewById<TextView>(R.id.sub).text =
                a.pkg + if (tags.isNotEmpty()) " · " + tags.joinToString(" · ") else ""
            v.findViewById<ImageView>(R.id.icon).setImageDrawable(icons[a.pkg])
            v.findViewById<CheckBox>(R.id.check).isChecked = sel
            return v
        }
    }

    // ───── Simpan/muat pengaturan ─────
    /** Nilai wm yang dikirim saat apply: 0 bila sama dengan layar aktif. Disimpan untuk service. */
    private fun wmValues(): Triple<Int, Int, Int> {
        val selDpi = etDpi.text.toString().trim().toIntOrNull() ?: 0
        val dpi = if (selDpi > 0 && selDpi != activeDpi) selDpi else 0
        var w = 0; var h = 0
        val size = etSize.text.toString().trim()
        if (size.isNotEmpty()) {
            val m = Regex("""^(\d{3,4})[xX](\d{3,4})$""").matchEntire(size)
            if (m != null) {
                val sw = m.groupValues[1].toInt(); val sh = m.groupValues[2].toInt()
                if (activeW > 0 && (sw != activeW || sh != activeH)) { w = sw; h = sh }
            }
        }
        return Triple(w, h, dpi)
    }

    private fun savePrefs(): android.content.SharedPreferences.Editor {
        val (w, h, dpi) = wmValues()
        return prefs.edit()
            .putString("fps", etFps.text.toString()).putString("scale", etScale.text.toString())
            .putString("size", etSize.text.toString()).putString("dpi", etDpi.text.toString())
            .putInt("profile", currentProfile())
            .putString("rend", rend.entries.joinToString(",") { "${it.key}=${it.value}" })
            .putString("game_profiles", gameProfiles.entries.joinToString(",") { "${it.key}=${it.value}" })
            .putInt("wm_w", w).putInt("wm_h", h).putInt("wm_dpi", dpi)
            .putStringSet("games", selected.toSet()).apply()
    }

    private fun loadPrefs() {
        etFps.setText(prefs.getString("fps", "120")); etScale.setText(prefs.getString("scale", "1.00"))
        etSize.setText(prefs.getString("size", "")); etDpi.setText(prefs.getString("dpi", ""))
        profile = prefs.getInt("profile", Native.STANDARD)
        prefs.getString("rend", "")?.split(',')?.forEach {
            val kv = it.split('=')
            val v = kv.getOrNull(1)?.toIntOrNull()
            if (kv.size == 2 && v != null && v in Native.RENDERER_NAMES.indices) rend[kv[0]] = v
        }
        prefs.getString("game_profiles", "")?.split(',')?.forEach {
            val kv = it.split('=')
            val v = kv.getOrNull(1)?.toIntOrNull()
            if (kv.size == 2 && v != null && v in Native.GAMING..Native.STANDARD) gameProfiles[kv[0]] = v
        }
        selected.addAll(prefs.getStringSet("games", emptySet()) ?: emptySet())
    }

    // ───── Halaman & navigasi bawah ─────
    private var page = 0                       // 0 beranda, 1 script, 2 terminal, 3 tentang, 4 pengaturan
    private lateinit var tvTitle: TextView
    private lateinit var btnTheme: ImageView
    private lateinit var tvTermOut: TextView
    private lateinit var etTerm: EditText
    private lateinit var rgDns: RadioGroup
    private lateinit var etDnsHost: EditText
    private lateinit var tvDnsState: TextView
    private val termHistory = mutableListOf<String>()
    private var termIdx = 0
    @Volatile private var termBusy = false

    private val titles = listOf("Tweak Tuner", "Script launcher", "Terminal", "Tentang", "Pengaturan")
    private val dnsOptions = listOf(
        "Otomatis (bawaan)" to "auto", "Mati" to "off", "Google · dns.google" to "dns.google",
        "Cloudflare · one.one.one.one" to "one.one.one.one",
        "AdGuard · dns.adguard.com" to "dns.adguard.com", "Kustom" to "custom"
    )
    private val CHANGELOG =
        "2.0  Pembaruan dalam aplikasi lewat GitHub Release dengan notifikasi, FAB di tengah dengan menu ukuran layar & DPI, tema terang diperbaiki.\n" +
        "1.9  Navigasi bawah 4 halaman (Script, Terminal, Tentang, Setelan), tombol tema malam, DNS, perbaikan status profil dan FPS counter (Android 14+).\n" +
        "1.8  Profil lewat card + status aktif, mode debug, satu card game.\n" +
        "1.7  FPS counter overlay, info GPU, daftar game ala Pengaturan.\n" +
        "1.6  Modul terpisah, renderer per game, reset diperbaiki.\n" +
        "1.5  Versi dasar."

    private fun isDark() =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    private fun setupPages() {
        tvTitle = findViewById(R.id.tvTitle)
        btnTheme = findViewById(R.id.btnTheme)
        
        // Pastikan nama file prefs sama dengan yang di Night.wrap ("tweak")
        val prefs = getSharedPreferences("tweak", Context.MODE_PRIVATE)
        
        // 0 = System, 1 = Light, 2 = Dark
        val currentMode = prefs.getInt("ikuti sistem", 0)
    
        // Atur ikon tombol
        btnTheme.setImageResource(
            when (currentMode) {
                1 -> R.drawable.ic_theme_sun
                2 -> R.drawable.ic_theme_moon
                else -> if (isDark()) R.drawable.ic_theme_moon else R.drawable.ic_theme_sun 
            }
        )
        btnTheme.setColorFilter(getColor(R.color.t_on_surface))
        btnTheme.isClickable = true
        btnTheme.setOnClickListener {
            val curMode = prefs.getInt(Night.KEY, 0)
            val goDark = when (curMode) {
                1 -> true
                2 -> false
                else -> !isDark()
            }
            prefs.edit().putInt(Night.KEY, if (goDark) 2 else 1)
                .putInt("page_restore", page).commit()
            recreate()
        }
        listOf(R.id.navLauncher, R.id.navTerminal, R.id.navAbout, R.id.navSettings).forEachIndexed { i, id ->
            findViewById<View>(id).setOnClickListener { showPage(if (page == i + 1) 0 else i + 1) }
        }
        setupLauncherPage(); setupTerminalPage(); setupSettingsPage()
        showPage(prefs.getInt("page_restore", 0))
        prefs.edit().remove("page_restore").apply()
    }

    private fun showPage(p: Int) {
        page = p
        list.visibility = if (p == 0) View.VISIBLE else View.GONE
        fabRoot.visibility = if (p == 0) View.VISIBLE else View.GONE
        if (p != 0) closeFab()
        listOf(R.id.pageLauncher, R.id.pageTerminal, R.id.pageAbout, R.id.pageSettings).forEachIndexed { i, id ->
            findViewById<View>(id).visibility = if (p == i + 1) View.VISIBLE else View.GONE
        }
        tvTitle.text = titles[p]
        listOf(
            Triple(R.id.navLauncherIcon, R.id.navLauncherText, 1), Triple(R.id.navTerminalIcon, R.id.navTerminalText, 2),
            Triple(R.id.navAboutIcon, R.id.navAboutText, 3), Triple(R.id.navSettingsIcon, R.id.navSettingsText, 4)
        ).forEach { (ic, tx, idx) ->
            val c = getColor(if (p == idx) R.color.t_accent_text else R.color.t_on_variant)
            findViewById<ImageView>(ic).setColorFilter(c)
            findViewById<TextView>(tx).setTextColor(c)
        }
        when (p) { 1 -> loadScripts(); 3 -> fillAbout(); 4 -> loadDnsState() }
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() { if (page != 0) showPage(0) else super.onBackPressed() }

    /** Jalankan skrip singkat tanpa panel log; hasil dikirim ke cb di UI thread. */
    private fun execQuiet(tag: String, script: String, cb: (String) -> Unit) {
        val s = svc ?: ShellHub.svc ?: return toast("Shizuku belum siap / izin belum diberikan")
        Thread {
            val out = try { s.exec("#nolog\n$script") } catch (e: Exception) { "ERR: ${e.message}" }
            DebugLog.d("$tag: ${out.trim().replace('\n', ' ').take(200)}")
            runOnUiThread { cb(out) }
        }.start()
    }

    // ───── Halaman Script launcher ─────
    private data class Script(val path: String, val meta: Map<String, String>, val size: Long, val mtime: Long)

    private fun setupLauncherPage() {
        findViewById<View>(R.id.btnSaveProfile).setOnClickListener { saveProfile() }
        findViewById<View>(R.id.btnSaveModules).setOnClickListener { saveModules() }
        findViewById<View>(R.id.btnReloadScripts).setOnClickListener { loadScripts() }
    }

    private fun safePath(p: String) = p.startsWith("$DIR/") && Regex("^[A-Za-z0-9_./ -]+$").matches(p)

    private fun loadScripts() {
        val s = svc ?: ShellHub.svc
        if (s == null) {
            findViewById<LinearLayout>(R.id.llScripts).removeAllViews()
            findViewById<TextView>(R.id.tvScriptsEmpty).text = "Shizuku belum siap, script tidak bisa dibaca."
            return
        }
        Thread {
            val out = try {
                s.exec("#nolog\n" +
                    "mkdir -p $DIR 2>/dev/null\n" +
                    "for f in $DIR/*.sh; do\n" +
                    "  [ -f \"\$f\" ] || continue\n" +
                    "  echo \"@@FILE \$f\"\n" +
                    "  echo \"@@STAT \$(stat -c '%s %Y' \"\$f\" 2>/dev/null)\"\n" +
                    "  head -n 15 \"\$f\" | grep -E '^# (Name|Author|Created|Profile|Description|Generator):'\n" +
                    "done\n")
            } catch (e: Exception) { DebugLog.d("launcher gagal: ${e.message}"); "" }
            val found = mutableListOf<Script>()
            var path = ""; var size = 0L; var mt = 0L; var meta = mutableMapOf<String, String>()
            fun flush() { if (path.isNotEmpty()) found += Script(path, meta, size, mt); path = ""; meta = mutableMapOf(); size = 0L; mt = 0L }
            out.lines().forEach { l ->
                when {
                    l.startsWith("@@FILE ") -> { flush(); path = l.removePrefix("@@FILE ").trim() }
                    l.startsWith("@@STAT ") -> {
                        val p = l.removePrefix("@@STAT ").trim().split(' ')
                        size = p.getOrNull(0)?.toLongOrNull() ?: 0L; mt = p.getOrNull(1)?.toLongOrNull() ?: 0L
                    }
                    l.startsWith("# ") && l.contains(':') -> meta[l.substring(2, l.indexOf(':'))] = l.substringAfter(':').trim()
                }
            }
            flush()
            DebugLog.d("launcher: ${found.size} script di $DIR")
            runOnUiThread { renderScripts(found.sortedByDescending { it.mtime }) }
        }.start()
    }

    private fun renderScripts(items: List<Script>) {
        val box = findViewById<LinearLayout>(R.id.llScripts)
        box.removeAllViews()
        findViewById<TextView>(R.id.tvScriptsEmpty).text =
            if (items.isEmpty()) "Belum ada script di $DIR.\nSimpan profil atau modul dengan tombol di atas." else ""
        val fmt = SimpleDateFormat("dd MMM yyyy HH:mm", Locale("id"))
        // Kelompokkan script berdasarkan kategori (profil) agar mudah dibedakan.
        val groups = items.groupBy { (it.meta["Profile"] ?: "lainnya").lowercase() }
            .toSortedMap()
        groups.forEach { (cat, list) ->
            val header = TextView(this).apply {
                text = cat.replaceFirstChar { it.uppercase() }
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(getColor(R.color.t_on_variant))
                setPadding(0, dp(12), 0, dp(4))
            }
            box.addView(header)
            list.sortedByDescending { it.mtime }.forEach { sc ->
                val file = sc.path.substringAfterLast('/')
                val title = sc.meta["Name"]?.ifBlank { null } ?: file.removeSuffix(".sh")
                val created = sc.meta["Created"] ?: if (sc.mtime > 0) fmt.format(Date(sc.mtime * 1000)) else "-"
                val kb = String.format(Locale.US, "%.1f KB", sc.size / 1024.0)
                val card = newCard(title, "$file · $kb")
                card.addView(infoRow("Author", sc.meta["Author"] ?: "-"))
                card.addView(infoRow("Dibuat", created))
                sc.meta["Generator"]?.let { card.addView(infoRow("Dibuat oleh", it)) }
                sc.meta["Description"]?.takeIf { it.isNotBlank() }?.let { card.addView(infoRow("Deskripsi", it)) }
                fun b(label: String, style: Int, click: () -> Unit) = Button(this, null, 0, style).apply {
                    text = label
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        .apply { marginEnd = dp(4); marginStart = dp(4) }
                    setOnClickListener { click() }
                }
                card.addView(LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, dp(8), 0, 0)
                    addView(b("Jalankan", R.style.Tweak_Button_Filled) {
                        val prof = sc.meta["Profile"]?.lowercase()
                        val active = when (profile) { Native.GAMING -> "gaming"; Native.DAILY -> "daily"; else -> "standard" }
                        if (prof != null && prof != active && prof in listOf("gaming", "daily", "standard")) {
                            AlertDialog.Builder(this@MainActivity)
                                .setTitle("Konflik profil")
                                .setMessage("Script ini untuk profil $prof, sedangkan profil aktif $active.\n\nJalankan tetap? Perubahan bisa saling menimpa.")
                                .setNegativeButton("Batal", null)
                                .setPositiveButton("Jalankan") { _, _ ->
                                    if (gate()) {
                                        if (safePath(sc.path)) runLive(scriptCmd(sc.path)) else toast("Nama file tidak aman")
                                    }
                                }.show()
                        } else if (gate()) {
                            if (safePath(sc.path)) runLive(scriptCmd(sc.path)) else toast("Nama file tidak aman")
                        }
                    })
                    addView(b("Lihat", R.style.Tweak_Button_Tonal) { viewScript(sc.path) })
                    addView(b("Hapus", R.style.Tweak_Button_Tonal) { confirmDelete(sc.path, title) })
                })
                box.addView(card)
            }
        }
    }

    private fun viewScript(path: String) {
        if (!safePath(path)) return toast("Nama file tidak aman")
        execQuiet("lihat script", "head -c 6000 \"$path\"") { out ->
            val tv = TextView(this).apply {
                text = out; typeface = Typeface.MONOSPACE; textSize = 11f
                setTextIsSelectable(true); setPadding(0, 16, 0, 0)
            }
            AlertDialog.Builder(this).setTitle(path.substringAfterLast('/'))
                .setView(ScrollView(this).apply { addView(tv); setPadding(40, 0, 40, 0) })
                .setPositiveButton("Tutup", null).show()
        }
    }

    private fun confirmDelete(path: String, title: String) {
        if (!safePath(path)) return toast("Nama file tidak aman")
        AlertDialog.Builder(this).setTitle("Hapus script?").setMessage(title)
            .setNegativeButton("Batal", null)
            .setPositiveButton("Hapus") { _, _ ->
                execQuiet("hapus script", "rm -f \"$path\"; echo selesai") { loadScripts() }
            }.show()
    }

    // ───── Halaman Terminal (langsung ke tweakcore) ─────
    private fun setupTerminalPage() {
        tvTermOut = findViewById(R.id.tvTermOut)
        etTerm = findViewById(R.id.etTerm)
        tvTermOut.text = "tweakcore: ketik help untuk daftar perintah.\n\n"
        findViewById<View>(R.id.btnTermRun).setOnClickListener { submitTerm() }
        etTerm.setOnEditorActionListener { _, id, _ ->
            if (id == EditorInfo.IME_ACTION_SEND) { submitTerm(); true } else false
        }
        findViewById<View>(R.id.btnTermHist).setOnClickListener {
            if (termHistory.isNotEmpty()) {
                termIdx = (termIdx - 1).coerceAtLeast(0)
                etTerm.setText(termHistory[termIdx]); etTerm.setSelection(etTerm.text.length)
            }
        }
        val chips = findViewById<LinearLayout>(R.id.llChips)
        listOf("help", "status", "detect", "apply gaming --dry", "revert", "sh device_config list | grep game_overlay", "clear").forEach { c ->
            chips.addView(Button(this, null, 0, R.style.Tweak_Button_Tonal).apply {
                text = c; textSize = 12f; minHeight = 0; minimumHeight = dp(36)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(6) }
                setOnClickListener { etTerm.setText(c); etTerm.setSelection(c.length) }
            })
        }
    }

    private fun submitTerm() {
        val c = etTerm.text.toString().trim()
        etTerm.setText("")
        if (c.isNotEmpty()) termRun(c)
    }

    private fun termAppend(s: String) {
        tvTermOut.append(s)
        if (tvTermOut.length() > 30000) tvTermOut.text = tvTermOut.text.toString().takeLast(24000)
        findViewById<ScrollView>(R.id.svTerm).post { findViewById<ScrollView>(R.id.svTerm).fullScroll(View.FOCUS_DOWN) }
    }

    private fun termRun(cmd: String) {
        termHistory.add(cmd); termIdx = termHistory.size
        termAppend("$ $cmd\n")
        DebugLog.d("terminal: $cmd")
        when {
            cmd == "clear" -> tvTermOut.text = ""
            cmd.startsWith("sh ") -> termExec(cmd.removePrefix("sh ").trim(), false)
            else -> {
                val r = try { Native.cli(cmd) } catch (e: Throwable) { "Elibrary native gagal dimuat: ${e.message}" }
                when (r.firstOrNull()) {
                    'T' -> termAppend(r.substring(1).trimEnd() + "\n\n")
                    'S' -> termExec(r.substring(1), true)
                    else -> termAppend("error: ${r.drop(1)}\n\n")
                }
            }
        }
    }

    private fun termExec(script: String, refresh: Boolean) {
        if (refresh && !gate()) return
        val s = svc ?: ShellHub.svc ?: return termAppend("Shizuku belum siap / izin belum diberikan\n\n")
        if (termBusy) return termAppend("(masih ada perintah berjalan, tunggu)\n\n")
        termBusy = true
        termAppend("menjalankan…\n")
        Thread {
            val out = try { s.exec("#nolog\n$script") } catch (e: Exception) { "ERR: ${e.message}" }
            runOnUiThread {
                termAppend(out.trimEnd().ifEmpty { "(tanpa output)" } + "\n\n")
                termBusy = false
                if (refresh) checkStatus()
            }
        }.start()
    }

    // ───── Halaman Tentang ─────
    private fun fillAbout() {
        val pi = try { packageManager.getPackageInfo(packageName, 0) } catch (e: Exception) { null }
        @Suppress("DEPRECATION")
        val code = pi?.versionCode ?: 0
        findViewById<TextView>(R.id.tvAboutVer).text = "Versi ${pi?.versionName ?: "?"}"
        tvUpdateState.text = UpdateManager.release(this)?.let { "Tersedia ${it.tag}" }
            ?: "Versi ${UpdateManager.currentVersion(this)} terpasang"
        findViewById<TextView>(R.id.tvAboutInfo).text = buildString {
            appendLine("Android   : ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
            appendLine("Perangkat : ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("ABI       : ${Build.SUPPORTED_ABIS.firstOrNull() ?: "?"}")
            appendLine("Shizuku   : " + if (Shizuku.pingBinder())
                "berjalan, versi ${try { Shizuku.getVersion() } catch (e: Throwable) { "?" }}" else "tidak berjalan")
            appendLine("Akses     : ${who.ifEmpty { "-" }} (mode $mode)")
            appendLine("Author    : mnrdnn")
            append("Script    : $DIR")
        }
        findViewById<TextView>(R.id.tvAboutLog).text = CHANGELOG
    }

    // ───── Halaman Pengaturan ─────
        private fun setupSettingsPage() {
    // tema
        val rgTheme = findViewById<RadioGroup>(R.id.rgTheme)
        
        // 1. Gunakan key yang SAMA persis dengan yang ada di Night.wrap ("ikuti sistem")
        val themeKey = Night.KEY
        val cur = prefs.getInt(themeKey, 0) // 0 = default (ikuti sistem)
        
        listOf("Ikuti sistem", "Terang", "Gelap").forEachIndexed { i, n ->
            rgTheme.addView(RadioButton(this).apply {
                id = 3000 + i
                text = n
                setTextColor(getColor(R.color.t_on_surface))
                isChecked = i == cur
            })
        }
        
        rgTheme.setOnCheckedChangeListener { _, id ->
            val sel = id - 3000
            // 2. Gunakan themeKey saat mengecek nilai sebelumnya
            if (sel in 0..2 && sel != prefs.getInt(themeKey, 0)) {
                // 3. Gunakan themeKey saat menyimpan nilai baru
                prefs.edit().putInt(themeKey, sel).putInt("page_restore", page).commit()
                recreate()
            }
        }
    
        // DNS
        rgDns = findViewById(R.id.rgDns); etDnsHost = findViewById(R.id.etDnsHost); tvDnsState = findViewById(R.id.tvDnsState)
        dnsOptions.forEachIndexed { i, o ->
            rgDns.addView(RadioButton(this).apply { id = 4000 + i; text = o.first; setTextColor(getColor(R.color.t_on_surface)) })
        }
        rgDns.setOnCheckedChangeListener { _, id -> etDnsHost.isEnabled = dnsOptions.getOrNull(id - 4000)?.second == "custom" }
        findViewById<View>(R.id.btnDnsApply).setOnClickListener { applyDns() }
        // FPS counter
        val sw = findViewById<Switch>(R.id.swFpsSet)
        sw.isChecked = OverlayService.running
        sw.setOnCheckedChangeListener { _, on ->
            if (syncingFps) return@setOnCheckedChangeListener
            if (on) startOverlay() else OverlayService.stop(this)
            window.decorView.postDelayed({ updateFpsSettingsUi() }, 500)
        }
        swFps = sw
        tvFpsState = findViewById(R.id.tvFpsState)
        val swc = findViewById<Switch>(R.id.swFpsCompact)
        swFpsCompact = swc
        swc.isChecked = prefs.getBoolean("ov_compact", false)
        swc.setOnCheckedChangeListener { _, on ->
            prefs.edit().putBoolean("ov_compact", on).apply()
            if (OverlayService.running) OverlayService.reload(this)
        }
        val btnReset = findViewById<Button>(R.id.btnFpsReset)
        btnFpsReset = btnReset
        btnReset.setOnClickListener {
            prefs.edit().putInt("ov_x", dp(12)).putInt("ov_y", dp(48)).apply()
            if (OverlayService.running) OverlayService.resetPosition(this)
            toast("Posisi overlay diatur ulang")
        }
        updateFpsSettingsUi()
        // Profil otomatis per game
        val swA = findViewById<Switch>(R.id.swAutoProfile)
        swAutoProfile = swA
        tvAutoState = findViewById(R.id.tvAutoState)
        swA.isChecked = AutoProfileService.running
        swA.setOnCheckedChangeListener { _, on ->
            prefs.edit().putBoolean(AutoProfileService.KEY_ENABLED, on).apply()
            if (on) {
                if (Build.VERSION.SDK_INT >= 33 &&
                    checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                    requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 9)
                try { AutoProfileService.start(this) } catch (e: Exception) { toast("Gagal memulai: ${e.message}") }
                toast("Profil otomatis aktif. Tekan lama game untuk memilih profilnya")
            } else AutoProfileService.stop(this)
            window.decorView.postDelayed({ updateAutoProfileUi() }, 500)
        }
        updateAutoProfileUi()
        // lainnya
        val swDebug = findViewById<Switch>(R.id.swDebug)
        val btnLog = findViewById<View>(R.id.btnDebugLog)
        swDebug.isChecked = prefs.getBoolean("debug", false)
        btnLog.visibility = if (swDebug.isChecked) View.VISIBLE else View.GONE
        swDebug.setOnCheckedChangeListener { _, on ->
            prefs.edit().putBoolean("debug", on).apply()
            btnLog.visibility = if (on) View.VISIBLE else View.GONE
        }
        btnLog.setOnClickListener { showDebug() }
        val et = findViewById<EditText>(R.id.etAuthor)
        et.setText(prefs.getString("author", ""))
        et.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                prefs.edit().putString("author", s.toString().trim().replace(Regex("[\\r\\n]"), " ")).apply()
            }
        })
    }

    private fun updateFpsSettingsUi() {
        val on = OverlayService.running
        tvFpsState?.text = if (on) "Aktif" else "Nonaktif"
        swFpsCompact?.let { it.isChecked = prefs.getBoolean("ov_compact", false) }
        swFpsCompact?.isEnabled = on
        swFpsCompact?.alpha = if (on) 1f else 0.5f
        btnFpsReset?.isEnabled = on
        btnFpsReset?.alpha = if (on) 1f else 0.5f
    }

    private fun updateAutoProfileUi() {
        val on = AutoProfileService.running
        swAutoProfile?.let { it.isChecked = on }
        tvAutoState?.text = when {
            !on -> "Nonaktif"
            gameProfiles.isEmpty() -> "Belum ada game"
            else -> "${gameProfiles.size} game"
        }
    }

    private fun applyDns() {
        val v = dnsOptions.getOrNull(rgDns.checkedRadioButtonId - 4000)?.second ?: return toast("Pilih opsi DNS")
        if (!gate()) return
        val host = if (v == "custom") etDnsHost.text.toString().trim() else v
        val script = when {
            v == "auto" -> "settings put global private_dns_mode opportunistic\nsettings delete global private_dns_specifier\n"
            v == "off" -> "settings put global private_dns_mode off\n"
            !Regex("^[A-Za-z0-9]([A-Za-z0-9.-]{0,251}[A-Za-z0-9])?$").matches(host) || !host.contains('.') ->
                return toast("Nama host DNS tidak valid")
            else -> "settings put global private_dns_mode hostname\nsettings put global private_dns_specifier '$host'\n"
        }
        execQuiet("dns terapkan", script) { toast("DNS diterapkan"); loadDnsState() }
    }

    private fun loadDnsState() {
        val s = svc ?: ShellHub.svc
        if (s == null) { tvDnsState.text = "Shizuku belum siap"; return }
        execQuiet("dns baca",
            "echo \"M=\$(settings get global private_dns_mode)\"\necho \"H=\$(settings get global private_dns_specifier)\"\n") { out ->
            val mode = Regex("M=(.*)").find(out)?.groupValues?.get(1)?.trim() ?: "?"
            val host = Regex("H=(.*)").find(out)?.groupValues?.get(1)?.trim().orEmpty()
            tvDnsState.text = "Saat ini: " + when (mode) {
                "off" -> "Mati"; "hostname" -> host; "opportunistic", "null", "" -> "Otomatis"; else -> mode
            }
            val idx = when (mode) {
                "off" -> 1
                "hostname" -> dnsOptions.indexOfFirst { it.second == host }.let { if (it >= 0) it else 5 }
                else -> 0
            }
            rgDns.check(4000 + idx)
            if (idx == 5) etDnsHost.setText(host)
        }
    }

    // ───── Pembaruan aplikasi (GitHub Release) ─────
    private fun checkForUpdate(force: Boolean) {
        if (force) {
            tvUpdateState.text = "Memeriksa rilis terbaru…"
            btnCheckUpdate.isEnabled = false
        }
        UpdateManager.check(this, force) { r ->
            if (isFinishing || isDestroyed) return@check
            btnCheckUpdate.isEnabled = true
            when {
                r != null -> {
                    tvUpdateState.text = "Tersedia ${r.tag}"
                    showUpdateDialog(r)
                }
                force -> {
                    tvUpdateState.text = "Sudah versi terbaru (${UpdateManager.currentVersion(this)})"
                    toast("Sudah versi terbaru")
                }
                else -> tvUpdateState.text =
                    "Versi ${UpdateManager.currentVersion(this)} terpasang"
            }
        }
    }

    private fun showUpdateDialog(r: UpdateManager.Release) {
        val msg = buildString {
            append("Versi terpasang: ${UpdateManager.currentVersion(this@MainActivity)}\n")
            append("Versi rilis: ${r.tag}")
            if (r.notes.isNotBlank()) {
                append("\n\n")
                append(r.notes.take(1500))
            }
        }
        AlertDialog.Builder(this)
            .setTitle("Pembaruan tersedia")
            .setMessage(msg)
            .setPositiveButton("Unduh & pasang") { _, _ ->
                UpdateManager.download(this, r)
                toast("Mengunduh pembaruan…")
            }
            .setNeutralButton("Buka rilis") { _, _ -> UpdateManager.openPage(this, r) }
            .setNegativeButton("Nanti", null)
            .show()
    }

    private fun handleUpdateIntent(i: Intent?) {
        if (i == null) return
        if (i.getBooleanExtra(UpdateManager.EXTRA_INSTALL_UPDATE, false)) {
            installDownloaded()
        } else if (i.getBooleanExtra(UpdateManager.EXTRA_SHOW_UPDATE, false)) {
            UpdateManager.release(this)?.let { showUpdateDialog(it) }
        }
        i.removeExtra(UpdateManager.EXTRA_INSTALL_UPDATE)
        i.removeExtra(UpdateManager.EXTRA_SHOW_UPDATE)
    }

    /** Pasang APK yang sudah diunduh; minta izin sumber tidak dikenal dulu bila perlu. */
    private fun installDownloaded() {
        val uri = prefs.getString("update_apk_uri", null) ?: return
        if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
            toast("Izinkan pemasangan dari Tweak Tuner, lalu kembali ke aplikasi")
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            return
        }
        prefs.edit().putBoolean("update_install_pending", false).apply()
        try {
            startActivity(Intent(Intent.ACTION_VIEW)
                .setDataAndType(Uri.parse(uri), "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            toast("Gagal membuka pemasang: ${e.message}")
        }
    }

    // ───── Metadata script (Author, Dibuat, dll) ─────
    private fun scriptMeta(name: String, desc: String): String {
        val ver = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (e: Exception) { "?" }
        val now = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
        val author = prefs.getString("author", "").orEmpty().ifBlank { "udyneos" }
        val prof = when (currentProfile()) { Native.GAMING -> "gaming"; Native.DAILY -> "daily"; else -> "standard" }
        return "#!/system/bin/sh\n# Name: $name\n# Author: $author\n# Created: $now\n" +
            "# Profile: $prof\n# Generator: Tweak Tuner $ver\n# Description: $desc\n"
    }
}
