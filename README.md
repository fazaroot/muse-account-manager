# Muse Account Manager

Muse Account Manager adalah aplikasi desktop lokal untuk mengelola beberapa profil akun Muse AI tanpa mencampur sesi webview antar-akun. Aplikasi dibangun dengan Rust, Tauri 2, React, TypeScript, Vite, Tailwind CSS, dan SQLite.

## Batasan integrasi resmi

Dokumentasi Muse yang tersedia menunjukkan Muse adalah produk personal dengan web app di `https://muse.ai`. Tidak ditemukan API publik resmi untuk multi-account management, session verification, atau token management untuk aplikasi pihak ketiga.

Karena itu aplikasi ini memakai alur yang didukung secara wajar:

- Membuat profil lokal untuk tiap akun.
- Membuka halaman resmi Muse di webview terisolasi per akun.
- Pengguna login atau daftar sendiri di halaman resmi Muse.
- Aplikasi tidak mengotomatisasi CAPTCHA, OTP, verifikasi email, atau verifikasi telepon.
- Aplikasi tidak mengimpor cookie, tidak scraping endpoint privat, dan tidak menyimpan password Muse.
- Status login hanya ditandai setelah pengguna mengonfirmasi manual bahwa login di jendela resmi sudah selesai.

## Fitur yang diimplementasikan

- Dashboard akun dengan status sesi lokal, akun aktif, dan cek koneksi ke muse.ai.
- Add Account untuk membuat profil lokal.
- Create Account yang membuat profil lokal lalu membuka halaman resmi Muse di profil tersebut.
- Switch active account dari UI.
- Account search dan filtering berdasarkan grup/status.
- Account groups.
- Account notes terenkripsi.
- Activity logs lokal.
- Security Center dengan passphrase aplikasi, auto-lock, hapus sesi, dan ekspor metadata tersamar.
- Settings untuk auto-lock, timeout status sesi lokal, dan tema.
- SQLite dengan tabel `accounts`, `account_groups`, `account_metadata`, `session_metadata`, `activity_logs`, dan `application_settings`.

## Isolasi sesi

- Windows dan macOS: memakai Tauri `profile_identifier` untuk memisahkan browsing data webview.
- Linux: memakai `data_directory` terpisah per akun untuk WebKitGTK.
- Android: tidak diaktifkan untuk isolasi sesi pada versi ini karena mekanisme profil webview tidak setara.

Cookie dan storage sesi dikelola oleh engine webview di profil masing-masing. Aplikasi tidak membaca cookie Muse dan tidak menyalin token antar-akun.

## Keamanan

- Password Muse tidak disimpan.
- Cookie sesi Muse tidak diimpor.
- Email lengkap dan catatan akun dienkripsi dengan AES-256-GCM memakai kunci turunan Argon2id dari passphrase aplikasi.
- SQLite menyimpan metadata dan ciphertext untuk field sensitif. File SQLite belum memakai SQLCipher pada versi ini.
- Jendela remote Muse tidak diberi capability IPC Tauri; hanya jendela manager lokal yang dapat memanggil command aplikasi.

Detail keamanan ada di `docs/security.md`.

## Menjalankan lokal

Prasyarat:

- Node.js 20+
- Rust stable
- Dependensi Tauri untuk OS yang dipakai

Perintah:

```bash
npm install
npm run tauri dev
```

Build frontend saja:

```bash
npm run build
```

Test core Rust:

```bash
cargo test -p muse-account-core
```

Build desktop lokal:

```bash
npm run tauri build
```

## GitHub Actions

Workflow `.github/workflows/build.yml` menjalankan:

1. `npm ci`
2. `npm run build`
3. `cargo test -p muse-account-core`
4. `npm run tauri build` untuk Ubuntu, Windows, dan macOS
5. Upload artifact bundle dari `src-tauri/target/release/bundle/**`

## Status verifikasi

Sudah diverifikasi lokal:

- `cargo test -p muse-account-core`: 6 test lulus.
- `npm run build`: frontend TypeScript/Vite berhasil dibangun.
- Ikon Tauri berhasil digenerate.

Belum terbukti sampai artifact CI dan perangkat nyata diuji:

- Login Muse nyata di Windows/macOS/Linux dengan dua akun berbeda.
- Persistensi sesi setelah aplikasi ditutup dan dibuka lagi pada tiap OS.
- Hapus profil sesi pada Windows/macOS melalui `remove_profile` dan pada Linux melalui penghapusan data directory.
- Installer hasil GitHub Actions pada mesin bersih.
