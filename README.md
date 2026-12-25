# TST Wireless Cam — Professional Control UI

Aplikasi Android kamera wireless untuk mengirim video + audio langsung ke **vMix lewat SRT** pada jaringan Wi-Fi lokal.

## Tampilan Kamera (disederhanakan)
Layar kamera kini hanya: preview + 1 bar bawah (`START/STOP`, zoom, `KAMERA`, `FLIP`, `SENTER`, `SETTING`).
- **KAMERA** → tab **VIDEO** (Frame Rate 25/30/50/60 dan Resolusi, langsung diterapkan), **CAHAYA** (White Balance per situasi: Auto, Siang, Mendung, Teduh, Lampu, Neon + Exposure/ISO/Shutter), **FOKUS**.
- **SETTING** → koneksi vMix, Tally, latency, auto reconnect.
- Pilihan FPS/WB yang tidak didukung kamera HP otomatis diredupkan.

## Update UI
- Dark premium broadcast-style dashboard.
- Ikon kontrol untuk Exposure, Image, Focus, PTZ, dan Network.
- Status LIVE, bitrate, resolusi, FPS, baterai, suhu, IP HP, dan tujuan vMix.
- Bottom control deck: START, STOP, RECONNECT, SETTINGS, FLIP, LIGHT.
- Zoom slider.
- Settings drawer untuk IP vMix, port SRT, resolusi, FPS, latency/quality, auto reconnect dan auto start.

## Tally vMix
Layar HP menampilkan tally langsung dari vMix:
- **Border merah berdenyut + badge `LIVE • nama kamera • timer`** saat kamera sedang tayang (Program). HP bergetar (opsional beep) saat Preview dan LIVE.
- **Border hijau + badge `PREVIEW • NEXT`** saat kamera ada di Preview.
- Badge abu `STANDBY` = tersambung ke vMix tapi kamera tidak aktif; badge kuning `OFFLINE` = belum tersambung (otomatis mencoba lagi tiap 2 detik).

Cara pakai:
1. Di vMix: **Settings → Web Controller** → aktifkan **TCP API** (port default `8099`). Izinkan port 8099 di Windows Firewall.
2. Di HP: SETTINGS → isi **Nomor Input kamera ini di vMix** (nomor input SRT kamera ini, mulai dari 1), cek **vMix API Port** (8099), aktifkan **Tally**.
3. SAVE & APPLY. IP vMix memakai IP PC yang sama dengan pengaturan SRT.

### Tally langsung dari ATEM Mini (tanpa PC)
HP bisa membaca PREVIEW / PROGRAM langsung dari **ATEM Mini** lewat jaringan (UDP port 9910), jadi vMix tidak perlu jalan.
1. HP dan ATEM Mini harus satu jaringan (Wi-Fi/LAN yang sama). Cek IP ATEM di ATEM Setup.
2. Di HP: SETTINGS (atau ⚙ di mode Tally Only) → **Sumber Tally = ATEM Mini**. Port otomatis 9910.
3. Isi **IP ATEM** dan **nomor input** kamera ini (HDMI 1 = 1, HDMI 2 = 2, ...).
4. Hijau **PREVIEW** saat input itu di Preview, merah **LIVE** saat Program. Di mode Tally Only, baris status menampilkan `PGM x • PVW y` dari ATEM untuk memastikan nomor input benar.

### Tally Only (HP kedua untuk kamera HDMI / kamera pro)
HP tanpa kamera yang hanya menampilkan tally: layar penuh **merah = LIVE**, **hijau = PREVIEW**.
1. Buka aplikasi → SETTINGS → **MODE TALLY ONLY**.
2. Tekan ⚙, isi IP PC vMix, API port 8099, dan nomor input kamera di vMix → SIMPAN & SAMBUNGKAN.
Fitur layar Tally: nama kamera besar, timer on-air (`LIVE 00:42`), border berdenyut saat LIVE, getar/beep saat Preview & LIVE, senter berkedip (opsional), transisi warna halus, layar meredup saat standby, indikator baterai + koneksi vMix. Pengaturan terkunci: **tahan ⚙** untuk membuka.
3. Aktifkan "Langsung buka mode Tally" agar HP selalu masuk mode ini. Untuk kembali ke kamera, tekan ⚙ → KELUAR KE MODE KAMERA.

## Manual Camera Control
Panel **Exposure / Camera** menyediakan:
- Manual / Auto Exposure.
- Exposure Compensation.
- Gain / ISO.
- Shutter Speed.
- Focus Distance / Auto Focus.
- Iris / Aperture control bila hardware Camera2 Android mendukung kontrol aperture manual.

Kontrol yang tidak didukung hardware kamera tidak akan mematikan stream; aplikasi tetap berjalan dengan kemampuan kamera yang tersedia.

## vMix
1. Di PC jalankan `ipconfig` dan ambil IPv4 Address.
2. vMix → Add Input → Stream / SRT → Listener.
3. Gunakan port, misalnya `9001`.
4. Di HP buka SETTINGS → masukkan IP PC dan port → SAVE & APPLY.
5. Tekan START CAMERA.

## Build
Workflow GitHub Actions pada `.github/workflows/build.yml` tetap dipertahankan. Upload project ke GitHub untuk menghasilkan APK dari workflow yang sudah ada.

## Catatan
FPS/resolusi tetap mengikuti kemampuan encoder dan kamera Android yang digunakan. Manual ISO, shutter, focus, exposure, dan aperture bergantung pada dukungan Camera2 masing-masing perangkat.

## Pesan Operator ↔ Kameramen
1. Buka aplikasi di HP kameramen (mode kamera atau Tally Only), tekan **PESAN** untuk melihat alamat.
2. Operator (PC/HP, Wi-Fi yang sama) membuka `http://IP-HP:8088` di browser.
3. Pesan tampil besar di HP kameramen. Balasan **OK / ULANGI / TUNGGU** muncul di halaman operator.
