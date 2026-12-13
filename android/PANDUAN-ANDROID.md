# MenoPreview untuk Android: panduan singkat

Aplikasi ini menjadikan HP Android sebagai **server FTP**. Kamera (Canon, Nikon, Sony, Lumix) mengirim foto
lewat WiFi, lalu foto langsung tampil di HP: layar besar, filmstrip, zoom, info EXIF.

- Minimal **Android 11**.
- Foto disimpan di **Pictures/MenoPreview/YYYY-MM-DD** dan muncul di Galeri.
- JPEG dan RAW (CR2, CR3, NEF, ARW, RW2, ORF, RAF, DNG, PEF). RAW+JPEG dengan nama sama digabung jadi satu.
- Server tetap jalan saat layar mati atau aplikasi di belakang (ada notifikasi "Server FTP aktif").

## 1. Pasang aplikasi

1. Salin file **MenoPreview-Android-debug.apk** ke HP (lewat kabel, Google Drive, atau WhatsApp ke diri sendiri).
2. Buka file APK di HP. Jika muncul *"Untuk keamanan, HP tidak diizinkan memasang aplikasi dari sumber ini"*,
   ketuk **Setelan → Izinkan dari sumber ini**, lalu kembali dan ketuk **Pasang**.
3. Jika Play Protect memberi peringatan "aplikasi tidak dikenal", pilih **Tetap pasang** (aplikasi ini tidak
   dari Play Store, jadi peringatan itu wajar).

## 2. Izin yang perlu diberikan (sekali saja)

Saat pertama dibuka:

| Izin | Kenapa | Cara |
|---|---|---|
| **Notifikasi** | Menampilkan notifikasi "Server FTP aktif" | Ketuk **Izinkan** di dialog pertama |
| **Akses semua file** | Agar file RAW (CR3, NEF, ARW, ...) dan JPEG bisa disimpan di Pictures/MenoPreview | Ketuk **Beri izin** di banner kuning → nyalakan **Izinkan akses untuk mengelola semua file** → kembali |
| **Baterai tanpa batasan** | Agar Android tidak mematikan server saat layar mati | Pengaturan (ikon gerigi) → **Baterai tanpa batasan → Atur → Izinkan** |

Tanpa izin "Akses semua file", aplikasi tetap jalan, tapi foto disimpan di folder internal aplikasi
(`Android/data/com.menopreview.app/...`) dan tidak muncul di Galeri.

HP Xiaomi / Oppo / Vivo / Samsung kadang punya penghemat baterai tambahan. Jika server mati saat layar
mati: buka **Info aplikasi MenoPreview → Baterai → Tanpa batasan**, dan di Xiaomi nyalakan juga **Mulai otomatis**.

## 3. Sambungkan kamera ke HP

Ada dua cara:

**A. Lewat WiFi yang sama (router)**: HP dan kamera tersambung ke WiFi yang sama.

**B. Lewat hotspot HP (paling praktis di lapangan)**: nyalakan **Hotspot** di HP, lalu sambungkan kamera ke
hotspot itu. Data seluler tidak terpakai untuk transfer foto. MenoPreview otomatis menampilkan IP hotspot
(biasanya `192.168.x.1` atau `10.x.x.1`).

Buka MenoPreview. Server langsung aktif dan di bagian atas tampil, misalnya:

```
SERVER 192.168.43.1   PORT 2121
user: camera · pass: 1234   via Hotspot
```

Isi data itu di kamera. **Port-nya 2121, bukan 21**: Android tidak mengizinkan aplikasi memakai port 21.

## 4. Setting FTP di kamera

Nilai yang sama untuk semua merek:

| Item di kamera | Isi dengan |
|---|---|
| Server / Host / Address | IP yang tampil di MenoPreview |
| Port | **2121** |
| Protokol | **FTP biasa** (bukan FTPS / SFTP) |
| Passive mode | **ON** |
| Login | user `camera`, password `1234` (bisa diganti di Pengaturan) |
| Folder tujuan | kosong / root |
| Proxy | OFF |

### Canon (EOS R5 dan seri R lainnya)
Menu **Network → Connection option settings → FTP transfer settings**. Sambungkan ke WiFi/hotspot HP
(mode *Infrastructure*), lalu: **FTP mode** `FTP`, **Address** IP dari MenoPreview, **Port number** `02121`,
**Passive mode** `Enable`, **Proxy** `Disable`, **Login** isi user & password, **Target folder** `Root folder`.
Lalu **Automatic transfer → Enable**. Untuk preview tercepat pilih **JPEG only**.

### Nikon (Z9, Z8, Z6III, Zf, dll.)
**Network menu → Connect to FTP server → Network settings → Create profile**. Pilih SSID WiFi/hotspot HP.
FTP: **Server type** `FTP`, **IP address** dari MenoPreview, **Port** `2121`, **PASV** `ON`,
**Anonymous login** `OFF` (isi User ID & password), folder kosong. Lalu **Options → Auto upload: ON**.

### Sony (α1, α9 III, α7 IV, α7R V, dll.)
**MENU → Network → FTP Transfer → FTP Transfer Func. → Server Setting**: **Host Name** IP dari MenoPreview,
**Secure Protocol** `Off`, **Port** `2121`, **Passive Mode** `On`, isi **User** & **Password**.
Sambungkan WiFi lewat **Access Point Set.** ke hotspot/WiFi, lalu **FTP Function: On**, **Auto FTP Transfer: On**.

### Panasonic Lumix
Hanya sebagian model yang punya FTP. Cari menu **FTP** di **[Setup] → [LAN / Wi-Fi]** dan isi dengan tabel di atas.

## 5. Memakai aplikasi

- Foto baru langsung tampil. Tombol **● Ikuti terbaru** bisa dimatikan agar tidak pindah otomatis.
- **Geser kiri/kanan** untuk foto sebelumnya/berikutnya. **Cubit** untuk zoom. **Ketuk dua kali** untuk
  zoom 100% (cek fokus) dan kembali ke Fit.
- **Info**: EXIF (kamera, lensa, shutter, aperture, ISO), tombol **Buka di Galeri**, dan panel *Aktivitas*
  (login kamera, foto diterima, upload terputus). Centang *detail FTP* untuk melihat semua perintah FTP.
- Tombol **Stop** atau tombol **Hentikan server** di notifikasi untuk mematikan server.

## 6. Kalau ada masalah

| Masalah | Solusi |
|---|---|
| Kamera tidak bisa connect | Pastikan port di kamera **2121**, IP sama persis, Passive ON. Kamera dan HP harus di WiFi/hotspot yang sama. |
| Login ditolak | Lihat panel Aktivitas. User/password di kamera harus sama persis (huruf besar-kecil berpengaruh). |
| Kamera Canon "Error 41" | Pastikan Passive mode **Enable**. |
| Server mati saat layar mati | Beri izin **Baterai tanpa batasan** (lihat bagian 2). |
| Foto tidak muncul di Galeri | Beri izin **Akses semua file**. |
| IP berubah | IP ikut berubah kalau ganti WiFi atau hotspot dinyalakan ulang. Cek IP di atas layar lalu sesuaikan di kamera. |
| Upload tidak lengkap | Sinyal WiFi putus saat kirim. Kamera biasanya mengulang otomatis. |

Log FTP lengkap tersimpan di `Android/data/com.menopreview.app/files/menopreview-ftp-log.txt`.
