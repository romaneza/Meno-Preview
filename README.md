<div align="center">

<img src="docs/icon.png" width="128" alt="MenoPreview" />

# MenoPreview

**Foto langsung tampil di layar begitu kamera menjepret.**<br/>
Preview foto live lewat FTP WiFi untuk Canon, Nikon, Sony dan Lumix: di Mac, Windows, dan Android.

![macOS 10.15+](https://img.shields.io/badge/macOS-10.15%2B-black?logo=apple)
![Windows 10/11](https://img.shields.io/badge/Windows-10%20%7C%2011-0078D6?logo=windows)
![Android 11+](https://img.shields.io/badge/Android-11%2B-3DDC84?logo=android&logoColor=white)
![Tauri v2](https://img.shields.io/badge/Tauri-v2-FFC131?logo=tauri&logoColor=black)
![Kotlin](https://img.shields.io/badge/Kotlin-native-7F52FF?logo=kotlin&logoColor=white)

<img src="docs/desktop-preview.png" width="860" alt="MenoPreview menampilkan foto terbaru, filmstrip dan info EXIF" />

</div>

---

## ✨ Kenapa MenoPreview?

Saat pemotretan, klien dan tim ingin melihat hasil foto **saat itu juga** di layar besar, bukan di layar
kecil kamera. MenoPreview menjalankan **server FTP** di laptop atau HP. Kamera mengirim tiap foto lewat
WiFi, dan foto langsung muncul dalam hitungan detik. Tidak perlu kabel USB, tidak perlu software
tethering bawaan pabrikan.

| | |
|---|---|
| ⚡ **Live** | Foto tampil kurang dari 1 detik setelah upload selesai, dan otomatis pindah ke foto terbaru |
| 📷 **Multi-merek** | Canon, Nikon, Sony, Panasonic Lumix (semua yang punya fitur FTP) |
| 🎞️ **JPEG & RAW** | CR2, CR3, NEF, ARW, RW2, ORF, RAF, DNG… Preview RAW diambil dari JPEG tertanam, jadi tetap cepat |
| 🔗 **RAW+JPEG digabung** | Pasangan dengan nama sama tampil sebagai satu foto berlabel `RAW+JPG` |
| 🛡️ **Aman dari upload putus** | File baru diproses setelah lengkap. Upload terputus tidak ditampilkan |
| 🔍 **Cek fokus** | Zoom Fit / 100%, scroll untuk zoom, drag untuk geser |
| 🧾 **Info EXIF** | Kamera, lensa, shutter, aperture, ISO, focal, kompensasi eksposur, waktu |
| 🩺 **Log FTP lengkap** | Setiap perintah kamera tercatat, sehingga masalah koneksi cepat ketahuan |

## ✅ Status uji

| Platform | Kamera | Status |
|---|---|---|
| macOS Ventura (Intel) | Canon EOS R5 | ✅ Berjalan: auto transfer & transfer manual |
| Android | Canon EOS R5 | ✅ Berjalan |
| Windows 10/11 | – | 🧪 Ter-build, belum diuji dengan kamera asli |
| – | Nikon / Sony / Lumix | 🧪 Belum diuji dengan kamera asli. Laporan sangat diterima! |

## 📦 Isi repo

```
desktop/   Aplikasi macOS + Windows (Tauri v2 + Rust, UI HTML/JS)
tether/    MenoTether lite: versi kabel USB untuk macOS + Windows (lihat tether/README.md)
android/   Aplikasi Android (Kotlin native, tanpa dependency pihak ketiga)
docs/      Gambar untuk README
```

## ⬇️ Download

Installer dibuat otomatis oleh GitHub Actions:

1. Buka tab **Actions**.
2. Pilih **Desktop (macOS + Windows)**, **MenoTether lite (macOS + Windows)** atau **Android APK**, lalu **Run workflow**.
3. Setelah selesai (± 10–15 menit), unduh dari bagian **Artifacts**:
   - `MenoPreview-macos-latest` → `.dmg` (universal: Mac Intel & Apple Silicon, macOS 10.15+)
   - `MenoPreview-windows-latest` → `-setup.exe` / `.msi`
   - `MenoPreview-Android-apk` → `.apk`
   - `MenoTether-lite-macos-latest` / `MenoTether-lite-windows-latest` → versi kabel USB

Push tag `v*` (misalnya `v0.1.3`) juga memicu build desktop.

> **Aplikasi belum ditandatangani.** Di macOS: klik kanan app → **Open** → **Open**. Di Windows: SmartScreen →
> **More info → Run anyway**. Di Android: izinkan *Install unknown apps*.

## 🚀 Mulai dalam 3 langkah

1. Sambungkan kamera dan laptop/HP ke **WiFi yang sama** (atau ke hotspot HP).
2. Buka MenoPreview. Server langsung aktif dan alamatnya tampil di layar, misalnya `192.168.1.23:21`.
3. Isi alamat itu di menu FTP kamera, nyalakan **auto transfer**, lalu jepret!

| Setting kamera | Desktop | Android |
|---|---|---|
| Server / Host | IP yang tampil di aplikasi | IP yang tampil di aplikasi |
| Port | `21` | `2121` (Android melarang port < 1024) |
| Protokol | FTP biasa (bukan FTPS/SFTP) | FTP biasa |
| Passive mode | **ON** | **ON** |
| User / Password | `camera` / `1234` | `camera` / `1234` |
| Folder tujuan | root `/` | root `/` |

Semua bisa diganti di **Pengaturan**.

## 📷 Setting FTP per merek kamera

<details>
<summary><b>Canon</b> (EOS R5, R6, R3, 1D X Mark III, …) ✅ teruji di R5</summary>

1. **Network → Connection option settings → FTP transfer settings** (di 1D X III: *Data transfer → Network settings*).
2. Sambungkan ke router (mode *Infrastructure*), lalu isi:
   **FTP mode** `FTP` · **Address** IP aplikasi · **Port** `00021` · **Passive mode** `Enable` ·
   **Proxy** `Disable` · **Login** user & password · **Target folder** `Root folder`.
3. **Automatic transfer → Enable**. Atur **RAW+JPEG transfer** ke `JPEG only` untuk preview paling cepat.
4. Foto lama bisa dikirim lewat **Image transfer → Image sel./transfer → FTP transfer**.

Catatan: saat tidak ada foto di antrian, R5 terlihat connect lalu putus berulang kali di log. Itu normal
(kamera hanya mengecek koneksi).
</details>

<details>
<summary><b>Nikon</b> (Z9, Z8, Z6III, Zf, Z5II, Z50II, …)</summary>

1. **Network menu → Connect to FTP server → Network settings → Create profile**.
2. **Wireless**: Infrastructure mode, pilih WiFi. **TCP/IP**: *Obtain automatically* ON.
3. **FTP**: Server type `FTP`, IP aplikasi, port, **PASV mode ON**, **Anonymous login OFF** + user & password.
4. **Options → Auto upload: ON**. Atur *Upload RAW + JPEG as* ke `JPEG only` untuk preview tercepat.
</details>

<details>
<summary><b>Sony</b> (α1, α9 III, α7 IV, α7R V, α7S III, FX3, …)</summary>

1. **MENU → Network → FTP Transfer → FTP Transfer Func. → Server Setting → Server 1**:
   Host Name = IP aplikasi · Secure Protocol `Off` · Port · User & Password · **Passive Mode `On`**.
2. Sambungkan ke WiFi: **Network → Wi-Fi → Access Point Set.**
3. **FTP Function: On** dan **Auto FTP Transfer: On**.
</details>

<details>
<summary><b>Panasonic Lumix</b></summary>

Fitur FTP hanya ada di sebagian model Lumix. Cari **"FTP"** di manual kamera Anda (biasanya di
**[Setup] → [LAN / Wi-Fi]**), lalu isi sesuai tabel di atas. LUMIX Sync dan Frame.io **bukan** FTP.
</details>

Panduan lengkap & troubleshooting: [desktop/README.md](desktop/README.md) · [android/PANDUAN-ANDROID.md](android/PANDUAN-ANDROID.md)

## 🧰 Troubleshooting cepat

| Gejala | Solusi |
|---|---|
| Panel Aktivitas kosong saat kamera mencoba connect | Firewall (izinkan MenoPreview), beda jaringan, atau salah IP. Hindari WiFi kantor/hotel (*client isolation*) dan pakai hotspot HP untuk tes. |
| "Login ditolak" | User/password di kamera tidak cocok. Huruf besar-kecil berpengaruh. |
| Kamera terhubung, tapi foto tidak masuk | Nyalakan *Passive mode* & *auto transfer*, lalu ambil foto **baru**. |
| Mac lama menolak membuka app | Build ulang dengan source terbaru (target dikunci ke macOS 10.15). |

## 🛠️ Build dari source

<details>
<summary><b>Desktop (macOS / Windows)</b></summary>

Butuh: [Rust](https://rustup.rs), Node.js (Catalina: Node 20 LTS), Xcode CLT (Mac) atau
VS Build Tools + *Desktop development with C++* (Windows).

```bash
cd desktop
npm install
npx tauri dev      # mode development
npx tauri build    # installer → src-tauri/target/release/bundle/
```

Universal binary untuk Mac Intel + Apple Silicon:

```bash
rustup target add x86_64-apple-darwin aarch64-apple-darwin
npx tauri build --target universal-apple-darwin
```
</details>

<details>
<summary><b>Android</b></summary>

Buka folder `android/` di Android Studio lalu Run, atau:

```bash
cd android
./gradlew assembleDebug   # → app/build/outputs/apk/debug/
```
</details>

## 🏗️ Arsitektur singkat

- **Desktop**: Tauri v2 (Rust). Dipilih karena Electron 33+ sudah tidak mendukung macOS 10.15. Server FTP
  memakai [libunftp](https://github.com/Cloudinvoke/libunftp), dengan patch kecil di `desktop/src-tauri/vendor/libunftp`:
  `NLST` wildcard (Canon mengecek nama file sebelum upload) dan log perintah di build release.
- **Android**: Kotlin native + WebView yang memakai UI yang sama, foreground service agar server tetap
  hidup saat layar mati, APK < 1 MB.

---

<div align="center">
Dibuat untuk fotografer yang ingin klien langsung melihat hasilnya. 📸
</div>
