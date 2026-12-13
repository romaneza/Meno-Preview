# MenoPreview

Aplikasi desktop untuk **melihat foto secara langsung saat dikirim kamera lewat FTP** (WiFi/LAN).
Kamera mengunggah foto ke server FTP yang berjalan di dalam aplikasi, lalu foto langsung muncul
di layar besar beserta filmstrip dan info EXIF.

- Berjalan di **macOS 10.15 Catalina ke atas** (Intel & Apple Silicon) dan **Windows 10/11**.
- Mendukung kamera **Canon, Nikon, Sony, dan Panasonic Lumix** yang punya fitur FTP bawaan.
- Hanya untuk *preview* lewat FTP (tidak ada tethering USB atau kontrol shutter).

## Fitur

- Server FTP internal: port, username/password, rentang port pasif, mode aktif dan pasif.
- Menampilkan alamat IP komputer yang harus diisi di kamera.
- Foto **JPEG** dan **RAW** (CR2, CR3, NEF, NRW, ARW, RW2, ORF, RAF, DNG, PEF). Untuk RAW, pratinjau
  diambil dari JPEG yang tertanam di file RAW, jadi tetap cepat.
- **RAW+JPEG** dengan nama sama digabung jadi satu foto (yang ditampilkan JPEG-nya, ada label `RAW+JPG`).
- **Menunggu upload selesai**: foto baru diproses setelah server menerima seluruh file, ukurannya
  stabil, dan (untuk JPEG) penanda akhir file ada. Upload yang terputus tidak ditampilkan dan
  dicatat di panel *Aktivitas*.
- Filmstrip, **auto-pindah ke foto terbaru** (bisa dimatikan), zoom *Fit* / *100%*, zoom pakai
  scroll, geser pakai drag.
- Info EXIF: kamera, lensa, shutter, aperture, ISO, focal length, kompensasi eksposur, waktu.
- Orientasi foto (potret/lanskap) mengikuti data EXIF.
- Login gagal dari kamera ditampilkan di panel *Aktivitas* (memudahkan cek salah password).
- Foto lama di folder yang sama dimuat ulang saat aplikasi dibuka lagi.

### Shortcut keyboard

| Tombol | Fungsi |
|---|---|
| ← / → | Foto sebelumnya / berikutnya |
| Home / End | Foto pertama / terakhir |
| F | Pas layar (Fit) |
| 1 | Zoom 100% (cek fokus) |
| Spasi | Nyalakan/matikan *Ikuti foto terbaru* |
| Klik dua kali | Ganti Fit ↔ 100% di titik yang diklik |

## Cara pakai singkat

1. Sambungkan komputer dan kamera ke **jaringan WiFi/router yang sama** (atau kabel LAN).
2. Buka MenoPreview. Server FTP langsung aktif. Di bagian atas terlihat alamat, misalnya
   `192.168.1.23:21 · user: camera`.
3. Isi data tersebut di menu FTP kamera (lihat panduan per merek di bawah).
4. Ambil foto. Foto muncul otomatis.

**Pengaturan bawaan**

| Item | Nilai bawaan |
|---|---|
| Port | 21 |
| Username | `camera` |
| Password | `1234` |
| Port pasif | 50000–50100 |
| Mode aktif | diizinkan |
| Folder simpan | `Pictures/MenoPreview/YYYY-MM-DD` |

Semua bisa diganti di **Pengaturan**. Kosongkan username kalau ingin menerima login apa pun
(berguna saat uji coba).

Catatan: aplikasi membuat folder tersembunyi `.menopreview-cache` di folder simpan untuk thumbnail
dan pratinjau RAW. Folder ini aman dihapus.

## Panduan setting FTP di kamera

Nilai yang sama untuk semua merek:

| Item di kamera | Isi dengan |
|---|---|
| Server / Host / Address | IP yang tampil di MenoPreview (contoh `192.168.1.23`) |
| Port | `21` (atau port yang Anda pilih di Pengaturan) |
| Protokol / Secure protocol | **FTP biasa** (bukan FTPS / SFTP) |
| Passive mode | **ON** |
| Login | **bukan anonymous**, isi user & password dari MenoPreview |
| Folder tujuan | kosong / root (`/`) |
| Proxy | OFF |

Nama menu bisa sedikit berbeda antar model dan versi firmware. Selalu cek manual kamera Anda.

### Canon (EOS R series, EOS-1D X Mark III, dll.)

1. Menu **Network / Data transfer → Network settings → Connection option settings → FTP transfer settings**
   (di seri R terbaru: **Network → Connection option settings → FTP transfer settings**).
