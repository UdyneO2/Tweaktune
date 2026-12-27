# Perbandingan Skill UI GitHub & Arah Desain Tweaktune v3.0

Dokumen ini merangkum penerapan dan perbandingan skill desain UI populer dari GitHub pada proyek **Tweak Tuner (`com.tweak.tuner`)**.

## 1. Skill UI GitHub yang Dipakai & Disintesis
| Skill (GitHub) | Fokus Utama | Penerapan di Tweaktune v3.0 |
| --- | --- | --- |
| **UI UX Pro Max** (`nextlevelbuilder/ui-ux-pro-max-skill`) | Sistem palet berbasis kategori & aturan anti-pattern | Memilih palet *System Utility / Developer Tool* (Obsidian Slate + Teal) dan menolak gradien ungu-pink klise |
| **Impeccable** (`pbakaus/impeccable`) | Audit, critique, dan polish UI yang sudah ada | Memperbaiki ritme padding kartu (`12dp` → `16dp`), jarak antar blok (`8dp` → `10dp`), dan kontras chip/badge |
| **Taste Skill** (`Leonxlnx/taste-skill`) | Proporsi radius, hirarki spasial, dan `minimalist-ui` | Konsistensi radius: kartu `18dp`, tombol `14dp`, nav dock `28dp`, pill `999dp` |
| **Anthropic `frontend-design`** (`anthropics/skills`) | Identitas visual jelas & tipografi berkarakter | Menghilangkan tampilan wireframe `0dp`, menggunakan `sans-serif-medium` + `tnum` untuk angka FPS/benchmark |
| **jakubkrehel/skills** (`jakubkrehel/skills`) | Micro-detail, gerak, dan aksesibilitas | Transisi `GaugeView` halus dengan `DecelerateInterpolator(1.6f)`, target sentuh tombol `≥ 46dp`, kontras ≥ 4.5:1 |

## 2. Perbandingan 4 Konsep Desain
| Konsep | Modern | Berkelas & Elegan | Ringan (APK) | Karakter Keren | Kesimpulan |
| --- | :---: | :---: | :---: | :---: | --- |
| **A. Minimalism & Swiss (v2.5 lama)** | Cukup | Datar | Sangat ringan | Kurang | Terlalu kaku & terasa seperti wireframe |
| **B. Cyber-Neon Gaming (UI UX Pro Max)** | Tinggi | Kurang | Ringan | Awalnya keren | Cepat terasa ramai/murahan untuk pemakaian harian |
| **C. Warm Editorial / Glass (Anthropic)** | Tinggi | Tinggi | Ringan | Hangat | Elegan, namun kurang presisi untuk tool tuning sistem |
| **D. Obsidian Slate & Precision Teal (v3.0 — Dipilih)** | **Sangat tinggi** | **Sangat tinggi** | **Sangat ringan (0 lib baru)** | **Tajam & berkelas** | **Paling seimbang: modern, elegan, AMOLED-friendly, tetap super ringan** |

## 3. Catatan Perubahan Versi
- **v2.5 → v3.0 (`versionCode = 30`)**: Perombakan total seluruh layer visual XML, drawable, `GaugeView.kt`, `OverlayService.kt`, dan `CHANGELOG`.
