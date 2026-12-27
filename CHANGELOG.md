## v3.3
- **Fix Kompilasi Kotlin (`Bench.kt`)**: Pindahkan deklarasi `prog` dan `vbo` ke luar blok `try` agar terjangkau di `finally` (`if (vbo[0] != 0)` / `if (prog != 0)`).
- **Fix Kompilasi Kotlin (`OverlayService.kt`)**: Perbaiki karakter newline mentah di dalam literal string shell (`poll`, `start monitor`, `diagnosis`, `onDestroy`) menjadi escape `\n` dan `\$` yang valid.
- **Verifikasi**: Seluruh file `.kt` lolos pengecekan string literal tertutup (0 error).
- **Versi**: dinaikkan ke `v3.3` (`versionCode = 33`).

## v3.2
- **Fix Bug Overlay FPS Memenuhi Layar (`OverlayService.kt`)**:
  - Akar masalah: `accent` memakai `MATCH_PARENT` di dalam `FrameLayout` dengan window `WRAP_CONTENT`, sehingga Android merentangkan HUD setinggi seluruh layar.
  - Perbaikan: Hapus child `accent` ber-`MATCH_PARENT` dan gambar garis aksen sebagai rounded pill bar di `dispatchDraw()`, memastikan **tidak ada** `MATCH_PARENT` di dalam overlay. Tinggi HUD kini pas mengikuti konten (~38dp ringkas / ~78dp penuh).
- **Versi**: dinaikkan ke `v3.2` (`versionCode = 32`).

## v3.1
- **Fix UI & Logika FPS Counter (`OverlayService.kt`)**:
  - Mode ringkas kini benar-benar hanya menampilkan angka FPS + satuan kecil (`tvTier`, `tvSub`, dan `spark` disembunyikan, lebar mengecil rapi).
  - Sparkline diperlebar (`152dp × 22dp`) dengan area isi transparan halus & border kartu mengikuti warna status (`LANCAR`/`CUKUP`/`BERAT`).
  - Fix data race `hist` antar thread UI & background via snapshot `@Volatile lastHist`.
  - Fix riwayat sparkline ikut terhapus saat `nofocus` sesaat (misal tarik panel notifikasi).
  - Fix callback UI setelah `onDestroy()` (`ui.removeCallbacksAndMessages(null)`) dan tambah `onStateChanged` agar switch & badge di Setelan selalu sinkron.
- **Fix Lonjakan FPS `timestats` (`tweak_core.c`)**: Reset `ptf`/`pup` saat berganti game, batasi `d <= 240`, dan hanya perbarui `prev` saat `vv > 0`.
- **Fix Kebocoran Memori/Handle (`Bench.kt` & `UpdateManager.kt`)**: Hapus VBO & program GLES di blok `finally` pada `Bench.kt`, cegah leak `BroadcastReceiver` di `UpdateManager.kt`, dan pastikan callback `UpdateManager.check` selalu berjalan di main thread.
- **Versi**: dinaikkan ke `v3.1` (`versionCode = 31`).

## v3.0
- **Perombakan Total UI**: beralih dari gaya monokrom kotak (`0dp`) ke **Obsidian Slate & Precision Teal (Material 3)** berdasarkan evaluasi gabungan UI UX Pro Max, Impeccable, Taste Skill, jakubkrehel/skills, dan Anthropic `frontend-design`.
- **Palet Terang & Gelap Baru**: Mode terang *Cool Porcelain* (`#F4F6F9` / `#0F766E`) dan mode gelap *Midnight Obsidian* (`#0B0F17` / `#2DD4BF`) dengan kontras WCAG ≥ 4.5:1.
- **Geometri & Komponen Modern**: kartu `18dp`, tombol `14dp` dengan ripple halus, floating dock navigasi kapsul `28dp` dengan elevasi, pill badge/chip `999dp`, progress bar `6dp`.
- **GaugeView & HUD FPS Presisi**: gauge dengan 12 tick marks halus + angka tabular (`tnum`), overlay FPS kaca obsidian (`#E60B0F17`) dengan border teal tipis.
- **Tetap Ultra-Ringan**: 0 dependency tambahan (hanya `dev.rikka.shizuku:api` & `provider`).
- **Versi**: default dinaikkan ke `v3.0` (`versionCode = 30`).

