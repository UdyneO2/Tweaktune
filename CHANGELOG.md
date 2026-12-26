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