2. Buat koneksi ke WiFi router (mode *Infrastructure*), lalu pada pengaturan server FTP:
   - **FTP mode**: `FTP`
   - **Address setting**: IP komputer
   - **Port number**: `00021`
   - **Passive mode**: `Enable` (jika muncul *Error 41*, pastikan ini *Enable*)
   - **Proxy server**: `Disable`
   - **Login method**: masukkan login name & password
   - **Target folder**: `Root folder`
3. Di **FTP transfer settings**:
   - **Automatic transfer → Enable** (foto dikirim tiap selesai jepret)
   - **Transfer type/size → RAW+JPEG transfer**: pilih `JPEG only` untuk preview tercepat,
     atau `RAW+JPEG` jika ingin RAW ikut tersimpan.
4. Lampu Network hijau = tersambung, berkedip hijau = sedang mengirim.

Referensi: [manual Canon – Image Transfer to FTP Servers](https://cam.start.canon/en/C001/manual/html/UG-06_Network_0070.html)

### Nikon (Z9, Z8, Z6III, Zf, Z5II, Z50II, dll.)

1. **Network menu → Connect to FTP server → Network settings → Create profile**.
2. **Wireless**: pilih *Infrastructure mode* (lewat router), pilih SSID dan password WiFi.
3. **TCP/IP**: *Obtain automatically* ON.
4. **FTP**:
   - **Server type**: `FTP`, isi **IP address** komputer
   - **Port**: `21`
   - **PASV mode**: `ON`
   - **Anonymous login**: `OFF`, isi **User ID** dan **Password**
   - **Destination folder**: kosong
   - **Proxy server**: OFF
5. **Connect to FTP server → Options → Auto upload: ON**.
   Atur **Upload RAW + JPEG as** ke `JPEG only` untuk preview tercepat.

Referensi: [manual Nikon Z6III – Connect to FTP Server](https://onlinemanual.nikonimglib.com/z6III/en/nwm_connect_to_ftp_server_374.html)

### Sony (α1, α9 III, α7 IV, α7R V, α7S III, FX3, dll.)

1. **MENU → Network → FTP Transfer → FTP Transfer Func. → Server Setting → Server 1**:
   - **Host Name**: IP komputer
   - **Secure Protocol**: `Off`
   - **Port**: `21`
   - **Specify Directory**: kosong; **Directory Hierarchy**: `Standard`
   - **User Info Settings**: isi **User** dan **Password**
   - **Passive Mode**: `On`
2. Hubungkan ke WiFi: **MENU → Network → Wi-Fi → Access Point Set.** (atau *Wired LAN* jika pakai kabel).
3. Kembali ke **FTP Transfer Func.**: **FTP Function: On**, **Auto FTP Transfer: On**.
   Atur **Transfer Target File** (JPEG / RAW / RAW+J) sesuai kebutuhan.

Referensi: [Sony Help Guide – Registering an FTP server](https://helpguide.sony.net/di/ftp_2530/v1/en/contents/FTP_server_registration.html)

### Panasonic Lumix

Fitur FTP **hanya ada di sebagian model Lumix** dan menunya bervariasi antar model/firmware.
Cari kata **"FTP"** di manual model Anda (biasanya di menu **[Setup] → [LAN / Wi-Fi]**).
Jika ada, isi dengan nilai tabel di atas (FTP biasa, port 21, passive ON, user & password,
folder root) dan nyalakan auto-transfer.

Jika model Anda tidak punya FTP, aplikasi ini belum bisa menerima foto dari kamera tersebut
(LUMIX Sync / Frame.io bukan FTP).

## Troubleshooting

| Masalah | Solusi |
|---|---|
| Kamera tidak bisa connect sama sekali | Pastikan satu jaringan. Coba ping IP komputer dari HP di WiFi yang sama. Matikan *AP isolation / client isolation* di router. |
| Windows: tidak ada koneksi masuk | Saat pertama dibuka, Windows Firewall menampilkan dialog: centang **Private network** lalu **Allow**. Jika terlewat: *Windows Security → Firewall → Allow an app* → centang MenoPreview. |
| macOS: tidak ada koneksi masuk | Jika muncul "Do you want the application to accept incoming network connections?" pilih **Allow**. Cek *System Preferences → Security & Privacy → Firewall → Firewall Options*. |
| "Port 21 sudah dipakai" | Ganti port ke `2121` di Pengaturan, lalu isi port yang sama di kamera. |
| Login ditolak | Lihat panel *Aktivitas*: username/password di kamera tidak cocok. Huruf besar-kecil berpengaruh. |
| Tersambung tapi upload gagal (mis. Canon Error 41) | Nyalakan **Passive mode** di kamera. Jika kamera tidak mendukung pasif, pastikan *Izinkan mode aktif* di Pengaturan menyala. |
| Log hanya berisi `User` / `Pass` / `Type` lalu `Quit` berulang (Canon) | Kamera tersambung tapi tidak ada foto di antrian. Nyalakan **Automatic transfer: Enable** lalu ambil foto **baru** (foto lama tidak dikirim otomatis), atau kirim manual lewat **Image transfer → FTP transfer**. |
| Mac lama menolak membuka app ("requires macOS 11" / "membutuhkan macOS 11") | Build ulang dengan source terbaru (sudah ada `src-tauri/.cargo/config.toml` yang memaksa target macOS 10.15). Hapus dulu folder `src-tauri/target` supaya semua dikompilasi ulang. |
| IP komputer berubah | IP dari DHCP router bisa berubah. Set *DHCP reservation* di router supaya IP komputer tetap. |
| Foto RAW tampil kecil saat zoom 100% | Pratinjau RAW memakai JPEG yang tertanam di file RAW (ukurannya tergantung kamera). Gunakan RAW+JPEG agar preview penuh. |
| File HEIF/HIF | Disimpan, tapi preview hanya muncul kalau file berisi JPEG tertanam. Sebaiknya pakai JPEG untuk preview. |

## Membuka aplikasi yang belum ditandatangani (unsigned)

- **macOS**: klik kanan aplikasi → **Open** → **Open** (sekali saja). Untuk distribusi tanpa
  peringatan perlu Apple Developer ID + notarization.
- **Windows**: SmartScreen bisa muncul → **More info → Run anyway**. Untuk menghilangkannya perlu
  sertifikat code signing.

## Build dari source

Stack: **Tauri v2** (Rust + WebView sistem). Satu codebase untuk macOS dan Windows.
Dipilih karena Electron 33+ sudah tidak mendukung macOS 10.15, sedangkan Tauri v2 memakai
WebKit bawaan macOS dan WebView2 di Windows, dengan target minimal macOS 10.15 diatur di
`src-tauri/tauri.conf.json` (`bundle.macOS.minimumSystemVersion`).

### Persiapan (sekali saja)

- **Rust** stable: <https://rustup.rs>
- **Node.js** 18+ (hanya untuk Tauri CLI)
- **macOS**: Xcode Command Line Tools (`xcode-select --install`)
- **Windows**: *Visual Studio Build Tools* dengan workload **Desktop development with C++**.
  WebView2 sudah ada di Windows 10/11 versi terbaru; installer akan mengunduhnya jika belum ada.

### Jalankan mode development

```bash
npm install
npx tauri dev
```

### Build installer

```bash
npm install
npx tauri build
```

Hasil:

- macOS: `src-tauri/target/release/bundle/dmg/MenoPreview_0.1.0_*.dmg` dan `.app`
- Windows: `src-tauri/target/release/bundle/nsis/MenoPreview_0.1.0_x64-setup.exe` dan `msi/*.msi`

Untuk Mac lama (Intel, Catalina) dari Mac Apple Silicon, buat *universal binary*:

```bash
rustup target add x86_64-apple-darwin aarch64-apple-darwin
MACOSX_DEPLOYMENT_TARGET=10.15 npx tauri build --target universal-apple-darwin
```

### Build otomatis via GitHub Actions

Workflow `.github/workflows/desktop.yml` (di root repo) membangun installer macOS (universal) dan Windows.
Push repo ini ke GitHub, buka tab **Actions → Build MenoPreview → Run workflow**, lalu unduh hasilnya
dari bagian *Artifacts*.

### Uji server FTP tanpa UI

```bash
cd src-tauri
cargo run --example headless -- /tmp/uji 2121
# di terminal lain, kirim file dengan klien FTP apa pun ke 127.0.0.1:2121 (user camera / 1234)
```

Unit test: `cd src-tauri && cargo test`.

## Struktur kode

```
ui/                 Antarmuka (HTML/CSS/JS tanpa framework)
src-tauri/src/
  lib.rs            Perintah Tauri, pengaturan, status server, IP lokal
  ftp.rs            Server FTP (libunftp): login, port pasif/aktif, event upload & koneksi
  library.rs        Antrian foto: tunggu upload selesai, pairing RAW+JPEG, thumbnail, event ke UI
  media.rs          Ekstrak JPEG dari RAW, baca EXIF (termasuk CR3), thumbnail & orientasi
```