## v2.5
- Overlay FPS baru: kartu HUD dengan status (LANCAR/CUKUP/BERAT/TUNGGU), baris API dan GPU, grafik riwayat 24 sampel.
- Overlay FPS bisa digeser dan tetap di dalam layar, ketuk untuk mode ringkas, dan tombol reset posisi di Pengaturan.
- Pengaturan FPS: badge status, switch mode ringkas, dan tombol reset posisi.
- Perbaikan kompilasi build: pakai `Display.DEFAULT_DISPLAY`.

## v2.4
- FPS dan skala resolusi dipilih dari daftar yang mengikuti layar aktif (tidak melebihi kemampuan layar).
- Tambah ukuran layar WQHD+ (sisi pendek 1440) dengan batas 150% panel.
- Perbaiki toggle tema terang dan peringatan DPI terlalu kecil.
- Uji performa berjalan 30 detik dengan hasil rata-rata.
- Reset renderer tidak memengaruhi profil yang aktif bila backup modul masih ada.

## v2.3
- Ukuran/DPI otomatis dari layar aktif; pilihan daftar HD/FHD/WQHD/SD yang mengikuti rasio panel.
- Field ukuran & DPI tidak lagi diketik manual.

## v2.2
- Modul baru: Performa tetap (fixed performance mode), GOS (Samsung), Refresh rate global, One UI performa (Samsung), blur off di Animasi/UI.
- Perbaikan perintah game mode: `cmd game set --mode 2` (sebelumnya `--mode performance`).
- Modul Animasi/UI ditambah `window_blur_enabled=0`.

## v2.0
- Pembaruan dalam aplikasi lewat GitHub Release: cek rilis terbaru saat aplikasi dibuka, notifikasi bila ada versi baru, unduh APK, lalu pasang dari notifikasi. Tombol Cek pembaruan ada di halaman Tentang.
- FAB dipindah ke tengah bawah. Menu kecepatan kini punya item Ukuran layar & DPI; kartu lama di daftar dihapus.
- Tema terang diperbaiki: palet Warm Terracotta terang untuk latar, kartu, tombol, FAB, gauge, dan ikon status bar.
- Kode tidak terpakai dihapus.

## Changelog
- **1.9** Navigasi bawah 1 baris 4 menu, masing-masing satu halaman: Script launcher (daftar script + author/tanggal), Terminal (perintah tweakcore langsung), Tentang, Pengaturan (tema, DNS, FPS counter, mode debug, author). Titik tiga diganti toggle tema malam. Fix: status profil tidak berubah setelah dijalankan; reset semua kembali ke Standar; FPS counter `novalid` di Android 14+ (fallback timestats).
- **1.8** Profil dipilih lewat card (tab dihapus) + deteksi profil aktif saat dibuka. Menu Debug log hanya saat mode debug aktif. Perbaikan FPS counter yang selalu 0 (layer salah pilih, fallback timestats, log ke Debug log). Card renderer hanya info; terapkan/reset lewat tekan lama game. Game + daftar jadi satu card.
- **1.7** FPS counter overlay + info GPU. Tombol floating dihapus. Kartu driver rata dua kolom. Daftar game gaya Pengaturan Apps.
- **1.6** Mode Gaming/Harian/Standar. Modul terpisah dengan backup masing-masing. Deteksi dan switch renderer per game. Reset diperbaiki (loop tidak berhenti di baris pertama, backup gagal tidak dihapus).
- **1.5** Versi dasar: profil Gaming/Daily, game_overlay, game_driver, wm size/density.
